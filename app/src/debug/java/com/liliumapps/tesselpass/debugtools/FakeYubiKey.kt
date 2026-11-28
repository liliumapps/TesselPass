package com.liliumapps.tesselpass.debugtools

import android.content.Context
import androidx.core.content.edit
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Debug builds only: a software stand-in for a YubiKey's HMAC-SHA1 challenge-response slots, so
 * the NFC path can be tested from a second phone. The secrets are test data in plain app storage;
 * never use one for a real vault.
 */
object FakeYubiKey {
    private const val PREFS = "debug_fake_yubikey"
    private const val SECRET_BYTES = 20

    /** One slot's settings. [variableInput] mirrors the YubiKey option "HMAC-SHA1 variable input". */
    data class Slot(val secretHex: String, val variableInput: Boolean)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean("enabled", false)

    fun setEnabled(context: Context, value: Boolean) = prefs(context).edit { putBoolean("enabled", value) }

    fun slot(context: Context, number: Int): Slot = prefs(context).let { p ->
        Slot(p.getString("slot${number}_secret", null) ?: "", p.getBoolean("slot${number}_variable", true))
    }

    fun setSlot(context: Context, number: Int, slot: Slot) = prefs(context).edit {
        putString("slot${number}_secret", slot.secretHex.lowercase().filter { it in "0123456789abcdef" })
        putBoolean("slot${number}_variable", slot.variableInput)
    }

    fun randomSecretHex(): String = ByteArray(SECRET_BYTES).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }

    /** Number of challenge-response replies sent since the emulator started (shown on its screen). */
    @Volatile var answered: Int = 0

    /**
     * The 20-byte HMAC-SHA1 response a YubiKey configured with [slot] gives to [challenge]. In
     * variable-input mode the key ignores trailing bytes equal to the last one (KeePassXC pads its
     * challenge that way).
     */
    fun respond(slot: Slot, challenge: ByteArray): ByteArray? {
        val secret = hexToBytes(slot.secretHex) ?: return null
        if (secret.isEmpty()) return null
        var length = challenge.size
        if (slot.variableInput && length > 0) {
            val last = challenge[length - 1]
            while (length > 0 && challenge[length - 1] == last) length--
        }
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret, "HmacSHA1"))
        mac.update(challenge, 0, length)
        return mac.doFinal()
    }

    fun hexToBytes(hex: String): ByteArray? {
        val clean = hex.filter { !it.isWhitespace() }
        if (clean.length % 2 != 0 || clean.any { it.lowercaseChar() !in "0123456789abcdef" }) return null
        return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
