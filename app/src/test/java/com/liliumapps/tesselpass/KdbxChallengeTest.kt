package com.liliumapps.tesselpass

import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.encode
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.models.Meta
import com.liliumapps.tesselpass.KdbxTestSupport.PASSWORD
import com.liliumapps.tesselpass.KdbxTestSupport.lightKdf
import com.liliumapps.tesselpass.SoftYubiKey.toHex
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.kdbx.KdbxChallenge
import com.liliumapps.tesselpass.data.kdbx.KdbxKdf
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * YubiKey challenge-response as KeePassXC does it (see KdbxChallenge's KDoc for the sources):
 * what is challenged, how it's padded, and where the response enters the key, checked against
 * KeePassXC's test vector and against the KDBX formulas computed here independently of kotpass.
 * Test secrets and passwords only.
 */
class KdbxChallengeTest {

    private val secret = SoftYubiKey.hex("a1b2c3d4e5f60718293a4b5c6d7e8f9001122334")
    private val passwordKey = Kdbx.passwordKey(PASSWORD.toCharArray())

    private fun sha256(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").apply { parts.forEach(::update) }.digest()

    private fun sha512(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").apply { parts.forEach(::update) }.digest()

    private fun response(seed: ByteArray, variableInput: Boolean = true) =
        SoftYubiKey.respond(secret, KdbxChallenge.yubiKeyChallenge(seed), variableInput)

    private fun vault(result: ByteArray, keyFileKey: ByteArray? = null): KeePassDatabase {
        val database = Kdbx.newDatabase(Kdbx.credentials(passwordKey, keyFileKey, result), lightKdf())
        val item = VaultItem(type = ItemType.LOGIN, title = "Example", fields = mapOf("password" to "test-only"), createdAt = 1L)
        return VaultDocument.upsertItem(database, item, KdbxTestSupport.T0)
    }

    private fun kdfSeedOf(database: KeePassDatabase) = KdbxChallenge.seedOf(database as KeePassDatabase.Ver4x)

    // ---- KeePassXC's own test vector -------------------------------------------------------

    @Test
    fun keePassXcTestVector() {
        // TestYubiKeyChallengeResponse::testKeyChallenge: challenge "UnitTest" (padded by
        // YubiKeyInterface*::performChallenge), SHA-256 of the response.
        val challenge = KdbxChallenge.yubiKeyChallenge("UnitTest".toByteArray())
        val response = SoftYubiKey.respond(SoftYubiKey.KEEPASSXC_TEST_SECRET, challenge, variableInput = true)
        assertEquals(20, response.size)
        assertEquals("2f7802c7112c301303526e7737b54d546c905076dca6e9538edf761a2264cd70", KdbxChallenge.result(response).toHex())
    }

    @Test
    fun challenge_isPaddedTo64BytesLikeKeePassXc() {
        val seed = ByteArray(32) { it.toByte() }
        val padded = KdbxChallenge.yubiKeyChallenge(seed)
        assertEquals(64, padded.size)
        assertArrayEquals(seed, padded.copyOf(32))
        // PKCS#7-style: each pad byte is the pad length (64 - 32 = 0x20).
        assertTrue(padded.copyOfRange(32, 64).all { it == 0x20.toByte() })
        // A 64-byte seed is sent as it is.
        val full = ByteArray(64) { 7 }
        assertArrayEquals(full, KdbxChallenge.yubiKeyChallenge(full))
        // A variable-input slot answers the seed alone; a fixed 64-byte slot all 64 bytes.
        assertArrayEquals(SoftYubiKey.respond(secret, seed, variableInput = false), response(seed, variableInput = true))
        assertFalse(SoftYubiKey.respond(secret, padded, variableInput = false).contentEquals(response(seed, variableInput = true)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun challenge_longerThan64Bytes_isRejected() {
        KdbxChallenge.yubiKeyChallenge(ByteArray(65))
    }

    // ---- What is challenged -------------------------------------------------------------

    @Test
    fun kdbx4_challengesTheArgon2Salt() {
        val database = vault(ByteArray(32))
        val bytes = Kdbx.encode(database, keepKdfSeed = true)
        val seed = KdbxChallenge.seedOf(bytes)
        assertFalse(seed.legacy)
        val salt = ((database as KeePassDatabase.Ver4x).header.kdfParameters as KdfParameters.Argon2).salt.toByteArray()
        assertArrayEquals(salt, seed.bytes)
        assertArrayEquals(salt, kdfSeedOf(database))
    }

    @Test
    fun kdbx4_challengesTheAesKdfSeed() {
        val aes = KdfParameters.Aes(rounds = 10uL, seed = ByteArray(32) { (it * 3).toByte() }.toByteString())
        val created = Kdbx.newDatabase(Kdbx.credentials(passwordKey), lightKdf()) as KeePassDatabase.Ver4x
        val database = created.copy(header = created.header.copy(kdfParameters = aes))
        val bytes = Kdbx.encode(database, keepKdfSeed = true)
        val seed = KdbxChallenge.seedOf(bytes)
        assertFalse(seed.legacy)
        assertArrayEquals(aes.seed.toByteArray(), seed.bytes)
    }

    @Test
    fun kdbx31_challengesTheMasterSeed() {
        val bytes = encodeLegacy(ByteArray(32) { 1 })
        val seed = KdbxChallenge.seedOf(bytes)
        assertTrue(seed.legacy)
        assertArrayEquals(Header.parse(bytes).fields.getValue(4), seed.bytes)
    }

    @Test
    fun seedOf_rejectsWhatIsNotKdbx() {
        for (junk in listOf(ByteArray(0), "hello".toByteArray(), Kdbx.encode(vault(ByteArray(32))).copyOf(20))) {
            try {
                KdbxChallenge.seedOf(junk)
                throw AssertionError("accepted junk")
            } catch (_: KdbxChallenge.InvalidHeaderException) {
            }
        }
    }

    // ---- Where the response goes: KDBX 4 ------------------------------------------------

    /**
     * KeePassXC KDBX 4: composite = SHA-256(passwordKey ‖ keyFileKey ‖ SHA-256(response))
     * (CompositeKey::rawKey(&seed)), transformed by the KDF; the header HMAC key is
     * SHA-512(UINT64_MAX ‖ SHA-512(masterSeed ‖ transformedKey ‖ 0x01)) (Kdbx4Reader,
     * KeePass2::hmacKey, HmacBlockStream::getHmacKey). The file's header HMAC must verify.
     */
    @Test
    fun kdbx4_keyDerivationIsKeePassXcs() {
        for (keyFileKey in listOf(null, Kdbx.keyFileKey(Kdbx.newKeyFile()))) {
            val probe = vault(ByteArray(32))
            val seed = kdfSeedOf(probe)
            val result = KdbxChallenge.result(response(seed))
            val database = Kdbx.withCredentials(probe, Kdbx.credentials(passwordKey, keyFileKey, result), KdbxTestSupport.T0)
            val bytes = Kdbx.encode(database, keepKdfSeed = true)

            val composite = sha256(passwordKey, keyFileKey ?: ByteArray(0), sha256(response(seed)))
            val transformed = KdbxKdf.transformKey((database as KeePassDatabase.Ver4x).header.kdfParameters, composite)
            val header = Header.parse(bytes)
            val hmacKey = sha512(header.fields.getValue(4), transformed, byteArrayOf(1))
            val blockKey = sha512(ByteArray(8) { 0xFF.toByte() }, hmacKey)
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(blockKey, "HmacSHA256")) }
            val expected = mac.doFinal(bytes.copyOf(header.length))
            val stored = bytes.copyOfRange(header.length + 32, header.length + 64)
            assertArrayEquals("header HMAC with key file: ${keyFileKey != null}", expected, stored)

            val reopened = Kdbx.open(bytes, passwordKey, keyFileKey, result)
            assertTrue(reopened is Kdbx.OpenResult.Success)
        }
    }

    @Test
    fun kdbx4_needsTheRightResponse() {
        val probe = vault(ByteArray(32))
        val result = KdbxChallenge.result(response(kdfSeedOf(probe)))
        val bytes = Kdbx.encode(Kdbx.withCredentials(probe, Kdbx.credentials(passwordKey, null, result), KdbxTestSupport.T0), keepKdfSeed = true)
        assertEquals(Kdbx.OpenResult.WrongPassword, Kdbx.open(bytes, passwordKey, null, null))
        val otherKey = SoftYubiKey.respond(SoftYubiKey.KEEPASSXC_TEST_SECRET, KdbxChallenge.yubiKeyChallenge(kdfSeedOf(probe)))
        assertEquals(Kdbx.OpenResult.WrongPassword, Kdbx.open(bytes, passwordKey, null, KdbxChallenge.result(otherKey)))
        assertEquals(Kdbx.OpenResult.WrongPassword, Kdbx.open(bytes, Kdbx.passwordKey("wrong".toCharArray()), null, result))
        assertTrue(Kdbx.open(bytes, passwordKey, null, result) is Kdbx.OpenResult.Success)
    }

    @Test
    fun yubiKeyOnlyVault_opens() {
        val probe = Kdbx.newDatabase(Kdbx.credentials(passwordKey), lightKdf())
        val result = KdbxChallenge.result(response(kdfSeedOf(probe)))
        val bytes = Kdbx.encode(Kdbx.withCredentials(probe, Kdbx.credentials(null, null, result), KdbxTestSupport.T0), keepKdfSeed = true)
        assertTrue(Kdbx.open(bytes, null, null, result) is Kdbx.OpenResult.Success)
    }

    @Test
    fun credentialParts_comeBackApart() {
        val keyFileKey = Kdbx.keyFileKey(Kdbx.newKeyFile())
        val result = ByteArray(32) { 9 }
        val credentials = Kdbx.credentials(passwordKey, keyFileKey, result)
        assertArrayEquals(passwordKey, Kdbx.passwordKeyOf(credentials))
        assertArrayEquals(keyFileKey, Kdbx.keyFileKeyOf(credentials, withChallenge = true))
        assertArrayEquals(result, Kdbx.challengeResultOf(credentials))
        assertEquals(null, Kdbx.keyFileKeyOf(Kdbx.credentials(passwordKey, null, result), withChallenge = true))
        assertArrayEquals(keyFileKey, Kdbx.keyFileKeyOf(Kdbx.credentials(passwordKey, keyFileKey)))
    }

    // ---- Saves keep the KDF seed --------------------------------------------------------

    @Test
    fun saves_keepTheKdfSeed_soTheSameResponseOpensEveryVersion() {
        val probe = vault(ByteArray(32))
        val seed = kdfSeedOf(probe)
        val result = KdbxChallenge.result(response(seed))
        var database = Kdbx.withCredentials(probe, Kdbx.credentials(passwordKey, null, result), KdbxTestSupport.T0)
        val first = Kdbx.encode(database, keepKdfSeed = true)
        database = VaultDocument.upsertItem(database, VaultItem(type = ItemType.NOTE, title = "Second", createdAt = 2L), KdbxTestSupport.at(5))
        val second = Kdbx.encode(database, keepKdfSeed = true)

        assertArrayEquals(seed, KdbxChallenge.seedOf(first).bytes)
        assertArrayEquals(seed, KdbxChallenge.seedOf(second).bytes)
        // Everything else is fresh, as on any save.
        assertFalse(Header.parse(first).fields.getValue(4).contentEquals(Header.parse(second).fields.getValue(4)))
        assertFalse(Header.parse(first).fields.getValue(7).contentEquals(Header.parse(second).fields.getValue(7)))
        for (bytes in listOf(first, second)) assertTrue(Kdbx.open(bytes, passwordKey, null, result) is Kdbx.OpenResult.Success)
        val reopened = (Kdbx.open(second, passwordKey, null, result) as Kdbx.OpenResult.Success).database
        assertEquals(2, VaultDocument.project(reopened).items.size)
    }

    @Test
    fun saves_withoutAKey_stillChangeTheKdfSeed() {
        val database = Kdbx.newDatabase(Kdbx.credentials(passwordKey), lightKdf())
        assertNotEquals(KdbxChallenge.seedOf(Kdbx.encode(database)).bytes.toHex(), KdbxChallenge.seedOf(Kdbx.encode(database)).bytes.toHex())
    }

    @Test
    fun freshSeed_keepsTheCost() {
        val kdf = lightKdf()
        val fresh = KdbxKdf.withFreshSeed(kdf) as KdfParameters.Argon2
        assertEquals(kdf.copy(salt = fresh.salt), fresh)
        assertFalse(kdf.salt == fresh.salt)
    }

    // ---- Where the response goes: KDBX 3.1 ----------------------------------------------

    /** A KDBX 3.1 database written with a YubiKey the way KeePassXC 2.x writes it (via LegacyKdf). */
    private fun encodeLegacy(result: ByteArray): ByteArray {
        val created = KeePassDatabase.Ver3x.create("Old", Meta(name = "Old", recycleBinEnabled = true), Kdbx.credentials(passwordKey))
        val database = created.copy(header = created.header.copy(transformRounds = 10u))
        return ByteArrayOutputStream().also { database.encode(it, kdfProvider = KdbxChallenge.LegacyKdf(result)) }.toByteArray()
    }

    /**
     * KeePassXC KDBX 3.1 (Kdbx3Reader / Kdbx3Writer): the final key is
     * SHA-256(masterSeed ‖ SHA-256(response) ‖ AES-KDF(SHA-256(passwordKey))), the response being
     * the key's answer to the master seed. Checked by decrypting the stream start bytes with that
     * key, computed here without kotpass. (kotpass picks the master seed when it writes, so the
     * file is written first and the response belongs to the seed it got; Tessel Pass itself only
     * reads KDBX 3.1 with a key.)
     */
    @Test
    fun kdbx31_finalKeyIsKeePassXcs() {
        val result = KdbxChallenge.result(response(ByteArray(32) { 3 }))
        val bytes = encodeLegacy(result)
        val header = Header.parse(bytes)
        val finalKey = sha256(header.fields.getValue(4), result, aesKdf(sha256(passwordKey), header.fields.getValue(5), 10))
        val cipher = Cipher.getInstance("AES/CBC/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(finalKey, "AES"), IvParameterSpec(header.fields.getValue(7)))
        }
        val streamStart = cipher.doFinal(bytes.copyOfRange(header.length, header.length + 32))
        assertArrayEquals(header.fields.getValue(9), streamStart)
        // Without the response in it (a plain KDBX 3.1 key), the same file doesn't decrypt.
        val plainKey = sha256(header.fields.getValue(4), aesKdf(sha256(passwordKey), header.fields.getValue(5), 10))
        val wrong = Cipher.getInstance("AES/CBC/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(plainKey, "AES"), IvParameterSpec(header.fields.getValue(7)))
        }.doFinal(bytes.copyOfRange(header.length, header.length + 32))
        assertFalse(header.fields.getValue(9).contentEquals(wrong))
    }

    @Test
    fun kdbx31_opensWithTheResponseToItsMasterSeed() {
        // Writing with a result for a different seed still yields a file whose final key uses that
        // result: Kdbx.open must put it in the final key, not the composite key.
        val result = KdbxChallenge.result(response(ByteArray(32) { 5 }))
        val bytes = encodeLegacy(result)
        val opened = Kdbx.open(bytes, passwordKey, null, result)
        assertTrue(opened is Kdbx.OpenResult.Success)
        assertTrue(Kdbx.isLegacyFormat((opened as Kdbx.OpenResult.Success).database))
        assertFalse(Kdbx.open(bytes, passwordKey, null, KdbxChallenge.result(response(ByteArray(32) { 6 }))) is Kdbx.OpenResult.Success)
        assertFalse(Kdbx.open(bytes, passwordKey, null, null) is Kdbx.OpenResult.Success)
    }

    /** KeePass AES-KDF: AES-256-ECB with the seed as key, [rounds] times over the 32 bytes, then SHA-256. */
    private fun aesKdf(key: ByteArray, seed: ByteArray, rounds: Int): ByteArray {
        val aes = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(seed, "AES")) }
        var block = key.copyOf()
        repeat(rounds) { block = aes.doFinal(block) }
        return sha256(block)
    }

    /** The outer header's fields by id, and its length (end field included). */
    private class Header(val fields: Map<Int, ByteArray>, val length: Int) {
        companion object {
            fun parse(bytes: ByteArray): Header {
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                buffer.position(8)
                buffer.short // minor
                val major = buffer.short.toInt()
                val fields = mutableMapOf<Int, ByteArray>()
                while (true) {
                    val id = buffer.get().toInt() and 0xFF
                    val size = if (major >= 4) buffer.int else buffer.short.toInt() and 0xFFFF
                    val data = ByteArray(size).also { buffer.get(it) }
                    if (id == 0) break
                    fields[id] = data
                }
                return Header(fields, buffer.position())
            }
        }
    }
}
