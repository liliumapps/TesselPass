package com.liliumapps.tesselpass.security

/** One part of a vault's KeePass composite key. */
enum class KeyPart { PASSWORD, KEY_FILE, YUBIKEY }

/** How the person proves it's them before a part of the vault's key is removed. */
enum class PersonCheck { PASSWORD, KEY_FILE, FINGERPRINT }

/**
 * Which parts make up the open vault's composite key (see [VaultCrypto.keyParts]). KeePass needs at
 * least one; a vault may have no password only if it keeps a key file or a YubiKey (a database
 * made in KeePassXC). The rules follow what [VaultCrypto] supports, and add no new combinations.
 */
data class VaultKeyParts(val password: Boolean, val keyFile: Boolean, val yubiKey: Boolean) {

    /** The parts, in the order KeePass combines them. */
    val parts: List<KeyPart>
        get() = buildList {
            if (password) add(KeyPart.PASSWORD)
            if (keyFile) add(KeyPart.KEY_FILE)
            if (yubiKey) add(KeyPart.YUBIKEY)
        }

    fun has(part: KeyPart): Boolean = when (part) {
        KeyPart.PASSWORD -> password
        KeyPart.KEY_FILE -> keyFile
        KeyPart.YUBIKEY -> yubiKey
    }

    fun without(part: KeyPart): VaultKeyParts = when (part) {
        KeyPart.PASSWORD -> copy(password = false)
        KeyPart.KEY_FILE -> copy(keyFile = false)
        KeyPart.YUBIKEY -> copy(yubiKey = false)
    }

    /** A key file is added, changed or removed around the password ([VaultCrypto.setKeyFile] needs one). */
    val canChangeKeyFile: Boolean get() = password

    /**
     * Whether [part] can be removed. Never the last part. The master password can be changed but
     * not removed; the key file only while there is a password; the YubiKey while a password or a
     * key file stays.
     */
    fun canRemove(part: KeyPart): Boolean {
        if (!has(part) || without(part).parts.isEmpty()) return false
        return when (part) {
            KeyPart.PASSWORD -> false
            KeyPart.KEY_FILE -> canChangeKeyFile
            KeyPart.YUBIKEY -> true
        }
    }

    /**
     * Whether removing [part] turns fingerprint unlock off (when it's on). A vault that keeps its
     * YubiKey keeps quick unlock on; otherwise the wrapped key no longer matches (as [VaultCrypto]
     * does for every key change).
     */
    fun fingerprintTurnsOffWhenRemoving(part: KeyPart): Boolean = part == KeyPart.YUBIKEY || !yubiKey

    /**
     * How the person can confirm it's them before a part is removed: the master password, or the
     * key file for a vault without one; and a fresh fingerprint when the phone has one set up. The
     * YubiKey itself isn't asked.
     */
    fun personChecks(fingerprintAvailable: Boolean): List<PersonCheck> = buildList {
        if (password) add(PersonCheck.PASSWORD) else if (keyFile) add(PersonCheck.KEY_FILE)
        if (fingerprintAvailable) add(PersonCheck.FINGERPRINT)
    }

    companion object {
        /** The summary line's list ("password + key file + YubiKey") from the parts' [names], in key order. */
        fun summary(names: List<String>): String = names.joinToString(" + ")
    }
}
