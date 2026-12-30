package com.liliumapps.tesselpass

import app.keemobile.kotpass.cryptography.format.BaseCiphers
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.header.DatabaseHeader
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.database.modifiers.modifyContent
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.KdbxTestSupport.reopen
import com.liliumapps.tesselpass.data.kdbx.DatabaseCipher
import com.liliumapps.tesselpass.data.kdbx.DatabaseKdfKind
import com.liliumapps.tesselpass.data.kdbx.DatabaseSettings
import com.liliumapps.tesselpass.data.kdbx.UnsupportedKdfException
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.Folder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DatabaseSettingsTest {

    @Test
    fun readsAndAppliesCipherKdfCompressionAndMetadata() {
        val db = newDatabase()
        val initial = DatabaseSettings.read(db)
        assertEquals(DatabaseCipher.AES_256, initial.cipher)
        assertEquals(DatabaseKdfKind.ARGON2ID, initial.kdfKind)
        assertTrue(initial.compressed)
        assertTrue(initial.recycleBinEnabled)

        val edited = initial.copy(
            cipher = DatabaseCipher.CHACHA20,
            kdfKind = DatabaseKdfKind.ARGON2D,
            argon2MemoryMib = 1,
            argon2Iterations = 2,
            argon2Parallelism = 1,
            compressed = false,
            recycleBinEnabled = false,
            historyMaxItems = 25,
            historyMaxSizeMb = 8,
            defaultUsername = "alice@example.com",
            description = "Personal secrets",
        )
        val updated = reopen(DatabaseSettings.apply(db, edited, allowKdfChange = true, now = Instant.ofEpochSecond(1_700_000_000))) as KeePassDatabase.Ver4x
        assertEquals(BaseCiphers.ChaCha20.uuid, updated.header.cipherId)
        assertEquals(DatabaseHeader.Compression.None, updated.header.compression)
        val kdf = updated.header.kdfParameters as KdfParameters.Argon2
        assertEquals(KdfParameters.Argon2.Variant.Argon2d, kdf.variant)
        assertEquals(2UL, kdf.iterations)
        assertFalse(updated.content.meta.recycleBinEnabled)
        assertEquals(25, updated.content.meta.historyMaxItems)
        assertEquals("alice@example.com", updated.content.meta.defaultUser)
        assertEquals("Personal secrets", updated.content.meta.description)
    }

    @Test
    fun groupEnableSearchingInheritsAndRoundTrips() {
        val now = Instant.ofEpochSecond(1_700_000_000)
        var db = newDatabase()
        val archive = Folder(name = "Archive", searchable = false)
        db = VaultDocument.upsertFolder(db, archive, now)
        val child = Folder(name = "2020", parentId = archive.id, searchable = true)
        db = VaultDocument.upsertFolder(db, child, now)

        val proj = VaultDocument.project(reopen(db))
        val archiveOut = proj.folders.first { it.id == archive.id }
        val childOut = proj.folders.first { it.id == child.id }
        assertFalse(archiveOut.searchable)
        assertFalse(childOut.searchable) // inherits Disabled from parent Archive
    }

    @Test
    fun untouchedKdfKeepsTheExactParametersOfTheFile() {
        val db = newDatabase() as KeePassDatabase.Ver4x
        // 900 KiB with 20 threads: neither fits the sheet's whole MiB, nor its former limit of 16.
        val kdf = (db.header.kdfParameters as KdfParameters.Argon2).copy(memory = (900UL * 1024UL), parallelism = 20u)
        val custom = db.copy(header = db.header.copy(kdfParameters = kdf))
        val edited = DatabaseSettings.read(custom).copy(description = "Changed")
        val updated = DatabaseSettings.apply(custom, edited, allowKdfChange = true, now = Instant.ofEpochSecond(1_700_000_000)) as KeePassDatabase.Ver4x
        assertEquals(kdf, updated.header.kdfParameters)
    }

    @Test
    fun kdfValuesOutOfRangeAreRejectedInsteadOfAdjusted() {
        val initial = DatabaseSettings.read(newDatabase())
        listOf(
            initial.copy(argon2Iterations = 5_000),
            initial.copy(argon2MemoryMib = 100_000),
            initial.copy(argon2Parallelism = 0),
            initial.copy(kdfKind = DatabaseKdfKind.AES_KDF, aesRounds = 900_000_000),
        ).forEach { snapshot ->
            assertTrue(runCatching { DatabaseSettings.buildKdf(snapshot) }.exceptionOrNull() is UnsupportedKdfException)
        }
        val aes = DatabaseSettings.buildKdf(initial.copy(kdfKind = DatabaseKdfKind.AES_KDF, aesRounds = 6_000)) as KdfParameters.Aes
        assertEquals(6_000UL, aes.rounds)
    }

    @Test
    fun smallAndLargeHistoryLimitsSurviveOtherChanges() {
        val now = Instant.ofEpochSecond(1_700_000_000)
        for ((items, bytes) in listOf(1_000 to 0, 10 to 300 * 1024, -1 to -1, 10 to 100 * 1024 * 1024)) {
            val db = newDatabase().modifyContent { copy(meta = meta.copy(historyMaxItems = items, historyMaxSize = bytes)) }
            val updated = DatabaseSettings.apply(db, DatabaseSettings.read(db).copy(description = "x"), allowKdfChange = false, now = now)
            assertEquals(items, updated.content.meta.historyMaxItems)
            assertEquals(bytes, updated.content.meta.historyMaxSize)
        }
    }

    @Test
    fun folderSearchChangesOnlyWhenAskedAndOverridesItsParent() {
        val now = Instant.ofEpochSecond(1_700_000_000)
        val archive = Folder(name = "Archive", searchable = false)
        val child = Folder(name = "2020", parentId = archive.id)
        var db = VaultDocument.upsertFolder(VaultDocument.upsertFolder(newDatabase(), archive, now), child, now)
        fun folder(id: String) = VaultDocument.project(db).folders.first { it.id == id }

        // Renamed while its parent keeps it out of search: it still follows the parent.
        db = VaultDocument.upsertFolder(db, folder(child.id).copy(name = "Old"), now)
        db = VaultDocument.upsertFolder(db, folder(archive.id).copy(searchable = true), now)
        assertTrue(folder(child.id).searchable)

        db = VaultDocument.upsertFolder(db, folder(archive.id).copy(searchable = false), now)
        db = VaultDocument.upsertFolder(db, folder(child.id).copy(searchable = true), now)
        assertTrue(folder(child.id).searchable)
        assertFalse(folder(archive.id).searchable)
    }

    @Test
    fun keyDerivationBelowTheDefaultForNewVaultsIsWeak() {
        val base = DatabaseSettings.read(newDatabase()).copy(kdfKind = DatabaseKdfKind.ARGON2ID, argon2MemoryMib = 64, argon2Iterations = 3)
        assertFalse(DatabaseSettings.isWeak(base))
        assertTrue(DatabaseSettings.isWeak(base.copy(argon2MemoryMib = 32)))
        assertTrue(DatabaseSettings.isWeak(base.copy(argon2Iterations = 1)))
        assertTrue(DatabaseSettings.isWeak(base.copy(kdfKind = DatabaseKdfKind.AES_KDF, aesRounds = 6_000)))
    }
}
