package com.liliumapps.tesselpass.ui

import android.net.Uri
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.AppSettings
import com.liliumapps.tesselpass.security.AppLockManager
import com.liliumapps.tesselpass.security.LockManager
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.screens.setup.SetupStep
import com.liliumapps.tesselpass.ui.userMessage
import javax.inject.Inject

/** Top-level app phases that drive the root navigation. */
enum class AppPhase { LOADING, RECOVERY, SETUP, LOCKED, UNLOCKED }

data class AppUiState(
    val phase: AppPhase = AppPhase.LOADING,
    val settings: AppSettings = AppSettings(),
    /** Setup was opened to add another vault, so it can be cancelled back to unlock. */
    val addingVault: Boolean = false,
    /** Unlocked, and the database is being read into memory. */
    val opening: Boolean = false,
    /** [AppPhase.RECOVERY] because the vault's file in a folder couldn't be reached: it can be found again. */
    val linkLost: Boolean = false,
    /** Current step within [AppPhase.SETUP], persisted across activity recreation and file pickers. */
    val setupStep: SetupStep? = null,
    /** File chosen in the system document picker for opening an existing vault. */
    val openFileUri: Uri? = null,
)

@HiltViewModel
class AppViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val crypto: VaultCrypto,
    private val settingsRepository: SettingsRepository,
    private val repository: VaultRepository,
    private val lockManager: LockManager,
    private val appLockManager: AppLockManager,
    private val transfer: com.liliumapps.tesselpass.transfer.CredentialTransfer,
    private val proAccess: ProAccess,
) : ViewModel() {

    val isPro: StateFlow<Boolean> = proAccess.isPro

    /** The selected vault's KDBX color (`#RRGGBB`), if any, for per-vault accent shift (Pro). */
    val activeVaultColor: StateFlow<String?> =
        crypto.activeVault.map { it?.color }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val addingVault = savedStateHandle.getStateFlow(KEY_ADDING_VAULT, false)
    private val setupStep = savedStateHandle.getStateFlow<String?>(KEY_SETUP_STEP, null)
    private val openFileUri = savedStateHandle.getStateFlow<Uri?>(KEY_OPEN_FILE_URI, null)

    /** Scoped ViewModelStore for all post-unlock NavHost ViewModels; survives rotation, cleared on lock. */
    private var unlockedStore: ViewModelStore? = null
    private val _unlockSession = MutableStateFlow(0L)
    val unlockSession: StateFlow<Long> = _unlockSession.asStateFlow()

    fun unlockedViewModelStoreOwner(parent: ViewModelStoreOwner?): ViewModelStoreOwner {
        val store = unlockedStore ?: ViewModelStore().also { unlockedStore = it }
        val factoryParent = parent as? HasDefaultViewModelProviderFactory
        return object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
            override val viewModelStore: ViewModelStore get() = store
            override val defaultViewModelProviderFactory: ViewModelProvider.Factory
                get() = factoryParent?.defaultViewModelProviderFactory ?: ViewModelProvider.NewInstanceFactory()
            override val defaultViewModelCreationExtras: CreationExtras
                get() = factoryParent?.defaultViewModelCreationExtras ?: CreationExtras.Empty
        }
    }

    fun clearUnlockedStore() {
        unlockedStore?.clear()
        unlockedStore = null
    }

    val uiState: StateFlow<AppUiState> =
        combine(
            combine(settingsRepository.settings, crypto.unlocked, crypto.status, repository.loaded, addingVault) { settings, unlocked, status, loaded, adding ->
                BaseState(settings, unlocked, status, loaded, adding)
            },
            setupStep,
            openFileUri,
        ) { base, stepName, fileUri ->
            val phase = when {
                base.status == null -> AppPhase.LOADING
                // Only show the vault once it has been read into memory, so the list doesn't flash empty.
                base.unlocked && base.loaded -> AppPhase.UNLOCKED
                base.unlocked -> AppPhase.LOADING
                base.status.recoveryRequired -> AppPhase.RECOVERY
                !base.status.initialized || base.adding -> AppPhase.SETUP
                else -> AppPhase.LOCKED
            }
            AppUiState(
                phase = phase,
                settings = base.settings,
                addingVault = base.adding && base.status?.initialized == true,
                opening = base.unlocked && !base.loaded,
                linkLost = base.status?.linkLost == true,
                setupStep = stepName?.let { runCatching { SetupStep.valueOf(it) }.getOrNull() },
                openFileUri = fileUri,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, AppUiState())

    private data class BaseState(
        val settings: AppSettings,
        val unlocked: Boolean,
        val status: VaultCrypto.Status?,
        val loaded: Boolean,
        val adding: Boolean,
    )

    init {
        // Leaving setup by unlocking a new vault ends "adding"; locking clears all post-unlock ViewModels.
        viewModelScope.launch {
            crypto.unlocked.collect { unlocked ->
                if (unlocked) {
                    _unlockSession.value += 1L
                    savedStateHandle[KEY_ADDING_VAULT] = false
                    savedStateHandle[KEY_SETUP_STEP] = null
                    savedStateHandle[KEY_OPEN_FILE_URI] = null
                } else {
                    clearUnlockedStore()
                }
            }
        }
        // Offer this vault to other password managers' import (labelled with its name).
        viewModelScope.launch {
            crypto.unlocked.collect { unlocked -> if (unlocked) transfer.refreshExport(crypto.activeVault.value?.name ?: "Tessel Pass") }
        }
        // Safeguard: if crypto is unlocked while the repository isn't loaded (e.g. unlocked from
        // another entry point or interrupted), finish loading or lock cleanly so the "Opening…"
        // cover can never hang indefinitely.
        viewModelScope.launch {
            combine(crypto.unlocked, repository.loaded) { unlocked, loaded -> unlocked && !loaded }
                .collect { needsLoad ->
                    if (!needsLoad) return@collect
                    kotlinx.coroutines.delay(1_500)
                    if (crypto.isUnlocked && !repository.loaded.value) {
                        runCatching { repository.loadIntoMemory() }.onFailure { lockManager.lockNow() }
                    }
                }
        }
    }

    /** For the loader: which vault is being opened. */
    val activeVaultName: StateFlow<String?> =
        crypto.activeVault.map { it?.name }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun addVault() {
        if (proAccess.has(com.liliumapps.tesselpass.domain.ProFeature.HIGHER_LIMITS) || crypto.vaults.value.size < com.liliumapps.tesselpass.domain.Limits.Free.vaults) {
            savedStateHandle[KEY_SETUP_STEP] = SetupStep.WELCOME.name
            savedStateHandle[KEY_OPEN_FILE_URI] = null
            savedStateHandle[KEY_ADDING_VAULT] = true
        }
    }

    fun cancelAddVault() {
        savedStateHandle[KEY_ADDING_VAULT] = false
        savedStateHandle[KEY_SETUP_STEP] = null
        savedStateHandle[KEY_OPEN_FILE_URI] = null
    }

    fun setSetupStep(step: SetupStep) {
        savedStateHandle[KEY_SETUP_STEP] = step.name
        if (step != SetupStep.OPEN) savedStateHandle[KEY_OPEN_FILE_URI] = null
    }

    fun onOpenVaultFilePicked(uri: Uri?) {
        if (uri != null) {
            savedStateHandle[KEY_OPEN_FILE_URI] = uri
            savedStateHandle[KEY_SETUP_STEP] = SetupStep.OPEN.name
            if (crypto.status.value?.initialized == true) {
                savedStateHandle[KEY_ADDING_VAULT] = true
            }
        } else if (openFileUri.value == null) {
            savedStateHandle[KEY_SETUP_STEP] = SetupStep.WELCOME.name
        }
    }

    private val _vaultLimitNotice = kotlinx.coroutines.flow.MutableStateFlow(false)
    val vaultLimitNotice: StateFlow<Boolean> = _vaultLimitNotice

    fun dismissVaultLimitNotice() { _vaultLimitNotice.value = false }

    /** Handle a `.kdbx` file opened via ACTION_VIEW or shared via ACTION_SEND. */
    fun handleExternalFile(uri: Uri) {
        viewModelScope.launch {
            // Wait until the vault list has loaded from DataStore on cold start so existing vaults
            // are recognized and free vault limits cannot be bypassed.
            crypto.status.first { it != null }
            val existing = crypto.vaults.value.firstOrNull { it.documentUri == uri.toString() }
            if (existing != null) {
                if (crypto.isUnlocked && crypto.activeVault.value?.id == existing.id) return@launch
                if (crypto.isUnlocked) lockManager.lockNow()
                crypto.selectVault(existing.id)
                cancelAddVault()
                return@launch
            }
            val canAdd = proAccess.has(com.liliumapps.tesselpass.domain.ProFeature.HIGHER_LIMITS) ||
                crypto.vaults.value.size < com.liliumapps.tesselpass.domain.Limits.Free.vaults
            if (!canAdd) {
                _vaultLimitNotice.value = true
                return@launch
            }
            if (crypto.isUnlocked) lockManager.lockNow()
            savedStateHandle[KEY_OPEN_FILE_URI] = uri
            savedStateHandle[KEY_SETUP_STEP] = SetupStep.OPEN.name
            savedStateHandle[KEY_ADDING_VAULT] = true
        }
    }

    companion object {
        private const val KEY_ADDING_VAULT = "adding_vault"
        private const val KEY_SETUP_STEP = "setup_step"
        private const val KEY_OPEN_FILE_URI = "open_file_uri"
    }

    /** "How Tessel Pass works" was finished or skipped: it doesn't open setup again. */
    fun completeOnboarding() {
        viewModelScope.launch { settingsRepository.setOnboardingComplete(true) }
    }

    fun lockNow() {
        lockManager.lockNow()
    }

    /** "Close the app when locked": closing ends a YubiKey vault's quick-unlock session too. */
    fun endQuickUnlock() = crypto.endQuickUnlock()

    /** Point the vault at its file again after the link was lost; [onError] gets what went wrong. */
    fun relinkVault(uri: android.net.Uri, onError: (com.liliumapps.tesselpass.ui.UiText) -> Unit) {
        viewModelScope.launch {
            runCatching { crypto.relinkVault(uri) }.onFailure {
                onError(it.userMessage(com.liliumapps.tesselpass.ui.uiText(R.string.vault_relink_failed)))
            }
        }
    }

    /** The open vault is KDBX 3.1 and becomes KDBX 4 when saved; tell the person once. */
    val formatNotice: StateFlow<Boolean> = crypto.formatNotice

    fun dismissFormatNotice() = crypto.dismissFormatNotice()

    /** Back to the unlock screen to try the file again. */
    fun retryVaultFile() = crypto.retryVaultFile()

    /** Remove the selected vault after it couldn't be opened; others stay. */
    fun resetDamagedVault() {
        viewModelScope.launch {
            crypto.lock()
            appLockManager.eraseVault()
        }
    }

    override fun onCleared() {
        clearUnlockedStore()
    }
}
