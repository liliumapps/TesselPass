package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.modifiers.binaries
import app.keemobile.kotpass.database.modifiers.modifyBinaries
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.database.modifiers.removeUnusedBinaries
import app.keemobile.kotpass.models.BinaryData
import app.keemobile.kotpass.models.BinaryReference
import app.keemobile.kotpass.models.DeletedObject
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.TimeData
import com.liliumapps.tesselpass.data.kdbx.KdbxTree.Located
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemTemplate
import com.liliumapps.tesselpass.domain.VaultItem
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/**
 * Vault operations on an open KDBX database, as pure functions returning a new database.
 *
 * Folders are the groups under the root (nested groups from other clients are listed flat);
 * the trash is the KeePass recycle bin. Deleting forever records a KDBX DeletedObject so a
 * KeePassXC merge drops the entry too.
 */
object VaultDocument {

    /** [hasTrash] is false when the vault has its recycle bin turned off, so deleting is for good. */
    data class Projection(
        val items: List<VaultItem>,
        val folders: List<Folder>,
        val templates: List<ItemTemplate> = emptyList(),
        val hasTrash: Boolean = true,
    )

    /** Whether deleting moves items to a trash (the recycle bin is on) rather than deleting them for good. */
    fun hasTrash(database: KeePassDatabase): Boolean = database.content.meta.recycleBinEnabled

    /** Attachment sizes by content hash; compressed (KDBX 3.1) attachments are measured once with a hard cap. */
    private val sizeCache = ConcurrentHashMap<ByteString, Long>()

    /** Clear cached attachment sizes when the vault locks so hashes aren't kept in memory. */
    fun clearSizeCache() {
        sizeCache.clear()
    }

    /** Count inflated bytes of a GZIP attachment without allocating it, capped at [Kdbx.MAX_FILE_BYTES]. */
    private fun compressedSizeBounded(raw: ByteArray): Long {
        val buf = ByteArray(8_192)
        var total = 0L
        GZIPInputStream(raw.inputStream()).use { gzip ->
            while (true) {
                val read = gzip.read(buf)
                if (read < 0) break
                total += read
                if (total > Kdbx.MAX_FILE_BYTES) return Kdbx.MAX_FILE_BYTES.toLong()
            }
        }
        return total
    }

    /** Inflate a GZIP attachment up to [Kdbx.MAX_FILE_BYTES]; returns null if corrupt or oversized. */
    private fun inflateBounded(raw: ByteArray): ByteArray? = runCatching {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8_192)
        var total = 0
        GZIPInputStream(raw.inputStream()).use { gzip ->
            while (true) {
                val read = gzip.read(buf)
                if (read < 0) break
                total += read
                if (total > Kdbx.MAX_FILE_BYTES) return null
                out.write(buf, 0, read)
            }
        }
        out.toByteArray()
    }.getOrNull()

    internal fun attachmentSize(database: KeePassDatabase): (BinaryReference) -> Long {
        val binaries = database.binaries
        return { ref ->
            sizeCache[ref.hash] ?: binaries[ref.hash]?.let { data ->
                val size = when (data) {
                    is BinaryData.Uncompressed -> data.rawContent.size.toLong()
                    is BinaryData.Compressed -> runCatching { compressedSizeBounded(data.rawContent) }.getOrDefault(0L)
                }
                sizeCache[ref.hash] = size
                size
            } ?: 0L
        }
    }

    private fun protectedFields(database: KeePassDatabase) =
        KdbxMapper.protectedFields(database.content.meta.memoryProtection)

    fun project(database: KeePassDatabase): Projection {
        val root = database.content.group
        val sizes = attachmentSize(database)
        val recycleBin = KdbxTree.recycleBinId(database)
        // Templates aren't items or a folder (see KdbxTemplates).
        val templatesGroup = KdbxTemplates.groupId(database)
        val icons = database.content.meta.customIcons
        val customIcon = { id: UUID -> icons[id]?.data }
        val folders = mutableListOf<Folder>()
        val items = mutableListOf<VaultItem>()
        val trashed = mutableListOf<Pair<Entry, UUID?>>()

        fun walk(group: Group, isRoot: Boolean, inBin: Boolean, parentId: String?, parentPath: String?, depth: Int, parentSearchable: Boolean) {
            if (group.uuid == templatesGroup) return
            val here = inBin || group.uuid == recycleBin
            val searchable = when (group.enableSearching) {
                app.keemobile.kotpass.constants.GroupOverride.Enabled -> true
                app.keemobile.kotpass.constants.GroupOverride.Disabled -> false
                app.keemobile.kotpass.constants.GroupOverride.Inherit -> parentSearchable
            }
            val currentFolder = if (!isRoot && !here) {
                KdbxMapper.toFolder(group, parentId = parentId, parentPath = parentPath, depth = depth, searchable = searchable).also { folders += it }
            } else {
                null
            }
            for (entry in group.entries) {
                if (here) {
                    trashed += entry to entry.previousParentGroup
                } else {
                    val folderId = if (isRoot) null else group.uuid.toString()
                    items += KdbxMapper.toItem(entry, folderId, deleted = false, attachmentSize = sizes, customIcon = customIcon)
                }
            }
            val nextParentId = currentFolder?.id
            val nextParentPath = currentFolder?.path
            val nextDepth = if (isRoot) 0 else depth + 1
            val sortedChildren = group.groups.sortedWith(
                compareBy(
                    { it.customData[KdbxMapper.DATA_SORT]?.value?.toIntOrNull() ?: 0 },
                    { it.name.lowercase() },
                ),
            )
            sortedChildren.forEach { walk(it, isRoot = false, inBin = here, parentId = nextParentId, parentPath = nextParentPath, depth = nextDepth, parentSearchable = searchable) }
        }
        walk(root, isRoot = true, inBin = false, parentId = null, parentPath = null, depth = 0, parentSearchable = true)

        val folderIds = folders.map { it.id }.toSet()
        trashed.forEach { (entry, previous) ->
            val folderId = previous?.toString()?.takeIf { it in folderIds }
            items += KdbxMapper.toItem(entry, folderId, deleted = true, attachmentSize = sizes, customIcon = customIcon)
        }
        return Projection(
            items = items,
            folders = folders,
            templates = KdbxTemplates.templates(database),
            hasTrash = hasTrash(database),
        )
    }

    /** A complete historical KDBX entry snapshot (index into `entry.history`, newest first in list). */
    data class EntryHistoryVersion(
        val index: Int,
        val modifiedAt: Long,
        val snapshot: VaultItem,
    )

    fun passwordHistory(database: KeePassDatabase, id: String): List<Pair<String, Long>> {
        val located = locate(database, id) ?: return emptyList()
        return KdbxMapper.passwordHistory(located.entry)
    }

    /** Full historical snapshots of item [id], newest first. */
    fun entryHistory(database: KeePassDatabase, id: String): List<EntryHistoryVersion> {
        val located = locate(database, id) ?: return emptyList()
        val sizes = attachmentSize(database)
        val icons = database.content.meta.customIcons
        val customIcon = { uuid: UUID -> icons[uuid]?.data }
        val rootId = database.content.group.uuid
        val folderId = if (located.parent == rootId || located.inRecycleBin) null else located.parent.toString()
        return located.entry.history.mapIndexed { idx, version ->
            val modifiedAt = (version.times?.lastModificationTime ?: version.times?.creationTime)?.toEpochMilli() ?: 0L
            EntryHistoryVersion(
                index = idx,
                modifiedAt = modifiedAt,
                snapshot = KdbxMapper.toItem(version, folderId, located.inRecycleBin, sizes, customIcon),
            )
        }.asReversed()
    }

    /**
     * Where [version] is in item [id]'s history now, or null when it's gone. Saving or merging can
     * drop or add versions after the list was read, so the position alone could name another one.
     */
    private fun historyIndexOf(database: KeePassDatabase, id: String, version: EntryHistoryVersion): Int? {
        fun same(other: EntryHistoryVersion): Boolean =
            other.modifiedAt / 1000 == version.modifiedAt / 1000 && with(other.snapshot) {
                title == version.snapshot.title && fields == version.snapshot.fields && notes == version.snapshot.notes &&
                    customFields == version.snapshot.customFields && tags == version.snapshot.tags &&
                    totpSecret == version.snapshot.totpSecret && totpCounter == version.snapshot.totpCounter
            }
        val matches = entryHistory(database, id).filter(::same)
        return (matches.firstOrNull { it.index == version.index } ?: matches.firstOrNull())?.index
    }

    /**
     * Restore [version] onto item [id]; null when that version is no longer in the history. The
     * current version moves into history first, so even a restore can be undone.
     */
    fun restoreHistoryVersion(database: KeePassDatabase, id: String, version: EntryHistoryVersion, now: Instant): KeePassDatabase? {
        val located = locate(database, id) ?: return null
        val entry = located.entry
        val target = historyIndexOf(database, id, version)?.let(entry.history::getOrNull) ?: return null
        val nextHistory = KdbxHistory.trim(
            target,
            entry.history + entry.copy(history = emptyList()),
            KdbxHistory.limits(database),
        )
        val restored = entry.copy(
            fields = target.fields,
            binaries = target.binaries,
            tags = target.tags,
            customData = target.customData,
            icon = target.icon,
            customIconUuid = target.customIconUuid,
            foregroundColor = target.foregroundColor,
            backgroundColor = target.backgroundColor,
            overrideUrl = target.overrideUrl,
            qualityCheck = target.qualityCheck,
            autoType = target.autoType,
            times = (entry.times ?: TimeData.create(now)).copy(
                lastModificationTime = now,
                lastAccessTime = now,
                expires = target.times?.expires ?: false,
                expiryTime = target.times?.expiryTime ?: entry.times?.expiryTime,
            ),
            history = nextHistory,
        )
        return KdbxTree.withRoot(database, KdbxTree.replaceEntry(database.content.group, restored))
            .removeUnusedBinaries()
    }

    /** Delete [version] from item [id]'s history; null when it is no longer there. */
    fun deleteHistoryVersion(database: KeePassDatabase, id: String, version: EntryHistoryVersion): KeePassDatabase? {
        val located = locate(database, id) ?: return null
        val entry = located.entry
        val historyIndex = historyIndexOf(database, id, version) ?: return null
        val kept = entry.history.filterIndexed { idx, _ -> idx != historyIndex }
        val updated = entry.copy(history = kept)
        return KdbxTree.withRoot(database, KdbxTree.replaceEntry(database.content.group, updated))
            .removeUnusedBinaries()
    }

    /**
     * Forget old password [secret] of item [id]: every history version holding it is removed.
     * Null [secret] clears the item's whole history. The entry itself is unchanged.
     */
    fun deleteFromHistory(database: KeePassDatabase, id: String, secret: String?): KeePassDatabase {
        val located = locate(database, id) ?: return database
        val entry = KdbxMapper.withoutHistory(located.entry, secret)
        if (entry === located.entry) return database
        return KdbxTree.withRoot(database, KdbxTree.replaceEntry(database.content.group, entry))
            .removeUnusedBinaries()
    }

    // ---- Items ----------------------------------------------------------------------

    /** Add or update [item]; its custom icon image is stored, and one it no longer uses dropped. */
    fun upsertItem(database: KeePassDatabase, item: VaultItem, now: Instant): KeePassDatabase {
        val (withIcon, stored) = KdbxIcons.store(database, item, now)
        val previous = locate(database, item.id)?.entry
        return KdbxIcons.prune(upsertStored(withIcon, stored, now), KdbxIcons.iconsOf(previous))
    }

    /**
     * Store [item]'s one-time code counter. Using a code isn't an edit: it adds no history
     * version, which would push real ones (an old password) out of the history.
     */
    fun setHotpCounter(database: KeePassDatabase, item: VaultItem, now: Instant): KeePassDatabase {
        val history = locate(database, item.id)?.entry?.history ?: return database
        val updated = upsertItem(database, item, now)
        val entry = locate(updated, item.id)?.entry ?: return database
        return KdbxTree.withRoot(updated, KdbxTree.replaceEntry(updated.content.group, entry.copy(history = history)))
    }

    private fun upsertStored(database: KeePassDatabase, item: VaultItem, now: Instant): KeePassDatabase {
        var db = database
        val located = locate(db, item.id)
        val entry = KdbxMapper.toEntry(located?.entry, item, now, KdbxHistory.limits(db), protectedFields(db))
        // Without a recycle bin a deleted item has nowhere to wait, so it stays where it is (or
        // goes to its folder) rather than being lost; deleting goes through moveToTrash.
        val target = when {
            !item.deleted -> folderGroup(db, item.folderId)
            located?.inRecycleBin == true -> located.parent
            else -> ensureBin(db, now)?.also { db = it.first }?.second
                ?: located?.parent
                ?: folderGroup(db, item.folderId)
        }
        val root = db.content.group
        val newRoot = if (located == null) {
            KdbxTree.addEntry(root, target, entry)
        } else {
            KdbxTree.moveEntry(root, located, entry, target, now)
        }
        return KdbxTree.withRoot(db, newRoot).removeUnusedBinaries()
    }

    fun setFavorite(database: KeePassDatabase, id: String, favorite: Boolean, now: Instant): KeePassDatabase {
        val located = locate(database, id) ?: return database
        val item = KdbxMapper.toItem(located.entry, null, located.inRecycleBin)
        if (item.favorite == favorite) return database
        val entry = KdbxMapper.toEntry(
            located.entry,
            item.copy(favorite = favorite),
            now,
            KdbxHistory.limits(database),
            protectedFields(database),
        )
        return KdbxTree.withRoot(database, KdbxTree.replaceEntry(database.content.group, entry))
    }

    /**
     * Put item [id] in folder [folderId] (null for none) without editing it, as KeePassXC's drag
     * and drop: the entry keeps its history and only its location time changes.
     */
    fun moveItem(database: KeePassDatabase, id: String, folderId: String?, now: Instant): KeePassDatabase {
        val located = locate(database, id) ?: return database
        if (located.inRecycleBin) return database
        val target = folderGroup(database, folderId)
        if (located.parent == target) return database
        return KdbxTree.withRoot(database, KdbxTree.moveEntry(database.content.group, located, located.entry, target, now))
    }

    /** Move to the recycle bin; in a vault with its recycle bin off, delete for good instead. */
    fun moveToTrash(database: KeePassDatabase, id: String, now: Instant): KeePassDatabase {
        val found = locate(database, id) ?: return database
        if (found.inRecycleBin) return database
        val (db, bin) = ensureBin(database, now) ?: return deleteForever(database, id, now)
        val located = locate(db, id) ?: return database
        // Unfavoriting is an edit (no history, as for the favorite toggle), so it bumps the time.
        val entry = if (KdbxMapper.DATA_FAVORITE in located.entry.customData) {
            located.entry.copy(
                customData = located.entry.customData - KdbxMapper.DATA_FAVORITE,
                times = (located.entry.times ?: TimeData.create(now)).copy(lastModificationTime = now, lastAccessTime = now),
            )
        } else {
            located.entry
        }
        return KdbxTree.withRoot(db, KdbxTree.moveEntry(db.content.group, located, entry, bin, now))
    }

    fun restoreFromTrash(database: KeePassDatabase, id: String, now: Instant): KeePassDatabase {
        val located = locate(database, id) ?: return database
        if (!located.inRecycleBin) return database
        val root = database.content.group
        val recycleBin = KdbxTree.recycleBinId(database)
        val target = located.entry.previousParentGroup
            ?.takeIf { KdbxTree.findGroup(root, it) != null && !KdbxTree.isInRecycleBin(root, it, recycleBin) }
            ?: root.uuid
        return KdbxTree.withRoot(database, KdbxTree.moveEntry(root, located, located.entry, target, now))
    }

    fun deleteForever(database: KeePassDatabase, id: String, now: Instant): KeePassDatabase {
        val located = locate(database, id) ?: return database
        val root = KdbxTree.removeEntry(database.content.group, located.entry.uuid)
        return database.modifyContent {
            copy(group = root, deletedObjects = deletedObjects + DeletedObject(located.entry.uuid, now))
        }.removeUnusedBinaries().let { KdbxIcons.prune(it, KdbxIcons.iconsOf(located.entry)) }
            .let(KdbxTree::withoutDanglingReferences)
    }

    fun emptyTrash(database: KeePassDatabase, now: Instant): KeePassDatabase {
        val binId = KdbxTree.recycleBinId(database) ?: return database
        val bin = KdbxTree.findGroup(database.content.group, binId) ?: return database
        val removed = KdbxTree.allEntries(bin).map { DeletedObject(it.uuid, now) } +
            KdbxTree.allGroups(bin).map { DeletedObject(it.uuid, now) }
        if (removed.isEmpty()) return database
        val root = KdbxTree.updateGroup(database.content.group, binId) {
            it.copy(entries = emptyList(), groups = emptyList())
        }
        return database.modifyContent {
            copy(group = root, deletedObjects = deletedObjects + removed)
        }.removeUnusedBinaries().let { db -> KdbxIcons.prune(db, KdbxTree.allEntries(bin).flatMapTo(mutableSetOf(), KdbxIcons::iconsOf)) }
            .let(KdbxTree::withoutDanglingReferences)
    }

    // ---- Attachments ----------------------------------------------------------------
    // Stored as KDBX binaries (de-duplicated by content hash). Adding or removing one keeps the
    // previous version in the entry's history, as KeePassXC does.

    /** Attach [content] as [name] (made unique on the entry); returns the database and the name used. */
    fun addAttachment(
        database: KeePassDatabase,
        id: String,
        name: String,
        content: ByteArray,
        now: Instant,
    ): Pair<KeePassDatabase, String> {
        val located = locate(database, id) ?: return database to name
        val existingNames = located.entry.binaries.map { it.name }.toSet()
        val unique = uniqueName(name.ifBlank { "attachment" }, existingNames)
        val data = BinaryData.Uncompressed(memoryProtection = false, rawContent = content)
        val entry = KdbxMapper.snapshotForHistory(located.entry, now, KdbxHistory.limits(database)) {
            it.copy(binaries = it.binaries + BinaryReference(data.hash, unique))
        }
        val updated = KdbxTree.withRoot(database, KdbxTree.replaceEntry(database.content.group, entry))
            .modifyBinaries { binaries -> if (data.hash in binaries) binaries else binaries + (data.hash to data) }
        return updated to unique
    }

    fun removeAttachment(database: KeePassDatabase, id: String, name: String, now: Instant): KeePassDatabase {
        val located = locate(database, id) ?: return database
        if (located.entry.binaries.none { it.name == name }) return database
        val entry = KdbxMapper.snapshotForHistory(located.entry, now, KdbxHistory.limits(database)) {
            it.copy(binaries = it.binaries.filterNot { ref -> ref.name == name })
        }
        // History still references the content, so it stays in the file until history expires.
        return KdbxTree.withRoot(database, KdbxTree.replaceEntry(database.content.group, entry))
            .removeUnusedBinaries()
    }

    fun attachmentContent(database: KeePassDatabase, id: String, name: String): ByteArray? {
        val located = locate(database, id) ?: return null
        val ref = located.entry.binaries.firstOrNull { it.name == name } ?: return null
        return when (val data = database.binaries[ref.hash]) {
            null -> null
            is BinaryData.Uncompressed -> data.rawContent.copyOf()
            is BinaryData.Compressed -> inflateBounded(data.rawContent)
        }
    }

    /** Total bytes of distinct attachment content in the database. */
    fun attachmentBytes(database: KeePassDatabase): Long {
        val sizes = attachmentSize(database)
        return database.binaries.keys.sumOf { sizes(BinaryReference(it, "")) }
    }

    private fun uniqueName(name: String, taken: Set<String>): String {
        if (name !in taken) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot)
        val extension = name.substring(dot)
        var n = 2
        while ("$base ($n)$extension" in taken) n++
        return "$base ($n)$extension"
    }

    // ---- Folders --------------------------------------------------------------------

    /** Whether group [id] is searched, by its own setting or the nearest parent's that has one. */
    private fun isSearched(root: Group, id: UUID): Boolean {
        var group = KdbxTree.findGroup(root, id)
        while (group != null) {
            when (group.enableSearching) {
                app.keemobile.kotpass.constants.GroupOverride.Enabled -> return true
                app.keemobile.kotpass.constants.GroupOverride.Disabled -> return false
                app.keemobile.kotpass.constants.GroupOverride.Inherit -> group = KdbxTree.parentOf(root, group.uuid)
            }
        }
        return true
    }

    fun upsertFolder(database: KeePassDatabase, folder: Folder, now: Instant): KeePassDatabase {
        val root = database.content.group
        val id = KdbxMapper.uuidOf(folder.id)
        val binId = KdbxTree.recycleBinId(database)
        val templatesId = KdbxTemplates.groupId(database)
        val existing = KdbxTree.findGroup(root, id)
            ?.takeIf { it.uuid != root.uuid && !KdbxTree.isInRecycleBin(root, it.uuid, binId) && it.uuid != templatesId }

        val requestedParent = folder.parentId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val targetParent = requestedParent?.takeIf { pid ->
            pid != id &&
                pid != templatesId &&
                KdbxTree.findGroup(root, pid) != null &&
                !KdbxTree.isInRecycleBin(root, pid, binId) &&
                (existing == null || KdbxTree.findGroup(existing, pid) == null)
        } ?: root.uuid

        val newRoot = if (existing != null) {
            val updated = KdbxTree.updateGroup(root, id) {
                KdbxMapper.toGroup(it, folder, now, inheritedSearch = isSearched(root, targetParent), currentSearch = isSearched(root, id))
            }
            val currentParent = KdbxTree.parentOf(updated, id)?.uuid
            if (currentParent != null && currentParent != targetParent) {
                val movedGroup = KdbxTree.findGroup(updated, id)!!.copy(
                    previousParentGroup = currentParent,
                    times = (KdbxTree.findGroup(updated, id)!!.times ?: TimeData.create(now)).copy(locationChanged = now),
                )
                KdbxTree.addGroup(KdbxTree.removeGroup(updated, id), targetParent, movedGroup)
            } else {
                updated
            }
        } else {
            KdbxTree.addGroup(root, targetParent, KdbxMapper.toGroup(null, folder.copy(id = id.toString()), now))
        }
        return KdbxTree.withRoot(database, newRoot)
    }

    /**
     * Delete a folder; its items and any subgroups move up to its parent (the root for top-level
     * folders), marked as moved now. Their previous parent is cleared, since it no longer exists.
     */
    fun deleteFolder(database: KeePassDatabase, id: String, now: Instant): KeePassDatabase {
        val root = database.content.group
        val groupId = KdbxMapper.uuidOf(id)
        if (groupId == root.uuid || groupId == KdbxTree.recycleBinId(database)) return database
        val group = KdbxTree.findGroup(root, groupId) ?: return database
        val parent = KdbxTree.parentOf(root, groupId) ?: return database
        val movedEntries = group.entries.map {
            it.copy(
                previousParentGroup = null,
                times = (it.times ?: TimeData.create(now)).copy(locationChanged = now),
            )
        }
        val movedGroups = group.groups.map {
            it.copy(
                previousParentGroup = null,
                times = (it.times ?: TimeData.create(now)).copy(locationChanged = now),
            )
        }
        val newRoot = KdbxTree.updateGroup(KdbxTree.removeGroup(root, groupId), parent.uuid) {
            it.copy(entries = it.entries + movedEntries, groups = it.groups + movedGroups)
        }
        return database.modifyContent {
            copy(group = newRoot, deletedObjects = deletedObjects + DeletedObject(groupId, now))
        }.let(KdbxTree::withoutDanglingReferences)
    }

    // ---- Helpers --------------------------------------------------------------------

    private fun locate(database: KeePassDatabase, id: String): Located? {
        val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: return null
        return KdbxTree.locate(database.content.group, uuid, KdbxTree.recycleBinId(database))
    }

    private fun ensureBin(database: KeePassDatabase, now: Instant) = KdbxTree.ensureRecycleBin(database, now)

    /** The group for [folderId], or the root when it's unset, missing, or in the recycle bin. */
    private fun folderGroup(database: KeePassDatabase, folderId: String?): UUID {
        val root = database.content.group
        val id = folderId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return root.uuid
        val exists = KdbxTree.findGroup(root, id) != null &&
            !KdbxTree.isInRecycleBin(root, id, KdbxTree.recycleBinId(database))
        return if (exists) id else root.uuid
    }
}
