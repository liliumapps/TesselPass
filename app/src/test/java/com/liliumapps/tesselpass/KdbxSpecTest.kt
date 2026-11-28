package com.liliumapps.tesselpass

import app.keemobile.kotpass.constants.MemoryProtectionFlag
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.models.DeletedObject
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import com.liliumapps.tesselpass.KdbxTestSupport.T0
import com.liliumapps.tesselpass.KdbxTestSupport.at
import com.liliumapps.tesselpass.KdbxTestSupport.lightKdf
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.KdbxTestSupport.reopen
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.kdbx.KdbxHistory
import com.liliumapps.tesselpass.data.kdbx.KdbxKdf
import com.liliumapps.tesselpass.data.kdbx.KdbxMapper
import com.liliumapps.tesselpass.data.kdbx.KdbxMerge
import com.liliumapps.tesselpass.data.kdbx.KdbxTree
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.util.UUID

/** Behaviour the KeePassXC KDBX XML spec asks for. Test values only. */
class KdbxSpecTest {

    private val item = VaultItem(
        type = ItemType.LOGIN,
        title = "Bank",
        fields = mapOf("username" to "me", "password" to "one"),
        createdAt = at(0).toEpochMilli(),
    )

    private val zero = UUID(0L, 0L)

    private fun entryOf(database: KeePassDatabase, id: String): Entry =
        KdbxTree.allEntries(database.content.group).single { it.uuid.toString() == id }

    private fun group(database: KeePassDatabase, id: String): Group? =
        KdbxTree.findGroup(database.content.group, UUID.fromString(id))

    private fun withMeta(database: KeePassDatabase, change: app.keemobile.kotpass.models.Meta.() -> app.keemobile.kotpass.models.Meta) =
        database.modifyContent { copy(meta = meta.change()) }

    // ---- Identifiers ----------------------------------------------------------------

    @Test
    fun zeroUuid_isNeverUsedAsAnId() {
        assertNotEquals(zero, KdbxMapper.uuidOf(zero.toString()))
        val database = VaultDocument.upsertItem(newDatabase(), item.copy(id = zero.toString()), at(0))
        assertTrue(KdbxTree.allEntries(database.content.group).none { it.uuid == zero })
    }

    // ---- References -----------------------------------------------------------------

    @Test
    fun deleteFolder_leavesNoReferenceToIt() {
        val folder = Folder(name = "Work")
        var database = VaultDocument.upsertFolder(newDatabase(), folder, at(0))
        database = VaultDocument.upsertItem(database, item.copy(folderId = folder.id), at(0))
        val trashed = item.copy(id = UUID.randomUUID().toString(), folderId = folder.id)
        database = VaultDocument.upsertItem(database, trashed, at(0))
        database = VaultDocument.moveToTrash(database, trashed.id, at(1))
        val folderId = UUID.fromString(folder.id)
        val sub = Group(uuid = UUID.randomUUID(), name = "Sub", times = app.keemobile.kotpass.models.TimeData.create(at(0)))
        database = database.modifyContent {
            copy(
                group = KdbxTree.addGroup(group, folderId, sub),
                meta = meta.copy(lastSelectedGroup = folderId, lastTopVisibleGroup = folderId),
            )
        }

        val deleted = reopen(VaultDocument.deleteFolder(database, folder.id, at(5)))
        val root = deleted.content.group
        assertEquals(root.uuid, deleted.content.meta.lastSelectedGroup)
        assertEquals(root.uuid, deleted.content.meta.lastTopVisibleGroup)
        assertNull(entryOf(deleted, item.id).previousParentGroup)
        assertEquals(at(5), entryOf(deleted, item.id).times?.locationChanged)
        // The trashed item remembered the folder; that reference goes too.
        assertNull(entryOf(deleted, trashed.id).previousParentGroup)
        val movedSub = root.groups.single { it.uuid == sub.uuid }
        assertEquals(at(5), movedSub.times?.locationChanged)
        assertNull(movedSub.previousParentGroup)
    }

    @Test
    fun deleteForever_clearsTheTopVisibleEntry() {
        var database = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val id = UUID.fromString(item.id)
        database = database.modifyContent { copy(group = group.copy(lastTopVisibleEntry = id)) }
        assertNull(VaultDocument.deleteForever(database, item.id, at(1)).content.group.lastTopVisibleEntry)
    }

    @Test
    fun emptyTrash_repointsMetaAtTheRoot() {
        var database = VaultDocument.upsertItem(newDatabase(), item, at(0))
        database = VaultDocument.moveToTrash(database, item.id, at(1))
        val bin = KdbxTree.recycleBinId(database)!!
        val inBin = Group(uuid = UUID.randomUUID(), name = "Old")
        database = database.modifyContent {
            copy(group = KdbxTree.addGroup(group, bin, inBin), meta = meta.copy(lastSelectedGroup = inBin.uuid))
        }
        val emptied = VaultDocument.emptyTrash(database, at(2))
        assertEquals(emptied.content.group.uuid, emptied.content.meta.lastSelectedGroup)
    }

    // ---- History limits -------------------------------------------------------------

    @Test
    fun history_isCappedAtHistoryMaxSize_keepingTheNewest() {
        val noteOf = { n: Int -> "v$n " + "x".repeat(400) }
        var database = withMeta(newDatabase()) { copy(historyMaxItems = -1, historyMaxSize = 2_000) }
        for (n in 0..9) database = VaultDocument.upsertItem(database, item.copy(notes = noteOf(n)), at(n.toLong()))
        val entry = entryOf(database, item.id)
        val total = entry.history.sumOf(KdbxHistory::sizeOf)
        assertTrue("history $total bytes", total <= 2_000)
        assertTrue(entry.history.size in 1..8)
        assertEquals(noteOf(8), entry.history.last().fields["Notes"]?.content)
        assertEquals(noteOf(9), entry.fields["Notes"]?.content)
    }

    @Test
    fun unlimitedHistory_keepsEveryVersion() {
        var database = withMeta(newDatabase()) { copy(historyMaxItems = -1, historyMaxSize = -1) }
        for (n in 0..14) database = VaultDocument.upsertItem(database, item.copy(notes = "v$n"), at(n.toLong()))
        assertEquals(14, entryOf(database, item.id).history.size)
    }

    @Test
    fun historySize_countsAttachmentContentOnceAndNotWhileStillAttached() {
        val limits = KdbxHistory.Limits(maxItems = -1, maxSize = 1_000) { 5_000L }
        var database = VaultDocument.upsertItem(newDatabase(), item, at(0))
        database = VaultDocument.addAttachment(database, item.id, "big.bin", ByteArray(5_000), at(1)).first
        database = VaultDocument.upsertItem(database, item.copy(notes = "edit"), at(2))
        val entry = entryOf(database, item.id)
        // The attachment is still on the entry, so the history versions holding it cost no more.
        assertEquals(entry.history, KdbxHistory.trim(entry, entry.history, limits))
        // Once removed from the entry it counts: the newest version alone is too big, so it and
        // everything older go.
        val detached = entry.copy(binaries = emptyList())
        assertTrue(KdbxHistory.trim(detached, entry.history, limits).isEmpty())
    }

    @Test
    fun mergedHistory_followsTheLocalLimits() {
        var desktop = VaultDocument.upsertItem(newDatabase("other"), item, at(0))
        for (n in 1..6) desktop = VaultDocument.upsertItem(desktop, item.copy(notes = "v$n"), at(n.toLong()))
        val local = withMeta(newDatabase()) { copy(historyMaxItems = 2) }

        val added = KdbxMerge.merge(local, reopen(desktop, "other"), at(20)).database
        assertEquals(2, entryOf(added, item.id).history.size)

        val older = withMeta(VaultDocument.upsertItem(newDatabase(), item.copy(notes = "local"), at(0))) { copy(historyMaxItems = 3) }
        val updated = KdbxMerge.merge(older, reopen(desktop, "other"), at(20)).database
        val entry = entryOf(updated, item.id)
        assertEquals("v6", entry.fields["Notes"]?.content)
        assertEquals(3, entry.history.size)
    }

    // ---- Deleted objects ------------------------------------------------------------

    @Test
    fun oldDeletionRecords_areDroppedOnSave() {
        val old = DeletedObject(UUID.randomUUID(), T0)
        val recent = DeletedObject(UUID.randomUUID(), T0.plus(Duration.ofDays(300)))
        val database = newDatabase().modifyContent { copy(deletedObjects = listOf(old, recent)) }
        val now = T0.plus(Duration.ofDays(400))
        assertEquals(listOf(recent.id), reopen(database, now = now).content.deletedObjects.map { it.id })
        val keepAll = withMeta(database) { copy(maintenanceHistoryDays = 0u) }
        assertEquals(2, reopen(keepAll, now = now).content.deletedObjects.size)
    }

    // ---- Meta timestamps ------------------------------------------------------------

    @Test
    fun renaming_setsNameChangedAndTheRootGroupsModificationTime() {
        val renamed = Kdbx.withDatabaseName(newDatabase(), "Family", at(30))
        assertEquals(at(30), renamed.content.meta.nameChanged)
        assertEquals(at(30), renamed.content.group.times?.lastModificationTime)
        assertEquals("Family", renamed.content.group.name)
    }

    @Test
    fun changingTheKdf_setsSettingsChanged() {
        val database = newDatabase() as KeePassDatabase.Ver4x
        val same = Kdbx.withKdf(database, database.header.kdfParameters, at(30))
        assertEquals(T0, same.content.meta.settingsChanged)
        val changed = Kdbx.withKdf(database, KdbxKdf.argon2id(iterations = 2, memoryBytes = 1024L * 1024, parallelism = 1), at(30))
        assertEquals(at(30), changed.content.meta.settingsChanged)
    }

    @Test
    fun changingTheMasterKey_setsMasterKeyChanged() {
        val database = Kdbx.withCredentials(newDatabase(), KdbxTestSupport.credentials("next"), at(30))
        assertEquals(at(30), database.content.meta.masterKeyChanged)
    }

    // ---- LastTopVisibleGroup ----------------------------------------------------------

    @Test
    fun lastTopVisibleGroup_pointsAtTheRoot() {
        val database = Kdbx.newDatabase(KdbxTestSupport.credentials("x"), lightKdf(), T0)
        assertEquals(database.content.group.uuid, database.content.meta.lastTopVisibleGroup)
        val unset = withMeta(database) { copy(lastTopVisibleGroup = null) }
        val saved = reopen(unset, "x")
        assertEquals(saved.content.group.uuid, saved.content.meta.lastTopVisibleGroup)
    }

    // ---- Small items ----------------------------------------------------------------

    @Test
    fun trashingAFavorite_bumpsTheModificationTime() {
        var database = VaultDocument.upsertItem(newDatabase(), item.copy(favorite = true), at(0))
        database = VaultDocument.moveToTrash(database, item.id, at(10))
        val entry = entryOf(database, item.id)
        assertNull(entry.customData[KdbxMapper.DATA_FAVORITE])
        assertEquals(at(10), entry.times?.lastModificationTime)
        assertTrue(entry.history.isEmpty())
    }

    @Test
    fun customDataTimes_changeOnlyForChangedValues() {
        var database = VaultDocument.upsertItem(newDatabase(), item, at(0))
        database = VaultDocument.upsertItem(database, item.copy(title = "Bank 2", favorite = true), at(10))
        val data = entryOf(database, item.id).customData
        assertEquals(at(0), data[KdbxMapper.DATA_TYPE]?.lastModified)
        assertEquals(at(10), data[KdbxMapper.DATA_FAVORITE]?.lastModified)

        val folder = Folder(name = "Work", colorIndex = 1)
        var withFolder = VaultDocument.upsertFolder(database, folder, at(0))
        withFolder = VaultDocument.upsertFolder(withFolder, folder.copy(colorIndex = 2), at(10))
        val groupData = group(withFolder, folder.id)!!.customData
        assertEquals(at(10), groupData[KdbxMapper.DATA_COLOR]?.lastModified)
        assertEquals(at(0), groupData[KdbxMapper.DATA_ICON]?.lastModified)
    }

    @Test
    fun customFieldTakingAStandardName_followsMemoryProtection() {
        val protectUrl = withMeta(newDatabase()) { copy(memoryProtection = memoryProtection + MemoryProtectionFlag.Url) }
        val note = item.copy(id = UUID.randomUUID().toString(), type = ItemType.NOTE, fields = emptyMap(), customFields = listOf(CustomField("URL", "https://example.com")))
        val database = VaultDocument.upsertItem(protectUrl, note, at(0))
        assertTrue(entryOf(database, note.id).fields["URL"] is EntryValue.Encrypted)
        val plain = VaultDocument.upsertItem(newDatabase(), note, at(0))
        assertTrue(entryOf(plain, note.id).fields["URL"] is EntryValue.Plain)
    }
}
