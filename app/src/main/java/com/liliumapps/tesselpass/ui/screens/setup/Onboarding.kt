package com.liliumapps.tesselpass.ui.screens.setup

import androidx.annotation.StringRes
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.security.VaultKeyParts
import com.liliumapps.tesselpass.ui.design.IntroArt

/** The "How Tessel Pass works" cards, in order: a picture, a title and a sentence or two each. */
enum class IntroCard(val art: IntroArt, @param:StringRes val title: Int, @param:StringRes val body: Int) {
    SAFE(IntroArt.SAFE, R.string.intro_safe_title, R.string.intro_safe_body),
    PASSWORD(IntroArt.PASSWORD, R.string.intro_password_title, R.string.intro_password_body),
    OFFLINE(IntroArt.OFFLINE, R.string.intro_offline_title, R.string.intro_offline_body),
    AUTOFILL(IntroArt.AUTOFILL, R.string.intro_autofill_title, R.string.intro_autofill_body),
    ;

    companion object {
        /** Whether card [page] is the last one, where Next becomes "Get started" (or Done). */
        fun isLast(page: Int): Boolean = page >= entries.lastIndex
    }
}

/** When setup opens with the intro: on a fresh install only, once, and never when adding another vault. */
object Onboarding {
    /** [onboardingComplete] is remembered in settings once the intro was finished or skipped. */
    fun startsWithIntro(onboardingComplete: Boolean, addingVault: Boolean): Boolean = !onboardingComplete && !addingVault
}

/**
 * The new-vault screen's "Extra protection" tile: a key file and a YubiKey beside the master
 * password. It starts closed (most people only need the password) unless something in it is
 * already chosen, so a choice is never hidden. Closed, it says what's chosen in one line.
 */
data class ExtraProtection(
    /** The chosen key file's name, or null for none. */
    val keyFileName: String? = null,
    /** The chosen YubiKey slot, or null for no YubiKey. */
    val yubiKeySlot: Int? = null,
) {
    val keyFile: Boolean get() = keyFileName != null
    val yubiKey: Boolean get() = yubiKeySlot != null
    val isEmpty: Boolean get() = !keyFile && !yubiKey

    /** Opened when the screen comes back with something already chosen; otherwise the person opens it. */
    val startsOpen: Boolean get() = !isEmpty

    /** The new vault's key with these extras: always the master password, then what's chosen. */
    val keyParts: VaultKeyParts get() = VaultKeyParts(password = true, keyFile = keyFile, yubiKey = yubiKey)

    /**
     * The closed tile's line, "Key file: none · YubiKey: slot 2": the key file's half from
     * [keyFileText] (given its name or null), the YubiKey's from [yubiKeyText] (given the slot or null).
     */
    inline fun summary(keyFileText: (String?) -> String, yubiKeyText: (Int?) -> String): String =
        listOf(keyFileText(keyFileName), yubiKeyText(yubiKeySlot)).joinToString(SUMMARY_SEPARATOR)

    companion object {
        const val SUMMARY_SEPARATOR = " · "
    }
}
