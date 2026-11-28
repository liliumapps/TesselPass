package com.liliumapps.tesselpass.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liliumapps.tesselpass.data.AppLanguages
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.domain.AppSettings
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Lightweight ViewModel for [MinimalSettingsScreen] on the opening/locked page.
 * Loads only app-wide preferences, Pro state and language choices — no vault data.
 */
@HiltViewModel
class AppSettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val appLanguages: AppLanguages,
    private val proAccess: ProAccess,
) : ViewModel() {

    val isPro: StateFlow<Boolean> = proAccess.isPro
    val canTogglePro: Boolean get() = proAccess.canToggle
    fun setDebugPro(value: Boolean) = viewModelScope.launch { proAccess.setDebugPro(value) }

    val settings: StateFlow<AppSettings> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    private val _appLanguage = MutableStateFlow<String?>(null)
    val appLanguage: StateFlow<String?> = _appLanguage.asStateFlow()

    private val _availableLanguages = MutableStateFlow<List<String>>(emptyList())
    val availableLanguages: StateFlow<List<String>> = _availableLanguages.asStateFlow()

    val languageNeedsRecreate: Boolean get() = appLanguages.needsRecreate

    init {
        viewModelScope.launch {
            val (selected, available) = withContext(Dispatchers.IO) { appLanguages.selected() to appLanguages.available }
            _appLanguage.value = selected
            _availableLanguages.value = available
        }
    }

    fun setAppLanguage(tag: String?) {
        appLanguages.select(tag)
        _appLanguage.value = tag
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
}
