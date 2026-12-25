package com.liliumapps.tesselpass.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.security.VaultKeyStore
import java.io.FileNotFoundException
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tessel Pass Pro's automatic backups: copies of each vault's encrypted file, byte for byte, in a
 * folder the person picks, rotated to the newest few.
 *
 * A backup is made after a successful save, at most once a day (see [BackupRules.isDue]), or on
 * [backUpNow]. It runs on its own scope from [VaultCrypto.saves], so it never holds up or breaks
 * a save; any failure is recorded for Settings to show. Without Pro, nothing new is written and
 * nothing is deleted; the settings stay.
 */
@Singleton
class AutoBackup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val crypto: VaultCrypto,
    private val keyStore: VaultKeyStore,
    private val pro: ProAccess,
    private val store: BackupStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = Mutex()
    private val resolver get() = context.contentResolver

    private val _busy = MutableStateFlow(false)

    /** True while a backup is being written. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init {
        scope.launch {
            crypto.saves.collect { saved ->
                runCatching { afterSave(saved) }
            }
        }
    }

    /** The selected vault's backup settings. */
    val activeConfig: Flow<BackupConfig> =
        combine(keyStore.activeProfile, store.all) { profile, all -> profile?.id?.let(all::get) ?: BackupConfig() }

    private suspend fun afterSave(saved: VaultCrypto.SavedFile) {
        val config = store.read(saved.vaultId)
        if (!config.enabled || !pro.has(ProFeature.AUTOMATIC_BACKUPS)) return
        if (!BackupRules.isDue(config, System.currentTimeMillis())) return
        run(saved)
    }

    /** Back up the selected vault now. Returns whether a copy was written. */
    suspend fun backUpNow(): Boolean = withContext(Dispatchers.IO) {
        if (!pro.has(ProFeature.AUTOMATIC_BACKUPS)) return@withContext false
        val id = keyStore.readActiveProfile()?.id ?: return@withContext false
        if (!store.read(id).enabled) return@withContext false
        val saved = try {
            crypto.savedFile()
        } catch (_: Exception) {
            null
        }
        if (saved == null) {
            recordFailure(id, BackupFailure.VAULT_UNREADABLE)
            return@withContext false
        }
        run(saved)
    }

    private suspend fun run(saved: VaultCrypto.SavedFile): Boolean = running.withLock {
        val id = saved.vaultId
        val config = store.read(id)
        val folderUri = config.folderUri ?: return false
        _busy.value = true
        val now = System.currentTimeMillis()
        try {
            val allProfiles = keyStore.readProfiles()
            val profile = allProfiles.firstOrNull { it.id == id } ?: return false
            // Never rotate out any vault's live KDBX file sharing this folder.
            val protect = allProfiles.mapNotNullTo(mutableSetOf()) { it.documentName }
            val files = BackupRules.backUp(
                folder = SafBackupFolder(resolver, Uri.parse(folderUri)),
                vaultName = profile.name,
                bytes = saved.bytes,
                ours = config.files,
                keep = config.keep,
                now = Instant.ofEpochMilli(now),
                zone = ZoneId.systemDefault(),
                protect = protect,
            )
            if (keyStore.readProfiles().none { it.id == id }) return false
            store.update(id) { it.copy(files = files, lastBackupAt = now, lastAttemptAt = now, lastFailure = null) }
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (keyStore.readProfiles().any { it.id == id }) {
                recordFailure(id, if (e is SecurityException || e is FileNotFoundException || e is IllegalArgumentException) BackupFailure.FOLDER_UNAVAILABLE else BackupFailure.WRITE_FAILED)
            }
            false
        } finally {
            _busy.value = false
        }
    }

    private suspend fun recordFailure(id: String, failure: BackupFailure) {
        runCatching { store.update(id) { it.copy(lastFailure = failure, lastAttemptAt = System.currentTimeMillis()) } }
    }

    // ---- Settings (selected vault) --------------------------------------------------

    /** Back up the selected vault to [treeUri] from now on (an ACTION_OPEN_DOCUMENT_TREE result). */
    suspend fun setFolder(treeUri: Uri) = withContext(Dispatchers.IO) {
        running.withLock {
            val id = keyStore.readActiveProfile()?.id ?: return@withLock
            resolver.takePersistableUriPermission(treeUri, READ_WRITE)
            val previous = store.read(id).folderUri
            store.update(id) {
                // A different folder starts a new rotation; copies in the old one are left alone.
                val sameFolder = it.folderUri == treeUri.toString()
                it.copy(
                    folderUri = treeUri.toString(),
                    folderName = folderName(treeUri),
                    files = if (sameFolder) it.files else emptyList(),
                    lastFailure = null,
                )
            }
            previous?.takeIf { it != treeUri.toString() }?.let { releaseIfUnused(it) }
        }
    }

    suspend fun setKeep(count: Int) {
        val id = keyStore.readActiveProfile()?.id ?: return
        store.update(id) { it.copy(keep = count.coerceAtLeast(1)) }
    }

    /** Stop backing up the selected vault. Backups already made stay in the folder. */
    suspend fun turnOff() = withContext(Dispatchers.IO) {
        running.withLock {
            val id = keyStore.readActiveProfile()?.id ?: return@withLock
            val previous = store.read(id).folderUri
            store.update(id) { BackupConfig(keep = it.keep) }
            previous?.let { releaseIfUnused(it) }
        }
    }

    /** Give up a folder grant unless a vault or another vault's backups still use it. */
    private suspend fun releaseIfUnused(uri: String) {
        val inUse = store.all.first().values.any { it.folderUri == uri } ||
            keyStore.readProfiles().any { it.treeUri == uri || it.documentUri == uri || it.keyFileUri == uri }
        if (!inUse) runCatching { resolver.releasePersistableUriPermission(Uri.parse(uri), READ_WRITE) }
    }

    private fun folderName(treeUri: Uri): String? = runCatching {
        val folder = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        resolver.query(folder, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private companion object {
        const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
