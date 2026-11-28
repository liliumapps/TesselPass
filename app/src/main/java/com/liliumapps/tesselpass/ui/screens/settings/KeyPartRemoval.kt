package com.liliumapps.tesselpass.ui.screens.settings

import com.liliumapps.tesselpass.security.KeyPart
import com.liliumapps.tesselpass.security.PersonCheck
import com.liliumapps.tesselpass.security.VaultKeyParts

/**
 * Removing [part] of the vault's key, from Settings › Vault security. It starts only for a part
 * that can go ([VaultKeyParts.canRemove]) and removes nothing until the person passed one of
 * [checks], so someone holding an unlocked phone can't quietly weaken the vault.
 */
data class KeyPartRemoval(
    val part: KeyPart,
    /** The vault's parts before the removal. */
    val parts: VaultKeyParts,
    val checks: List<PersonCheck>,
    /** Fingerprint unlock is on now (the dialog says when removing turns it off). */
    val fingerprintOn: Boolean = false,
    val confirmed: Boolean = false,
    /** The check the person just failed (a wrong password or key file), for the dialog to say. */
    val failed: PersonCheck? = null,
    /** The vault is being re-keyed and saved. */
    val busy: Boolean = false,
) {
    /** What opens the vault afterwards. */
    val after: VaultKeyParts get() = parts.without(part)

    val turnsFingerprintOff: Boolean get() = fingerprintOn && parts.fingerprintTurnsOffWhenRemoving(part)

    /** The outcome of [check]; only a passed one lets the removal go ahead. */
    fun checked(check: PersonCheck, passed: Boolean): KeyPartRemoval {
        require(check in checks) { "$check isn't offered for this vault" }
        return if (passed) copy(confirmed = true, failed = null) else copy(confirmed = false, failed = check)
    }

    companion object {
        /** The removal of [part], or null when it can't be removed or the person can't be asked. */
        fun start(parts: VaultKeyParts, part: KeyPart, fingerprintAvailable: Boolean, fingerprintOn: Boolean = false): KeyPartRemoval? {
            if (!parts.canRemove(part)) return null
            val checks = parts.personChecks(fingerprintAvailable)
            if (checks.isEmpty()) return null
            return KeyPartRemoval(part, parts, checks, fingerprintOn)
        }
    }
}
