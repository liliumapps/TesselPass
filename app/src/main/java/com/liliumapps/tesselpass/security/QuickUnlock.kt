package com.liliumapps.tesselpass.security

/**
 * Quick unlock for a vault with a YubiKey, as KeePassXC's Quick Unlock: a full unlock (password,
 * key file if any, and the YubiKey) starts a session; until it ends, fingerprint alone reopens the
 * vault after it locks, without the password or the key.
 *
 * What makes that possible is the session's key material — the password key, the key file's key
 * and the YubiKey's challenge result ([KeyMaterial]) — sealed by [seal] with a Keystore key whose
 * opening needs a biometric (BiometricKeystore's quick-unlock key). The sealed bytes and the digest
 * of the KDF seed they answer live in this object only: never in VaultKeyStore, DataStore or
 * anywhere on disk, so the session also ends with the process (swiped away, restarted, killed).
 * It ends earlier on any [End]. At most one vault has a session.
 *
 * A vault without a YubiKey keeps its persistent fingerprint wrap; a vault with one never has a
 * YubiKey result in it (see [FingerprintPolicy]).
 */
class QuickUnlockSession(private val seal: (vaultId: String, material: ByteArray) -> ByteArray) {

    /** Why a session ended. */
    enum class End { VAULT_SWITCHED, VAULT_REMOVED, APP_CLOSED, KEY_CHANGED, TURNED_OFF }

    private class Entry(val vaultId: String, val sealed: ByteArray, val seedDigest: ByteArray?)

    private val lock = Any()
    private var entry: Entry? = null

    /** Why the last session ended, if one did (for tests). */
    @Volatile var lastEnd: End? = null
        private set

    /**
     * Start (or renew) the session of [vaultId] with [material], sealed at once; [material] itself
     * isn't kept (the caller zeroes it). False if it couldn't be sealed (no key): no session then.
     */
    fun start(vaultId: String, material: ByteArray, seedDigest: ByteArray?): Boolean {
        val sealed = runCatching { seal(vaultId, material) }.getOrNull()
        synchronized(lock) {
            drop()
            if (sealed == null) return false
            entry = Entry(vaultId, sealed, seedDigest?.copyOf())
        }
        return true
    }

    fun isActive(vaultId: String): Boolean = synchronized(lock) { entry?.vaultId == vaultId }

    /** A copy of the sealed material of [vaultId] and its seed digest, or null without a session. */
    fun sealed(vaultId: String): Pair<ByteArray, ByteArray?>? = synchronized(lock) {
        entry?.takeIf { it.vaultId == vaultId }?.let { it.sealed.copyOf() to it.seedDigest?.copyOf() }
    }

    /** End the session, whichever vault it belongs to. */
    fun end(reason: End) {
        synchronized(lock) {
            if (entry == null) return
            drop()
        }
        lastEnd = reason
    }

    /** End the session if it belongs to [vaultId]. */
    fun end(vaultId: String, reason: End) {
        synchronized(lock) {
            if (entry?.vaultId != vaultId) return
            drop()
        }
        lastEnd = reason
    }

    /** Selecting [vaultId] ends another vault's session. */
    fun select(vaultId: String) {
        synchronized(lock) {
            val current = entry ?: return
            if (current.vaultId == vaultId) return
            drop()
        }
        lastEnd = End.VAULT_SWITCHED
    }

    private fun drop() {
        entry?.let {
            it.sealed.fill(0)
            it.seedDigest?.fill(0)
        }
        entry = null
    }
}

/** Whether fingerprint unlock is offered for the selected vault, and what to say when it isn't. */
object FingerprintPolicy {
    /**
     * [enabled]: fingerprint unlock is turned on for the vault. A vault without a YubiKey offers it
     * whenever it's on; one with a YubiKey only during a quick-unlock session ([inSession]).
     */
    fun offered(usesYubiKey: Boolean, enabled: Boolean, inSession: Boolean): Boolean =
        enabled && (!usesYubiKey || inSession)

    /** Fingerprint is on for a YubiKey vault but its session ended: unlock fully to use it again. */
    fun sessionEnded(usesYubiKey: Boolean, enabled: Boolean, inSession: Boolean): Boolean =
        usesYubiKey && enabled && !inSession
}

/**
 * Fingerprint key material layout: a flags byte (1 = password key, 2 = key file key, 4 = YubiKey
 * challenge result) followed by the parts present, 32 bytes each.
 */
object KeyMaterial {
    const val PART_BYTES = 32
    const val PASSWORD = 1
    const val KEY_FILE = 2
    const val YUBIKEY = 4

    fun join(passwordKey: ByteArray?, fileKey: ByteArray?, challengeResult: ByteArray? = null): ByteArray {
        val parts = listOfNotNull(passwordKey, fileKey, challengeResult)
        require(parts.all { it.size == PART_BYTES }) { "key parts are 32 bytes" }
        val flags = (if (passwordKey != null) PASSWORD else 0) or (if (fileKey != null) KEY_FILE else 0) or (if (challengeResult != null) YUBIKEY else 0)
        val out = ByteArray(1 + PART_BYTES * parts.size)
        out[0] = flags.toByte()
        var offset = 1
        parts.forEach { part ->
            part.copyInto(out, offset)
            offset += part.size
        }
        return out
    }

    /** What may go in the persistent (on-disk, fingerprint-wrapped) material: never a YubiKey result. */
    fun persistent(passwordKey: ByteArray?, fileKey: ByteArray?): ByteArray? =
        if (passwordKey == null && fileKey == null) null else join(passwordKey, fileKey, null)

    /** Whether [material] holds a YubiKey result (an older install's persistent wrap could). */
    fun holdsYubiKey(material: ByteArray): Boolean = material.isNotEmpty() && material[0].toInt() and YUBIKEY != 0

    fun split(material: ByteArray): Triple<ByteArray?, ByteArray?, ByteArray?> {
        val flags = material[0].toInt()
        var offset = 1
        fun next(): ByteArray {
            require(offset + PART_BYTES <= material.size) { "invalid key material" }
            return material.copyOfRange(offset, offset + PART_BYTES).also { offset += PART_BYTES }
        }
        require(flags and 7.inv() == 0) { "invalid key material" }
        val passwordKey = if (flags and PASSWORD != 0) next() else null
        val fileKey = if (flags and KEY_FILE != 0) next() else null
        val challengeResult = if (flags and YUBIKEY != 0) next() else null
        require(offset == material.size && (passwordKey != null || fileKey != null || challengeResult != null)) { "invalid key material" }
        return Triple(passwordKey, fileKey, challengeResult)
    }
}
