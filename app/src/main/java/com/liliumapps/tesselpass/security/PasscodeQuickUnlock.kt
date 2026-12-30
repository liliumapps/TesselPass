package com.liliumapps.tesselpass.security

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Non-biometric, memory-only quick unlock session (session PIN or last N characters of the master
 * password).
 *
 * Seals the open vault's [KeyMaterial] (password key, optional key-file key, and optional YubiKey
 * challenge result) in RAM using AES-256-GCM with a key derived via PBKDF2-HMAC-SHA256 from the
 * quick passcode. Nothing is ever written to disk or DataStore, so the session ends automatically
 * when the process exits, when another vault is selected, when the vault's key changes, when
 * turned off, or after [MAX_ATTEMPTS] failed tries (which immediately zeroes the sealed bytes and
 * forces a full master-password unlock).
 */
class PasscodeQuickUnlock(
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val random: SecureRandom = SecureRandom(),
) {
    enum class Kind { PIN, LAST_CHARS }

    enum class End { VAULT_SWITCHED, VAULT_REMOVED, APP_CLOSED, KEY_CHANGED, TURNED_OFF, TOO_MANY_FAILURES }

    data class SessionInfo(
        val kind: Kind,
        val length: Int,
    )

    sealed interface UnsealResult {
        data class Success(val material: ByteArray, val seedDigest: ByteArray?) : UnsealResult
        data class WrongPasscode(val attemptsRemaining: Int) : UnsealResult
        data object Exhausted : UnsealResult
        data object Unavailable : UnsealResult
    }

    private class Entry(
        val vaultId: String,
        val kind: Kind,
        val length: Int,
        val salt: ByteArray,
        val iv: ByteArray,
        val ciphertext: ByteArray,
        val seedDigest: ByteArray?,
        var failedAttempts: Int = 0,
    )

    private val lock = Any()
    private var entry: Entry? = null

    @Volatile
    var lastEnd: End? = null
        private set

    /**
     * Seal [material] for [vaultId] under [passcode]. The caller should zero [passcode] and
     * [material] after calling this method.
     */
    fun start(
        vaultId: String,
        kind: Kind,
        passcode: CharArray,
        material: ByteArray,
        seedDigest: ByteArray?,
    ): Boolean {
        if (passcode.isEmpty() || material.isEmpty()) return false
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val passcodeBytes = charsToUtf8(passcode)
        var derivedKey: ByteArray? = null
        return try {
            derivedKey = Pbkdf2.hmacSha256(passcodeBytes, salt, iterations, KEY_BYTES)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derivedKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad(vaultId))
            val ciphertext = cipher.doFinal(material)
            synchronized(lock) {
                drop()
                entry = Entry(
                    vaultId = vaultId,
                    kind = kind,
                    length = passcode.size,
                    salt = salt,
                    iv = iv,
                    ciphertext = ciphertext,
                    seedDigest = seedDigest?.copyOf(),
                )
            }
            true
        } catch (_: Exception) {
            salt.fill(0)
            iv.fill(0)
            false
        } finally {
            passcodeBytes.fill(0)
            derivedKey?.fill(0)
        }
    }

    fun isActive(vaultId: String): Boolean = synchronized(lock) { entry?.vaultId == vaultId }

    fun activeInfo(vaultId: String): SessionInfo? = synchronized(lock) {
        entry?.takeIf { it.vaultId == vaultId }?.let { SessionInfo(it.kind, it.length) }
    }

    /**
     * Verify [passcode] and unseal the session's [KeyMaterial] for [vaultId].
     * Caller owns the returned [UnsealResult.Success.material] and must zero it after use.
     */
    fun unseal(vaultId: String, passcode: CharArray): UnsealResult {
        val snapshot = synchronized(lock) {
            val current = entry?.takeIf { it.vaultId == vaultId } ?: return UnsealResult.Unavailable
            Quad(current.salt.copyOf(), current.iv.copyOf(), current.ciphertext.copyOf(), current.seedDigest?.copyOf())
        }
        val passcodeBytes = charsToUtf8(passcode)
        var derivedKey: ByteArray? = null
        return try {
            derivedKey = Pbkdf2.hmacSha256(passcodeBytes, snapshot.salt, iterations, KEY_BYTES)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(derivedKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, snapshot.iv))
            cipher.updateAAD(aad(vaultId))
            val plain = cipher.doFinal(snapshot.ciphertext)
            synchronized(lock) {
                if (entry?.vaultId == vaultId) entry?.failedAttempts = 0
            }
            UnsealResult.Success(plain, snapshot.seedDigest)
        } catch (_: Exception) {
            snapshot.seedDigest?.fill(0)
            synchronized(lock) {
                val current = entry?.takeIf { it.vaultId == vaultId } ?: return UnsealResult.Unavailable
                current.failedAttempts++
                if (current.failedAttempts >= MAX_ATTEMPTS) {
                    drop()
                    lastEnd = End.TOO_MANY_FAILURES
                    UnsealResult.Exhausted
                } else {
                    UnsealResult.WrongPasscode(MAX_ATTEMPTS - current.failedAttempts)
                }
            }
        } finally {
            passcodeBytes.fill(0)
            derivedKey?.fill(0)
            snapshot.salt.fill(0)
            snapshot.iv.fill(0)
            snapshot.ciphertext.fill(0)
        }
    }

    fun select(vaultId: String) {
        synchronized(lock) {
            val current = entry ?: return
            if (current.vaultId == vaultId) return
            drop()
        }
        lastEnd = End.VAULT_SWITCHED
    }

    fun end(reason: End) {
        synchronized(lock) {
            if (entry == null) return
            drop()
        }
        lastEnd = reason
    }

    fun end(vaultId: String, reason: End) {
        synchronized(lock) {
            if (entry?.vaultId != vaultId) return
            drop()
        }
        lastEnd = reason
    }

    private fun drop() {
        entry?.let {
            it.salt.fill(0)
            it.iv.fill(0)
            it.ciphertext.fill(0)
            it.seedDigest?.fill(0)
        }
        entry = null
    }

    private fun aad(vaultId: String): ByteArray = "tesselpass:passcode-quick:$vaultId".toByteArray(Charsets.UTF_8)

    private class Quad(
        val salt: ByteArray,
        val iv: ByteArray,
        val ciphertext: ByteArray,
        val seedDigest: ByteArray?,
    )

    companion object {
        const val MAX_ATTEMPTS = 3
        const val MIN_PIN_LENGTH = 4
        const val MAX_PIN_LENGTH = 8
        const val MIN_LAST_CHARS = 3
        const val MAX_LAST_CHARS = 6
        private const val DEFAULT_ITERATIONS = 10_000
        private const val SALT_BYTES = 16
        private const val IV_BYTES = 12
        private const val KEY_BYTES = 32
        private const val GCM_TAG_BITS = 128

        fun isValidPin(pin: String): Boolean =
            pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all(Char::isDigit)

        /**
         * Copy the last [length] characters of [password], or null when [password] is shorter than
         * [length] or [length] is outside [MIN_LAST_CHARS]..[MAX_LAST_CHARS]. Caller must zero the
         * returned array.
         */
        fun extractLastChars(password: CharArray, length: Int): CharArray? {
            if (length !in MIN_LAST_CHARS..MAX_LAST_CHARS || password.size < length) return null
            return password.copyOfRange(password.size - length, password.size)
        }

        private fun charsToUtf8(chars: CharArray): ByteArray {
            val bb = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(chars))
            val out = ByteArray(bb.remaining())
            bb.get(out)
            if (bb.hasArray()) bb.array().fill(0)
            return out
        }
    }
}
