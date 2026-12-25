package com.liliumapps.tesselpass.security

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.backup.BackupStore
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.ui.LocalizedException
import com.liliumapps.tesselpass.ui.uiText
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where each vault's KDBX file lives: app storage by default (`files/vaults/<id>.kdbx`), or a
 * file in a folder the user picked, reached through the Storage Access Framework. A user-chosen
 * file can sit in a folder another app syncs (Syncthing, Nextcloud, a cloud drive) and be
 * opened by KeePassXC on the desktop.
 *
 * Everything here acts on the active vault ([VaultKeyStore.setActive]). App-storage writes are
 * atomic (temp file, fsync, rename). Document providers offer no rename, so a document is
 * rewritten in place; [VaultCrypto] merges in outside changes before writing.
 */
@Singleton
class VaultStorage @Inject constructor(
    @ApplicationContext private val context: Context,
    private val keyStore: VaultKeyStore,
    private val backupStore: BackupStore,
) {
    sealed interface Location {
        data object AppStorage : Location
        data class Document(val uri: Uri, val name: String) : Location
    }

    data class KeyFileLocation(val uri: String, val name: String)

    private val vaultsDir = File(context.filesDir, "vaults")
    private val resolver get() = context.contentResolver

    private fun internalFile(id: String) = File(vaultsDir, "$id.kdbx")
    private fun tempFile(id: String) = File(vaultsDir, "$id.kdbx.tmp")

    /** Hash of each document vault's bytes as last read or written, keyed by vault ID. */
    private val lastKnownHashes = ConcurrentHashMap<String, ByteArray>()

    private suspend fun active(): VaultProfile =
        keyStore.readActiveProfile() ?: throw IOException("No vault selected")

    val location: Flow<Location> = keyStore.activeProfile.map { it.toLocation() }

    val keyFileLocation: Flow<KeyFileLocation?> = keyStore.activeProfile.map { profile ->
        profile?.keyFileUri?.let { KeyFileLocation(it, profile.keyFileName ?: context.getString(R.string.vault_key_file_default_name)) }
    }

    suspend fun currentLocation(): Location = keyStore.readActiveProfile().toLocation()

    suspend fun exists(): Boolean {
        val profile = keyStore.readActiveProfile() ?: return false
        return !profile.inAppStorage || internalFile(profile.id).exists()
    }

    /**
     * List vault files that have no profile, as after Android restores a backup (the files come
     * back; the vault list, being device state, doesn't). Their names are inside the encrypted
     * database, so they are listed as "Restored vault" until renamed.
     */
    suspend fun adoptRestoredVaults() = withContext(Dispatchers.IO) {
        val known = keyStore.readProfiles().map { it.id }.toSet()
        val orphans = vaultsDir.listFiles { f -> f.isFile && f.name.endsWith(".kdbx") }.orEmpty()
            .map { it.name.removeSuffix(".kdbx") }
            .filter { it !in known && runCatching { java.util.UUID.fromString(it) }.isSuccess }
            .sorted()
        orphans.forEachIndexed { i, id ->
            keyStore.saveProfile(VaultProfile(id = id, name = if (orphans.size == 1) context.getString(R.string.vault_restored_name) else context.getString(R.string.vault_restored_name_numbered, i + 1)))
        }
        if (orphans.isNotEmpty() && keyStore.readActiveProfile() == null) keyStore.setActive(orphans.first())
    }

    /** Start a new vault profile and make it active; its file is written by the caller. */
    suspend fun beginNewVault(name: String): VaultProfile {
        val profile = VaultProfile(name = name.trim().ifEmpty { context.getString(R.string.vault_default_name) }, lastOpenedAt = System.currentTimeMillis())
        keyStore.saveProfile(profile)
        keyStore.setActive(profile.id)
        lastKnownHashes.remove(profile.id)
        return profile
    }

    /** Use vault [id] for the coming session (preserving per-vault hashes across switches). */
    suspend fun select(id: String) {
        keyStore.setActive(id)
    }

    suspend fun markOpened() {
        keyStore.updateActive { it.copy(lastOpenedAt = System.currentTimeMillis()) }
    }

    suspend fun rename(name: String) {
        keyStore.updateActive { it.copy(name = name.trim().ifEmpty { it.name }) }
    }

    suspend fun setColor(color: String?) {
        val clean = color?.trim()?.ifEmpty { null }
        keyStore.updateActive { if (it.color == clean) it else it.copy(color = clean) }
    }

    suspend fun setColor(vaultId: String, color: String?) {
        val clean = color?.trim()?.ifEmpty { null }
        keyStore.updateProfile(vaultId) { if (it.color == clean) it else it.copy(color = clean) }
    }

    /**
     * True if draining a pending save before reading is safe: always true for app-storage vaults,
     * and true for a SAF document vault only when we have already read or written its current file.
     * After a relink (hash cleared), the caller must open and authenticate the file first.
     */
    fun canSafelyDrainBeforeRead(profile: VaultProfile): Boolean =
        profile.inAppStorage || lastKnownHashes.containsKey(profile.id)

    suspend fun read(): ByteArray = withContext(Dispatchers.IO) {
        val profile = active()
        if (profile.inAppStorage) {
            internalFile(profile.id).readBytes()
        } else {
            readDocument(Uri.parse(profile.documentUri)).also { lastKnownHashes[profile.id] = sha256(it) }
        }
    }

    /**
     * The file's bytes, for a copy elsewhere (a backup). Unlike [read], a document read here
     * doesn't count as seen, so outside changes are still merged before the next save.
     */
    suspend fun readCopy(): ByteArray = withContext(Dispatchers.IO) {
        val profile = active()
        if (profile.inAppStorage) internalFile(profile.id).readBytes() else readDocument(Uri.parse(profile.documentUri))
    }

    /**
     * The document's bytes if they changed since we last read or wrote them (or if we have never
     * observed this document yet — failing closed so an unknown file is never blindly overwritten),
     * else null.
     */
    suspend fun readIfChangedElsewhere(): ByteArray? = withContext(Dispatchers.IO) {
        val profile = active()
        if (profile.inAppStorage) return@withContext null
        val bytes = readDocument(Uri.parse(profile.documentUri))
        val known = lastKnownHashes[profile.id]
        if (known != null && MessageDigest.isEqual(known, sha256(bytes))) null else bytes
    }

    suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val profile = active()
        if (profile.inAppStorage) {
            writeInternal(profile.id, bytes)
        } else {
            writeDocument(Uri.parse(profile.documentUri), bytes)
            lastKnownHashes[profile.id] = sha256(bytes)
        }
    }

    // ---- Choosing a location --------------------------------------------------------

    /**
     * Create a new file in [treeUri] and write [bytes] into it *before* updating the active
     * vault profile or releasing previous URI grants. If writing fails, the empty document is
     * deleted and the vault stays pointed at its previous location.
     */
    suspend fun createAndWriteInFolder(treeUri: Uri, bytes: ByteArray, fileName: String = NEW_FILE_NAME): Location.Document =
        withContext(Dispatchers.IO) {
            val profile = active()
            resolver.takePersistableUriPermission(treeUri, READ_WRITE)
            val folder = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            val document = try {
                DocumentsContract.createDocument(resolver, folder, KDBX_MIME, fileName)
                    ?: throw LocalizedException(uiText(R.string.vault_error_create_in_folder), "Couldn't create a file in that folder")
            } catch (e: Exception) {
                releaseIfUnused(treeUri, READ_WRITE, excludingVaultId = null)
                throw e
            }
            try {
                writeDocument(document, bytes)
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, document) }
                releaseIfUnused(treeUri, READ_WRITE, excludingVaultId = null)
                throw e
            }
            val name = displayName(document) ?: fileName
            pointActiveAt(document, name, treeUri)
            lastKnownHashes[profile.id] = sha256(bytes)
            Location.Document(document, name)
        }

    /**
     * Keep using a file picked with ACTION_OPEN_DOCUMENT where it is. Fails if the provider
     * won't grant lasting write access.
     */
    suspend fun useDocument(uri: Uri): Location.Document = withContext(Dispatchers.IO) {
        try {
            resolver.takePersistableUriPermission(uri, READ_WRITE)
        } catch (_: SecurityException) {
            throw LocalizedException(uiText(R.string.vault_error_no_write_access), "No lasting write access to the picked file")
        }
        val name = displayName(uri) ?: "vault.kdbx"
        pointActiveAt(uri, name, treeUri = null)
        Location.Document(uri, name)
    }

    /**
     * Point the active vault at its file again after Tessel Pass lost access to it (storage apps
     * such as Google Drive drop granted links now and then). The picked file must be a KeePass
     * database; whether it is this vault is settled by unlocking it, and saving still refuses to
     * overwrite a file the vault's key can't open.
     */
    suspend fun relink(uri: Uri): Location.Document = withContext(Dispatchers.IO) {
        try {
            resolver.takePersistableUriPermission(uri, READ_WRITE)
        } catch (_: SecurityException) {
            throw LocalizedException(uiText(R.string.vault_error_no_write_access), "No lasting write access to the picked file")
        }
        val head = runCatching { resolver.openInputStream(uri)?.use { readHead(it, 8) } }.getOrNull()
        if (head == null || !Kdbx.looksLikeKdbx(head)) {
            releaseIfUnused(uri, READ_WRITE, excludingVaultId = null)
            throw LocalizedException(uiText(R.string.vault_relink_not_kdbx), "The picked file isn't a KeePass database")
        }
        val name = displayName(uri) ?: "vault.kdbx"
        pointActiveAt(uri, name, treeUri = null)
        Location.Document(uri, name)
    }

    /**
     * Whether Tessel Pass still holds lasting access to the active vault's file (always true in
     * app storage). False means the link was lost and the file has to be found again.
     */
    suspend fun hasFileAccess(): Boolean = withContext(Dispatchers.IO) {
        val profile = active()
        if (profile.inAppStorage) return@withContext true
        val granted = resolver.persistedUriPermissions.filter { it.isReadPermission && it.isWritePermission }.map { it.uri.toString() }
        profile.documentUri in granted || (profile.treeUri != null && profile.treeUri in granted)
    }

    private suspend fun pointActiveAt(document: Uri, name: String, treeUri: Uri?) {
        val previous = active()
        keyStore.updateActive {
            it.copy(documentUri = document.toString(), documentName = name, treeUri = treeUri?.toString())
        }
        releaseDocumentGrants(previous, keep = setOfNotNull(document, treeUri))
        lastKnownHashes.remove(previous.id)
    }

    /** Write [bytes] to app storage and make it the active vault's home. A user-chosen file is left as is. */
    suspend fun moveToAppStorage(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val profile = active()
        writeInternal(profile.id, bytes)
        keyStore.updateActive { it.copy(documentUri = null, documentName = null, treeUri = null) }
        releaseDocumentGrants(profile)
        lastKnownHashes.remove(profile.id)
    }

    /** Remove the app-storage copy once the active vault lives in a user-chosen file. */
    suspend fun deleteAppStorageCopy() = withContext(Dispatchers.IO) {
        val id = active().id
        internalFile(id).delete()
        tempFile(id).delete()
    }

    /**
     * Forget the active vault: delete its app-storage file, drop its profile and backup config,
     * and release any SAF URI grants not used by other vaults or automatic backups. A user-chosen
     * file is never deleted: it may be the user's KeePassXC database, shared with other devices.
     */
    suspend fun forget() = withContext(Dispatchers.IO) {
        val profile = keyStore.readActiveProfile() ?: return@withContext
        val backupFolderUri = runCatching { backupStore.read(profile.id).folderUri }.getOrNull()
        internalFile(profile.id).delete()
        tempFile(profile.id).delete()
        keyStore.removeProfile(profile.id)
        runCatching { backupStore.remove(profile.id) }
        lastKnownHashes.remove(profile.id)
        releaseDocumentGrants(profile)
        profile.keyFileUri?.let { releaseIfUnused(Uri.parse(it), Intent.FLAG_GRANT_READ_URI_PERMISSION, excludingVaultId = null) }
        backupFolderUri?.let { releaseIfUnused(Uri.parse(it), READ_WRITE, excludingVaultId = null) }
    }

    /** After a successful unlock or save, remember the document's state as ours for [vaultId]. */
    fun markKnown(vaultId: String, bytes: ByteArray) {
        lastKnownHashes[vaultId] = sha256(bytes)
    }

    // ---- Key file -------------------------------------------------------------------
    // Only the location is remembered, with a lasting read grant; the file itself stays where
    // the user keeps it (ideally away from the vault).

    suspend fun rememberKeyFile(uri: Uri) = rememberKeyFile(active().id, uri)

    suspend fun rememberKeyFile(vaultId: String, uri: Uri) = withContext(Dispatchers.IO) {
        val previous = keyStore.readProfiles().firstOrNull { it.id == vaultId }?.keyFileUri
        runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        keyStore.updateProfile(vaultId) { it.copy(keyFileUri = uri.toString(), keyFileName = displayName(uri) ?: context.getString(R.string.vault_key_file_default_name)) }
        previous?.let(Uri::parse)?.takeIf { it != uri }?.let { releaseIfUnused(it, Intent.FLAG_GRANT_READ_URI_PERMISSION, excludingVaultId = null) }
    }

    /** Which YubiKey slot protects the vault (null: none). */
    suspend fun setYubiKey(slot: Int?) = setYubiKey(active().id, slot)

    suspend fun setYubiKey(vaultId: String, slot: Int?) {
        require(slot == null || slot == 1 || slot == 2) { "YubiKey slots are 1 and 2" }
        keyStore.updateProfile(vaultId) { it.copy(yubiKeySlot = slot) }
    }

    suspend fun forgetKeyFile() = forgetKeyFile(active().id)

    suspend fun forgetKeyFile(vaultId: String) = withContext(Dispatchers.IO) {
        val previous = keyStore.readProfiles().firstOrNull { it.id == vaultId }?.keyFileUri
        keyStore.updateProfile(vaultId) { it.copy(keyFileUri = null, keyFileName = null) }
        previous?.let(Uri::parse)?.let { releaseIfUnused(it, Intent.FLAG_GRANT_READ_URI_PERMISSION, excludingVaultId = null) }
    }

    /** The remembered key file's bytes, or null if the vault doesn't use one. Throws if unreadable. */
    suspend fun readKeyFile(): ByteArray? = withContext(Dispatchers.IO) {
        val uri = active().keyFileUri ?: return@withContext null
        readDocument(Uri.parse(uri))
    }

    /** Write a newly generated key file to a document created with ACTION_CREATE_DOCUMENT. */
    suspend fun writeNewKeyFile(uri: Uri, content: ByteArray) = withContext(Dispatchers.IO) {
        writeDocument(uri, content)
    }

    /** Read a user-picked file (for import, a key file, or opening an existing database). */
    suspend fun readPicked(uri: Uri): ByteArray = withContext(Dispatchers.IO) { readDocument(uri) }

    fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    // ---- Helpers --------------------------------------------------------------------

    private suspend fun releaseDocumentGrants(profile: VaultProfile, keep: Set<Uri> = emptySet()) {
        listOfNotNull(profile.documentUri, profile.treeUri)
            .map(Uri::parse)
            .filter { it !in keep }
            .forEach { uri -> releaseIfUnused(uri, READ_WRITE, excludingVaultId = null) }
    }

    /** Release a persistable URI permission only if no vault profile or automatic backup still uses it. */
    private suspend fun releaseIfUnused(uri: Uri, flags: Int, excludingVaultId: String?) {
        val raw = uri.toString()
        val inUseByVault = keyStore.readProfiles()
            .filter { excludingVaultId == null || it.id != excludingVaultId }
            .any { it.documentUri == raw || it.treeUri == raw || it.keyFileUri == raw }
        if (inUseByVault) return
        val inUseByBackup = runCatching { backupStore.all.first().values.any { it.folderUri == raw } }.getOrDefault(false)
        if (inUseByBackup) return
        runCatching { resolver.releasePersistableUriPermission(uri, flags) }
    }

    private fun readDocument(uri: Uri): ByteArray =
        resolver.openInputStream(uri)?.use(Kdbx::readLimited)
            ?: throw LocalizedException(uiText(R.string.vault_error_open_file), "Couldn't open the file")

    private fun writeDocument(uri: Uri, bytes: ByteArray) {
        // "wt" truncates; providers that ignore it still get the full new content written.
        val stream = resolver.openOutputStream(uri, "wt") ?: throw LocalizedException(uiText(R.string.vault_error_write_file), "Couldn't write the vault file")
        stream.use {
            it.write(bytes)
            it.flush()
            (it as? FileOutputStream)?.fd?.sync()
        }
    }

    private fun writeInternal(id: String, bytes: ByteArray) {
        vaultsDir.mkdirs()
        val temp = tempFile(id)
        try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            if (!temp.renameTo(internalFile(id))) {
                throw LocalizedException(uiText(R.string.vault_error_replace_file), "Could not replace the vault file")
            }
        } catch (e: Throwable) {
            temp.delete()
            throw e
        }
    }

    private fun VaultProfile?.toLocation(): Location =
        if (this?.documentUri != null) Location.Document(Uri.parse(documentUri), documentName ?: "vault.kdbx") else Location.AppStorage

    /** Up to [count] bytes from the start of [input] (InputStream.readNBytes needs API 33). */
    private fun readHead(input: java.io.InputStream, count: Int): ByteArray {
        val head = ByteArray(count)
        var filled = 0
        while (filled < count) {
            val read = input.read(head, filled, count - filled)
            if (read < 0) break
            filled += read
        }
        return head.copyOf(filled)
    }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    companion object {
        const val NEW_FILE_NAME = "Tessel Pass.kdbx"
        // KDBX has no registered MIME type; this one keeps providers from renaming the file.
        const val KDBX_MIME = "application/octet-stream"
        private const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
