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
    /** Monotonic timestamp of the latest `Mode.UNLOCK` completion so an immediate follow-up `GET` doesn't double-prompt. */
    private var recentUnlockNs: Long = 0L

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
    fun markRecentCredentialUnlock(nowNs: Long = System.nanoTime()) {
        recentUnlockNs = nowNs
    }

    @Synchronized
    fun wasCredentialUnlockedRecently(nowNs: Long = System.nanoTime()): Boolean {
        val at = recentUnlockNs
        if (at == 0L) return false
        val elapsed = nowNs - at
        return elapsed in 0L..RECENT_UNLOCK_WINDOW_NS
    }

    @Synchronized
    fun clear() {
        pending.clear()
        recentUnlockNs = 0L
    }

    private companion object {
        const val RECENT_UNLOCK_WINDOW_NS = 20_000_000_000L // 20 seconds
    }
}
