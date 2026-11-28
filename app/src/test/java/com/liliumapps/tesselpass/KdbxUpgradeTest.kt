package com.liliumapps.tesselpass

import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.database.modifiers.binaries
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.models.CustomDataValue
import app.keemobile.kotpass.models.CustomIcon
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.FormatVersion
import app.keemobile.kotpass.models.Meta
import com.liliumapps.tesselpass.KdbxTestSupport.at
import com.liliumapps.tesselpass.KdbxTestSupport.credentials
import com.liliumapps.tesselpass.KdbxTestSupport.lightKdf
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.KdbxTestSupport.reopen
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.kdbx.KdbxMerge
import com.liliumapps.tesselpass.data.kdbx.KdbxTree
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** KDBX 3.1 and 4.0 vaults become KDBX 4.1, and a vault's recycle bin setting is respected. Test values only. */
class KdbxUpgradeTest {

    private val item = VaultItem(
        type = ItemType.LOGIN,
        title = "Bank",
        fields = mapOf("username" to "me", "password" to "one"),
        favorite = true,
        createdAt = at(0).toEpochMilli(),
    )

    private fun entryOf(database: KeePassDatabase, id: String): Entry =
        KdbxTree.allEntries(database.content.group).single { it.uuid.toString() == id }

    /** A KDBX 3.1 database with a fast AES-KDF. */
    private fun kdbx31(): KeePassDatabase {
        val created = KeePassDatabase.Ver3x.create("Old", Meta(name = "Old", recycleBinEnabled = true), credentials(KdbxTestSupport.PASSWORD))
        return created.copy(header = created.header.copy(transformRounds = 10u))
    }

    @Test
    fun kdbx31_becomesKdbx41_keepingEverything() {
        val folder = Folder(name = "Work")
        var old = VaultDocument.upsertFolder(kdbx31(), folder, at(0))
        old = VaultDocument.upsertItem(old, item.copy(folderId = folder.id), at(0))
        old = VaultDocument.upsertItem(old, item.copy(folderId = folder.id, fields = item.fields + ("password" to "two")), at(5))
        old = VaultDocument.addAttachment(old, item.id, "note.txt", "attached".toByteArray(), at(6)).first
        val gone = item.copy(id = UUID.randomUUID().toString(), title = "Gone", favorite = false)
        old = VaultDocument.deleteForever(VaultDocument.upsertItem(old, gone, at(0)), gone.id, at(7))
        val iconId = UUID.randomUUID()
        old = old.modifyContent {
            copy(
                meta = meta.copy(
                    customIcons = meta.customIcons + (iconId to CustomIcon(byteArrayOf(1, 2, 3), "icon", at(0))),
                    customData = meta.customData + ("Other.App" to CustomDataValue("kept", at(0))),
                ),
            )
        }
        val opened = reopen(old)
        assertTrue(opened is KeePassDatabase.Ver3x)
        assertTrue(Kdbx.isLegacyFormat(opened))

        val upgraded = reopen(Kdbx.withLatestFormat(opened, at(100)) { lightKdf() })
        assertTrue(upgraded is KeePassDatabase.Ver4x)
        upgraded as KeePassDatabase.Ver4x
        assertEquals(FormatVersion(4, 1), upgraded.header.version)
        assertTrue(upgraded.header.kdfParameters is KdfParameters.Argon2)
        assertEquals(VaultDocument.project(opened), VaultDocument.project(upgraded))
        val entry = entryOf(upgraded, item.id)
        assertEquals(entryOf(opened, item.id).history.size, entry.history.size)
        assertArrayEquals("attached".toByteArray(), VaultDocument.attachmentContent(upgraded, item.id, "note.txt"))
        assertEquals(1, upgraded.binaries.size)
        assertEquals(listOf(UUID.fromString(gone.id)), upgraded.content.deletedObjects.map { it.id })
        assertArrayEquals(byteArrayOf(1, 2, 3), upgraded.content.meta.customIcons[iconId]?.data)
        assertEquals("kept", upgraded.content.meta.customData["Other.App"]?.value)
        assertEquals("Old", upgraded.content.meta.name)
        assertEquals(at(100), upgraded.content.meta.settingsChanged)
        assertFalse(Kdbx.isLegacyFormat(upgraded))
    }

    @Test
    fun kdbx40_isSavedAs41_soQualityCheckAndPreviousParentStick() {
        val created = newDatabase() as KeePassDatabase.Ver4x
        var database: KeePassDatabase = created.copy(header = created.header.copy(version = FormatVersion(4, 0)))
        val folder = Folder(name = "Work")
        database = VaultDocument.upsertFolder(database, folder, at(0))
        database = VaultDocument.upsertItem(database, item.copy(folderId = folder.id, excludeFromReports = true), at(0))
        database = VaultDocument.moveToTrash(database, item.id, at(1))

        val saved = reopen(database)
        assertEquals(FormatVersion(4, 1), saved.header.version)
        val entry = entryOf(saved, item.id)
        assertFalse(entry.qualityCheck)
        assertEquals(UUID.fromString(folder.id), entry.previousParentGroup)
    }

    @Test
    fun recycleBinOff_deletesForGood_andLeavesTheSettingOff() {
        var database = newDatabase().modifyContent { copy(meta = meta.copy(recycleBinEnabled = false)) }
        database = VaultDocument.upsertItem(database, item, at(0))
        val groupsBefore = KdbxTree.allGroups(database.content.group).size
        database = VaultDocument.moveToTrash(database, item.id, at(5))

        val saved = reopen(database)
        assertFalse(saved.content.meta.recycleBinEnabled)
        assertTrue(KdbxTree.allEntries(saved.content.group).isEmpty())
        assertEquals(groupsBefore, KdbxTree.allGroups(saved.content.group).size)
        assertEquals(listOf(UUID.fromString(item.id)), saved.content.deletedObjects.map { it.id })
        assertFalse(VaultDocument.project(saved).hasTrash)
        assertNull(KdbxTree.ensureRecycleBin(saved, at(6)))
    }

    @Test
    fun recycleBinOff_mergeOfAnItemTrashedElsewhere_createsNoBin() {
        val shared = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val desktop = VaultDocument.moveToTrash(reopen(shared), item.id, at(10))
        val local = shared.modifyContent { copy(meta = meta.copy(recycleBinEnabled = false)) }
        val merged = KdbxMerge.merge(local, reopen(desktop), at(20)).database
        assertFalse(merged.content.meta.recycleBinEnabled)
        assertNull(KdbxTree.recycleBinId(merged))
    }

    @Test
    fun oldBinGroup_isAnOrdinaryGroup_whenTheRecycleBinIsOff() {
        var database = VaultDocument.upsertItem(newDatabase(), item, at(0))
        database = VaultDocument.moveToTrash(database, item.id, at(1))
        val bin = KdbxTree.recycleBinId(database)!!
        database = database.modifyContent { copy(meta = meta.copy(recycleBinEnabled = false)) }

        assertNull(KdbxTree.recycleBinId(database))
        val projection = VaultDocument.project(database)
        val listed = projection.items.single()
        assertFalse(listed.deleted)
        assertEquals(bin.toString(), listed.folderId)
        assertTrue(projection.folders.any { it.id == bin.toString() })
        // Emptying the trash has nothing to empty.
        assertEquals(database, VaultDocument.emptyTrash(database, at(2)))
    }
}
