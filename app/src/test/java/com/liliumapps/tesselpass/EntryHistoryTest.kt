package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.kdbx.KdbxKdf
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class EntryHistoryTest {

    private fun emptyDb() = Kdbx.newDatabase(
        Kdbx.credentials(Kdbx.passwordKey("test-password-123".toCharArray())),
        KdbxKdf.argon2id(iterations = 1, memoryBytes = 64 * 1024L),
    )

    @Test
    fun projectsFullSnapshotsAndRestoresNonDestructively() {
        val t1 = Instant.ofEpochSecond(1_700_000_000)
        val t2 = t1.plusSeconds(60)
        val t3 = t2.plusSeconds(60)
        var db = emptyDb()
        val v1 = VaultItem(
            type = ItemType.LOGIN,
            title = "Example",
            fields = mapOf("username" to "alice", "password" to "pw-v1", "url" to "https://v1.example"),
            customFields = listOf(CustomField("PIN", "1111", secret = true)),
            tags = listOf("old"),
            notes = "Original notes",
        )
        db = VaultDocument.upsertItem(db, v1, t1)

        val v2 = v1.copy(
            title = "Example v2",
            fields = mapOf("username" to "bob", "password" to "pw-v2", "url" to "https://v2.example"),
            customFields = listOf(CustomField("PIN", "2222", secret = true)),
            tags = listOf("new"),
            notes = "Updated notes",
        )
        db = VaultDocument.upsertItem(db, v2, t2)

        val versions = VaultDocument.entryHistory(db, v1.id)
        assertEquals(1, versions.size)
        val snap = versions.single()
        assertEquals("Example", snap.snapshot.title)
        assertEquals("alice", snap.snapshot.fields["username"])
        assertEquals("pw-v1", snap.snapshot.fields["password"])
        assertEquals("Original notes", snap.snapshot.notes)
        assertEquals(listOf("old"), snap.snapshot.tags)

        // Restore v1 — current v2 must move into history so nothing is lost.
        db = VaultDocument.restoreHistoryVersion(db, v1.id, snap, t3)!!
        val restored = VaultDocument.project(db).items.single()
        assertEquals("Example", restored.title)
        assertEquals("alice", restored.fields["username"])
        assertEquals("pw-v1", restored.fields["password"])
        assertEquals("Original notes", restored.notes)
        assertEquals(listOf("old"), restored.tags)

        val afterHistory = VaultDocument.entryHistory(db, v1.id)
        assertEquals(2, afterHistory.size)
        assertEquals("Example v2", afterHistory.first().snapshot.title)

        // Delete one version cleanly.
        db = VaultDocument.deleteHistoryVersion(db, v1.id, afterHistory.first())!!
        assertEquals(1, VaultDocument.entryHistory(db, v1.id).size)
    }

    @Test
    fun usingACounterCodeAddsNoHistoryVersion() {
        val t1 = Instant.ofEpochSecond(1_700_000_000)
        val item = VaultItem(type = ItemType.LOGIN, title = "A", fields = mapOf("password" to "old"), totpSecret = "JBSWY3DPEHPK3PXP", totpCounter = 5)
        var db = VaultDocument.upsertItem(emptyDb(), item, t1)
        var current = item.copy(fields = mapOf("password" to "new"))
        db = VaultDocument.upsertItem(db, current, t1.plusSeconds(10))
        repeat(30) { i ->
            current = current.copy(totpCounter = current.totpCounter!! + 1)
            db = VaultDocument.setHotpCounter(db, current, t1.plusSeconds(20L + i))
        }
        assertEquals(35L, VaultDocument.project(db).items.single().totpCounter)
        assertEquals(listOf("old"), VaultDocument.entryHistory(db, item.id).map { it.snapshot.fields["password"] })
    }

    @Test
    fun aVersionIsFoundByWhatItIsNotByItsPlace() {
        val t = Instant.ofEpochSecond(1_700_000_000)
        val item = VaultItem(type = ItemType.LOGIN, title = "A", fields = mapOf("password" to "pw-0"))
        var db = emptyDb()
        for (i in 0..3) db = VaultDocument.upsertItem(db, item.copy(fields = mapOf("password" to "pw-$i")), t.plusSeconds(60L * i))
        fun passwords() = VaultDocument.entryHistory(db, item.id).map { it.snapshot.fields["password"] }
        val read = VaultDocument.entryHistory(db, item.id)
        val oldest = read.first { it.snapshot.fields["password"] == "pw-0" }
        val middle = read.first { it.snapshot.fields["password"] == "pw-1" }

        db = VaultDocument.deleteHistoryVersion(db, item.id, oldest)!!
        // Every index moved down by one: the version read before is still the one deleted.
        db = VaultDocument.deleteHistoryVersion(db, item.id, middle)!!
        assertEquals(listOf("pw-2"), passwords())
        assertEquals(null, VaultDocument.deleteHistoryVersion(db, item.id, middle))
        assertEquals(null, VaultDocument.restoreHistoryVersion(db, item.id, oldest, t))
    }
}
