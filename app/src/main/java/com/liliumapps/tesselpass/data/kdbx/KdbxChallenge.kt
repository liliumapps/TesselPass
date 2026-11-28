package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.cryptography.format.KdfProvider
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.header.KdfParameters
import java.security.MessageDigest

/**
 * Asks a hardware key (a YubiKey's HMAC-SHA1 challenge-response slot) about [challenge], a KDBX
 * seed, and returns its 20-byte response. Throws a LocalizedException the person can read when
 * the key can't answer.
 */
fun interface ChallengeResponder {
    suspend fun respond(challenge: ByteArray): ByteArray
}

/**
 * YubiKey challenge-response the way KeePassXC does it, so a database protected this way opens in
 * both. References are to KeePassXC's sources (src/keys, src/format, src/core).
 *
 * What is challenged: the seed of the key derivation.
 *  - KDBX 4: the KDF seed, i.e. the Argon2 salt or the AES-KDF seed (both the "S" parameter).
 *    `CompositeKey::transform` passes `kdf.seed()` to `rawKey(&seed)`; a KDBX 4 file whose AES-KDF
 *    has the KDBX 3 UUID is read as the KDBX 4 AES-KDF (`KeePass2::kdfFromParameters`).
 *  - KDBX 3.1 (legacy AES-KDF, `KeePass2::KDF_AES_KDBX3`): the master seed
 *    (`Kdbx3Reader::readDatabaseImpl` → `Database::challengeMasterSeed(m_masterSeed)`).
 *
 * How it's padded: the seed is padded to the YubiKey's 64-byte challenge PKCS#7-style, each pad
 * byte being the pad length (`YubiKeyInterfaceUSB/PCSC::performChallenge`). A slot in variable
 * input mode drops the trailing run of bytes equal to the last one; a fixed 64-byte slot uses all
 * 64. Either way the bytes sent are the same as KeePassXC's, so the response is too.
 *
 * Where the response goes (`CompositeKey::challenge` hashes the 20-byte responses with SHA-256;
 * [result] is that hash for the one key Tessel Pass supports):
 *  - KDBX 4: into the composite key, after the password and key file parts:
 *    `SHA-256(passwordKey ‖ keyFileKey ‖ SHA-256(response))` (`CompositeKey::rawKey`), which the
 *    KDF then transforms. The final key is the usual `SHA-256(masterSeed ‖ transformedKey)`.
 *  - KDBX 3.1: not into the composite key (`CompositeKey::rawKey()` without a seed) but into the
 *    final key: `SHA-256(masterSeed ‖ SHA-256(response) ‖ transformedKey)` (`Kdbx3Reader`).
 *
 * Slots: KeePassXC asks slot 1 (`SLOT_CHAL_HMAC1` 0x30) or slot 2 (`SLOT_CHAL_HMAC2` 0x38),
 * whichever the person picked; slot 2 is the usual one. The database doesn't record which.
 */
object KdbxChallenge {

    const val RESPONSE_BYTES = 20
    const val RESULT_BYTES = 32
    const val YUBIKEY_CHALLENGE_BYTES = 64

    /** The seed a hardware key is asked about, and whether it's a KDBX 3.1 master seed. */
    class Seed(val bytes: ByteArray, val legacy: Boolean)

    class InvalidHeaderException(message: String) : Exception(message)

    /** KeePassXC's challenge result for one key: SHA-256 of its response. */
    fun result(response: ByteArray): ByteArray {
        require(response.size == RESPONSE_BYTES) { "invalid challenge response" }
        return MessageDigest.getInstance("SHA-256").digest(response)
    }

    /** [seed] padded to the YubiKey's 64-byte challenge as KeePassXC pads it. */
    fun yubiKeyChallenge(seed: ByteArray): ByteArray {
        require(seed.isNotEmpty() && seed.size <= YUBIKEY_CHALLENGE_BYTES) { "invalid challenge length" }
        val padLength = YUBIKEY_CHALLENGE_BYTES - seed.size
        return seed.copyOf(YUBIKEY_CHALLENGE_BYTES).also { padded ->
            for (i in seed.size until YUBIKEY_CHALLENGE_BYTES) padded[i] = padLength.toByte()
        }
    }

    /** The KDBX 4 KDF seed of an open database: what a save keeps so the response stays valid. */
    fun seedOf(database: KeePassDatabase.Ver4x): ByteArray = kdfSeed(database.header.kdfParameters)

    fun kdfSeed(params: KdfParameters): ByteArray = when (params) {
        is KdfParameters.Argon2 -> params.salt.toByteArray()
        is KdfParameters.Aes -> params.seed.toByteArray()
    }

    /** SHA-256 of [seed], kept beside a fingerprint key wrap to tell when the file's seed changed. */
    fun seedDigest(seed: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(seed)

    /**
     * The seed a KDBX file's hardware key is challenged with, read from its outer header without
     * decrypting anything: the KDF seed ("S" in the KdfParameters dictionary) for KDBX 4, the
     * master seed for KDBX 3.x.
     */
    fun seedOf(file: ByteArray): Seed {
        val reader = Reader(file)
        if (!Kdbx.looksLikeKdbx(file)) throw InvalidHeaderException("not a KDBX file")
        reader.skip(8)
        reader.u16() // minor version
        val major = reader.u16()
        val legacy = major < 4
        var masterSeed: ByteArray? = null
        var kdfSeed: ByteArray? = null
        while (true) {
            val id = reader.u8()
            val length = if (legacy) reader.u16() else reader.u32()
            val data = reader.bytes(length)
            when (id) {
                0 -> break
                FIELD_MASTER_SEED -> masterSeed = data
                FIELD_KDF_PARAMETERS -> if (!legacy) kdfSeed = variantBytes(data, KDF_SEED_KEY)
            }
        }
        val seed = (if (legacy) masterSeed else kdfSeed) ?: throw InvalidHeaderException("no seed in the header")
        if (seed.isEmpty() || seed.size > YUBIKEY_CHALLENGE_BYTES) throw InvalidHeaderException("unusable seed")
        return Seed(seed, legacy)
    }

    /** A byte-array entry of a KDBX 4 VariantDictionary. */
    private fun variantBytes(dictionary: ByteArray, key: String): ByteArray? {
        val reader = Reader(dictionary)
        val version = reader.u16()
        if (version shr 8 != 1) throw InvalidHeaderException("unsupported KDF parameters")
        while (true) {
            val type = reader.u8()
            if (type == 0) return null
            val name = String(reader.bytes(reader.u32()), Charsets.UTF_8)
            val value = reader.bytes(reader.u32())
            if (name == key && type == VARIANT_BYTES) return value
        }
    }

    /**
     * KDBX 3.1 only: kotpass computes the final key as `SHA-256(masterSeed ‖ transformedKey)`, so
     * returning `result ‖ transformedKey` from the KDF yields KeePassXC's
     * `SHA-256(masterSeed ‖ SHA-256(response) ‖ transformedKey)`. KDBX 3.1 has no header HMAC, so
     * the transformed key is used nowhere else.
     */
    class LegacyKdf(private val result: ByteArray, private val base: KdfProvider = KdbxKdf) : KdfProvider {
        init {
            require(result.size == RESULT_BYTES) { "invalid challenge result" }
        }

        override fun transformKey(kdfParameters: KdfParameters, compositeKey: ByteArray): ByteArray {
            val transformed = base.transformKey(kdfParameters, compositeKey)
            return try {
                result + transformed
            } finally {
                transformed.fill(0)
            }
        }
    }

    private const val FIELD_MASTER_SEED = 4
    private const val FIELD_KDF_PARAMETERS = 11
    private const val KDF_SEED_KEY = "S"
    private const val VARIANT_BYTES = 0x42

    /** Little-endian reads that fail cleanly on a truncated or hostile header. */
    private class Reader(private val data: ByteArray) {
        private var offset = 0

        fun skip(count: Int) {
            need(count)
            offset += count
        }

        fun u8(): Int {
            need(1)
            return data[offset++].toInt() and 0xFF
        }

        fun u16(): Int = u8() or (u8() shl 8)

        fun u32(): Int {
            val value = u16().toLong() or (u16().toLong() shl 16)
            if (value > data.size) throw InvalidHeaderException("truncated header")
            return value.toInt()
        }

        fun bytes(count: Int): ByteArray {
            need(count)
            return data.copyOfRange(offset, offset + count).also { offset += count }
        }

        private fun need(count: Int) {
            if (count < 0 || offset + count > data.size) throw InvalidHeaderException("truncated header")
        }
    }
}
