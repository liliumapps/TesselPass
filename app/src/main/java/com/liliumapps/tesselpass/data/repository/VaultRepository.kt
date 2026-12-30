package com.liliumapps.tesselpass.data.repository

import app.keemobile.kotpass.database.KeePassDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.kdbx.KdbxMerge
import com.liliumapps.tesselpass.data.kdbx.KdbxTemplates
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.Duplicates
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.LimitBlock
import com.liliumapps.tesselpass.domain.Limits
import com.liliumapps.tesselpass.domain.VaultLimits
import com.liliumapps.tesselpass.domain.ItemTemplate
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.transfer.importers.AttachmentBudget
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import com.liliumapps.tesselpass.ui.LocalizedException
import com.liliumapps.tesselpass.data.kdbx.KdbxChallenge
import com.liliumapps.tesselpass.data.kdbx.ChallengeResponder

/**
 * The single source of truth for decrypted vault content while unlocked.
 *
 * The open KDBX database lives in [VaultCrypto]; this projects it into [VaultItem]s and
 * [Folder]s for the UI and applies edits through [VaultDocument], which [VaultCrypto] then
 * saves. On lock, [clear] wipes the projection.
 */
@Singleton
class VaultRepository @Inject constructor(
    private val crypto: VaultCrypto,
    private val pro: ProAccess,
    private val transfer: com.liliumapps.tesselpass.transfer.CredentialTransfer,
) {
    private val _items = MutableStateFlow<List<VaultItem>>(emptyList())
    val items: StateFlow<List<VaultItem>> = _items.asStateFlow()

    private val _folders = MutableStateFlow<List<Folder>>(emptyList())
    val folders: StateFlow<List<Folder>> = _folders.asStateFlow()

    /** The vault's own item templates (Tessel Pass Pro), from its KDBX templates group. */
    private val _templates = MutableStateFlow<List<ItemTemplate>>(emptyList())
    val templates: StateFlow<List<ItemTemplate>> = _templates.asStateFlow()

    /** False when the vault has its recycle bin turned off: deleting an item is then for good. */
    private val _hasTrash = MutableStateFlow(true)
    val hasTrash: StateFlow<Boolean> = _hasTrash.asStateFlow()

    /** True when the active vault is in read-only mode. */
    val readOnly: Flow<Boolean> = crypto.activeVault.map { it?.readOnly == true }
    val isReadOnly: Boolean get() = crypto.isReadOnly
    val lastSyncedAt: StateFlow<Long?> = crypto.lastSyncedAt
    val isExternalFile: Flow<Boolean> = crypto.location.map { it is com.liliumapps.tesselpass.security.VaultStorage.Location.Document }

    suspend fun reloadFromFile(): VaultCrypto.ReloadResult = crypto.reloadFromExternalFile()

    fun databaseSettings(): com.liliumapps.tesselpass.data.kdbx.DatabaseSettingsSnapshot? =
        crypto.currentDocument()?.let(com.liliumapps.tesselpass.data.kdbx.DatabaseSettings::read)

    fun defaultUsername(): String =
        crypto.currentDocument()?.content?.meta?.defaultUser.orEmpty()

    suspend fun updateDatabaseSettings(snapshot: com.liliumapps.tesselpass.data.kdbx.DatabaseSettingsSnapshot) = mutate { db ->
        val allowKdfChange = crypto.activeVault.value?.usesYubiKey != true
        com.liliumapps.tesselpass.data.kdbx.DatabaseSettings.apply(db, snapshot, allowKdfChange, Instant.now())
    }

    private val mutex = Mutex()
    private val cacheLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** True once the vault has been projected into memory; drives the UNLOCKED gate. */
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        // A save merged in changes made to a shared vault file elsewhere; show them.
        scope.launch {
            crypto.externalMerges.collect {
                mutex.withLock {
                    if (crypto.isUnlocked && _loaded.value) {
                        crypto.currentDocument()?.let { current -> runCatching { publish(current) } }
                    }
                }
            }
        }
    }

    /** Project the open database. Call right after a successful unlock. */
    suspend fun loadIntoMemory() = mutex.withLock {
        publish(crypto.currentDocument() ?: error("Vault is locked"))
    }

    private suspend fun publish(database: KeePassDatabase) {
        val startedGen = crypto.sessionGeneration
        var target = database
        while (true) {
            val projection = withContext(Dispatchers.Default) { VaultDocument.project(target) }
            val retryDoc = synchronized(cacheLock) {
                check(crypto.isUnlocked && crypto.sessionGeneration == startedGen) { "Vault locked or switched while loading" }
                val latest = crypto.currentDocument()
                if (latest != null && latest !== target) {
                    latest
                } else {
                    _items.value = projection.items
                    _folders.value = projection.folders
                    _templates.value = projection.templates
                    _hasTrash.value = projection.hasTrash
                    _loaded.value = true
                    null
                }
            }
            if (retryDoc == null) return
            target = retryDoc
        }
    }

    private suspend fun mutateLocked(transform: (KeePassDatabase) -> KeePassDatabase) {
        val updated = crypto.update(transform)
        publish(updated)
    }

    private suspend fun mutate(transform: (KeePassDatabase) -> KeePassDatabase) = mutex.withLock {
        mutateLocked(transform)
    }

    fun clear() {
        synchronized(cacheLock) {
            _items.value = emptyList()
            _folders.value = emptyList()
            _templates.value = emptyList()
            _hasTrash.value = true
            _loaded.value = false
        }
    }

    fun getById(id: String): VaultItem? = _items.value.firstOrNull { it.id == id }

    // ---- Limits ---------------------------------------------------------------------
    // Checked for what the person does (edits, new folders, tags, attachments); imports and
    // merges (addAll, importKdbx, outside changes) are never limited. See VaultLimits.

    /** What can still be added to the vault right now. */
    fun limits(): VaultLimits = VaultLimits(pro.currentLimits(), _folders.value, _items.value)

    val vaultLimits: Flow<VaultLimits> = combine(pro.limits, folders, items, ::VaultLimits)

    private fun enforce(block: LimitBlock?) {
        if (block != null) throw OverLimitException(block)
    }

    // ---- Item mutations -------------------------------------------------------------
    // Edits to existing entries push the previous version into the entry's KDBX history.

    /** Save an item; throws [OverLimitException] for a read-only folder or a tag past the limit. */
    suspend fun upsert(item: VaultItem) = mutex.withLock {
        enforce(limits().checkUpsert(getById(item.id), item))
        mutateLocked {
            VaultDocument.upsertItem(it, item, Instant.ofEpochMilli(item.updatedAt.takeIf { t -> t > 0 } ?: System.currentTimeMillis()))
        }
    }

    /** Move to the KeePass recycle bin, or delete for good when the vault has it turned off ([hasTrash]). */
    suspend fun moveToTrash(id: String, now: Long) = mutate {
        VaultDocument.moveToTrash(it, id, Instant.ofEpochMilli(now))
    }

    suspend fun restoreFromTrash(id: String) = mutate {
        VaultDocument.restoreFromTrash(it, id, Instant.now())
    }

    /** Permanently delete a single item. */
    suspend fun deleteForever(id: String) = mutate {
        VaultDocument.deleteForever(it, id, Instant.now())
    }

    suspend fun emptyTrash() = mutate {
        VaultDocument.emptyTrash(it, Instant.now())
    }

    suspend fun toggleFavorite(id: String, now: Long) = mutex.withLock {
        val item = getById(id) ?: return@withLock
        mutateLocked { VaultDocument.setFavorite(it, id, !item.favorite, Instant.ofEpochMilli(now)) }
    }

    /** Advance an HOTP item's counter by 1 and persist it in KDBX. */
    suspend fun advanceHotp(id: String, now: Long): VaultItem? = mutex.withLock {
        val item = getById(id) ?: return@withLock null
        val counter = item.totpCounter ?: return@withLock item
        val next = item.copy(totpCounter = counter + 1L, updatedAt = now)
        mutateLocked { VaultDocument.setHotpCounter(it, next, Instant.ofEpochMilli(now)) }
        next
    }

    /**
     * The current one-time code of item [id] was copied or filled. A counter-based one works
     * once, so the item moves on to the next; a read-only vault can't, and stays as it is.
     */
    suspend fun codeUsed(id: String, now: Long) {
        if (!isReadOnly && getById(id)?.isHotp == true) advanceHotp(id, now)
    }

    // ---- Many items at once ---------------------------------------------------------
    // One write each, so a selection of fifty items is saved (and re-encrypted) once.

    /** Favourite (or unfavourite) every item in [ids]. */
    suspend fun setFavorite(ids: Collection<String>, favorite: Boolean, now: Long) = mutate { db ->
        ids.fold(db) { acc, id -> VaultDocument.setFavorite(acc, id, favorite, Instant.ofEpochMilli(now)) }
    }

    /** Move every item in [ids] to folder [folderId]; throws [OverLimitException] for a read-only folder. */
    suspend fun moveToFolder(ids: Collection<String>, folderId: String?, now: Long) = mutex.withLock {
        val limits = limits()
        ids.forEach { id -> getById(id)?.let { enforce(limits.checkMove(folderId, it.folderId)) } }
        mutateLocked { db -> ids.fold(db) { acc, id -> VaultDocument.moveItem(acc, id, folderId, Instant.ofEpochMilli(now)) } }
    }

    /**
     * Add [add] to and remove [remove] from the tags of every item in [ids], matching tags without
     * regard to case. Throws [OverLimitException] when a new tag is past the free limits.
     */
    suspend fun changeTags(ids: Collection<String>, add: List<String>, remove: List<String>, now: Long) = mutex.withLock {
        val removeKeys = remove.map(VaultLimits::tagKey).toSet()
        val changed = ids.mapNotNull(::getById).mapNotNull { item ->
            val kept = item.tags.filter { VaultLimits.tagKey(it) !in removeKeys }
            val tags = (kept + add.filter { tag -> kept.none { VaultLimits.tagKey(it) == VaultLimits.tagKey(tag) } })
                .distinctBy(VaultLimits::tagKey)
            if (tags == item.tags) null else item.copy(tags = tags, updatedAt = now)
        }
        if (changed.isEmpty()) return@withLock
        val limits = limits()
        changed.forEach { after -> enforce(limits.checkTags(getById(after.id)?.tags.orEmpty(), after.tags)) }
        mutateLocked { db -> changed.fold(db) { acc, item -> VaultDocument.upsertItem(acc, item, Instant.ofEpochMilli(now)) } }
    }

    /** Move every item in [ids] to the trash (or delete them for good, without one: see [hasTrash]). */
    suspend fun moveToTrash(ids: Collection<String>, now: Long) = mutate { db ->
        ids.fold(db) { acc, id -> VaultDocument.moveToTrash(acc, id, Instant.ofEpochMilli(now)) }
    }

    /**
     * Merge duplicate entries into [keepId]: what it lacks (empty fields, tags, custom fields, a
     * one-time code, notes) is taken from [otherIds], newest first, and those go to the trash,
     * where their attachments and history stay. Returns false when [keepId] is gone.
     */
    suspend fun mergeInto(keepId: String, otherIds: List<String>, now: Long): Boolean = mutex.withLock {
        val keep = getById(keepId) ?: return@withLock false
        val others = otherIds.filter { it != keepId }.mapNotNull(::getById).sortedByDescending { it.updatedAt }
        val merged = Duplicates.merge(keep, others).copy(updatedAt = now)
        enforce(limits().checkTags(keep.tags, merged.tags))
        mutateLocked { db ->
            val withKept = if (merged.copy(updatedAt = keep.updatedAt) == keep) db else VaultDocument.upsertItem(db, merged, Instant.ofEpochMilli(now))
            others.fold(withKept) { acc, other -> VaultDocument.moveToTrash(acc, other.id, Instant.ofEpochMilli(now)) }
        }
        true
    }

    /** Remove old password [secret] from item [itemId]'s history; null clears all of it. */
    suspend fun deleteFromHistory(itemId: String, secret: String?) = mutate {
        VaultDocument.deleteFromHistory(it, itemId, secret)
    }

    /** Previous primary secrets from the entry's KDBX history, newest first. */
    suspend fun passwordHistory(itemId: String): List<Pair<String, Long>> {
        val database = crypto.currentDocument() ?: return emptyList()
        return withContext(Dispatchers.Default) { VaultDocument.passwordHistory(database, itemId) }
    }

    /** Full historical KDBX snapshots of [itemId], newest first. */
    suspend fun entryHistory(itemId: String): List<VaultDocument.EntryHistoryVersion> {
        val database = crypto.currentDocument() ?: return emptyList()
        return withContext(Dispatchers.Default) { VaultDocument.entryHistory(database, itemId) }
    }

    /** Restore a full historical snapshot onto [itemId] (pushing the current version to history). */
    suspend fun restoreHistoryVersion(itemId: String, version: VaultDocument.EntryHistoryVersion, now: Long) = mutate {
        VaultDocument.restoreHistoryVersion(it, itemId, version, Instant.ofEpochMilli(now)) ?: throw versionGone()
    }

    /** Delete one historical snapshot from [itemId]. */
    suspend fun deleteHistoryVersion(itemId: String, version: VaultDocument.EntryHistoryVersion) = mutate {
        VaultDocument.deleteHistoryVersion(it, itemId, version) ?: throw versionGone()
    }

    private fun versionGone() = com.liliumapps.tesselpass.ui.LocalizedException(uiText(R.string.item_detail_version_gone), "History version not found")

    // ---- Attachments ----------------------------------------------------------------

    sealed interface AttachResult {
        data class Added(val name: String) : AttachResult
        /** [text] is shown to the person. */
        data class TooLarge(val text: UiText) : AttachResult
        /** Past the free limits but within Pro's; [text] says which, beside ProRequiredDialog. */
        data class OverLimit(val text: UiText) : AttachResult
        /** The item was deleted before the attachment could be added. */
        data object ItemGone : AttachResult
    }

    /**
     * Attach a file, within [Limits] per file and per item ([ProAccess.currentLimits]). The whole
     * vault is held in memory and re-encrypted on every save, so all attachments together are
     * also capped at [MAX_VAULT_ATTACHMENT_BYTES].
     */
    suspend fun addAttachment(itemId: String, name: String, content: ByteArray): AttachResult = mutex.withLock {
        val item = getById(itemId) ?: return@withLock AttachResult.ItemGone
        val size = content.size.toLong()
        limits().checkAttachment(item, size)?.let { block ->
            val proAllows = VaultLimits(Limits.Pro, emptyList(), emptyList()).checkAttachment(item, size) == null
            return@withLock when {
                proAllows -> AttachResult.OverLimit(block.text())
                block is LimitBlock.ItemTooLarge -> AttachResult.TooLarge(uiText(R.string.limits_item_size_any, (Limits.Pro.attachmentBytesPerItem / MB).toInt()))
                else -> AttachResult.TooLarge(uiText(R.string.vault_attachment_too_large, (Limits.Pro.attachmentBytes / MB).toInt()))
            }
        }
        val current = crypto.currentDocument() ?: error("Vault is locked")
        val total = withContext(Dispatchers.Default) { VaultDocument.attachmentBytes(current) }
        if (total + content.size > MAX_VAULT_ATTACHMENT_BYTES) {
            return@withLock AttachResult.TooLarge(uiText(R.string.vault_attachments_total_too_large, (MAX_VAULT_ATTACHMENT_BYTES / MB).toInt()))
        }
        var used = name
        mutateLocked { database ->
            val (updated, unique) = VaultDocument.addAttachment(database, itemId, name, content, Instant.now())
            used = unique
            updated
        }
        AttachResult.Added(used)
    }

    suspend fun removeAttachment(itemId: String, name: String) = mutate {
        VaultDocument.removeAttachment(it, itemId, name, Instant.now())
    }

    suspend fun attachmentContent(itemId: String, name: String): ByteArray? {
        val database = crypto.currentDocument() ?: return null
        return withContext(Dispatchers.Default) { VaultDocument.attachmentContent(database, itemId, name) }
    }

    // ---- Folder mutations -----------------------------------------------------------

    /** Add many items (and their folders) in one write, as from another password manager. */
    suspend fun addAll(
        items: List<VaultItem>,
        folders: List<Folder>,
        updatedItems: List<VaultItem> = emptyList(),
        attachments: List<com.liliumapps.tesselpass.transfer.importers.ImportedAttachment> = emptyList(),
    ) = mutate { db ->
        val now = Instant.now()
        val withFolders = folders.fold(db) { acc, folder -> VaultDocument.upsertFolder(acc, folder, now) }
        val withUpdates = updatedItems.fold(withFolders) { acc, item ->
            VaultDocument.upsertItem(acc, item, Instant.ofEpochMilli(item.updatedAt.takeIf { it > 0 } ?: now.toEpochMilli()))
        }
        val withItems = items.fold(withUpdates) { acc, item ->
            VaultDocument.upsertItem(acc, item, Instant.ofEpochMilli(item.updatedAt.takeIf { it > 0 } ?: now.toEpochMilli()))
        }
        if (attachments.isEmpty()) return@mutate withItems
        var current = withItems
        for (att in AttachmentBudget.fit(attachments.filter { it.content.isNotEmpty() }, VaultDocument.attachmentBytes(current))) {
            current = VaultDocument.addAttachment(current, att.itemId, att.name, att.content, now).first
        }
        current
    }

    /**
     * Create or change a folder; throws [OverLimitException] for a new folder past the limit or
     * a change to a read-only one.
     */
    suspend fun upsertFolder(folder: Folder) = mutex.withLock {
        val existing = _folders.value.firstOrNull { it.id == folder.id }
        if (existing != folder) {
            val limits = limits()
            enforce(if (existing == null) limits.checkNewFolder() else limits.checkFolderChange(folder.id))
        }
        mutateLocked { VaultDocument.upsertFolder(it, folder, Instant.now()) }
    }

    suspend fun deleteFolder(id: String) = mutate {
        VaultDocument.deleteFolder(it, id, Instant.now())
    }

    // ---- Templates ------------------------------------------------------------------

    suspend fun upsertTemplate(template: ItemTemplate) = mutate {
        KdbxTemplates.upsert(it, template, Instant.now())
    }

    /** Items made from the template keep their fields. */
    suspend fun deleteTemplate(id: String) = mutate {
        KdbxTemplates.delete(it, id, Instant.now())
    }

    // ---- Import / export ------------------------------------------------------------

    sealed interface ImportResult {
        data class Success(val added: Int, val updated: Int, val removed: Int) : ImportResult
        data object WrongPassword : ImportResult
        /** [text] is shown to the person. */
        data class Error(val text: UiText) : ImportResult
    }

    /**
     * Merge a KeePass database (KDBX 3.1 or 4.x, password and optional key file) into the vault.
     * Entries match by UUID, so re-importing a database exported from here updates instead of
     * duplicating.
     */
    suspend fun importKdbx(
        bytes: ByteArray,
        password: CharArray,
        keyFile: ByteArray? = null,
        /** For a database protected by a YubiKey: asks it about the file's seed. */
        yubiKey: ChallengeResponder? = null,
    ): ImportResult {
        val opened = withContext(Dispatchers.Default) {
            val key = try {
                Kdbx.passwordKeyOrNull(password, hasKeyFile = keyFile != null || yubiKey != null)
            } catch (_: Exception) {
                return@withContext null
            } finally {
                password.fill('\u0000')
            }
            var fileKey: ByteArray? = null
            var result: ByteArray? = null
            try {
                fileKey = keyFile?.let(Kdbx::keyFileKey)
                if (yubiKey != null) {
                    val seed = try {
                        KdbxChallenge.seedOf(bytes).bytes
                    } catch (_: KdbxChallenge.InvalidHeaderException) {
                        return@withContext Kdbx.OpenResult.Damaged(uiText(R.string.kdbx_error_not_keepass))
                    }
                    val response = try {
                        yubiKey.respond(seed)
                    } catch (e: LocalizedException) {
                        return@withContext Kdbx.OpenResult.Unsupported(e.text)
                    }
                    result = try {
                        KdbxChallenge.result(response)
                    } finally {
                        response.fill(0)
                    }
                }
                if (key == null && fileKey == null && result == null) return@withContext null
                Kdbx.open(bytes, key, fileKey, result)
            } finally {
                key?.fill(0)
                fileKey?.fill(0)
                result?.fill(0)
            }
        } ?: return ImportResult.WrongPassword
        val incoming = when (opened) {
            is Kdbx.OpenResult.Success -> opened.database
            Kdbx.OpenResult.WrongPassword -> return ImportResult.WrongPassword
            is Kdbx.OpenResult.Damaged -> return ImportResult.Error(opened.text)
            is Kdbx.OpenResult.Unsupported -> return ImportResult.Error(opened.text)
        }
        var result: KdbxMerge.Result? = null
        mutate { local ->
            KdbxMerge.merge(local, incoming).also { result = it }.database
        }
        val merged = requireNotNull(result)
        return ImportResult.Success(merged.added, merged.updated, merged.removed)
    }

    fun usesKeyFile(): Boolean = crypto.usesKeyFile()

    /** The vault as a KDBX file protected by [password], and its key file with [keepKeyFile]. */
    suspend fun exportKdbx(password: CharArray, keepKeyFile: Boolean = false): ByteArray {
        try {
            crypto.flush()
            return crypto.exportCopy(password, keepKeyFile)
        } finally {
            password.fill('\u0000')
        }
    }

    private companion object {
        const val MB = 1024 * 1024
        const val MAX_VAULT_ATTACHMENT_BYTES = AttachmentBudget.MAX_VAULT
    }

    // ---- Bulk / danger --------------------------------------------------------------

    suspend fun wipeAll() = mutex.withLock {
        transfer.clearExport()
        crypto.wipe()
        clear()
    }
}
