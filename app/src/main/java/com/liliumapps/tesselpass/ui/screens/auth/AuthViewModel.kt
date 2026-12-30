package com.liliumapps.tesselpass.ui.screens.auth

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.QuickUnlockMode
import com.liliumapps.tesselpass.security.AppLockManager
import com.liliumapps.tesselpass.security.PasscodeQuickUnlock
import com.liliumapps.tesselpass.security.PasswordStrength
import kotlinx.coroutines.flow.first
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.security.VaultProfile
import com.liliumapps.tesselpass.security.VaultStorage
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiPlural
import com.liliumapps.tesselpass.ui.uiText
import com.liliumapps.tesselpass.ui.userMessage
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import java.util.Locale
import javax.crypto.Cipher
import javax.inject.Inject

data class AuthUiState(
    val loading: Boolean = false,
    /** What's happening while [loading], for the unlock screen's loader. */
    val step: UiText? = null,
    val error: UiText? = null,
    /** Counts wrong passwords, so the logo can shake for each one. */
    val rejections: Int = 0,
    val strength: PasswordStrength.Result = PasswordStrength.evaluate(""),
    val biometricAvailable: Boolean = false,
    /** An unlock, create or open waits for the YubiKey: the screen shows the prompt (no loader). */
    val awaitingKey: Boolean = false,
    /** Fingerprint unlock of the selected vault is followed by its YubiKey. */
    val fingerprintNeedsKey: Boolean = false,
    /** Fingerprint is on for the selected vault with a YubiKey, but its quick-unlock session ended. */
    val fingerprintSessionEnded: Boolean = false,
    /** Active memory-only PIN or last-N-chars quick-unlock session for the selected vault, if any. */
    val quickUnlock: PasscodeQuickUnlock.SessionInfo? = null,
    /** Vault ID for which biometric and file-access flags have settled (prevents stale switch effects). */
    val settledVaultId: String? = null,
)

/** Setup (create or open a vault) and unlocking the selected vault. */
@HiltViewModel
class AuthViewModel @Inject constructor(
    private val crypto: VaultCrypto,
    private val repository: VaultRepository,
    private val settingsRepository: SettingsRepository,
    private val appLockManager: AppLockManager,
    private val proAccess: ProAccess,
) : ViewModel() {

    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    /** The YubiKey of the vault being unlocked, created or opened (see [YubiKeyListener]). */
    val yubiKey = YubiKeySession()

    /** The unlock, create or open that is running, so waiting for the key can be cancelled. */
    private var operation: Job? = null

    /** Reading a tapped key ahead of the unlock; never waits for a key. */
    private var prefetch: Job? = null

    @Volatile private var operating = false

    val vaults: StateFlow<List<VaultProfile>> = crypto.vaults
    val activeVault: StateFlow<VaultProfile?> = crypto.activeVault
    val isPro: StateFlow<Boolean> = proAccess.isPro

    val keyFileLocation: StateFlow<VaultStorage.KeyFileLocation?> =
        crypto.keyFileLocation.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Persisted brute-force lockout status of the selected vault. */
    val lockStatus: StateFlow<AppLockManager.Status> =
        appLockManager.status.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppLockManager.Status(0, 0L, 0))

    private val _fileAccessLost = MutableStateFlow(false)

    /** The selected vault is a file in a folder that Tessel Pass lost access to: it has to be found again. */
    val fileAccessLost: StateFlow<Boolean> = _fileAccessLost.asStateFlow()

    private val _biometricVaultIds = MutableStateFlow<Set<String>>(emptySet())

    /** Vault ids that currently support 1-tap fingerprint unlock (for collapsed multi-vault cards). */
    val biometricVaultIds: StateFlow<Set<String>> = _biometricVaultIds.asStateFlow()

    init {
        refreshBiometric()
        viewModelScope.launch { crypto.activeVault.collect { refreshForActiveVault() } }
        viewModelScope.launch { crypto.vaults.collect { refreshBiometric() } }
        // Locking may leave a quick-unlock session behind (a vault with a YubiKey): offer fingerprint then.
        // Also clear any lingering loading state so the unlock cover can never get stuck after locking.
        viewModelScope.launch {
            crypto.unlocked.collect { unlocked ->
                if (!unlocked) {
                    if (!operating) {
                        _state.value = _state.value.copy(loading = false, awaitingKey = false, step = null)
                    }
                    refreshBiometric()
                }
            }
        }
        // While an operation waits for the key, the prompt shows instead of the loader.
        viewModelScope.launch {
            yubiKey.state.collect { key ->
                if (!operating) return@collect
                when (key) {
                    is YubiKeySession.State.Waiting, YubiKeySession.State.Touch ->
                        _state.value = _state.value.copy(loading = false, awaitingKey = true)
                    YubiKeySession.State.Reading, YubiKeySession.State.Read ->
                        _state.value = _state.value.copy(loading = true, awaitingKey = false)
                    else -> Unit
                }
            }
        }
        // A key tapped before the password is read ahead, so unlocking needs no second tap. (Not a
        // USB key: one set to need a touch would start blinking as soon as the screen opens.)
        viewModelScope.launch {
            yubiKey.arrivals.collect { kind ->
                if (kind != com.liliumapps.tesselpass.security.yubikey.YubiKeyConnection.Kind.NFC) return@collect
                val slot = crypto.activeVault.value?.yubiKeySlot ?: return@collect
                if (operating || crypto.isUnlocked || prefetch?.isActive == true) return@collect
                prefetch = viewModelScope.launch {
                    val seed = crypto.challengeSeed() ?: return@launch
                    try {
                        yubiKey.respond(slot, seed, waitForKey = false).fill(0)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A failure is shown by the key prompt; a key that left is simply not read yet.
                    } finally {
                        seed.fill(0)
                    }
                }
            }
        }
    }

    /** Run [block] as the screen's operation; [cancelKeyWait] stops it while it waits for the key. */
    private fun operate(block: suspend () -> Unit) {
        operation?.cancel()
        prefetch?.cancel()
        lateinit var job: Job
        // Lazy, so [operation] is set before the body runs (Main.immediate would run it at once).
        job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            operating = true
            try {
                block()
            } finally {
                // Only the current operation clears the flags (a cancelled one ends later).
                if (operation === job) {
                    operating = false
                    _state.value = _state.value.copy(loading = false, awaitingKey = false)
                }
            }
        }
        operation = job
        job.start()
    }

    /** Stop waiting for the YubiKey (the person changed their mind). */
    fun cancelKeyWait() {
        operation?.cancel()
        prefetch?.cancel()
        operation = null
        operating = false
        yubiKey.clearFailure()
        _state.value = _state.value.copy(loading = false, awaitingKey = false, step = null)
    }

    /**
     * While locked, how the selected vault is opened: with the YubiKey in [slot], or without one.
     * Free: it doesn't change the vault (e.g. a KeePassXC database, or one restored from a backup).
     */
    fun setUnlockYubiKey(slot: Int?) {
        viewModelScope.launch {
            runCatching { crypto.setUnlockYubiKey(slot) }
            yubiKey.reset()
            _state.value = _state.value.copy(error = null)
            refreshBiometric()
        }
    }

    override fun onCleared() {
        yubiKey.reset()
    }

    /** Check again, e.g. when the screen comes back (access may have been restored meanwhile). */
    fun checkFileAccess() {
        viewModelScope.launch {
            val targetId = crypto.activeVault.value?.id
            val lost = !crypto.hasFileAccess()
            if (crypto.activeVault.value?.id == targetId) {
                _fileAccessLost.value = lost
            }
        }
    }

    private fun refreshForActiveVault() {
        viewModelScope.launch {
            val targetId = crypto.activeVault.value?.id
            val lost = !crypto.hasFileAccess()
            val available = crypto.fingerprintAvailable()
            val needsKey = available && crypto.fingerprintNeedsYubiKey()
            val sessionEnded = crypto.fingerprintSessionEnded()
            val bioIds = crypto.fingerprintAvailableVaultIds()
            val quickInfo = crypto.passcodeQuickInfo()
            if (crypto.activeVault.value?.id != targetId) return@launch
            _fileAccessLost.value = lost
            _biometricVaultIds.value = bioIds
            _state.value = _state.value.copy(
                biometricAvailable = available,
                fingerprintNeedsKey = needsKey,
                fingerprintSessionEnded = sessionEnded,
                quickUnlock = quickInfo,
                settledVaultId = targetId,
            )
        }
    }

    /** Point the vault at its file again (picked with the system file picker). */
    fun relinkVaultFile(uri: android.net.Uri) {
        viewModelScope.launch {
            runCatching { crypto.relinkVault(uri) }
                .onSuccess { _state.value = _state.value.copy(error = null) }
                .onFailure { _state.value = _state.value.copy(error = it.userMessage(uiText(R.string.vault_relink_failed))) }
            checkFileAccess()
        }
    }

    private fun refreshBiometric() {
        viewModelScope.launch {
            val targetId = crypto.activeVault.value?.id
            val available = crypto.fingerprintAvailable()
            val needsKey = available && crypto.fingerprintNeedsYubiKey()
            val sessionEnded = crypto.fingerprintSessionEnded()
            val bioIds = crypto.fingerprintAvailableVaultIds()
            val quickInfo = crypto.passcodeQuickInfo()
            if (crypto.activeVault.value?.id != targetId) return@launch
            _biometricVaultIds.value = bioIds
            _state.value = _state.value.copy(
                biometricAvailable = available,
                fingerprintNeedsKey = needsKey,
                fingerprintSessionEnded = sessionEnded,
                quickUnlock = quickInfo,
            )
        }
    }

    fun toggleFavorite(id: String) {
        viewModelScope.launch {
            val current = crypto.vaults.value.firstOrNull { it.id == id } ?: return@launch
            crypto.setVaultFavorite(id, !current.favorite)
        }
    }

    fun onPasswordChanged(password: String) {
        _state.value = _state.value.copy(strength = PasswordStrength.evaluate(password), error = null)
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    fun selectVault(id: String) {
        // Not while an unlock is being checked: its failure must count against the vault it was for.
        if (operating) return
        viewModelScope.launch {
            _state.value = _state.value.copy(error = null, biometricAvailable = false, settledVaultId = null)
            crypto.selectVault(id)
            yubiKey.reset()
        }
    }

    /**
     * Remove vault [id] from the locked screen's vault list (after the person confirmed): deleted if
     * it's kept inside Tessel Pass, forgotten if it's a file in a folder. Others stay; with none
     * left, the app goes back to setup.
     */
    fun removeVault(id: String) {
        if (operating) return
        viewModelScope.launch {
            val back = crypto.activeVault.value?.id?.takeIf { it != id }
            crypto.selectVault(id)
            appLockManager.eraseVault()
            // Stay on the vault that was selected before, if it wasn't the one removed.
            back?.let { crypto.selectVault(it) }
            yubiKey.reset()
            _state.value = _state.value.copy(error = null)
            refreshBiometric()
        }
    }

    // ---- Setup ----------------------------------------------------------------------

    /** Create a vault in app storage or as a new file in [folder], with an optional key file. */
    fun createVault(name: String, password: String, folder: Uri?, keyFile: VaultCrypto.KeyFileSource?, yubiKeySlot: Int? = null) {
        operate {
            _state.value = _state.value.copy(loading = true, step = name.trim().ifEmpty { null }?.let { uiText(R.string.unlock_step_creating, it) } ?: uiText(R.string.unlock_step_creating_default), error = null)
            try {
                crypto.createVault(name, password.toCharArray(), folder, keyFile, yubiKeySlot?.let { VaultCrypto.HardwareKey(it, yubiKey.responder(it)) })
                yubiKey.reset()
                finishUnlock()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                crypto.lock()
                _state.value = _state.value.copy(loading = false, error = e.userMessage(uiText(R.string.unlock_error_create_failed)))
            }
        }
    }

    /**
     * Add a vault from an existing KeePass database. Wrong passwords here don't count toward
     * the lockout: there is no vault to protect yet.
     */
    fun openExisting(uri: Uri, password: String, keepInPlace: Boolean, keyFile: Uri?, yubiKeySlot: Int? = null) {
        operate {
            _state.value = _state.value.copy(loading = true, step = uiText(R.string.unlock_step_opening_database), error = null)
            val key = yubiKeySlot?.let { VaultCrypto.HardwareKey(it, yubiKey.responder(it)) }
            when (val result = crypto.openExisting(uri, password.toCharArray(), keepInPlace, keyFile, key)) {
                VaultCrypto.UnlockResult.Success -> {
                    yubiKey.reset()
                    finishUnlock()
                }
                VaultCrypto.UnlockResult.WrongPassword -> _state.value = _state.value.copy(
                    loading = false,
                    error = uiText(R.string.unlock_error_wrong_credentials),
                    rejections = _state.value.rejections + 1,
                )
                is VaultCrypto.UnlockResult.Error -> _state.value = _state.value.copy(loading = false, error = result.text)
            }
        }
    }

    // ---- Unlock ---------------------------------------------------------------------

    /**
     * Unlock with [password] and the vault's remembered key file, or [keyFile] picked for this
     * unlock, or none with [withoutKeyFile] (Unlock options). Either choice is remembered once the
     * vault opens.
     */
    fun unlock(password: String, now: Long, keyFile: Uri?, withoutKeyFile: Boolean = false) {
        operate {
            // Refuse while a cool-down is in effect, so the penalty can't be sidestepped.
            val remaining = appLockManager.remainingLockMs(now)
            if (remaining > 0L) {
                _state.value = _state.value.copy(error = lockoutMessage(remaining))
                return@operate
            }
            _state.value = _state.value.copy(loading = true, step = uiText(R.string.unlock_step_checking), error = null)
            // Count the attempt right before the KDF runs, so cancelling a YubiKey prompt or
            // hitting a key-file error never increments the lockout/self-destruct counter.
            var attempt: AppLockManager.AttemptToken? = null
            val responder = crypto.activeVault.value?.yubiKeySlot?.let(yubiKey::responder)
            val appSettings = runCatching { settingsRepository.settings.first() }.getOrNull()
            val lastCharsLen = appSettings
                ?.takeIf { it.quickUnlockMode == QuickUnlockMode.LAST_CHARS }
                ?.quickUnlockLength
            when (
                val result = crypto.unlockWithPassword(
                    password = password.toCharArray(),
                    keyFile = keyFile,
                    responder = responder,
                    withoutKeyFile = withoutKeyFile,
                    beforeKdf = { attempt = appLockManager.beginAttempt(now) },
                    quickUnlockLastCharsLength = lastCharsLen,
                )
            ) {
                VaultCrypto.UnlockResult.Success -> {
                    appLockManager.recordSuccess()
                    yubiKey.reset()
                    finishUnlock()
                }
                VaultCrypto.UnlockResult.WrongPassword -> when (val outcome = appLockManager.recordFailure()) {
                    AppLockManager.FailureOutcome.Wiped -> {
                        crypto.lock()
                        _state.value = _state.value.copy(
                            loading = false,
                            error = uiText(R.string.unlock_error_wiped),
                        )
                    }
                    is AppLockManager.FailureOutcome.Recorded -> _state.value = _state.value.copy(
                        loading = false,
                        error = wrongPasswordMessage(outcome),
                        rejections = _state.value.rejections + 1,
                    )
                }
                is VaultCrypto.UnlockResult.Error -> {
                    attempt?.let { appLockManager.cancelAttempt(it) }
                    _state.value = _state.value.copy(loading = false, error = result.text)
                }
            }
        }
    }

    suspend fun biometricCipher(): Cipher? = crypto.biometricDecryptCipher()

    fun unlockWithQuickPasscode(code: String) {
        operate {
            val remaining = appLockManager.remainingLockMs(System.currentTimeMillis())
            if (remaining > 0L) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = lockoutMessage(remaining),
                )
                return@operate
            }
            _state.value = _state.value.copy(loading = true, step = uiText(R.string.unlock_step_unlocking), error = null)
            val responder = crypto.activeVault.value?.yubiKeySlot?.let(yubiKey::responder)
            when (val result = crypto.unlockWithPasscodeQuick(code.toCharArray(), responder)) {
                VaultCrypto.PasscodeUnlockResult.Success -> {
                    yubiKey.reset()
                    finishUnlock()
                }
                is VaultCrypto.PasscodeUnlockResult.WrongPasscode -> _state.value = _state.value.copy(
                    loading = false,
                    error = uiPlural(R.plurals.unlock_quick_wrong_attempts, result.attemptsRemaining),
                    rejections = _state.value.rejections + 1,
                )
                VaultCrypto.PasscodeUnlockResult.Exhausted, VaultCrypto.PasscodeUnlockResult.Unavailable -> _state.value = _state.value.copy(
                    loading = false,
                    quickUnlock = null,
                    error = uiText(R.string.unlock_quick_exhausted),
                    rejections = _state.value.rejections + 1,
                )
                is VaultCrypto.PasscodeUnlockResult.Error -> _state.value = _state.value.copy(
                    loading = false,
                    error = result.text,
                )
            }
        }
    }

    fun unlockWithBiometric(cipher: Cipher) {
        operate {
            _state.value = _state.value.copy(loading = true, step = uiText(R.string.unlock_step_unlocking), error = null)
            val responder = crypto.activeVault.value?.yubiKeySlot?.let(yubiKey::responder)
            when (val result = crypto.unlockWithBiometricCipher(cipher, responder)) {
                VaultCrypto.UnlockResult.Success -> {
                    yubiKey.reset()
                    finishUnlock()
                }
                // The key couldn't answer: say why, and keep fingerprint unlock on offer.
                is VaultCrypto.UnlockResult.Error -> if (yubiKey.state.value is YubiKeySession.State.Failed) {
                    _state.value = _state.value.copy(loading = false, error = result.text)
                } else {
                    _state.value = _state.value.copy(loading = false, error = uiText(R.string.unlock_error_biometric_failed), biometricAvailable = false)
                }
                // A failed unwrap usually means new biometrics were enrolled: stop offering it.
                else -> _state.value = _state.value.copy(
                    loading = false,
                    error = uiText(R.string.unlock_error_biometric_failed),
                    biometricAvailable = false,
                )
            }
        }
    }

    private suspend fun finishUnlock() {
        _state.value = _state.value.copy(step = crypto.activeVault.value?.name?.let { uiText(R.string.unlock_step_opening, it) } ?: uiText(R.string.unlock_step_opening_default))
        try {
            repository.loadIntoMemory()
            appLockManager.recordSuccess()
            _state.value = _state.value.copy(loading = false)
        } catch (e: Exception) {
            crypto.lock()
            _state.value = _state.value.copy(loading = false, error = uiText(R.string.unlock_error_open_failed, e.userMessage(uiText(R.string.unlock_error_open_failed_unknown))))
        }
    }

    private fun wrongPasswordMessage(outcome: AppLockManager.FailureOutcome.Recorded): UiText? {
        // While a cool-down runs, the live countdown is the message.
        if (outcome.lockedForMs > 0L) return null
        return if (outcome.attemptsUntilWipe != null && outcome.attemptsUntilWipe <= 3) {
            uiPlural(R.plurals.unlock_error_wrong_password_attempts_left, outcome.attemptsUntilWipe)
        } else if (crypto.activeVault.value?.usesYubiKey == true) {
            // The key answered, but not with what the vault expects: another key, or the other slot.
            uiText(R.string.unlock_error_wrong_credentials)
        } else {
            uiText(R.string.unlock_error_wrong_password)
        }
    }

    companion object {
        fun lockoutMessage(remainingMs: Long): UiText {
            val seconds = ((remainingMs + 999) / 1000).toInt()
            // "2m 30s" in English; the short unit names come from the locale.
            val measures = if (seconds >= 60) {
                val m = seconds / 60
                val s = seconds % 60
                if (s == 0) arrayOf(Measure(m, MeasureUnit.MINUTE)) else arrayOf(Measure(m, MeasureUnit.MINUTE), Measure(s, MeasureUnit.SECOND))
            } else {
                arrayOf(Measure(seconds, MeasureUnit.SECOND))
            }
            val text = MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.NARROW).formatMeasures(*measures)
            return uiText(R.string.unlock_lockout, text)
        }
    }
}
