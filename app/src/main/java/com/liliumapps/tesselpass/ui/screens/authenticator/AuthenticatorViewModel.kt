package com.liliumapps.tesselpass.ui.screens.authenticator

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.ui.ActionErrors
import com.liliumapps.tesselpass.util.SecureClipboard
import javax.inject.Inject

import kotlinx.coroutines.launch

@HiltViewModel
class AuthenticatorViewModel @Inject constructor(
    private val repository: VaultRepository,
    settingsRepository: SettingsRepository,
    private val clipboard: SecureClipboard,
) : ViewModel() {

    val totpItems: StateFlow<List<VaultItem>> =
        repository.items
            .map { items -> items.filter { !it.deleted && it.hasTotp }.sortedBy { it.title.lowercase() } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val clipboardSeconds: StateFlow<Int> =
        settingsRepository.settings
            .map { it.clipboardClearSeconds }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 30)

    /** Failed changes, for the screen to show. */
    val errors = ActionErrors()

    val readOnly: StateFlow<Boolean> = repository.readOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), repository.isReadOnly)

    /** Copy [item]'s code; a counter-based one works once, so the item moves on to the next. */
    fun copyCode(item: VaultItem, code: String) {
        clipboard.copy(code, sensitive = true, clearAfterSeconds = clipboardSeconds.value)
        if (item.isHotp) advanceHotp(item.id)
    }

    fun advanceHotp(itemId: String) {
        if (repository.isReadOnly) return
        viewModelScope.launch { errors.guard { repository.advanceHotp(itemId, System.currentTimeMillis()) } }
    }
}
