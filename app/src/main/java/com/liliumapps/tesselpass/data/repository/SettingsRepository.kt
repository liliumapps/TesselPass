package com.liliumapps.tesselpass.data.repository

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import com.liliumapps.tesselpass.domain.AppSettings
import com.liliumapps.tesselpass.domain.QuickUnlockMode
import com.liliumapps.tesselpass.domain.SortOrder
import com.liliumapps.tesselpass.domain.VaultView
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.ui.theme.AccentPalette
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore by preferencesDataStore(
    name = "tesselpass_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    internal val appContext: Context get() = context
    internal val unlockerInstalled: MutableStateFlow<Boolean> = MutableStateFlow(ProUnlocker.isInstalledAndVerified(context))

    internal fun refreshUnlocker() {
        unlockerInstalled.value = ProUnlocker.isInstalledAndVerified(context)
    }
    private object Keys {
        val THEME = stringPreferencesKey("theme_mode")
        val ACCENT = stringPreferencesKey("accent")
        val AMOLED = booleanPreferencesKey("amoled")
        val SIDE_FOLDER_RAIL = booleanPreferencesKey("side_folder_rail")
        val BIOMETRIC = booleanPreferencesKey("biometric_enabled")
        val QUICK_UNLOCK_MODE = stringPreferencesKey("quick_unlock_mode")
        val QUICK_UNLOCK_LENGTH = intPreferencesKey("quick_unlock_length")
        val AUTO_LOCK = intPreferencesKey("auto_lock_seconds")
        val LOCK_SCREEN_OFF = booleanPreferencesKey("lock_on_screen_off")
        val CLOSE_ON_LOCK = booleanPreferencesKey("close_on_lock")
        val CLIPBOARD = intPreferencesKey("clipboard_clear_seconds")
        val ERASE_AFTER = intPreferencesKey("erase_after_failed_attempts")
        val SCREENSHOT = booleanPreferencesKey("screenshot_blocking")
        val CONCEAL = booleanPreferencesKey("conceal_secrets")
        val SORT = stringPreferencesKey("sort_order")
        val VAULT_VIEW = stringPreferencesKey("vault_view")
        val AF_SAVE = booleanPreferencesKey("autofill_offer_save")
        val AF_INLINE = booleanPreferencesKey("autofill_inline")
        val AF_OTP = booleanPreferencesKey("autofill_otp")
        val AF_CARDS = booleanPreferencesKey("autofill_cards")
        val AF_WEBVIEWS = booleanPreferencesKey("autofill_webviews")
        val AF_COPY_OTP = booleanPreferencesKey("autofill_copy_otp")
        val AF_BLOCKED = stringSetPreferencesKey("autofill_blocked")
        val TRANSFER_EXPORT = booleanPreferencesKey("transfer_export_enabled")
        val TRANSFER_EXPORT_ID = stringPreferencesKey("transfer_export_id")
        val ONBOARDING = booleanPreferencesKey("onboarding_complete")
        val DEBUG_PRO = booleanPreferencesKey("debug_pro")
    }

    val settings: Flow<AppSettings> = combine(context.settingsDataStore.data, unlockerInstalled) { p, unlocked ->
        val accent = AccentPalette.fromName(p[Keys.ACCENT])
        // One default for the developer switch, shared by the Pro check below and `debugPro`.
        val debugPro = p[Keys.DEBUG_PRO] ?: true
        val pro = ProAccess.isPro(debugPro, unlocked)
        AppSettings(
            themeMode = runCatching { ThemeMode.valueOf(p[Keys.THEME] ?: "SYSTEM") }.getOrDefault(ThemeMode.SYSTEM),
            accent = accent.shownWith(pro),
            chosenAccent = accent,
            amoled = p[Keys.AMOLED] ?: false,
            sideFolderRail = (p[Keys.SIDE_FOLDER_RAIL] ?: false) && pro,
            biometricEnabled = p[Keys.BIOMETRIC] ?: false,
            quickUnlockMode = runCatching { QuickUnlockMode.valueOf(p[Keys.QUICK_UNLOCK_MODE] ?: "OFF") }.getOrDefault(QuickUnlockMode.OFF),
            quickUnlockLength = (p[Keys.QUICK_UNLOCK_LENGTH] ?: 4).coerceIn(3, 6),
            autoLockSeconds = p[Keys.AUTO_LOCK] ?: 60,
            lockOnScreenOff = p[Keys.LOCK_SCREEN_OFF] ?: true,
            closeOnLock = p[Keys.CLOSE_ON_LOCK] ?: false,
            clipboardClearSeconds = p[Keys.CLIPBOARD] ?: 30,
            eraseAfterFailedAttempts = p[Keys.ERASE_AFTER] ?: 0,
            screenshotBlocking = p[Keys.SCREENSHOT] ?: true,
            concealSecrets = p[Keys.CONCEAL] ?: true,
            sortOrder = runCatching { SortOrder.valueOf(p[Keys.SORT] ?: "TITLE_ASC") }.getOrDefault(SortOrder.TITLE_ASC),
            onboardingComplete = p[Keys.ONBOARDING] ?: false,
            vaultView = runCatching { VaultView.valueOf(p[Keys.VAULT_VIEW] ?: "LIST") }.getOrDefault(VaultView.LIST),
            autofillOfferSave = p[Keys.AF_SAVE] ?: true,
            autofillInline = p[Keys.AF_INLINE] ?: true,
            autofillOtp = p[Keys.AF_OTP] ?: true,
            autofillCards = p[Keys.AF_CARDS] ?: true,
            autofillWebViews = p[Keys.AF_WEBVIEWS] ?: true,
            autofillCopyOtp = p[Keys.AF_COPY_OTP] ?: true,
            autofillBlocked = p[Keys.AF_BLOCKED].orEmpty(),
            transferExportEnabled = p[Keys.TRANSFER_EXPORT] ?: true,
            transferExportId = p[Keys.TRANSFER_EXPORT_ID].orEmpty(),
            debugPro = debugPro,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) = edit { it[Keys.THEME] = mode.name }
    suspend fun setAccent(accent: AccentPalette) = edit { it[Keys.ACCENT] = accent.name }
    suspend fun setAmoled(value: Boolean) = edit { it[Keys.AMOLED] = value }
    suspend fun setSideFolderRail(value: Boolean) = edit { it[Keys.SIDE_FOLDER_RAIL] = value }
    suspend fun setBiometricEnabled(value: Boolean) = edit { it[Keys.BIOMETRIC] = value }
    suspend fun setQuickUnlockMode(mode: QuickUnlockMode) = edit { it[Keys.QUICK_UNLOCK_MODE] = mode.name }
    suspend fun setQuickUnlockLength(length: Int) = edit { it[Keys.QUICK_UNLOCK_LENGTH] = length.coerceIn(3, 6) }
    suspend fun setAutoLockSeconds(value: Int) = edit { it[Keys.AUTO_LOCK] = value }
    suspend fun setLockOnScreenOff(value: Boolean) = edit { it[Keys.LOCK_SCREEN_OFF] = value }
    suspend fun setCloseOnLock(value: Boolean) = edit { it[Keys.CLOSE_ON_LOCK] = value }
    suspend fun setClipboardClearSeconds(value: Int) = edit { it[Keys.CLIPBOARD] = value }
    suspend fun setEraseAfterFailedAttempts(value: Int) = edit { it[Keys.ERASE_AFTER] = value }
    suspend fun setScreenshotBlocking(value: Boolean) = edit { it[Keys.SCREENSHOT] = value }
    suspend fun setConcealSecrets(value: Boolean) = edit { it[Keys.CONCEAL] = value }
    suspend fun setSortOrder(order: SortOrder) = edit { it[Keys.SORT] = order.name }
    suspend fun setAutofillOfferSave(value: Boolean) = edit { it[Keys.AF_SAVE] = value }
    suspend fun setAutofillInline(value: Boolean) = edit { it[Keys.AF_INLINE] = value }
    suspend fun setAutofillOtp(value: Boolean) = edit { it[Keys.AF_OTP] = value }
    suspend fun setAutofillCards(value: Boolean) = edit { it[Keys.AF_CARDS] = value }
    suspend fun setAutofillWebViews(value: Boolean) = edit { it[Keys.AF_WEBVIEWS] = value }
    suspend fun setAutofillCopyOtp(value: Boolean) = edit { it[Keys.AF_COPY_OTP] = value }
    suspend fun setTransferExportEnabled(value: Boolean) = edit { it[Keys.TRANSFER_EXPORT] = value }
    suspend fun setTransferExportId(value: String) = edit { it[Keys.TRANSFER_EXPORT_ID] = value }
    suspend fun blockAutofill(target: String) = edit { it[Keys.AF_BLOCKED] = it[Keys.AF_BLOCKED].orEmpty() + target }
    suspend fun unblockAutofill(target: String) = edit { it[Keys.AF_BLOCKED] = it[Keys.AF_BLOCKED].orEmpty() - target }
    suspend fun setVaultView(view: VaultView) = edit { it[Keys.VAULT_VIEW] = view.name }
    suspend fun setOnboardingComplete(value: Boolean) = edit { it[Keys.ONBOARDING] = value }
    suspend fun setDebugPro(value: Boolean) = edit { it[Keys.DEBUG_PRO] = value }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.settingsDataStore.edit(block)
    }
}
