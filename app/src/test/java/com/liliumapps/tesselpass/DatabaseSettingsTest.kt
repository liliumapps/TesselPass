package com.liliumapps.tesselpass

import app.keemobile.kotpass.cryptography.format.BaseCiphers
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.header.DatabaseHeader
import app.keemobile.kotpass.database.header.KdfParameters
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.KdbxTestSupport.reopen
import com.liliumapps.tesselpass.data.kdbx.DatabaseCipher
import com.liliumapps.tesselpass.data.kdbx.DatabaseKdfKind
import com.liliumapps.tesselpass.data.kdbx.DatabaseSettings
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
}
