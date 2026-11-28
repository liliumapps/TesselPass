package com.liliumapps.tesselpass.ui.screens.auth

/**
 * The parts besides the password that the next unlock of the selected vault uses, as the unlock
 * screen shows them in the card under the password: only what this vault is set up with. A
 * password-only vault has none, and its screen shows just the password and "Unlock options".
 */
data class UnlockParts(
    /** The key file used for this unlock, or null for none. */
    val keyFileName: String? = null,
    /** The YubiKey slot asked, or null for no YubiKey. */
    val yubiKeySlot: Int? = null,
) {
    /** Nothing to show besides the password. */
    val isEmpty: Boolean get() = keyFileName == null && yubiKeySlot == null

    /** A key file, a YubiKey or both can stand in for an empty password (as in KeePassXC). */
    fun canUnlock(password: String): Boolean = password.isNotEmpty() || !isEmpty

    companion object {
        /**
         * What the next unlock uses: [pickedKeyFile] (picked for this unlock) before the vault's
         * [rememberedKeyFile], neither with [withoutKeyFile] (Unlock options › No key file); and
         * the YubiKey slot remembered for the vault.
         */
        fun of(yubiKeySlot: Int?, rememberedKeyFile: String?, pickedKeyFile: String? = null, withoutKeyFile: Boolean = false): UnlockParts =
            UnlockParts(
                keyFileName = pickedKeyFile ?: rememberedKeyFile.takeUnless { withoutKeyFile },
                yubiKeySlot = yubiKeySlot,
            )
    }
}
