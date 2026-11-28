package com.liliumapps.tesselpass.credentials

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android 15's single-tap prompt for a "Save to Tessel Pass" entry while the vault is locked.
 *
 * The prompt authorises one Keystore operation, identified by the cipher handed to it, so the
 * same [Cipher] object has to be used to unwrap the vault key afterwards. The service prepares it
 * when building the entry and parks it here, in memory, under a random token that the entry's
 * PendingIntent carries; the activity takes it back once the prompt succeeded. A cipher only
 * decrypts the biometric-wrapped key and holds no secret itself.
 */
@Singleton
class SingleTapUnlock @Inject constructor() {
    private val pending = mutableMapOf<String, Cipher>()
    private val random = SecureRandom()

    @Synchronized
    fun park(cipher: Cipher): String {
        // Only the latest few requests can still be picked.
        if (pending.size >= 4) pending.remove(pending.keys.first())
        val token = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        pending[token] = cipher
        return token
    }

    @Synchronized
    fun take(token: String?): Cipher? = token?.let(pending::remove)

    @Synchronized
    fun clear() = pending.clear()
}
