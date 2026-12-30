package com.liliumapps.tesselpass.ui.screens.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.AppLanguages
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.AppSettings
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.domain.QuickUnlockMode
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.security.AppLockManager
import com.liliumapps.tesselpass.security.KeyPart
import com.liliumapps.tesselpass.security.PasscodeQuickUnlock
import com.liliumapps.tesselpass.security.PersonCheck
import com.liliumapps.tesselpass.security.VaultKeyParts
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.security.VaultProfile
import com.liliumapps.tesselpass.security.VaultStorage
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import com.liliumapps.tesselpass.ui.uiText
import com.liliumapps.tesselpass.ui.userMessage
import javax.crypto.Cipher
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val crypto: VaultCrypto,
    private val repository: VaultRepository,
    private val appLockManager: AppLockManager,
    private val appLanguages: AppLanguages,
    private val proAccess: ProAccess,
) : ViewModel() {

    val isPro: StateFlow<Boolean> = proAccess.isPro
    val canTogglePro: Boolean get() = proAccess.canToggle
    fun setDebugPro(value: Boolean) = viewModelScope.launch { proAccess.setDebugPro(value) }

    val settings: StateFlow<AppSettings> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    /** The vault this session uses. */
    val vault: StateFlow<VaultProfile?> = crypto.activeVault
    val vaultCount: StateFlow<Int> = crypto.vaults.map { it.size }.stateIn(viewModelScope, SharingStarted.Eagerly, 1)

    val location: StateFlow<VaultStorage.Location> =
        crypto.location.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultStorage.Location.AppStorage)

    val lastSyncedAt: StateFlow<Long?> = crypto.lastSyncedAt

    private val _reloading = MutableStateFlow(false)
    val reloading: StateFlow<Boolean> = _reloading.asStateFlow()

    val keyFileLocation: StateFlow<VaultStorage.KeyFileLocation?> =
        crypto.keyFileLocation.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** False when the vault has its recycle bin turned off; there is no trash to show then. */
    val hasTrash: StateFlow<Boolean> = repository.hasTrash

    val trashCount: StateFlow<Int> = repository.items.map { items -> items.count { it.deleted } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    /** Biometric unlock is per vault: whether this vault has a wrapped key. */
    private val _biometric = MutableStateFlow(false)
    val biometric: StateFlow<Boolean> = _biometric.asStateFlow()

    private val _quickUnlockPinActive = MutableStateFlow(false)
    val quickUnlockPinActive: StateFlow<Boolean> = _quickUnlockPinActive.asStateFlow()

    /** The YubiKey asked when adding or changing it, or when the master password changes. */
    val yubiKey = YubiKeySession()

    /** True while a YubiKey operation (add, change, remove, password change) runs. */
    private val _yubiKeyBusy = MutableStateFlow(false)
    val yubiKeyBusy: StateFlow<Boolean> = _yubiKeyBusy.asStateFlow()

    private var yubiKeyJob: kotlinx.coroutines.Job? = null

    /** Settings > Language: the chosen language tag, or null to follow the system. */
    private val _appLanguage = MutableStateFlow<String?>(null)
    val appLanguage: StateFlow<String?> = _appLanguage.asStateFlow()

    /** The languages Tessel Pass is translated into. */
    private val _availableLanguages = MutableStateFlow<List<String>>(emptyList())
    val availableLanguages: StateFlow<List<String>> = _availableLanguages.asStateFlow()

    /** Whether the screen must recreate its activity to show a new language (before Android 13). */
    val languageNeedsRecreate: Boolean get() = appLanguages.needsRecreate

    /** Reads the language choice and the languages Tessel Pass has, off the main thread. */
    private fun loadLanguages() {
        viewModelScope.launch {
            val (selected, available) = withContext(Dispatchers.IO) { appLanguages.selected() to appLanguages.available }
            _appLanguage.value = selected
            _availableLanguages.value = available
        }
    }

    /** Settings > Language: [tag], or null to follow the system's language. */
    fun setAppLanguage(tag: String?) {
        appLanguages.select(tag)
        _appLanguage.value = tag
    }

    private fun refreshBiometric() {
        viewModelScope.launch {
            _biometric.value = crypto.fingerprintEnabled()
            _quickUnlockPinActive.value = crypto.passcodeQuickInfo()?.kind == PasscodeQuickUnlock.Kind.PIN
        }
    }

    override fun onCleared() {
        yubiKey.reset()
    }

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    fun setAccent(accent: AccentPalette) = viewModelScope.launch {
        if (!accent.isPro || proAccess.has(ProFeature.EXTRA_THEMES)) settingsRepository.setAccent(accent)
    }
    fun setAmoled(v: Boolean) = viewModelScope.launch { settingsRepository.setAmoled(v) }
    fun setSideFolderRail(v: Boolean) = viewModelScope.launch {
        if (!v || proAccess.has(ProFeature.EXTRA_THEMES)) settingsRepository.setSideFolderRail(v)
    }
    fun setAutoLock(seconds: Int) = viewModelScope.launch { settingsRepository.setAutoLockSeconds(seconds) }
    fun setClipboardClear(seconds: Int) = viewModelScope.launch { settingsRepository.setClipboardClearSeconds(seconds) }
    fun setEraseAfterFailedAttempts(n: Int) = viewModelScope.launch { settingsRepository.setEraseAfterFailedAttempts(n) }
    fun setScreenshotBlocking(v: Boolean) = viewModelScope.launch { settingsRepository.setScreenshotBlocking(v) }
    fun setLockOnScreenOff(v: Boolean) = viewModelScope.launch { settingsRepository.setLockOnScreenOff(v) }
    fun setCloseOnLock(v: Boolean) = viewModelScope.launch { settingsRepository.setCloseOnLock(v) }

    fun setQuickUnlockMode(mode: QuickUnlockMode) = viewModelScope.launch {
        settingsRepository.setQuickUnlockMode(mode)
        if (mode != QuickUnlockMode.PIN) {
            crypto.clearPasscodeQuickUnlock()
            _quickUnlockPinActive.value = false
        }
    }

    fun setQuickUnlockLength(length: Int) = viewModelScope.launch {
        settingsRepository.setQuickUnlockLength(length)
        crypto.clearPasscodeQuickUnlock()
    }

    fun activateQuickUnlockPin(pin: String, onResult: (UiText) -> Unit) = viewModelScope.launch {
        if (!PasscodeQuickUnlock.isValidPin(pin)) return@launch
        val chars = pin.toCharArray()
        val ok = try {
            crypto.startPasscodeQuickUnlock(PasscodeQuickUnlock.Kind.PIN, chars)
        } finally {
            chars.fill('\u0000')
        }
        if (ok) {
            settingsRepository.setQuickUnlockMode(QuickUnlockMode.PIN)
            _quickUnlockPinActive.value = true
            onResult(uiText(R.string.settings_quick_unlock_pin_activated))
        }
    }

    // ---- Vault ----------------------------------------------------------------------

    fun renameVault(name: String) {
        viewModelScope.launch { crypto.renameVault(name) }
    }

    fun setReadOnly(readOnly: Boolean) {
        viewModelScope.launch { crypto.setVaultReadOnly(readOnly) }
    }

    private val _databaseChanges = MutableStateFlow(0)

    /** Changes whenever the database settings may have, for screens that show [databaseSettings]. */
    val databaseChanges: StateFlow<Int> = _databaseChanges.asStateFlow()

    fun databaseSettings(): com.liliumapps.tesselpass.data.kdbx.DatabaseSettingsSnapshot? =
        repository.databaseSettings()

    fun saveDatabaseSettings(
        snapshot: com.liliumapps.tesselpass.data.kdbx.DatabaseSettingsSnapshot,
        onResult: (UiText) -> Unit,
    ) {
        viewModelScope.launch {
            val msg = try {
                repository.updateDatabaseSettings(snapshot)
                uiText(R.string.db_settings_saved)
            } catch (e: Exception) {
                e.userMessage(uiText(R.string.vault_error_save_failed))
            }
            _databaseChanges.value++
            onResult(msg)
        }
    }

    fun reloadVault(onResult: (UiText) -> Unit) {
        if (_reloading.value) return
        viewModelScope.launch {
            _reloading.value = true
            try {
                val msg = when (val res = repository.reloadFromFile()) {
                    VaultCrypto.ReloadResult.UpToDate -> uiText(R.string.backup_up_to_date)
                    is VaultCrypto.ReloadResult.Merged -> {
                        val total = res.added + res.updated + res.removed
                        if (total == 0) uiText(R.string.backup_up_to_date)
                        else uiText(R.string.settings_reload_merged, res.added, res.updated, res.removed)
                    }
                    VaultCrypto.ReloadResult.NeedsYubiKey -> uiText(R.string.vault_error_merge_needs_yubikey)
                    is VaultCrypto.ReloadResult.Error -> res.text
                }
                onResult(msg)
            } finally {
                _databaseChanges.value++
                _reloading.value = false
            }
        }
    }

    /** Set or clear the vault's KDBX color (Pro); shifts the app accent while this vault is active. */
    fun setVaultColor(accent: AccentPalette?) {
        if (!proAccess.has(ProFeature.EXTRA_THEMES) || repository.isReadOnly) return
        viewModelScope.launch { runCatching { crypto.setVaultColor(accent?.kdbxHex) } }
    }

    /** Remove this vault from Tessel Pass (deleting it only if it lives on this phone). */
    fun removeVault() {
        viewModelScope.launch { appLockManager.eraseVault() }
    }

    /** Add or replace the vault's key file with [source]. Removing it goes through [startRemoval]. */
    fun setKeyFile(source: VaultCrypto.KeyFileSource, onResult: (UiText) -> Unit) {
        viewModelScope.launch {
            val message = try {
                crypto.setKeyFile(source)
                when (source) {
                    is VaultCrypto.KeyFileSource.New -> uiText(R.string.settings_key_file_created)
                    is VaultCrypto.KeyFileSource.Existing -> uiText(R.string.settings_key_file_set)
                }
            } catch (e: Exception) {
                e.userMessage(uiText(R.string.settings_key_file_failed))
            }
            refreshBiometric()
            refreshKeyParts()
            onResult(message)
        }
    }

    // ---- Vault security -------------------------------------------------------------

    private val _keyParts = MutableStateFlow<VaultKeyParts?>(null)

    /** What the open vault's key is made of (Settings › Vault security), or null while locked. */
    val keyParts: StateFlow<VaultKeyParts?> = _keyParts.asStateFlow()

    /** Read the key's parts again, e.g. when Settings comes back from changing the master password. */
    fun refreshKeyParts() {
        _keyParts.value = crypto.keyParts()
    }

    private val _removal = MutableStateFlow<KeyPartRemoval?>(null)

    /** A part of the key being removed, while the person confirms it's them. */
    val removal: StateFlow<KeyPartRemoval?> = _removal.asStateFlow()

    // After every state field above: Kotlin runs initializers and init blocks in order, so
    // refreshKeyParts() before _keyParts existed crashed on opening Settings.
    init {
        refreshBiometric()
        refreshKeyParts()
        loadLanguages()
    }

    /**
     * Ask to remove [part]: nothing changes until the person passed one of the removal's checks
     * (the master password, the key file for a vault without one, or the vault's own biometric
     * keystore key when [deviceBiometricAvailable] and fingerprint unlock is active & valid).
     */
    fun startRemoval(part: KeyPart, deviceBiometricAvailable: Boolean) {
        val parts = crypto.keyParts() ?: return
        _keyParts.value = parts
        viewModelScope.launch {
            val canConfirmBio = deviceBiometricAvailable && crypto.biometricConfirmCipher() != null
            val bioOn = crypto.fingerprintEnabled()
            _biometric.value = bioOn
            _removal.value = KeyPartRemoval.start(parts, part, fingerprintAvailable = canConfirmBio, fingerprintOn = bioOn)
        }
    }

    /** Keystore-bound cipher to confirm removing a key part, or null if unavailable/invalidated. */
    suspend fun biometricConfirmCipher(): Cipher? = crypto.biometricConfirmCipher()

    fun cancelRemoval() {
        if (_removal.value?.busy != true) _removal.value = null
    }

    /** Confirm the removal with the master password; the vault is re-keyed only if it matches. */
    fun confirmRemovalWithPassword(password: String, onResult: (UiText) -> Unit) {
        if (_removal.value?.busy != false) return
        viewModelScope.launch { checked(PersonCheck.PASSWORD, crypto.verifyPassword(password.toCharArray()), onResult) }
    }

    /** Confirm the removal with the vault's key file (a vault without a master password). */
    fun confirmRemovalWithKeyFile(uri: Uri, onResult: (UiText) -> Unit) {
        if (_removal.value?.busy != false) return
        viewModelScope.launch { checked(PersonCheck.KEY_FILE, crypto.verifyKeyFile(uri), onResult) }
    }

    /** Confirm the removal using the BiometricPrompt-authorized cipher bound to the vault's biometric key. */
    fun confirmRemovalWithFingerprint(authCipher: Cipher, onResult: (UiText) -> Unit) {
        if (_removal.value?.busy != false) return
        viewModelScope.launch {
            val passed = crypto.verifyBiometricConfirmation(authCipher)
            checked(PersonCheck.FINGERPRINT, passed, onResult)
        }
    }

    private suspend fun checked(check: PersonCheck, passed: Boolean, onResult: (UiText) -> Unit) {
        val removal = _removal.value?.checked(check, passed) ?: return
        _removal.value = removal
        if (removal.confirmed) remove(removal, onResult)
    }

    /** Re-key and save the vault without the part (the existing VaultCrypto paths), then say so. */
    private suspend fun remove(removal: KeyPartRemoval, onResult: (UiText) -> Unit) {
        if (!removal.confirmed || removal.busy) return
        _removal.value = removal.copy(busy = true)
        val message = try {
            when (removal.part) {
                KeyPart.KEY_FILE -> {
                    crypto.setKeyFile(null)
                    uiText(R.string.settings_key_file_removed)
                }
                KeyPart.YUBIKEY -> {
                    crypto.setYubiKey(null)
                    yubiKey.reset()
                    uiText(R.string.settings_yubikey_removed)
                }
                KeyPart.PASSWORD -> error("The master password is changed, not removed")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            _removal.value = null
            throw e
        } catch (e: Exception) {
            e.userMessage(uiText(if (removal.part == KeyPart.YUBIKEY) R.string.settings_yubikey_failed else R.string.settings_key_file_failed))
        }
        _removal.value = null
        refreshBiometric()
        refreshKeyParts()
        onResult(message)
    }

    /** Move the vault file to a new file in [folder], or back to this phone when null. */
    fun moveVault(folder: Uri?, onResult: (UiText) -> Unit) {
        viewModelScope.launch {
            val message = try {
                crypto.moveVault(folder)
                uiText(if (folder == null) R.string.settings_moved_onto_phone else R.string.settings_moved_to_folder)
            } catch (e: Exception) {
                e.userMessage(uiText(R.string.settings_move_failed))
            }
            onResult(message)
        }
    }

    /** Point the vault at its file again after Tessel Pass lost access to it. */
    fun relinkVault(uri: Uri, onResult: (UiText) -> Unit) {
        viewModelScope.launch {
            onResult(
                try {
                    crypto.relinkVault(uri)
                    uiText(R.string.vault_relinked)
                } catch (e: Exception) {
                    e.userMessage(uiText(R.string.vault_relink_failed))
                }
            )
        }
    }

    // ---- Biometric ------------------------------------------------------------------

    /** A fresh keystore key and the cipher the caller must run through BiometricPrompt. */
    suspend fun biometricEnrollCipher(): Cipher = crypto.biometricEncryptCipher()

    fun confirmBiometric(authCipher: Cipher, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = crypto.enableBiometric(authCipher)
            if (!ok) crypto.disableBiometric()
            refreshBiometric()
            onDone(ok)
        }
    }

    /** Fingerprint unlock for a vault with a YubiKey: quick unlock, starting with this session (no prompt needed to set up). */
    fun enableQuickUnlock(onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = crypto.enableQuickUnlock()
            refreshBiometric()
            onDone(ok)
        }
    }

    fun disableBiometric() {
        viewModelScope.launch {
            crypto.disableBiometric()
            refreshBiometric()
        }
    }

    // ---- YubiKey ---------------------------------------------------------------------

    /**
     * Protect the vault with the YubiKey in [slot] (adding or changing it). The key is asked
     * through [yubiKey]. Removing it goes through [startRemoval].
     */
    fun setYubiKey(slot: Int, onResult: (UiText, Boolean) -> Unit) {
        yubiKeyJob?.cancel()
        yubiKeyJob = viewModelScope.launch {
            _yubiKeyBusy.value = true
            val (message, ok) = try {
                crypto.setYubiKey(VaultCrypto.HardwareKey(slot, yubiKey.responder(slot)))
                uiText(R.string.settings_yubikey_added) to true
            } catch (e: kotlinx.coroutines.CancellationException) {
                _yubiKeyBusy.value = false
                throw e
            } catch (e: Exception) {
                e.userMessage(uiText(R.string.settings_yubikey_failed)) to false
            }
            yubiKey.reset()
            _yubiKeyBusy.value = false
            refreshBiometric()
            refreshKeyParts()
            onResult(message, ok)
        }
    }

    /** Stop waiting for the YubiKey. */
    fun cancelYubiKey() {
        yubiKeyJob?.cancel()
        yubiKeyJob = null
        _yubiKeyBusy.value = false
        _passwordChangeBusy.value = false
        yubiKey.reset()
    }

    // ---- Master password ------------------------------------------------------------

    /** Whether the open vault needs a YubiKey, so changing the password asks for it. */
    val usesYubiKey: Boolean get() = crypto.usesChallenge()

    private val _passwordChangeBusy = MutableStateFlow(false)
    val passwordChangeBusy: StateFlow<Boolean> = _passwordChangeBusy.asStateFlow()

    private val _passwordChangeResult = MutableStateFlow<VaultCrypto.PasswordChange?>(null)
    val passwordChangeResult: StateFlow<VaultCrypto.PasswordChange?> = _passwordChangeResult.asStateFlow()

    fun consumePasswordChangeResult() {
        _passwordChangeResult.value = null
    }

    /** Change the master password; a vault with a YubiKey asks the key through [yubiKey]. */
    fun changeMasterPassword(current: String, next: String) {
        if (_passwordChangeBusy.value) return
        yubiKeyJob?.cancel()
        lateinit var currentJob: kotlinx.coroutines.Job
        currentJob = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            _passwordChangeBusy.value = true
            _passwordChangeResult.value = null
            try {
                val slot = vault.value?.yubiKeySlot
                val result = crypto.changeMasterPassword(current.toCharArray(), next.toCharArray(), slot?.let(yubiKey::responder))
                yubiKey.reset()
                refreshBiometric()
                refreshKeyParts()
                _passwordChangeResult.value = result
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } finally {
                if (yubiKeyJob === currentJob) {
                    yubiKeyJob = null
                    _passwordChangeBusy.value = false
                }
            }
        }
        yubiKeyJob = currentJob
        currentJob.start()
    }
}
