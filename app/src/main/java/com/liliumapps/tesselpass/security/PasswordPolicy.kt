package com.liliumapps.tesselpass.security

/**
 * Shared policy for secrets that protect offline-encrypted data.
 *
 * A vault can be created with at least [MIN_LENGTH] characters so users aren't blocked from
 * setting up a database, while [isStrong] checks the recommended bar ([RECOMMENDED_LENGTH]+
 * characters and at least [PasswordStrength.MIN_VAULT_BITS] estimated bits) so the UI can warn
 * when a password is weak — especially when the vault file is stored in external storage.
 */
object PasswordPolicy {
    const val MIN_LENGTH = 6
    const val RECOMMENDED_LENGTH = 12
    const val MAX_LENGTH = 256

    /** Minimum required to create or re-key a database. */
    fun isAcceptable(password: String): Boolean =
        password.length in MIN_LENGTH..MAX_LENGTH

    /** Recommended strength for offline-encrypted vaults; below this, show a warning. */
    fun isStrong(password: String): Boolean =
        password.length in RECOMMENDED_LENGTH..MAX_LENGTH &&
            PasswordStrength.evaluate(password).entropyBits >= PasswordStrength.MIN_VAULT_BITS
}
