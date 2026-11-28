package com.liliumapps.tesselpass.security

/**
 * Shared policy for secrets that protect offline-encrypted data. These passwords face offline
 * guessing if a vault or backup is copied, so short UI-only minimums are not sufficient: the
 * zxcvbn estimate must reach [PasswordStrength.MIN_VAULT_BITS], which the slow Argon2id key
 * derivation makes expensive to search while keeping the password memorable.
 */
object PasswordPolicy {
    const val MIN_LENGTH = 12
    const val MAX_LENGTH = 256

    fun isAcceptable(password: String): Boolean =
        password.length in MIN_LENGTH..MAX_LENGTH &&
            PasswordStrength.evaluate(password).entropyBits >= PasswordStrength.MIN_VAULT_BITS
}
