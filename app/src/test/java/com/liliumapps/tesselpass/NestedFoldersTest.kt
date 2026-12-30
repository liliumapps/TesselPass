package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.kdbx.KdbxKdf
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class NestedFoldersTest {

    private fun emptyDb() = Kdbx.newDatabase(
        Kdbx.credentials(Kdbx.passwordKey("test-password-123".toCharArray())),
        KdbxKdf.argon2id(iterations = 1, memoryBytes = 64 * 1024L),
    )

    @Test
    fun createsNestedSubgroupsProjectsPathsAndDepthsAndPreventsCycles() {
        val now = Instant.ofEpochSecond(1_700_000_000)
        var db = emptyDb()
        val work = Folder(name = "Work")
        val personal = Folder(name = "Personal")
        db = VaultDocument.upsertFolder(db, work, now)
        db = VaultDocument.upsertFolder(db, personal, now)

        val workEmail = Folder(name = "Email", parentId = work.id)
        val personalEmail = Folder(name = "Email", parentId = personal.id)
        val clients = Folder(name = "Clients", parentId = work.id)
        val acme = Folder(name = "Acme", parentId = clients.id)
        db = VaultDocument.upsertFolder(db, workEmail, now)
        db = VaultDocument.upsertFolder(db, personalEmail, now)
        db = VaultDocument.upsertFolder(db, clients, now)
        db = VaultDocument.upsertFolder(db, acme, now)

        val projected = VaultDocument.project(db).folders
        val byId = projected.associateBy { it.id }

        assertEquals(0, byId[work.id]!!.depth)
        assertEquals("Work", byId[work.id]!!.path)
        assertNull(byId[work.id]!!.parentId)

        assertEquals(1, byId[workEmail.id]!!.depth)
        assertEquals("Work / Email", byId[workEmail.id]!!.path)
        assertEquals(work.id, byId[workEmail.id]!!.parentId)

        assertEquals(1, byId[personalEmail.id]!!.depth)
        assertEquals("Personal / Email", byId[personalEmail.id]!!.path)

        assertEquals(2, byId[acme.id]!!.depth)
        assertEquals("Work / Clients / Acme", byId[acme.id]!!.path)

        // Reparenting Acme under Personal works cleanly.
        db = VaultDocument.upsertFolder(db, byId[acme.id]!!.copy(parentId = personal.id), now.plusSeconds(10))
        val movedAcme = VaultDocument.project(db).folders.first { it.id == acme.id }
        assertEquals(personal.id, movedAcme.parentId)
        assertEquals("Personal / Acme", movedAcme.path)
        assertEquals(1, movedAcme.depth)

        // Attempting to make Work a child of its own child (Clients) is refused (falls back to root, no cycle).
        db = VaultDocument.upsertFolder(db, byId[work.id]!!.copy(parentId = clients.id), now.plusSeconds(20))
        val workAfter = VaultDocument.project(db).folders.first { it.id == work.id }
        assertNull(workAfter.parentId)
        assertEquals(0, workAfter.depth)
    }

    @Test
    fun deletingIntermediateSubgroupPromotesItsChildrenAndItemsToParent() {
        val now = Instant.ofEpochSecond(1_700_000_000)
        var db = emptyDb()
        val work = Folder(name = "Work")
        val clients = Folder(name = "Clients", parentId = work.id)
        val acme = Folder(name = "Acme", parentId = clients.id)
        val item = VaultItem(title = "Portal", folderId = clients.id)
        db = VaultDocument.upsertFolder(db, work, now)
        db = VaultDocument.upsertFolder(db, clients, now)
        db = VaultDocument.upsertFolder(db, acme, now)
        db = VaultDocument.upsertItem(db, item, now)

        db = VaultDocument.deleteFolder(db, clients.id, now.plusSeconds(5))
        val proj = VaultDocument.project(db)
        val acmeAfter = proj.folders.first { it.id == acme.id }
        assertEquals(work.id, acmeAfter.parentId)
        assertEquals("Work / Acme", acmeAfter.path)
        assertEquals(work.id, proj.items.single().folderId)
    }
}
