package com.liliumapps.tesselpass.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
)

@HiltViewModel
class AppViewModel @Inject constructor(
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

    private val addingVault = MutableStateFlow(false)

    val uiState: StateFlow<AppUiState> =
        combine(
            settingsRepository.settings,
            crypto.unlocked,
            crypto.status,
            repository.loaded,
            addingVault,
        ) { settings, unlocked, status, loaded, adding ->
            val phase = when {
                status == null -> AppPhase.LOADING
                // Only show the vault once it has been read into memory, so the list doesn't flash empty.
                unlocked && loaded -> AppPhase.UNLOCKED
                unlocked -> AppPhase.LOADING
                status.recoveryRequired -> AppPhase.RECOVERY
                !status.initialized || adding -> AppPhase.SETUP
                else -> AppPhase.LOCKED
            }
            AppUiState(
                phase = phase,
                settings = settings,
                addingVault = adding && status?.initialized == true,
                opening = unlocked && !loaded,
                linkLost = status?.linkLost == true,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppUiState())

    init {
        // Leaving setup by unlocking a new vault ends "adding".
        viewModelScope.launch { crypto.unlocked.collect { if (it) addingVault.value = false } }
        // Offer this vault to other password managers' import (labelled with its name).
        viewModelScope.launch {
            crypto.unlocked.collect { unlocked -> if (unlocked) transfer.refreshExport(crypto.activeVault.value?.name ?: "Tessel Pass") }
        }
    }

    /** For the loader: which vault is being opened. */
    val activeVaultName: StateFlow<String?> =
        crypto.activeVault.map { it?.name }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun addVault() {
        if (proAccess.has(com.liliumapps.tesselpass.domain.ProFeature.HIGHER_LIMITS) || crypto.vaults.value.size < com.liliumapps.tesselpass.domain.Limits.Free.vaults) {
            addingVault.value = true
        }
    }

    fun cancelAddVault() { addingVault.value = false }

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
}
