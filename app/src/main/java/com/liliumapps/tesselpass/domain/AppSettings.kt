package com.liliumapps.tesselpass.domain

import com.liliumapps.tesselpass.ui.theme.AccentPalette

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Sort orders offered in the vault list. */
enum class SortOrder(val label: String) {
    TITLE_ASC("Title (A–Z)"),
    TITLE_DESC("Title (Z–A)"),
    RECENT("Recently updated"),
    CREATED("Newest first"),
    TYPE("By type"),
}

/** How the vault's "All" tab lays items out. */
enum class VaultView { LIST, FOLDERS }

/** Non-biometric memory-only quick unlock after locking. */
enum class QuickUnlockMode { OFF, PIN, LAST_CHARS }

/**
 * User preferences persisted in DataStore (safe to read while the vault is locked, since
 * none of it is secret).
 */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** The accent shown: [chosenAccent], or the default while a Pro accent is chosen without Pro. */
    val accent: AccentPalette = AccentPalette.Lilium,
    /** The accent picked in Settings, remembered even while it can't be shown. */
    val chosenAccent: AccentPalette = accent,
    val amoled: Boolean = false,
    /** Pro: show full-height left-side notebook folder tabs instead of top horizontal tabs. */
    val sideFolderRail: Boolean = false,
    val biometricEnabled: Boolean = false,
    val quickUnlockMode: QuickUnlockMode = QuickUnlockMode.OFF,
    val quickUnlockLength: Int = 4,
    val autoLockSeconds: Int = 60,          // lock after N seconds in background
    val lockOnScreenOff: Boolean = true,
    val closeOnLock: Boolean = false,       // the Lock button also closes the app
    val clipboardClearSeconds: Int = 30,    // 0 = never
    val eraseAfterFailedAttempts: Int = 0,  // 0 = disabled; erase vault after N failed unlocks
    val screenshotBlocking: Boolean = true,
    val concealSecrets: Boolean = true,     // mask secrets by default in detail view
    val sortOrder: SortOrder = SortOrder.TITLE_ASC,
    val onboardingComplete: Boolean = false,
    val vaultView: VaultView = VaultView.LIST,
    // Autofill
    val autofillOfferSave: Boolean = true,      // offer "Save to Tessel Pass" after signing in
    val autofillInline: Boolean = true,         // suggestions in the keyboard (Android 11+)
    val autofillOtp: Boolean = true,            // fill one-time codes into code fields
    val autofillCards: Boolean = true,          // fill payment cards into card forms
    val autofillWebViews: Boolean = true,       // fill web pages shown inside other apps (matched by the app)
    val autofillCopyOtp: Boolean = true,        // copy a login's one-time code after filling it
    /** App IDs and website hosts where Tessel Pass never offers to fill or save. */
    /** Let other password managers on this phone import from Tessel Pass (after unlock and confirm). */
    val transferExportEnabled: Boolean = true,
    /** The random secret Tessel Pass registered for credential transfer; export requests must match it. */
    val transferExportId: String = "",
    val autofillBlocked: Set<String> = emptySet(),
    /** Debug-key builds only: the developer switch for Tessel Pass Pro, on unless turned off (see ProAccess). */
    val debugPro: Boolean = true,
)
