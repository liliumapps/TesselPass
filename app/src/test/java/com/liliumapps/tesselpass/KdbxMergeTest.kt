package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.KdbxTestSupport.at
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.KdbxTestSupport.reopen
import app.keemobile.kotpass.database.modifiers.modifyContent
import com.liliumapps.tesselpass.data.kdbx.KdbxMerge
import com.liliumapps.tesselpass.data.kdbx.KdbxTree
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import java.util.UUID

class KdbxMergeTest {

    private val item = VaultItem(
        type = ItemType.LOGIN,
        title = "Bank",
        fields = mapOf("username" to "me", "password" to "one"),
        createdAt = at(0).toEpochMilli(),
    )

    @Test
    fun foreignDatabase_isAddedWithItsGroups() {
        val folder = Folder(name = "Desktop")
        var other = VaultDocument.upsertFolder(newDatabase("other"), folder, at(0))
        other = VaultDocument.upsertItem(other, item.copy(folderId = folder.id), at(0))

        val result = KdbxMerge.merge(newDatabase(), reopen(other, "other"), at(5))
        assertEquals(1, result.added)
        val projection = VaultDocument.project(result.database)
        assertEquals(listOf("Desktop"), projection.folders.map { it.name })
        assertEquals(folder.id, projection.items.single().folderId)
    }

    @Test
    fun reimportingTheSameDatabase_changesNothing() {
        val local = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val exported = reopen(local)
        val result = KdbxMerge.merge(local, exported, at(5))
        assertEquals(0, result.added)
        assertEquals(0, result.updated)
        assertEquals(1, VaultDocument.project(result.database).items.size)
    }

    @Test
    fun reimportingAfterMillisecondEdits_changesNothing() {
        // In-memory edits carry milliseconds; the saved file only seconds.
        val local = VaultDocument.upsertItem(newDatabase(), item, at(0).plusMillis(456))
        val result = KdbxMerge.merge(local, reopen(local), at(5))
        assertEquals(0, result.updated)
        assertEquals(0, result.added)
    }

    @Test
    fun newerIncomingVersion_wins_andLocalJoinsHistory() {
        val local = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val desktop = VaultDocument.upsertItem(reopen(local), item.copy(fields = item.fields + ("password" to "two")), at(10))

        val result = KdbxMerge.merge(local, reopen(desktop), at(20))
        assertEquals(1, result.updated)
        val merged = VaultDocument.project(result.database).items.single()
        assertEquals("two", merged.fields["password"])
        assertEquals(listOf("one" to at(10).toEpochMilli()), VaultDocument.passwordHistory(result.database, item.id))
    }

    @Test
    fun olderIncomingVersion_doesNotOverwrite() {
        val base = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val stale = reopen(base)
        val local = VaultDocument.upsertItem(base, item.copy(fields = item.fields + ("password" to "local")), at(10))
        val result = KdbxMerge.merge(local, stale, at(20))
        assertEquals("local", VaultDocument.project(result.database).items.single().fields["password"])
    }

    @Test
    fun differingSameSecondEdits_preserveIncomingInHistory() {
        val base = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val local = VaultDocument.upsertItem(base, item.copy(fields = item.fields + ("password" to "local-pw")), at(10))
        val desktop = VaultDocument.upsertItem(reopen(base), item.copy(fields = item.fields + ("password" to "desktop-pw")), at(10))

        val result = KdbxMerge.merge(local, reopen(desktop), at(20))
        assertEquals(1, result.updated)
        assertEquals("local-pw", VaultDocument.project(result.database).items.single().fields["password"])
        val historyPasswords = VaultDocument.passwordHistory(result.database, item.id).map { it.first }
        assertTrue("Expected desktop edit preserved in history, got $historyPasswords", "desktop-pw" in historyPasswords)
    }

    @Test
    fun deletionsRecordedElsewhere_apply() {
        val local = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val desktop = VaultDocument.deleteForever(reopen(local), item.id, at(10))
        val result = KdbxMerge.merge(local, reopen(desktop), at(20))
        assertEquals(1, result.removed)
        // Into the recycle bin, not erased.
        assertTrue(VaultDocument.project(result.database).items.single().deleted)
    }

    @Test
    fun deletionsElsewhere_stayInTheBinWhenImportedAgain() {
        val local = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val desktop = reopen(VaultDocument.deleteForever(reopen(local), item.id, at(10)))
        val once = KdbxMerge.merge(local, desktop, at(20)).database
        val twice = KdbxMerge.merge(once, desktop, at(30))
        assertEquals(0, twice.removed)
        assertTrue(VaultDocument.project(twice.database).items.single().deleted)
    }

    @Test
    fun futureDatedDeletions_countAsNow() {
        val local = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val desktop = reopen(VaultDocument.deleteForever(reopen(local), item.id, at(10_000)))
        val merged = KdbxMerge.merge(local, desktop, at(20)).database
        assertTrue(merged.content.deletedObjects.all { KdbxTree.seconds(it.deletionTime) <= at(20) })
        // Restoring the entry afterwards is an edit later than the deletion, so it stays restored.
        val restored = VaultDocument.restoreFromTrash(merged, item.id, at(30))
        val again = KdbxMerge.merge(restored, desktop, at(40))
        assertEquals(0, again.removed)
        assertTrue(!VaultDocument.project(again.database).items.single().deleted)
    }

    @Test
    fun locallyDeletedEntries_areNotResurrected() {
        val base = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val desktop = reopen(base)
        val local = VaultDocument.deleteForever(base, item.id, at(10))
        val result = KdbxMerge.merge(local, desktop, at(20))
        assertEquals(0, result.added)
        assertTrue(VaultDocument.project(result.database).items.isEmpty())
    }

    @Test
    fun trashingElsewhere_movesTheLocalEntryToTheBin() {
        val local = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val desktop = VaultDocument.moveToTrash(reopen(local), item.id, at(10))
        val result = KdbxMerge.merge(local, reopen(desktop), at(20))
        assertTrue(VaultDocument.project(result.database).items.single().deleted)
    }

    @Test
    fun groupDeletedElsewhere_isDeletedWhenNothingInItChanged() {
        val folder = Folder(name = "Old")
        var local = VaultDocument.upsertFolder(newDatabase(), folder, at(0))
        local = VaultDocument.upsertItem(local, item.copy(folderId = folder.id), at(0))
        var desktop = VaultDocument.deleteForever(reopen(local), item.id, at(10))
        desktop = VaultDocument.deleteFolder(desktop, folder.id, at(10))

        val merged = KdbxMerge.merge(local, reopen(desktop), at(20)).database
        assertTrue(VaultDocument.project(merged).folders.isEmpty())
        assertTrue(VaultDocument.project(merged).items.single().deleted)
    }

    @Test
    fun groupDeletedElsewhere_staysWhileItHoldsAnEntryEditedSince() {
        val folder = Folder(name = "Old")
        val base = VaultDocument.upsertItem(VaultDocument.upsertFolder(newDatabase(), folder, at(0)), item.copy(folderId = folder.id), at(0))
        var desktop = VaultDocument.deleteForever(reopen(base), item.id, at(10))
        desktop = VaultDocument.deleteFolder(desktop, folder.id, at(10))
        val local = VaultDocument.upsertItem(base, item.copy(folderId = folder.id, notes = "edited"), at(15))

        val merged = VaultDocument.project(KdbxMerge.merge(local, reopen(desktop), at(20)).database)
        assertEquals(listOf("Old"), merged.folders.map { it.name })
        assertEquals(folder.id, merged.items.single().folderId)
    }

    @Test
    fun groupMovedElsewhere_movesLocallyWithItsContents() {
        val parent = Folder(name = "Parent")
        val child = Folder(name = "Child")
        var local = VaultDocument.upsertFolder(VaultDocument.upsertFolder(newDatabase(), parent, at(0)), child, at(0))
        local = VaultDocument.upsertItem(local, item.copy(folderId = child.id), at(0))
        val childId = UUID.fromString(child.id)
        val desktop = reopen(local).modifyContent {
            val moved = KdbxTree.findGroup(group, childId)!!.let { it.copy(times = it.times?.copy(locationChanged = at(10))) }
            copy(group = KdbxTree.addGroup(KdbxTree.removeGroup(group, childId), UUID.fromString(parent.id), moved))
        }

        val merged = KdbxMerge.merge(local, reopen(desktop), at(20)).database
        val root = merged.content.group
        assertEquals(parent.id, KdbxTree.parentOf(root, childId)?.uuid.toString())
        assertEquals(1, KdbxTree.findGroup(root, childId)!!.entries.size)
        // Merging again changes nothing.
        assertEquals(merged.content.group, KdbxMerge.merge(merged, reopen(desktop), at(30)).database.content.group)
    }
}
