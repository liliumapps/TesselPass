package com.liliumapps.tesselpass.security

import android.net.Uri
import android.security.keystore.KeyPermanentlyInvalidatedException
import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.database.modifiers.modifyContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.liliumapps.tesselpass.data.kdbx.ChallengeResponder
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.kdbx.KdbxChallenge
import com.liliumapps.tesselpass.data.kdbx.KdbxKdf
import com.liliumapps.tesselpass.data.kdbx.KdbxMerge
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.LocalizedException
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import com.liliumapps.tesselpass.ui.userMessage
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The open vault: a KeePass KDBX database, compatible with KeePassXC and other KDBX clients,
 * kept in app storage or a user-chosen file (see [VaultStorage]).
 *
 * While unlocked this holds the decrypted database, whose credential is the 32-byte KeePass
 * password key (see [Kdbx]); the master password itself is never kept. Every change re-encrypts
 * the whole file with fresh seeds and a fresh KDF salt, as KeePassXC does, written in the
 * background so the UI doesn't wait on the KDF. Saves are coalesced: only the latest state is
 * written. When the file lives in a shared folder and was changed elsewhere since we last saw
 * it, those changes are merged in first, the way KeePassXC handles a file modified on disk.
 *
 * A vault can also need a YubiKey (HMAC-SHA1 challenge-response, KeePassXC-compatible; see
 * [KdbxChallenge]). Its response to the KDF seed is part of the composite key, so while such a
 * vault is open the session holds the 32-byte challenge result beside the password key, and saves
 * keep the KDF seed ([Kdbx.encode] with keepKdfSeed) so that result stays valid and the key isn't
 * needed for every save. Whatever changes the key derivation — a new master password (which also
 * gets a fresh KDF seed), adding or changing the YubiKey, the KDBX 3.1 → 4 upgrade — asks the key
 * again for the new seed. If another app (KeePassXC re-randomises the seed on every save) changed
 * a shared file meanwhile, it can't be merged without the key: the save is refused until the vault
 * is unlocked again with it.
 *
 * Fingerprint unlock: a vault without a YubiKey keeps its key material wrapped by a biometric
 * Keystore key in VaultKeyStore. A vault with a YubiKey never has the key's result stored: a full
 * unlock starts a quick-unlock session ([QuickUnlockSession], memory only) in which fingerprint
 * alone reopens it, until the app is closed, another vault is chosen, or the vault's key changes.
 */
@Singleton
class VaultCrypto @Inject constructor(
    private val keyStore: VaultKeyStore,
    private val bioKeystore: BiometricKeystore,
    private val storage: VaultStorage,
) {
    @Volatile
    private var document: KeePassDatabase? = null
    private val sessionLock = Any()
    private val _sessionGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    /** Increments on every vault open/lock so [VaultRepository] distinguishes session changes from in-session updates. */
    val sessionGeneration: Long get() = _sessionGeneration.get()

    /**
     * The open vault's YubiKey challenge result (SHA-256 of its response to the KDF seed), or null
     * when it needs none. Guarded by [sessionLock], changed together with [document].
     */
    private var sessionChallenge: ByteArray? = null

    /** The quick-unlock session of a vault with a YubiKey (memory only; see [QuickUnlockSession]). */
    private val quick = QuickUnlockSession { id, material -> bioKeystore.sealQuick(id, material) }

    /** Non-biometric memory-only quick unlock session (PIN or last N master-password chars). */
    private val passcodeQuick = PasscodeQuickUnlock()

    sealed interface PasscodeUnlockResult {
        data object Success : PasscodeUnlockResult
        data class WrongPasscode(val attemptsRemaining: Int) : PasscodeUnlockResult
        data object Exhausted : PasscodeUnlockResult
        data object Unavailable : PasscodeUnlockResult
        data class Error(val text: UiText) : PasscodeUnlockResult
    }

    /** A YubiKey slot and a way to ask it, for operations that (re-)key a vault with one. */
    class HardwareKey(val slot: Int, val responder: ChallengeResponder) {
        init {
            require(slot == 1 || slot == 2) { "YubiKey slots are 1 and 2" }
        }
    }

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    val isUnlocked: Boolean get() = document != null

    /** True when the active vault is in read-only mode (viewing & copying only). */
    val isReadOnly: Boolean get() = activeVault.value?.readOnly == true

    private val _lastSyncedAt = MutableStateFlow<Long?>(null)

    /** Epoch millis when a SAF-linked vault was last loaded, reloaded, or saved. */
    val lastSyncedAt: StateFlow<Long?> = _lastSyncedAt.asStateFlow()

    sealed interface ReloadResult {
        data object UpToDate : ReloadResult
        data class Merged(val added: Int, val updated: Int, val removed: Int) : ReloadResult
        data object NeedsYubiKey : ReloadResult
        data class Error(val text: UiText) : ReloadResult
    }

    /**
     * True while the open vault is a KDBX 3.1 file whose upgrade to KDBX 4 on the next save the
     * person hasn't been told about yet this session. Opening never waits on it.
     */
    private val _formatNotice = MutableStateFlow(false)
    val formatNotice: StateFlow<Boolean> = _formatNotice.asStateFlow()

    fun dismissFormatNotice() {
        _formatNotice.value = false
    }

    data class Status(
        /** At least one vault is set up. */
        val initialized: Boolean,
        /** The selected vault's file is damaged or can't be reached. */
        val recoveryRequired: Boolean,
        /** Of those: the vault is a file in a folder, and Tessel Pass couldn't reach it (it can be found again). */
        val linkLost: Boolean = false,
    )

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Id of the vault whose file couldn't be opened, until it is reset or another is chosen. */
    private val damagedVault = MutableStateFlow<String?>(null)

    /** Id of the vault whose user-chosen file couldn't be reached, until it is found again, retried or another is chosen. */
    private val unreachableVault = MutableStateFlow<String?>(null)

    /** True once vault files restored from a backup have been listed. */
    private val restoredChecked = MutableStateFlow(false).also { checked ->
        ioScope.launch {
            runCatching { storage.adoptRestoredVaults() }
            checked.value = true
        }
    }

    /** Every vault on this device, and the one this session uses. */
    val vaults: StateFlow<List<VaultProfile>> =
        keyStore.profiles.stateIn(ioScope, SharingStarted.Eagerly, emptyList())
    val activeVault: StateFlow<VaultProfile?> =
        keyStore.activeProfile.stateIn(ioScope, SharingStarted.Eagerly, null)

    /** Null until the vault list has loaded. */
    val status: StateFlow<Status?> =
        combine(keyStore.profiles, keyStore.activeProfile, damagedVault, unreachableVault, restoredChecked) { profiles, active, damaged, unreachable, checked ->
            if (!checked) return@combine null
            val lost = active != null && active.id == unreachable
            Status(initialized = profiles.isNotEmpty(), recoveryRequired = lost || (active != null && active.id == damaged), linkLost = lost)
        }.stateIn(ioScope, SharingStarted.Eagerly, null)

    private suspend fun activeId(): String = keyStore.readActiveProfile()?.id ?: error("No vault selected")

    /** Rename the selected vault (its label in Tessel Pass; the file keeps its name). */
    suspend fun renameVault(name: String) = storage.rename(name)

    /** Pin or unpin vault [id] at the top of the multi-vault unlock list. */
    suspend fun setVaultFavorite(id: String, favorite: Boolean) {
        keyStore.updateProfile(id) { it.copy(favorite = favorite) }
    }

    /** Turn read-only mode on or off for the active vault (draining pending edits before locking writes). */
    suspend fun setVaultReadOnly(readOnly: Boolean) {
        if (readOnly) {
            fileLock.withLock { drainPendingLocked() }
        }
        keyStore.updateActive { it.copy(readOnly = readOnly) }
    }

    /**
     * Re-read a SAF-linked vault file and merge any external edits (e.g. from Syncthing, Nextcloud
     * or KeePassXC) into the open session without needing to lock or edit an entry.
     */
    suspend fun reloadFromExternalFile(): ReloadResult = withContext(Dispatchers.IO) {
        fileLock.withLock {
            val current = document ?: return@withLock ReloadResult.Error(uiText(R.string.vault_error_unreachable))
            val profile = keyStore.readActiveProfile() ?: return@withLock ReloadResult.UpToDate
            if (profile.inAppStorage) return@withLock ReloadResult.UpToDate
            if (!profile.readOnly) drainPendingLocked()
            val outside = try {
                storage.readIfChangedElsewhere()
            } catch (e: Exception) {
                return@withLock ReloadResult.Error(e.userMessage(uiText(R.string.vault_error_unreachable)))
            }
            if (outside == null) {
                _lastSyncedAt.value = System.currentTimeMillis()
                return@withLock ReloadResult.UpToDate
            }
            val opened = withContext(Dispatchers.Default) {
                Kdbx.open(outside, current.credentials) as? Kdbx.OpenResult.Success
            } ?: return@withLock if (usesChallenge()) {
                ReloadResult.NeedsYubiKey
            } else {
                ReloadResult.Error(uiText(R.string.vault_error_merge_failed))
            }
            val merged = withContext(Dispatchers.Default) {
                synchronized(sessionLock) {
                    val live = document ?: current
                    val res = KdbxMerge.merge(live, opened.database)
                    if (document != null) document = res.database
                    res
                }
            }
            storage.markKnown(profile.id, outside)
            _lastSyncedAt.value = System.currentTimeMillis()
            _externalMerges.tryEmit(merged.database)
            ReloadResult.Merged(merged.added, merged.updated, merged.removed)
        }
    }

    /** Set or clear the vault's KDBX `<Meta><Color>` (`#RRGGBB`) and cache it on the profile. */
    suspend fun setVaultColor(color: String?) {
        val clean = color?.trim()?.ifEmpty { null }
        update { db ->
            val now = java.time.Instant.now()
            db.modifyContent { copy(meta = this.meta.copy(color = clean, settingsChanged = now)) }
        }
        storage.setColor(clean)
    }

    /** Use vault [id] for the next unlock and the session that follows. */
    suspend fun selectVault(id: String) {
        check(!isUnlocked) { "Lock the vault before switching" }
        fileLock.withLock { drainPendingLocked() }
        // Choosing another vault ends a quick-unlock session.
        quick.select(id)
        passcodeQuick.select(id)
        storage.select(id)
    }

    /** The app is being closed on purpose ("Close the app when locked"): end the quick-unlock session. */
    fun endQuickUnlock() {
        quick.end(QuickUnlockSession.End.APP_CLOSED)
        passcodeQuick.end(PasscodeQuickUnlock.End.APP_CLOSED)
    }

    /** The database after changes made elsewhere were merged in during a save. */
    private val _externalMerges = MutableSharedFlow<KeePassDatabase>(extraBufferCapacity = 1)
    val externalMerges: SharedFlow<KeePassDatabase> = _externalMerges.asSharedFlow()

    /** A vault file as written: still encrypted, byte for byte what is on disk. */
    class SavedFile(val vaultId: String, val bytes: ByteArray)

    /**
     * Each successful save, for automatic backups. Never waited on: a slow collector only
     * misses older saves.
     */
    private val _saves = MutableSharedFlow<SavedFile>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val saves: SharedFlow<SavedFile> = _saves.asSharedFlow()

    /** The selected vault's file as it is now, after queued saves, or null if there is none. */
    suspend fun savedFile(): SavedFile? = fileLock.withLock {
        drainPendingLocked()
        val id = keyStore.readActiveProfile()?.id ?: return null
        if (!storage.exists()) return null
        SavedFile(id, storage.readCopy())
    }

    val location: Flow<VaultStorage.Location> = storage.location

    sealed interface UnlockResult {
        data object Success : UnlockResult
        data object WrongPassword : UnlockResult
        /** [text] is shown to the person. */
        data class Error(val text: UiText) : UnlockResult
    }

    private val fileLock = Mutex()

    /** A queued save of vault [vaultId]; [keepKdfSeed] while the vault is protected by a YubiKey. */
    private class Pending(val database: KeePassDatabase, val keepKdfSeed: Boolean, val vaultId: String?)

    /** The vault the open session belongs to. */
    @Volatile private var sessionVaultId: String? = null

    /** Per-vault queued saves so switching away from an offline vault never drops its pending edits. */
    private val pendingSaves = ConcurrentHashMap<String, Pending>()
    private val generation = AtomicInteger(0)

    @Volatile
    private var saveFailure: Exception? = null

    /** Where a key file comes from: one the user already has, or a new one to write first. */
    sealed interface KeyFileSource {
        val uri: Uri
        data class Existing(override val uri: Uri) : KeyFileSource
        /** A document created with ACTION_CREATE_DOCUMENT; a new .keyx is written to it. */
        data class New(override val uri: Uri) : KeyFileSource
    }

    /** Where the vault's key file is remembered to be, if it uses one. */
    val keyFileLocation: Flow<VaultStorage.KeyFileLocation?> = storage.keyFileLocation

    /**
     * The key file's 32-byte key. A new key file is written, then read back and compared before
     * it is used, so the vault is never re-keyed to a file that didn't save. Raw key-file bytes
     * are zeroed immediately after derivation.
     */
    private suspend fun keyFileKey(source: KeyFileSource): ByteArray = when (source) {
        is KeyFileSource.Existing -> {
            val raw = storage.readPicked(source.uri)
            try {
                Kdbx.keyFileKey(raw)
            } finally {
                raw.fill(0)
            }
        }
        is KeyFileSource.New -> {
            val content = Kdbx.newKeyFile()
            var saved: ByteArray? = null
            try {
                storage.writeNewKeyFile(source.uri, content)
                saved = storage.readPicked(source.uri)
                if (!MessageDigest.isEqual(saved, content)) throw LocalizedException(uiText(R.string.vault_error_key_file_not_saved), "The key file didn't save correctly")
                Kdbx.keyFileKey(content)
            } finally {
                content.fill(0)
                saved?.fill(0)
            }
        }
    }

    // ---- Vault lifecycle ------------------------------------------------------------

    /**
     * First-run vault creation: an empty KDBX database with device-calibrated Argon2id, in app
     * storage or, given [folder] (an ACTION_OPEN_DOCUMENT_TREE result), as a new file there.
     */
    suspend fun createVault(
        name: String,
        password: CharArray,
        folder: Uri? = null,
        keyFile: KeyFileSource? = null,
        hardwareKey: HardwareKey? = null,
    ) = withContext(Dispatchers.Default) {
        val key = try {
            Kdbx.passwordKey(password)
        } finally {
            password.fill('\u0000')
        }
        var fileKey: ByteArray? = null
        var result: ByteArray? = null
        try {
            val kdf = KdbxKdf.calibrated()
            // Asked first, so a key that can't answer leaves no file or key file behind.
            result = hardwareKey?.let { challenge(it.responder, KdbxChallenge.kdfSeed(kdf)) }
            fileKey = keyFile?.let { keyFileKey(it) }
            val database = Kdbx.withDatabaseName(
                Kdbx.newDatabase(Kdbx.credentials(key, fileKey, result), kdf),
                name.trim().ifEmpty { "Tessel Pass" },
            )
            val bytes = Kdbx.encode(database, keepKdfSeed = result != null)
            val createdId = fileLock.withLock {
                val profile = storage.beginNewVault(name)
                try {
                    if (folder != null) {
                        storage.createAndWriteInFolder(folder, bytes, "${safeFileName(name)}.kdbx")
                    } else {
                        storage.write(bytes)
                    }
                    storage.setYubiKey(profile.id, hardwareKey?.slot)
                    if (keyFile != null) storage.rememberKeyFile(profile.id, keyFile.uri) else storage.forgetKeyFile(profile.id)
                    profile.id
                } catch (e: Exception) {
                    withContext(kotlinx.coroutines.NonCancellable) { storage.forget() }
                    throw e
                }
            }
            install(database, result, vaultId = createdId)
        } finally {
            key.fill(0)
            fileKey?.fill(0)
            result?.fill(0)
        }
    }

    /** SHA-256 of [responder]'s response to [seed]; the response itself is zeroed. */
    private suspend fun challenge(responder: ChallengeResponder, seed: ByteArray): ByteArray {
        val response = responder.respond(seed)
        return try {
            KdbxChallenge.result(response)
        } finally {
            response.fill(0)
        }
    }

    /**
     * A KDBX 3.1 vault opened with a YubiKey becomes KDBX 4 in memory right away, while the key is
     * at hand: Tessel Pass saves KDBX 4, whose key derivation needs a new seed and so a second
     * response. The file itself changes at the first save, as for any KDBX 3.1 vault.
     */
    private suspend fun upgradeWithKey(
        database: KeePassDatabase,
        passwordKey: ByteArray?,
        keyFileKey: ByteArray?,
        responder: ChallengeResponder,
    ): Pair<KeePassDatabase, ByteArray> {
        val kdf = KdbxKdf.calibrated()
        val result = challenge(responder, KdbxChallenge.kdfSeed(kdf))
        val converted = Kdbx.withLatestFormat(database, Instant.now()) { kdf } as KeePassDatabase.Ver4x
        return converted.copy(credentials = Kdbx.credentials(passwordKey, keyFileKey, result)) to result
    }

    private fun safeFileName(name: String): String =
        name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").ifEmpty { "Tessel Pass" }

    /**
     * Set up with an existing KeePass database picked with ACTION_OPEN_DOCUMENT: copy it into
     * app storage, or with [keepInPlace] keep saving to that file (for a folder synced with
     * KeePassXC). The file is unchanged until the first edit.
     */
    suspend fun openExisting(
        uri: Uri,
        password: CharArray,
        keepInPlace: Boolean,
        keyFile: Uri? = null,
        hardwareKey: HardwareKey? = null,
    ): UnlockResult =
        withContext(Dispatchers.Default) {
            val key = try {
                Kdbx.passwordKeyOrNull(password, hasKeyFile = keyFile != null || hardwareKey != null)
            } catch (_: Exception) {
                return@withContext UnlockResult.Error(uiText(R.string.vault_error_invalid_password))
            } finally {
                password.fill('\u0000')
            }
            var fileKey: ByteArray? = null
            var challengeResult: ByteArray? = null
            try {
                fileKey = try {
                    keyFile?.let {
                        val raw = storage.readPicked(it)
                        try {
                            Kdbx.keyFileKey(raw)
                        } finally {
                            raw.fill(0)
                        }
                    }
                } catch (e: Exception) {
                    return@withContext UnlockResult.Error(uiText(R.string.vault_error_read_key_file))
                }
                val bytes = try {
                    storage.readPicked(uri)
                } catch (_: OutOfMemoryError) {
                    return@withContext UnlockResult.Error(uiText(R.string.kdbx_error_too_large_to_open))
                } catch (e: Exception) {
                    return@withContext UnlockResult.Error(e.userMessage(uiText(R.string.vault_error_read_that_file)))
                }
                if (key == null && fileKey == null && hardwareKey == null) return@withContext UnlockResult.Error(uiText(R.string.vault_error_invalid_password))
                if (hardwareKey != null) {
                    val seed = try {
                        KdbxChallenge.seedOf(bytes)
                    } catch (_: KdbxChallenge.InvalidHeaderException) {
                        return@withContext UnlockResult.Error(uiText(R.string.kdbx_error_not_keepass))
                    }
                    // KDBX 3.1 keeps the response out of the composite key, which then needs another part (as in KeePassXC).
                    if (seed.legacy && key == null && fileKey == null) return@withContext UnlockResult.Error(uiText(R.string.kdbx_error_legacy_yubikey_only))
                    challengeResult = try {
                        challenge(hardwareKey.responder, seed.bytes)
                    } catch (e: LocalizedException) {
                        return@withContext UnlockResult.Error(e.text)
                    }
                }
                when (val result = Kdbx.open(bytes, key, fileKey, challengeResult)) {
                    is Kdbx.OpenResult.Success -> {
                        val legacy = Kdbx.isLegacyFormat(result.database)
                        var database = result.database
                        var sessionResult = challengeResult
                        if (hardwareKey != null && legacy) {
                            val upgraded = try {
                                upgradeWithKey(database, key, fileKey, hardwareKey.responder)
                            } catch (e: LocalizedException) {
                                return@withContext UnlockResult.Error(e.text)
                            }
                            database = upgraded.first
                            sessionResult = upgraded.second
                            challengeResult?.fill(0)
                            challengeResult = sessionResult
                        }
                        var createdProfileId: String? = null
                        try {
                            fileLock.withLock {
                                val fileName = storage.displayName(uri)?.substringBeforeLast('.')
                                val profile = storage.beginNewVault(fileName?.ifBlank { null } ?: result.database.content.meta.name)
                                createdProfileId = profile.id
                                if (keepInPlace) {
                                    storage.useDocument(uri)
                                    storage.markKnown(profile.id, bytes)
                                } else {
                                    storage.moveToAppStorage(bytes)
                                }
                                storage.setYubiKey(profile.id, hardwareKey?.slot)
                                if (keyFile != null) storage.rememberKeyFile(profile.id, keyFile) else storage.forgetKeyFile(profile.id)
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            if (createdProfileId != null) withContext(kotlinx.coroutines.NonCancellable) { storage.forget() }
                            throw e
                        } catch (e: Exception) {
                            if (createdProfileId != null) withContext(kotlinx.coroutines.NonCancellable) { storage.forget() }
                            return@withContext UnlockResult.Error(e.userMessage(uiText(R.string.vault_error_use_that_file)))
                        }
                        install(database, sessionResult, formatNotice = legacy, vaultId = createdProfileId)
                        UnlockResult.Success
                    }
                    Kdbx.OpenResult.WrongPassword -> UnlockResult.WrongPassword
                    is Kdbx.OpenResult.Damaged -> UnlockResult.Error(result.text)
                    is Kdbx.OpenResult.Unsupported -> UnlockResult.Error(result.text)
                }
            } finally {
                key?.fill(0)
                fileKey?.fill(0)
                challengeResult?.fill(0)
            }
        }

    /**
     * Move the vault file to a new file in [folder], or back to app storage when null. The file
     * at the old user-chosen location, if any, is left where it is.
     */
    suspend fun moveVault(folder: Uri?) {
        flush()
        fileLock.withLock {
            val bytes = storage.read()
            val wasAppStorage = storage.currentLocation() == VaultStorage.Location.AppStorage
            if (folder == null) {
                storage.moveToAppStorage(bytes)
            } else {
                storage.createAndWriteInFolder(folder, bytes)
                if (wasAppStorage) storage.deleteAppStorageCopy()
            }
        }
    }

    /**
     * Find the vault's file again after Tessel Pass lost its link ([VaultStorage.relink]). While
     * locked, unlocking then checks it's this vault. While unlocked, the picked file must open with
     * the vault's key first; what it holds is merged in and the vault is saved to it, so changes
     * that couldn't be saved meanwhile land there and nothing in the file is overwritten unseen.
     */
    suspend fun relinkVault(uri: Uri) {
        val open = synchronized(sessionLock) { document }
        if (open == null) {
            fileLock.withLock { storage.relink(uri) }
        } else {
            val picked = storage.readPicked(uri)
            val opened = Kdbx.open(picked, open.credentials) as? Kdbx.OpenResult.Success
                ?: throw LocalizedException(uiText(R.string.vault_relink_other_vault), "The picked file doesn't open with this vault's key")
            fileLock.withLock {
                storage.relink(uri)
                synchronized(sessionLock) {
                    val current = document ?: return@synchronized
                    document = KdbxMerge.merge(current, opened.database).database
                }
            }
            synchronized(sessionLock) { document?.also { scheduleSave(it, sessionChallenge != null) } }?.let { merged ->
                _externalMerges.tryEmit(merged)
            }
            flush()
        }
        keyStore.readActiveProfile()?.id?.let { id -> if (unreachableVault.value == id) unreachableVault.value = null }
    }

    /** Try the unreachable file again (its storage app may only have been offline). */
    fun retryVaultFile() {
        unreachableVault.value = null
    }

    /** Whether the selected vault's file can still be reached without finding it again. */
    suspend fun hasFileAccess(): Boolean = runCatching { storage.hasFileAccess() }.getOrDefault(true)

    /**
     * Unlock with the master password and, if the vault uses one, the remembered key file —
     * or [keyFile] when the user picks a different one, which is then remembered, or none with
     * [withoutKeyFile] (then forgotten) — and, for a vault that needs a YubiKey, [responder].
     */
    suspend fun unlockWithPassword(
        password: CharArray,
        keyFile: Uri? = null,
        responder: ChallengeResponder? = null,
        withoutKeyFile: Boolean = false,
        beforeKdf: (suspend () -> Unit)? = null,
        quickUnlockLastCharsLength: Int? = null,
    ): UnlockResult =
        withContext(Dispatchers.Default) {
            var fileKey: ByteArray? = null
            var key: ByteArray? = null
            try {
                fileKey = if (withoutKeyFile && keyFile == null) {
                    null
                } else {
                    try {
                        val raw = keyFile?.let { storage.readPicked(it) } ?: storage.readKeyFile()
                        raw?.let {
                            try {
                                Kdbx.keyFileKey(it)
                            } finally {
                                it.fill(0)
                            }
                        }
                    } catch (_: Exception) {
                        return@withContext UnlockResult.Error(uiText(R.string.vault_error_key_file_choose_again))
                    }
                }
                key = try {
                    // A YubiKey, like a key file, can be the only key (KeePassXC allows that).
                    Kdbx.passwordKeyOrNull(password, hasKeyFile = fileKey != null || responder != null)
                } catch (_: Exception) {
                    return@withContext UnlockResult.Error(uiText(R.string.vault_error_invalid_password))
                }
                open(key, fileKey, responder, beforeKdf = beforeKdf).also { result ->
                    if (result == UnlockResult.Success) {
                        if (keyFile != null) storage.rememberKeyFile(keyFile) else if (withoutKeyFile) storage.forgetKeyFile()
                        if (quickUnlockLastCharsLength != null) {
                            val tail = PasscodeQuickUnlock.extractLastChars(password, quickUnlockLastCharsLength)
                            if (tail != null) {
                                try {
                                    startPasscodeQuickUnlock(PasscodeQuickUnlock.Kind.LAST_CHARS, tail)
                                } finally {
                                    tail.fill('\u0000')
                                }
                            }
                        }
                    }
                }
            } finally {
                password.fill('\u0000')
                key?.fill(0)
                fileKey?.fill(0)
            }
        }

    /** Seal the currently open vault's key material into a memory-only quick-unlock session. */
    fun startPasscodeQuickUnlock(kind: PasscodeQuickUnlock.Kind, passcode: CharArray): Boolean {
        val vaultId = sessionVaultId ?: return false
        var seedDigest: ByteArray? = null
        val material = synchronized(sessionLock) {
            val database = document ?: return false
            val withChallenge = sessionChallenge != null
            val passwordKey = Kdbx.passwordKeyOf(database.credentials)
            val fileKey = Kdbx.keyFileKeyOf(database.credentials, withChallenge = withChallenge)
            try {
                if (withChallenge) {
                    (database as? KeePassDatabase.Ver4x)?.let { seedDigest = KdbxChallenge.seedDigest(KdbxChallenge.seedOf(it)) }
                }
                if (passwordKey == null && fileKey == null && sessionChallenge == null) return false
                KeyMaterial.join(passwordKey, fileKey, sessionChallenge)
            } finally {
                passwordKey?.fill(0)
                fileKey?.fill(0)
            }
        }
        return try {
            passcodeQuick.start(vaultId, kind, passcode, material, seedDigest)
        } finally {
            material.fill(0)
            seedDigest?.fill(0)
        }
    }

    /** Clear any active non-biometric quick-unlock session immediately. */
    fun clearPasscodeQuickUnlock() {
        passcodeQuick.end(PasscodeQuickUnlock.End.TURNED_OFF)
    }

    /** Non-null when the selected vault has an active PIN or last-N-chars session in RAM. */
    suspend fun passcodeQuickInfo(): PasscodeQuickUnlock.SessionInfo? {
        val id = keyStore.readActiveProfile()?.id ?: return null
        return passcodeQuick.activeInfo(id)
    }

    /** Unlock the selected vault via its memory-only PIN or last-N-chars quick-unlock session. */
    suspend fun unlockWithPasscodeQuick(passcode: CharArray, responder: ChallengeResponder? = null): PasscodeUnlockResult =
        withContext(Dispatchers.Default) {
            try {
                val profile = keyStore.readActiveProfile() ?: return@withContext PasscodeUnlockResult.Unavailable
                when (val unsealed = passcodeQuick.unseal(profile.id, passcode)) {
                    is PasscodeQuickUnlock.UnsealResult.WrongPasscode ->
                        PasscodeUnlockResult.WrongPasscode(unsealed.attemptsRemaining)
                    PasscodeQuickUnlock.UnsealResult.Exhausted -> PasscodeUnlockResult.Exhausted
                    PasscodeQuickUnlock.UnsealResult.Unavailable -> PasscodeUnlockResult.Unavailable
                    is PasscodeQuickUnlock.UnsealResult.Success -> {
                        val (passwordKey, fileKey, challengeResult) = try {
                            KeyMaterial.split(unsealed.material)
                        } catch (_: Exception) {
                            passcodeQuick.end(profile.id, PasscodeQuickUnlock.End.KEY_CHANGED)
                            return@withContext PasscodeUnlockResult.Exhausted
                        } finally {
                            unsealed.material.fill(0)
                        }
                        val opened = try {
                            open(passwordKey, fileKey, responder, challengeResult?.let { WrappedChallenge(it, unsealed.seedDigest) })
                        } finally {
                            passwordKey?.fill(0)
                            fileKey?.fill(0)
                            challengeResult?.fill(0)
                            unsealed.seedDigest?.fill(0)
                        }
                        when (opened) {
                            UnlockResult.Success -> PasscodeUnlockResult.Success
                            UnlockResult.WrongPassword -> {
                                passcodeQuick.end(profile.id, PasscodeQuickUnlock.End.KEY_CHANGED)
                                PasscodeUnlockResult.Exhausted
                            }
                            is UnlockResult.Error -> PasscodeUnlockResult.Error(opened.text)
                        }
                    }
                }
            } finally {
                passcode.fill('\u0000')
            }
        }

    /**
     * Unlock using a biometric-authenticated cipher (from BiometricPrompt.CryptoObject).
     * The cipher was created via [BiometricKeystore.decryptCipher] with the stored IV.
     *
     * For a vault with a YubiKey the cipher opens the quick-unlock session's material instead
     * (password key, key file key and the key's result, sealed in memory at the last full unlock);
     * only if the file's KDF seed changed since (another app saved it) is [responder] asked.
     */
    suspend fun unlockWithBiometricCipher(cipher: Cipher, responder: ChallengeResponder? = null): UnlockResult {
        val profile = keyStore.readActiveProfile()
        if (profile?.usesYubiKey == true) return unlockQuick(cipher, profile.id, responder)
        val wrap = runCatching { keyStore.readBiometricWrap() }.getOrNull()
            ?: return UnlockResult.Error(uiText(R.string.vault_error_biometric_not_set_up))
        var key: ByteArray? = null
        return try {
            cipher.updateAAD(aad(BIOMETRIC_WRAP_CONTEXT))
            val unwrapped = cipher.doFinal(wrap.first)
            key = unwrapped
            // A YubiKey result in an older wrap is never used: this vault has no YubiKey.
            val (passwordKey, fileKey, wrappedResult) = KeyMaterial.split(unwrapped)
            val wrapped: WrappedChallenge? = null
            // A stale wrap is a biometric failure, never a counted wrong-password attempt.
            val opened = try {
                withContext(Dispatchers.Default) { open(passwordKey, fileKey, responder, wrapped) }
            } finally {
                passwordKey?.fill(0)
                fileKey?.fill(0)
                wrappedResult?.fill(0)
            }
            when (val result = opened) {
                UnlockResult.WrongPassword -> UnlockResult.Error(uiText(R.string.vault_error_biometric_failed))
                else -> result
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            UnlockResult.Error(uiText(R.string.vault_error_biometric_failed))
        } finally {
            key?.fill(0)
            wrap.first.fill(0)
            wrap.second.fill(0)
        }
    }

    /** Fingerprint unlock of a vault with a YubiKey, within its quick-unlock session. */
    private suspend fun unlockQuick(cipher: Cipher, vaultId: String, responder: ChallengeResponder?): UnlockResult {
        val (sealed, seedDigest) = quick.sealed(vaultId) ?: return UnlockResult.Error(uiText(R.string.vault_error_biometric_not_set_up))
        var material: ByteArray? = null
        return try {
            material = cipher.doFinal(sealed)
            val (passwordKey, fileKey, result) = KeyMaterial.split(material)
            val opened = try {
                withContext(Dispatchers.Default) { open(passwordKey, fileKey, responder, result?.let { WrappedChallenge(it, seedDigest) }) }
            } finally {
                passwordKey?.fill(0)
                fileKey?.fill(0)
                result?.fill(0)
            }
            when (opened) {
                // The material no longer opens the vault (its key changed elsewhere): the session is over.
                UnlockResult.WrongPassword -> {
                    quick.end(vaultId, QuickUnlockSession.End.KEY_CHANGED)
                    UnlockResult.Error(uiText(R.string.vault_error_biometric_failed))
                }
                else -> opened
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            UnlockResult.Error(uiText(R.string.vault_error_biometric_failed))
        } finally {
            material?.fill(0)
            sealed.fill(0)
            seedDigest?.fill(0)
        }
    }

    /** A YubiKey result from the quick-unlock session, valid for the KDF seed whose digest is [seedDigest]. */
    private class WrappedChallenge(val result: ByteArray, val seedDigest: ByteArray?) {
        fun matches(seed: ByteArray): Boolean =
            seedDigest != null && MessageDigest.isEqual(seedDigest, KdbxChallenge.seedDigest(seed))
    }

    /**
     * The seed the selected vault's YubiKey is challenged with now, from its file's header, so a key
     * presented before the password can be read ahead. Null if there's no readable vault file.
     */
    suspend fun challengeSeed(): ByteArray? = runCatching {
        fileLock.withLock {
            drainPendingLocked()
            if (!storage.exists()) null else KdbxChallenge.seedOf(storage.read()).bytes
        }
    }.getOrNull()

    /**
     * Whether fingerprint unlock of the selected vault will also ask for its YubiKey: within a
     * quick-unlock session, only when the file's seed changed since (another app saved it).
     */
    suspend fun fingerprintNeedsYubiKey(): Boolean {
        val profile = keyStore.readActiveProfile() ?: return false
        if (!profile.usesYubiKey) return false
        val (sealed, digest) = quick.sealed(profile.id) ?: return true
        sealed.fill(0)
        val seed = challengeSeed() ?: return true
        return digest == null || !MessageDigest.isEqual(digest, KdbxChallenge.seedDigest(seed))
    }

    private suspend fun open(
        passwordKey: ByteArray?,
        keyFileKey: ByteArray?,
        responder: ChallengeResponder? = null,
        wrapped: WrappedChallenge? = null,
        beforeKdf: (suspend () -> Unit)? = null,
    ): UnlockResult {
        val bytes = try {
            fileLock.withLock {
                // Only drain a previous session's pending save before reading when we already know
                // this document's hash (or it lives in app storage). After a relink, read and
                // authenticate the picked file first, then merge any leftover pending save below.
                val activeProfile = keyStore.readActiveProfile()
                if (activeProfile != null && storage.canSafelyDrainBeforeRead(activeProfile)) {
                    drainPendingLocked()
                }
                if (!storage.exists()) return UnlockResult.Error(uiText(R.string.vault_error_not_initialized))
                storage.read()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // A file in a folder that can't be read has usually lost its link (or its storage app is
            // offline): it can be found again. One in app storage that can't be read is damaged.
            val profile = keyStore.readActiveProfile()
            if (storage.currentLocation() is VaultStorage.Location.Document) unreachableVault.value = profile?.id
            else damagedVault.value = profile?.id
            return UnlockResult.Error(uiText(R.string.vault_error_unreachable))
        }
        val profile = keyStore.readActiveProfile()
        var challengeResult: ByteArray? = null
        try {
            if (profile?.usesYubiKey == true) {
                val seed = try {
                    KdbxChallenge.seedOf(bytes)
                } catch (_: KdbxChallenge.InvalidHeaderException) {
                    damagedVault.value = profile.id
                    return UnlockResult.Error(uiText(R.string.vault_error_damaged))
                }
                if (seed.legacy && passwordKey == null && keyFileKey == null) return UnlockResult.Error(uiText(R.string.kdbx_error_legacy_yubikey_only))
                challengeResult = wrapped?.takeIf { it.matches(seed.bytes) }?.result?.copyOf()
                    ?: responder?.let { challenge(it, seed.bytes) }
                    ?: return UnlockResult.Error(uiText(R.string.vault_error_yubikey_needed))
            } else if (passwordKey == null && keyFileKey == null) {
                return UnlockResult.Error(uiText(R.string.vault_error_invalid_password))
            }
            beforeKdf?.invoke()
            return when (val result = Kdbx.open(bytes, passwordKey, keyFileKey, challengeResult)) {
                is Kdbx.OpenResult.Success -> {
                    val legacy = Kdbx.isLegacyFormat(result.database)
                    var database = result.database
                    if (challengeResult != null && legacy) {
                        val upgraded = upgradeWithKey(
                            database,
                            passwordKey,
                            keyFileKey,
                            responder ?: return UnlockResult.Error(uiText(R.string.vault_error_yubikey_needed)),
                        )
                        database = upgraded.first
                        challengeResult.fill(0)
                        challengeResult = upgraded.second
                    }
                    // A save from the last session that couldn't be written (e.g. offline, relinked,
                    // or changed elsewhere without the YubiKey) is merged in now, not lost.
                    val leftover = profile?.id?.let { pendingSaves.remove(it) }
                    if (leftover != null) {
                        database = runCatching { KdbxMerge.merge(database, leftover.database).database }.getOrDefault(database)
                    }
                    install(database, challengeResult, formatNotice = legacy, vaultId = profile?.id)
                    if (leftover != null) scheduleSave(database, keepKdfSeed = challengeResult != null)
                    storage.markOpened()
                    if (profile?.usesYubiKey == true) settleQuickUnlock(profile.id)
                    UnlockResult.Success
                }
                else -> openFailure(result)
            }
        } catch (e: LocalizedException) {
            return UnlockResult.Error(e.text)
        } finally {
            challengeResult?.fill(0)
        }
    }

    private suspend fun openFailure(result: Kdbx.OpenResult): UnlockResult =
        when (result) {
            is Kdbx.OpenResult.Success -> UnlockResult.Success
            Kdbx.OpenResult.WrongPassword -> UnlockResult.WrongPassword
            is Kdbx.OpenResult.Damaged -> {
                damagedVault.value = keyStore.readActiveProfile()?.id
                UnlockResult.Error(uiText(R.string.vault_error_damaged))
            }
            is Kdbx.OpenResult.Unsupported -> UnlockResult.Error(result.text)
        }

    /** Close the session. A save already queued still completes with its own snapshot. */
    fun lock() {
        synchronized(sessionLock) {
            _sessionGeneration.incrementAndGet()
            document = null
            sessionChallenge?.fill(0)
            sessionChallenge = null
        }
        VaultDocument.clearSizeCache()
        _formatNotice.value = false
        _lastSyncedAt.value = null
        _unlocked.value = false
    }

    /**
     * Remove the selected vault: delete it if it's in app storage, forget it if it's a
     * user-chosen file (which is never deleted), and drop its queued save. Other vaults stay.
     */
    suspend fun wipe() {
        generation.incrementAndGet()
        lock()
        fileLock.withLock {
            keyStore.readActiveProfile()?.id?.let { id ->
                pendingSaves.remove(id)
                keyStore.clearBiometricWrap()
                bioKeystore.deleteKey(id)
                quick.end(id, QuickUnlockSession.End.VAULT_REMOVED)
                passcodeQuick.end(id, PasscodeQuickUnlock.End.VAULT_REMOVED)
                runCatching { bioKeystore.deleteQuickKey(id) }
                if (damagedVault.value == id) damagedVault.value = null
                if (unreachableVault.value == id) unreachableVault.value = null
            }
            storage.forget()
            saveFailure = null
        }
    }

    // ---- Document access (used by the repository) -----------------------------------

    fun currentDocument(): KeePassDatabase? = document

    /** Non-reversible verification fingerprint for the open vault's key file, or null if none. */
    fun keyFileFingerprint(): String? {
        val database = synchronized(sessionLock) { document } ?: return null
        val fileKey = Kdbx.keyFileKeyOf(database.credentials, withChallenge = usesChallenge()) ?: return null
        return try {
            com.liliumapps.tesselpass.data.backup.EmergencySheet.keyFileFingerprint(fileKey)
        } finally {
            fileKey.fill(0)
        }
    }

    /**
     * Apply [transform] to the open database and queue a save. All writers go through here,
     * so a credential change can't be lost to a concurrent edit.
     */
    fun update(transform: (KeePassDatabase) -> KeePassDatabase): KeePassDatabase =
        synchronized(sessionLock) {
            if (isReadOnly) throw LocalizedException(uiText(R.string.vault_read_only_error), "Vault is read-only")
            val current = document ?: error("Vault is locked")
            val next = transform(current)
            if (next !== current) {
                document = next
                // Under sessionLock, so the flag belongs to this very database (see Pending).
                scheduleSave(next, sessionChallenge != null)
            }
            next
        }

    /** Wait for queued saves; throws if the latest write failed. */
    suspend fun flush() {
        fileLock.withLock { drainPendingLocked() }
        saveFailure?.let { throw LocalizedException(uiText(R.string.vault_error_save_failed), "Could not save the vault", it) }
    }

    /**
     * The open database re-encrypted under [password] — and the vault's key file too, with
     * [keepKeyFile] — for export.
     */
    suspend fun exportCopy(password: CharArray, keepKeyFile: Boolean = false): ByteArray = withContext(Dispatchers.Default) {
        val key = try {
            Kdbx.passwordKey(password)
        } finally {
            password.fill('\u0000')
        }
        try {
            val database = document ?: error("Vault is locked")
            // A portable copy: the password (and key file) only, never the YubiKey.
            val fileKey = if (keepKeyFile) Kdbx.keyFileKeyOf(database.credentials, withChallenge = usesChallenge()) else null
            try {
                Kdbx.encode(Kdbx.withCredentials(database, Kdbx.credentials(key, fileKey), Instant.now()))
            } finally {
                fileKey?.fill(0)
            }
        } finally {
            key.fill(0)
        }
    }

    // ---- Change master password -----------------------------------------------------

    sealed interface PasswordChange {
        data object Done : PasswordChange
        data object WrongCurrent : PasswordChange
        /** [text] is shown to the person. */
        data class Failed(val text: UiText) : PasswordChange
    }

    /** Which parts make up the open vault's composite key, or null while locked. */
    fun keyParts(): VaultKeyParts? = synchronized(sessionLock) {
        val database = document ?: return@synchronized null
        val passwordKey = Kdbx.passwordKeyOf(database.credentials)
        val fileKey = Kdbx.keyFileKeyOf(database.credentials, withChallenge = sessionChallenge != null)
        VaultKeyParts(password = passwordKey != null, keyFile = fileKey != null, yubiKey = sessionChallenge != null).also {
            passwordKey?.fill(0)
            fileKey?.fill(0)
        }
    }

    /**
     * Whether [password] is the open vault's master password, to confirm the person before part of
     * its key is removed. Nothing is changed or counted; [password] is cleared.
     */
    suspend fun verifyPassword(password: CharArray): Boolean = withContext(Dispatchers.Default) {
        var given: ByteArray? = null
        var held: ByteArray? = null
        try {
            if (password.isEmpty()) return@withContext false
            given = runCatching { Kdbx.passwordKey(password) }.getOrNull() ?: return@withContext false
            held = currentDocument()?.credentials?.let(Kdbx::passwordKeyOf) ?: return@withContext false
            MessageDigest.isEqual(given, held)
        } finally {
            password.fill('\u0000')
            given?.fill(0)
            held?.fill(0)
        }
    }

    /** Whether the file at [uri] is the open vault's key file (the same check for a vault without a password). */
    suspend fun verifyKeyFile(uri: Uri): Boolean = withContext(Dispatchers.Default) {
        var bytes: ByteArray? = null
        var given: ByteArray? = null
        var held: ByteArray? = null
        try {
            bytes = runCatching { storage.readPicked(uri) }.getOrNull() ?: return@withContext false
            given = runCatching { Kdbx.keyFileKey(bytes) }.getOrNull() ?: return@withContext false
            held = synchronized(sessionLock) {
                document?.credentials?.let { Kdbx.keyFileKeyOf(it, withChallenge = sessionChallenge != null) }
            } ?: return@withContext false
            MessageDigest.isEqual(given, held)
        } finally {
            bytes?.fill(0)
            given?.fill(0)
            held?.fill(0)
        }
    }

    /** Whether the open vault is protected by a YubiKey (its session holds a challenge result). */
    fun usesChallenge(): Boolean = synchronized(sessionLock) { sessionChallenge != null }

    /**
     * Verify [current], then re-key the database under [next] and save it. A KDBX 4 vault whose
     * key derivation is below the floor (e.g. one opened from KeePassXC) is raised to it at the
     * same time. Biometric unlock is turned off, since its wrapped key belongs to the old
     * password.
     *
     * A vault with a YubiKey also gets a fresh KDF seed (as KeePassXC re-keys), so [responder] is
     * asked for the response to it — after the current password was checked.
     */
    suspend fun changeMasterPassword(current: CharArray, next: CharArray, responder: ChallengeResponder? = null): PasswordChange =
        withContext(Dispatchers.Default) {
            var currentKey: ByteArray? = null
            var nextKey: ByteArray? = null
            var newResult: ByteArray? = null
            try {
                val checkKey = if (current.isEmpty()) null else Kdbx.passwordKey(current)
                currentKey = checkKey
                val newKey = Kdbx.passwordKey(next)
                nextKey = newKey
                fun matches(database: KeePassDatabase): Boolean {
                    val sessionKey = Kdbx.passwordKeyOf(database.credentials)
                    return try {
                        if (checkKey == null || sessionKey == null) checkKey == null && sessionKey == null else MessageDigest.isEqual(checkKey, sessionKey)
                    } finally {
                        sessionKey?.fill(0)
                    }
                }
                val open = currentDocument() ?: return@withContext PasswordChange.Failed(uiText(R.string.vault_error_save_failed))
                val expectedVaultId = synchronized(sessionLock) { sessionVaultId }
                    ?: return@withContext PasswordChange.Failed(uiText(R.string.vault_error_save_failed))
                if (!matches(open)) return@withContext PasswordChange.WrongCurrent
                // Calibrating takes about a second; do it before taking locks.
                val upgraded = Kdbx.withKdfFloor(open)
                var kdf = (upgraded as? KeePassDatabase.Ver4x)?.header?.kdfParameters
                val withChallenge = usesChallenge()
                if (withChallenge) {
                    val keyResponder = responder ?: return@withContext PasswordChange.Failed(uiText(R.string.vault_error_yubikey_needed))
                    val fresh = KdbxKdf.withFreshSeed(requireNotNull(kdf) { "A vault with a YubiKey is KDBX 4" })
                    kdf = fresh
                    newResult = try {
                        challenge(keyResponder, KdbxChallenge.kdfSeed(fresh))
                    } catch (e: LocalizedException) {
                        return@withContext PasswordChange.Failed(e.text)
                    }
                }
                val newKdf = kdf
                val applied = rekeyAndWrite(
                    expectedVaultId = expectedVaultId,
                    newKeepKdfSeed = withChallenge,
                    newChallengeResult = newResult,
                ) { database ->
                    if (!matches(database)) {
                        database
                    } else {
                        val withKdf = if (newKdf != null && database is KeePassDatabase.Ver4x) {
                            Kdbx.withKdf(database, newKdf, Instant.now())
                        } else {
                            database
                        }
                        val fileKey = Kdbx.keyFileKeyOf(database.credentials, withChallenge = withChallenge)
                        try {
                            Kdbx.withCredentials(withKdf, Kdbx.credentials(newKey, fileKey, newResult), Instant.now())
                        } finally {
                            fileKey?.fill(0)
                        }
                    }
                }
                if (!applied) return@withContext PasswordChange.WrongCurrent
                PasswordChange.Done
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                PasswordChange.Failed(e.userMessage(uiText(R.string.vault_error_save_failed)))
            } finally {
                current.fill('\u0000')
                next.fill('\u0000')
                currentKey?.fill(0)
                nextKey?.fill(0)
                newResult?.fill(0)
            }
        }

    /** Caller holds [sessionLock]. Keeps a copy of [result]. */
    private fun replaceSessionChallenge(result: ByteArray?) {
        sessionChallenge?.fill(0)
        sessionChallenge = result?.copyOf()
    }

    // ---- Key file -------------------------------------------------------------------

    /** Whether the open vault needs a key file. */
    fun usesKeyFile(): Boolean = synchronized(sessionLock) {
        val database = document ?: return@synchronized false
        val key = Kdbx.keyFileKeyOf(database.credentials, withChallenge = sessionChallenge != null)
        key?.fill(0)
        key != null
    }

    /**
     * Add, replace ([source]) or remove (null) the vault's key file and save atomically.
     * Biometric unlock is turned off, since its wrapped key no longer matches. A YubiKey's result
     * stays: the key derivation's seed doesn't change, so the key isn't needed.
     */
    suspend fun setKeyFile(source: KeyFileSource?) = withContext(Dispatchers.Default) {
        val expectedVaultId = synchronized(sessionLock) { sessionVaultId } ?: error("Vault is locked")
        val fileKey = source?.let { keyFileKey(it) }
        val currentChallenge = synchronized(sessionLock) { sessionChallenge?.copyOf() }
        try {
            rekeyAndWrite(
                expectedVaultId = expectedVaultId,
                newKeepKdfSeed = currentChallenge != null,
                newChallengeResult = currentChallenge,
                onCommitted = { vaultId ->
                    if (source != null) storage.rememberKeyFile(vaultId, source.uri) else storage.forgetKeyFile(vaultId)
                },
            ) { database ->
                val passwordKey = Kdbx.passwordKeyOf(database.credentials)
                    ?: throw LocalizedException(uiText(R.string.vault_error_key_file_needs_password), "No password key to pair with a key file")
                try {
                    Kdbx.withCredentials(database, Kdbx.credentials(passwordKey, fileKey, currentChallenge), Instant.now())
                } finally {
                    passwordKey.fill(0)
                }
            }
        } finally {
            fileKey?.fill(0)
            currentChallenge?.fill(0)
        }
    }

    // ---- YubiKey --------------------------------------------------------------------

    /**
     * Protect the open vault with [key]'s challenge-response (adding or changing the YubiKey), or
     * remove the requirement (null), and save atomically. Adding re-keys the vault under a fresh
     * KDF seed and the key's response to it; a KDBX 3.1 vault becomes KDBX 4 now (it would at its
     * next save anyway). Removing re-keys without it. Biometric unlock is turned off, as for a key file.
     */
    suspend fun setYubiKey(key: HardwareKey?) = withContext(Dispatchers.Default) {
        val (open, expectedVaultId) = synchronized(sessionLock) {
            (document ?: error("Vault is locked")) to (sessionVaultId ?: error("Vault is locked"))
        }
        var result: ByteArray? = null
        try {
            var kdf: KdfParameters? = null
            if (key != null) {
                val base = if (open is KeePassDatabase.Ver4x) open.header.kdfParameters else KdbxKdf.calibrated()
                val fresh = KdbxKdf.withFreshSeed(base)
                kdf = fresh
                result = challenge(key.responder, KdbxChallenge.kdfSeed(fresh))
            }
            val newKdf = kdf
            val newResult = result
            val hadChallenge = usesChallenge()
            rekeyAndWrite(
                expectedVaultId = expectedVaultId,
                newKeepKdfSeed = newResult != null,
                newChallengeResult = newResult,
                onCommitted = { vaultId -> storage.setYubiKey(vaultId, key?.slot) },
            ) { database ->
                val passwordKey = Kdbx.passwordKeyOf(database.credentials)
                val fileKey = Kdbx.keyFileKeyOf(database.credentials, withChallenge = hadChallenge)
                try {
                    if (key == null && passwordKey == null && fileKey == null) {
                        throw LocalizedException(uiText(R.string.vault_error_yubikey_only_key), "The YubiKey is the vault's only key")
                    }
                    val now = Instant.now()
                    val rekeyed = if (newKdf != null) {
                        val v4 = (Kdbx.withLatestFormat(database, now) { newKdf } as KeePassDatabase.Ver4x)
                        Kdbx.withKdf(v4, newKdf, now)
                    } else {
                        database
                    }
                    Kdbx.withCredentials(rekeyed, Kdbx.credentials(passwordKey, fileKey, newResult), now)
                } finally {
                    passwordKey?.fill(0)
                    fileKey?.fill(0)
                }
            }
        } finally {
            result?.fill(0)
        }
    }

    /**
     * Atomically re-key and write the open database to disk under [fileLock] *before* committing
     * new credentials to [document], [sessionChallenge], [pendingSaves], and [VaultStorage]
     * metadata. Once the disk write starts, commit runs under [kotlinx.coroutines.NonCancellable]
     * targeting [expectedVaultId] so cancellation or vault-switching cannot leave on-disk keys and
     * stored profile metadata out of sync.
     */
    private suspend fun rekeyAndWrite(
        expectedVaultId: String,
        newKeepKdfSeed: Boolean,
        newChallengeResult: ByteArray?,
        onCommitted: suspend (String) -> Unit = {},
        transform: (KeePassDatabase) -> KeePassDatabase,
    ): Boolean = fileLock.withLock {
        if (isReadOnly) throw LocalizedException(uiText(R.string.vault_read_only_error), "Vault is read-only")
        val initial = synchronized(sessionLock) {
            check(sessionVaultId == expectedVaultId) { "Vault switched while re-keying" }
            document ?: error("Vault is locked")
        }
        drainPendingLocked()
        saveFailure?.let {
            throw LocalizedException(uiText(R.string.vault_error_save_failed), "Could not save the vault", it)
        }
        val outside = storage.readIfChangedElsewhere()
        if (outside != null) {
            val opened = Kdbx.open(outside, initial.credentials) as? Kdbx.OpenResult.Success
                ?: throw LocalizedException(
                    uiText(if (usesChallenge()) R.string.vault_error_merge_needs_yubikey else R.string.vault_error_merge_failed),
                    "The vault file was changed elsewhere and can't be merged",
                )
            val merged = synchronized(sessionLock) {
                check(sessionVaultId == expectedVaultId) { "Vault switched while re-keying" }
                val cur = document ?: error("Vault is locked")
                KdbxMerge.merge(cur, opened.database).database.also { document = it }
            }
            _externalMerges.tryEmit(merged)
        }
        val base = synchronized(sessionLock) {
            check(sessionVaultId == expectedVaultId) { "Vault switched while re-keying" }
            document ?: error("Vault is locked")
        }
        var candidate = transform(base)
        if (candidate === base) return@withLock false
        val upgradedLegacy = Kdbx.isLegacyFormat(candidate)
        if (upgradedLegacy) {
            check(!newKeepKdfSeed) { "A KDBX 3.1 vault with a YubiKey can't be upgraded without it" }
            candidate = Kdbx.withLatestFormat(candidate, Instant.now()) { KdbxKdf.calibrated() }
        }
        val bytes = Kdbx.encode(candidate, keepKdfSeed = newKeepKdfSeed)
        val newCreds = candidate.credentials
        val newKdf = (candidate as? KeePassDatabase.Ver4x)?.header?.kdfParameters
        // Once writing the re-keyed file to disk begins, finish updating in-memory state,
        // profile metadata (key file / YubiKey slot), and biometric state without cancellation.
        withContext(kotlinx.coroutines.NonCancellable) {
            storage.write(bytes)
            synchronized(sessionLock) {
                val current = document
                if (sessionVaultId == expectedVaultId && current === base) {
                    document = candidate
                    replaceSessionChallenge(newChallengeResult)
                    pendingSaves.remove(expectedVaultId)
                } else if (sessionVaultId == expectedVaultId && current != null) {
                    // Concurrent item edit arrived during encode: carry the new credentials onto it.
                    val rekeyedLatest = applyRekey(current, newCreds, newKdf, upgradedLegacy)
                    document = rekeyedLatest
                    replaceSessionChallenge(newChallengeResult)
                    scheduleSave(rekeyedLatest, newKeepKdfSeed)
                } else {
                    // Vault auto-locked while disk write succeeded: ensure any queued save carries new credentials.
                    val queued = pendingSaves[expectedVaultId]
                    if (queued != null) {
                        if (queued.database === base) {
                            pendingSaves.remove(expectedVaultId)
                        } else {
                            val rekeyedQueued = applyRekey(queued.database, newCreds, newKdf, upgradedLegacy)
                            pendingSaves[expectedVaultId] = Pending(rekeyedQueued, keepKdfSeed = newKeepKdfSeed, vaultId = expectedVaultId)
                        }
                    }
                }
            }
            onCommitted(expectedVaultId)
            keyChanged(expectedVaultId)
            if (upgradedLegacy || newKeepKdfSeed) _formatNotice.value = false
            saveFailure = null
            _saves.tryEmit(SavedFile(expectedVaultId, bytes))
        }
        true
    }

    private fun applyRekey(
        database: KeePassDatabase,
        credentials: Credentials,
        kdf: KdfParameters?,
        upgradedLegacy: Boolean,
    ): KeePassDatabase {
        val now = Instant.now()
        val formatted = if ((upgradedLegacy || kdf != null) && Kdbx.isLegacyFormat(database)) {
            Kdbx.withLatestFormat(database, now) { kdf ?: KdbxKdf.calibrated() }
        } else {
            database
        }
        val withKdf = if (kdf != null && formatted is KeePassDatabase.Ver4x) {
            Kdbx.withKdf(formatted, kdf, now)
        } else {
            formatted
        }
        return Kdbx.withCredentials(withKdf, credentials, now)
    }

    /**
     * The open vault's key changed (master password, key file, YubiKey added, changed or removed,
     * and with them the key derivation): the quick-unlock session ends, so the next unlock needs
     * everything again. A vault that still has a YubiKey and quick unlock keeps it turned on (a
     * new session starts at the next full unlock); otherwise fingerprint unlock is turned off,
     * since its wrapped key no longer matches.
     */
    private suspend fun keyChanged(vaultId: String) {
        quick.end(vaultId, QuickUnlockSession.End.KEY_CHANGED)
        passcodeQuick.end(vaultId, PasscodeQuickUnlock.End.KEY_CHANGED)
        val profile = keyStore.readProfiles().firstOrNull { it.id == vaultId } ?: return
        if (profile.usesYubiKey && runCatching { bioKeystore.hasQuickKey(profile.id) }.getOrDefault(false)) {
            keyStore.clearBiometricWrap(profile.id)
            bioKeystore.deleteKey(profile.id)
        } else {
            disableBiometricFor(profile.id)
        }
    }

    /**
     * While locked: which YubiKey slot the selected vault is opened with, or null for none. This
     * only says how to open it (e.g. a database restored from a backup, or made in KeePassXC); it
     * doesn't change the vault, so it never needs Pro.
     */
    suspend fun setUnlockYubiKey(slot: Int?) {
        check(!isUnlocked) { "Only while locked" }
        val profile = keyStore.readActiveProfile()
        if (profile != null && profile.yubiKeySlot != slot) {
            // Opened another way now: the session's material is for the old way.
            quick.end(profile.id, QuickUnlockSession.End.KEY_CHANGED)
            passcodeQuick.end(profile.id, PasscodeQuickUnlock.End.KEY_CHANGED)
            if (slot == null) runCatching { bioKeystore.deleteQuickKey(profile.id) }
        }
        storage.setYubiKey(slot)
    }

    /** Point at the key file in a new place (same file, moved or re-picked). */
    suspend fun relocateKeyFile(uri: Uri) = storage.rememberKeyFile(uri)

    // ---- Biometric enable/disable ---------------------------------------------------

    /**
     * After the user authenticates the encrypt cipher, wrap the session's key material for a vault
     * without a YubiKey: the password key and the key file's key. Never a YubiKey result (a vault
     * with a YubiKey uses [enableQuickUnlock]).
     */
    suspend fun enableBiometric(encryptCipher: Cipher): Boolean {
        val seedDigest: ByteArray? = null
        val key = synchronized(sessionLock) {
            document?.let { database ->
                if (sessionChallenge != null) return@let null
                val passwordKey = Kdbx.passwordKeyOf(database.credentials)
                val fileKey = Kdbx.keyFileKeyOf(database.credentials, withChallenge = false)
                try {
                    KeyMaterial.persistent(passwordKey, fileKey)
                } finally {
                    passwordKey?.fill(0)
                    fileKey?.fill(0)
                }
            }
        } ?: return false
        return try {
            encryptCipher.updateAAD(aad(BIOMETRIC_WRAP_CONTEXT))
            val wrapped = encryptCipher.doFinal(key)
            val iv = encryptCipher.iv
            try {
                keyStore.writeBiometricWrap(wrapped, iv, seedDigest)
                true
            } finally {
                wrapped.fill(0)
                iv.fill(0)
            }
        } finally {
            key.fill(0)
        }
    }

    /**
     * Fingerprint unlock for the open vault with a YubiKey: a quick-unlock key in the Keystore (it
     * stays, so later full unlocks start a session by themselves) and a session starting now.
     */
    suspend fun enableQuickUnlock(): Boolean {
        val id = activeId()
        if (!usesChallenge()) return false
        return try {
            bioKeystore.createQuickKey(id)
            startQuickSession(id)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            runCatching { bioKeystore.deleteQuickKey(id) }
            false
        }
    }

    /**
     * After a full unlock of a vault with a YubiKey: an older install's persistent wrap (which could
     * hold the key's result) is removed, its fingerprint unlock carried over to quick unlock; then,
     * with quick unlock on, the session starts (or is renewed with the current material).
     */
    private suspend fun settleQuickUnlock(id: String) {
        try {
            if (keyStore.hasBiometricWrap()) {
                val wasOn = bioKeystore.hasKey(id)
                keyStore.clearBiometricWrap()
                bioKeystore.deleteKey(id)
                if (wasOn && !bioKeystore.hasQuickKey(id)) runCatching { bioKeystore.createQuickKey(id) }
            }
            if (bioKeystore.hasQuickKey(id)) startQuickSession(id)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // Fingerprint unlock just isn't offered; the vault is open.
        }
    }

    /** Seal the open vault's key material into the quick-unlock session of [id]. */
    private fun startQuickSession(id: String): Boolean {
        // Verify the private key wasn't invalidated by new biometric enrollment before sealing
        // with the public certificate (which succeeds even after invalidation).
        try {
            bioKeystore.quickDecryptCipher(id)
        } catch (_: KeyPermanentlyInvalidatedException) {
            quick.end(id, QuickUnlockSession.End.TURNED_OFF)
            runCatching { bioKeystore.deleteQuickKey(id) }
            return false
        } catch (_: Exception) {
            return false
        }
        var seedDigest: ByteArray? = null
        val material = synchronized(sessionLock) {
            val database = document ?: return false
            val challengeResult = sessionChallenge ?: return false
            val passwordKey = Kdbx.passwordKeyOf(database.credentials)
            val fileKey = Kdbx.keyFileKeyOf(database.credentials, withChallenge = true)
            try {
                (database as? KeePassDatabase.Ver4x)?.let { seedDigest = KdbxChallenge.seedDigest(KdbxChallenge.seedOf(it)) }
                KeyMaterial.join(passwordKey, fileKey, challengeResult)
            } finally {
                passwordKey?.fill(0)
                fileKey?.fill(0)
            }
        }
        return try {
            quick.start(id, material, seedDigest)
        } finally {
            material.fill(0)
            seedDigest?.fill(0)
        }
    }

    /** Turn fingerprint unlock off for the selected vault: its wrap, its Keystore keys and any quick-unlock session. */
    suspend fun disableBiometric() = disableBiometricFor(activeId())

    private suspend fun disableBiometricFor(id: String) {
        quick.end(id, QuickUnlockSession.End.TURNED_OFF)
        keyStore.clearBiometricWrap(id)
        bioKeystore.deleteKey(id)
        runCatching { bioKeystore.deleteQuickKey(id) }
    }

    private suspend fun hasBiometricWrap(): Boolean {
        val id = keyStore.readActiveProfile()?.id ?: return false
        return keyStore.hasBiometricWrap() && bioKeystore.hasKey(id)
    }

    /**
     * Whether fingerprint unlock is turned on for the selected vault (Settings): its wrap, or for a
     * vault with a YubiKey its quick-unlock key (or an older wrap, carried over at the next unlock).
     */
    suspend fun fingerprintEnabled(): Boolean {
        val profile = keyStore.readActiveProfile() ?: return false
        if (!profile.usesYubiKey) return hasBiometricWrap()
        return runCatching { bioKeystore.hasQuickKey(profile.id) }.getOrDefault(false) || hasBiometricWrap()
    }

    /** Whether fingerprint can unlock the selected vault now (see [FingerprintPolicy.offered]). */
    suspend fun fingerprintAvailable(): Boolean {
        val profile = keyStore.readActiveProfile() ?: return false
        val inSession = profile.usesYubiKey && quick.isActive(profile.id) && runCatching { bioKeystore.hasQuickKey(profile.id) }.getOrDefault(false)
        return FingerprintPolicy.offered(profile.usesYubiKey, fingerprintEnabled(), inSession)
    }

    /** Ids of vaults that can currently be unlocked with fingerprint (for 1-tap buttons on collapsed cards). */
    suspend fun fingerprintAvailableVaultIds(): Set<String> =
        keyStore.readProfiles().mapNotNull { profile ->
            val enabled = if (profile.usesYubiKey) {
                runCatching { bioKeystore.hasQuickKey(profile.id) }.getOrDefault(false)
            } else {
                keyStore.hasBiometricWrap(profile.id) &&
                    runCatching { bioKeystore.hasKey(profile.id) }.getOrDefault(false)
            }
            val inSession = profile.usesYubiKey && quick.isActive(profile.id) &&
                runCatching { bioKeystore.hasQuickKey(profile.id) }.getOrDefault(false)
            if (FingerprintPolicy.offered(profile.usesYubiKey, enabled, inSession)) profile.id else null
        }.toSet()

    /** Fingerprint is on for the selected vault with a YubiKey, but its session ended: unlock fully first. */
    suspend fun fingerprintSessionEnded(): Boolean {
        val profile = keyStore.readActiveProfile() ?: return false
        return FingerprintPolicy.sessionEnded(profile.usesYubiKey, fingerprintEnabled(), quick.isActive(profile.id))
    }

    /** A fresh keystore key for the selected vault, and the cipher BiometricPrompt must authorize. */
    suspend fun biometricEncryptCipher(): Cipher {
        val id = activeId()
        bioKeystore.createKey(id)
        return bioKeystore.encryptCipher(id)
    }

    /** The cipher BiometricPrompt must authorize to unlock the selected vault, if set up. */
    suspend fun biometricDecryptCipher(): Cipher? {
        val profile = keyStore.readActiveProfile() ?: return null
        val id = profile.id
        if (profile.usesYubiKey) {
            if (!quick.isActive(id)) return null
            return runCatching { bioKeystore.quickDecryptCipher(id) }.getOrElse {
                // E.g. new biometrics enrolled: the key is gone for good, and the session with it.
                quick.end(id, QuickUnlockSession.End.TURNED_OFF)
                runCatching { bioKeystore.deleteQuickKey(id) }
                null
            }
        }
        val iv = runCatching { keyStore.readBiometricWrap()?.second }.getOrNull() ?: return null
        return try {
            bioKeystore.decryptCipher(id, iv)
        } catch (_: KeyPermanentlyInvalidatedException) {
            // New biometrics enrolled: clear the dead wrap and key so unlock/settings recover cleanly.
            keyStore.clearBiometricWrap()
            runCatching { bioKeystore.deleteKey(id) }
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * A Keystore-backed cipher bound to the open vault's own biometric key (which is invalidated
     * when new biometrics are enrolled), to confirm the person before weakening vault security
     * (removing a key file or YubiKey). Null if biometric unlock isn't enabled or was invalidated.
     */
    suspend fun biometricConfirmCipher(): Cipher? {
        val profile = keyStore.readActiveProfile() ?: return null
        val id = profile.id
        return if (profile.usesYubiKey) {
            if (!runCatching { bioKeystore.hasQuickKey(id) }.getOrDefault(false)) return null
            try {
                bioKeystore.quickDecryptCipher(id)
            } catch (_: KeyPermanentlyInvalidatedException) {
                quick.end(id, QuickUnlockSession.End.TURNED_OFF)
                runCatching { bioKeystore.deleteQuickKey(id) }
                null
            } catch (_: Exception) {
                null
            }
        } else {
            biometricDecryptCipher()
        }
    }

    /** Verify that [cipher] was authorized by the open vault's own non-invalidated Keystore key. */
    suspend fun verifyBiometricConfirmation(cipher: Cipher): Boolean {
        val profile = keyStore.readActiveProfile() ?: return false
        return if (profile.usesYubiKey) {
            val nonce = ByteArray(16).also(SecureRandom()::nextBytes)
            var sealed: ByteArray? = null
            var opened: ByteArray? = null
            try {
                sealed = bioKeystore.sealQuick(profile.id, nonce)
                opened = cipher.doFinal(sealed)
                MessageDigest.isEqual(nonce, opened)
            } catch (_: Exception) {
                false
            } finally {
                nonce.fill(0)
                sealed?.fill(0)
                opened?.fill(0)
            }
        } else {
            val wrap = runCatching { keyStore.readBiometricWrap() }.getOrNull() ?: return false
            var unwrapped: ByteArray? = null
            try {
                cipher.updateAAD(aad(BIOMETRIC_WRAP_CONTEXT))
                unwrapped = cipher.doFinal(wrap.first)
                true
            } catch (_: Exception) {
                false
            } finally {
                unwrapped?.fill(0)
                wrap.first.fill(0)
                wrap.second.fill(0)
            }
        }
    }

    // ---- Persistence ----------------------------------------------------------------

    /** Open [database]; [challengeResult] (copied) if a YubiKey protects it. */
    private fun install(
        database: KeePassDatabase,
        challengeResult: ByteArray? = null,
        formatNotice: Boolean = Kdbx.isLegacyFormat(database),
        vaultId: String?,
    ) {
        synchronized(sessionLock) {
            _sessionGeneration.incrementAndGet()
            document = database
            replaceSessionChallenge(challengeResult)
            sessionVaultId = vaultId
        }
        _formatNotice.value = formatNotice
        _lastSyncedAt.value = System.currentTimeMillis()
        _unlocked.value = true
        val dbColor = database.content.meta.color?.trim()?.ifEmpty { null }
        if (vaultId != null) ioScope.launch { storage.setColor(vaultId, dbColor) }
    }

    /**
     * Queue [database] for writing. [keepKdfSeed] must describe that database (true when its
     * credentials hold a YubiKey result), so callers decide it together with the database.
     */
    private fun scheduleSave(database: KeePassDatabase, keepKdfSeed: Boolean) {
        val id = sessionVaultId ?: return
        pendingSaves[id] = Pending(database, keepKdfSeed = keepKdfSeed, vaultId = id)
        val queuedIn = generation.get()
        ioScope.launch {
            fileLock.withLock {
                if (generation.get() == queuedIn) drainPendingLocked()
            }
        }
    }

    /** Write the newest queued state for the active vault, if any. Caller holds [fileLock]. */
    private suspend fun drainPendingLocked() {
        val activeId = runCatching { keyStore.readActiveProfile()?.id }.getOrNull() ?: return
        val next = pendingSaves.remove(activeId) ?: return
        try {
            val written = writeFile(next.database, next.keepKdfSeed)
            saveFailure = null
            _saves.tryEmit(SavedFile(activeId, written))
        } catch (e: Exception) {
            // Keep it queued (unless something newer arrived) so the next save retries it.
            pendingSaves.putIfAbsent(activeId, next)
            saveFailure = e
        }
    }

    /**
     * Merge in changes made to a shared vault file since we last saw it, then write. Refuses
     * (keeping the queued state) if the outside version can't be opened with our key, rather
     * than overwrite it.
     */
    private suspend fun writeFile(database: KeePassDatabase, keepKdfSeed: Boolean): ByteArray {
        var toWrite = database
        var keepSeed = keepKdfSeed
        val outside = storage.readIfChangedElsewhere()
        if (outside != null) {
            // With a YubiKey this works while the other copy kept the KDF seed (another Tessel Pass);
            // KeePassXC changes it on every save, and then the key is needed to read the other copy.
            val opened = Kdbx.open(outside, database.credentials) as? Kdbx.OpenResult.Success
                ?: throw LocalizedException(
                    uiText(if (keepKdfSeed) R.string.vault_error_merge_needs_yubikey else R.string.vault_error_merge_failed),
                    "The vault file was changed elsewhere and can't be merged",
                )
            toWrite = synchronized(sessionLock) {
                val current = document
                val merged = KdbxMerge.merge(current ?: database, opened.database).database
                if (current != null) {
                    document = merged
                    // The merge took the session's newest database: its flag, not the queued one's.
                    keepSeed = sessionChallenge != null
                }
                merged
            }
            _externalMerges.tryEmit(toWrite)
        }
        if (Kdbx.isLegacyFormat(toWrite)) {
            // A vault with a YubiKey was made KDBX 4 when it was opened (see upgradeWithKey).
            check(!keepSeed) { "A KDBX 3.1 vault with a YubiKey can't be upgraded without it" }
            toWrite = upgradeLegacyFormat(toWrite)
        }
        val bytes = Kdbx.encode(toWrite, keepKdfSeed = keepSeed)
        storage.write(bytes)
        _lastSyncedAt.value = System.currentTimeMillis()
        return bytes
    }

    /**
     * A KDBX 3.1 vault becomes KDBX 4.1 on its first save (the person was told when it opened).
     * The open document is converted too, with the same newly calibrated Argon2id, so later
     * saves don't convert (or calibrate) again.
     */
    private fun upgradeLegacyFormat(database: KeePassDatabase): KeePassDatabase {
        val kdf = KdbxKdf.calibrated()
        val now = Instant.now()
        return synchronized(sessionLock) {
            document?.takeIf(Kdbx::isLegacyFormat)?.let { document = Kdbx.withLatestFormat(it, now) { kdf } }
            Kdbx.withLatestFormat(database, now) { kdf }
        }.also { _formatNotice.value = false }
    }

    private fun aad(context: String): ByteArray = "tesselpass:kdbx:$context".toByteArray(Charsets.UTF_8)

    private companion object {
        const val BIOMETRIC_WRAP_CONTEXT = "biometric-password-key"
    }
}
