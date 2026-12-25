package com.liliumapps.tesselpass

import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.cryptography.format.KdfProvider
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.encode
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.models.FormatVersion
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.KdbxTestSupport.PASSWORD
import com.liliumapps.tesselpass.KdbxTestSupport.lightKdf
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.kdbx.KdbxKdf
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

class KdbxFormatTest {

    @Test
    fun passwordKey_isSha256OfUtf8() {
        val password = "Δöض pass"
        val expected = MessageDigest.getInstance("SHA-256").digest(password.toByteArray(Charsets.UTF_8))
        assertArrayEquals(expected, Kdbx.passwordKey(password.toCharArray()))
    }

    @Test
    fun passwordKeyCredentials_matchStandardPasswordCredentials() {
        // A database keyed the standard KeePass way (password only) opens with the vault's
        // password-key credential, and the reverse: they derive the same composite key.
        val standard = Credentials.from(EncryptedValue.fromString(PASSWORD))
        val bytes = Kdbx.encode(Kdbx.newDatabase(standard, lightKdf()))
        assertTrue(Kdbx.open(bytes, KdbxTestSupport.credentials(PASSWORD)) is Kdbx.OpenResult.Success)

        val ours = Kdbx.encode(newDatabase())
        val reopened = Kdbx.open(ours, Credentials.from(EncryptedValue.fromString(PASSWORD)))
        assertTrue(reopened is Kdbx.OpenResult.Success)
    }

    @Test
    fun wrongPassword_isReportedAsSuch() {
        val bytes = Kdbx.encode(newDatabase())
        assertEquals(Kdbx.OpenResult.WrongPassword, Kdbx.open(bytes, KdbxTestSupport.credentials("nope")))
    }

    @Test
    fun corruptHeader_isDamagedNotWrongPassword() {
        val bytes = Kdbx.encode(newDatabase())
        bytes[20] = (bytes[20].toInt() xor 0xFF).toByte()
        assertTrue(Kdbx.open(bytes, KdbxTestSupport.credentials(PASSWORD)) is Kdbx.OpenResult.Damaged)
    }

    @Test
    fun notKdbx_isDamaged() {
        val result = Kdbx.open("hello".toByteArray(), KdbxTestSupport.credentials(PASSWORD))
        assertTrue(result is Kdbx.OpenResult.Damaged)
    }

    @Test
    fun newDatabase_usesKeePassXcKdbx4Defaults() {
        val database = KdbxTestSupport.reopen(newDatabase()) as KeePassDatabase.Ver4x
        assertEquals(FormatVersion(4, 1), database.header.version)
        assertEquals("31c1f2e6-bf71-4350-be58-05216afc5aff", database.header.cipherId.toString()) // AES-256
        val kdf = database.header.kdfParameters as KdfParameters.Argon2
        assertEquals(KdfParameters.Argon2.Variant.Argon2id, kdf.variant)
        assertEquals(0x13U, kdf.version)
        assertTrue(database.content.meta.recycleBinEnabled)
    }

    @Test
    fun kdfFloor_isFixedRegardlessOfDeviceSpeed() {
        assertEquals(3L, KdbxKdf.MIN_ITERATIONS)
        assertEquals(64L * 1024 * 1024, KdbxKdf.defaultMemoryBytes(maxHeapBytes = 256L * 1024 * 1024))
        assertEquals(128L * 1024 * 1024, KdbxKdf.defaultMemoryBytes(maxHeapBytes = 512L * 1024 * 1024))
        assertTrue(KdbxKdf.meetsFloor(KdbxKdf.argon2id(iterations = 3)))
        assertTrue(!KdbxKdf.meetsFloor(KdbxKdf.argon2id(iterations = 2)))
        assertTrue(!KdbxKdf.meetsFloor(lightKdf()))
    }

    @Test
    fun calibrated_neverDropsBelowTheFloorOrExceedsBudget() {
        val kdf = KdbxKdf.calibrated()
        assertTrue(kdf.iterations >= 3UL)
        assertTrue(kdf.memory >= 64UL * 1024UL * 1024UL)
        KdbxKdf.checkSupported(kdf)
        // Even on an arbitrarily fast device (1ms probe at 128 MiB), calibrated stays within checkSupported().
        val fastIterations = KdbxKdf.calibratedIterations(elapsedMs = 1L, memoryBytes = KdbxKdf.LARGE_MEMORY_BYTES)
        KdbxKdf.checkSupported(KdbxKdf.argon2id(iterations = fastIterations, memoryBytes = KdbxKdf.LARGE_MEMORY_BYTES))
    }

    @Test
    fun withKdfFloor_raisesWeakKdbx4Settings() {
        val raised = Kdbx.withKdfFloor(newDatabase()) as KeePassDatabase.Ver4x
        assertTrue(KdbxKdf.meetsFloor(raised.header.kdfParameters))
    }

    @Test
    fun calibratedDefaults_followKeePassXc() {
        val kdf = KdbxKdf.argon2id(iterations = KdbxKdf.MIN_ITERATIONS)
        assertEquals(64UL * 1024UL * 1024UL, kdf.memory)
        assertEquals(2U, kdf.parallelism)
        assertEquals(32, kdf.salt.size)
    }

    @Test
    fun oversizedKdf_isUnsupportedBeforeDerivation() {
        // Write a file declaring 4 GiB of Argon2 memory with a stand-in KDF, as a hostile or
        // desktop-tuned database could; opening must refuse it rather than allocate.
        val huge = KdbxKdf.argon2id(iterations = 1, memoryBytes = 4L * 1024 * 1024 * 1024)
        val database = (newDatabase() as KeePassDatabase.Ver4x).let { it.copy(header = it.header.copy(kdfParameters = huge)) }
        val fakeKdf = object : KdfProvider {
            override fun transformKey(kdfParameters: KdfParameters, compositeKey: ByteArray) = compositeKey.copyOf()
        }
        val output = ByteArrayOutputStream()
        database.encode(output, kdfProvider = fakeKdf)
        val result = Kdbx.open(output.toByteArray(), KdbxTestSupport.credentials(PASSWORD))
        assertTrue(result.toString(), result is Kdbx.OpenResult.Unsupported)
    }

    @Test
    fun saves_regenerateSeedsAndSalt() {
        val database = newDatabase()
        val first = KdbxTestSupport.reopen(database) as KeePassDatabase.Ver4x
        val second = KdbxTestSupport.reopen(first) as KeePassDatabase.Ver4x
        assertTrue(first.header.masterSeed != second.header.masterSeed)
        val firstSalt = (first.header.kdfParameters as KdfParameters.Argon2).salt
        val secondSalt = (second.header.kdfParameters as KdfParameters.Argon2).salt
        assertTrue(firstSalt != secondSalt)
    }
}
