package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.KdbxTestSupport.at
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.KdbxTestSupport.reopen
import com.liliumapps.tesselpass.data.kdbx.KdbxMerge
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.Attachment
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.LimitBlock
import com.liliumapps.tesselpass.domain.Limits
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.domain.VaultLimits

class VaultLimitsTest {

    private val mb = 1024L * 1024L

    private fun folders(n: Int) = (0 until n).map { Folder(id = "f$it", name = "Folder $it", sortOrder = it) }

    private fun tagged(vararg tags: String, deleted: Boolean = false) = VaultItem(title = "Item", tags = tags.toList(), deleted = deleted)

    private fun distinctTags(n: Int) = (0 until n).map { "tag%02d".format(it) }

    private fun free(folders: List<Folder> = emptyList(), items: List<VaultItem> = emptyList()) = VaultLimits(Limits.Free, folders, items)

    @Test
    fun freeVault_allowsUpToTwoVaults() {
        assertEquals(2, Limits.Free.vaults)
    }

    // ---- Folders --------------------------------------------------------------------

    @Test
    fun freeVault_canCreateFoldersUpToTwenty() {
        assertNull(free(folders(19)).checkNewFolder())
        assertEquals(LimitBlock.TooManyFolders(20), free(folders(20)).checkNewFolder())
        assertFalse(free(folders(20)).canCreateFolder)
    }

    @Test
    fun pro_hasNoFolderLimit() {
        val limits = VaultLimits(Limits.Pro, folders(200), emptyList())
        assertNull(limits.checkNewFolder())
        assertTrue(limits.readOnlyFolderIds.isEmpty())
    }

    @Test
    fun foldersPastTheFirstTwenty_inTheVaultsOrder_areReadOnly() {
        // The order given (the vault's listing order) decides, not the ids.
        val limits = free(folders(24).reversed())
        assertEquals(setOf("f3", "f2", "f1", "f0"), limits.readOnlyFolderIds)
        assertEquals(LimitBlock.ReadOnlyFolder(20), limits.checkFolderChange("f0"))
        assertNull(limits.checkFolderChange("f23"))
    }

    @Test
    fun readOnlyFolder_canBeLeftOrStayedIn_butNotMovedOrCreatedInto() {
        val limits = free(folders(22))
        // Creating an item there, or moving one in, is refused.
        assertEquals(LimitBlock.ReadOnlyFolder(20), limits.checkUpsert(null, VaultItem(title = "New", folderId = "f21")))
        assertEquals(LimitBlock.ReadOnlyFolder(20), limits.checkMove(to = "f21", from = "f0"))
        assertEquals(LimitBlock.ReadOnlyFolder(20), limits.checkMove(to = "f21", from = null))
        // Editing an item already there, or moving it out, is fine.
        val inside = VaultItem(title = "Inside", folderId = "f21")
        assertNull(limits.checkUpsert(inside, inside.copy(title = "Renamed")))
        assertNull(limits.checkUpsert(inside, inside.copy(folderId = "f0")))
        assertNull(limits.checkUpsert(inside, inside.copy(folderId = null)))
        assertNull(limits.checkMove(to = "f19", from = null))
    }

    // ---- Tags -----------------------------------------------------------------------

    @Test
    fun freeVault_canHaveUpToTwentyFiveTags() {
        val items = distinctTags(24).map { tagged(it) }
        assertNull(free(items = items).checkTags(emptyList(), listOf("new")))
        // Two new ones when there's room for one: the second is refused.
        assertEquals(LimitBlock.TooManyTags(25), free(items = items).checkTags(emptyList(), listOf("new", "another")))
        val full = distinctTags(25).map { tagged(it) }
        assertEquals(LimitBlock.TooManyTags(25), free(items = full).checkTags(emptyList(), listOf("new")))
        // At the limit, tags the vault already has can still go on more items.
        assertNull(free(items = full).checkTags(emptyList(), listOf("tag00", "TAG24")))
    }

    @Test
    fun tagsAreCountedIgnoringCase_andNotFromTheTrash() {
        val items = distinctTags(24).map { tagged(it) } + tagged("Work") + tagged("work") + tagged("trashed", deleted = true)
        val limits = free(items = items)
        assertNull(limits.checkTags(emptyList(), listOf("WORK")))
        assertEquals(LimitBlock.TooManyTags(25), limits.checkTags(emptyList(), listOf("trashed")))
    }

    @Test
    fun tagsPastTheFirstTwentyFive_aToZ_stayButCantBeAddedToMoreItems() {
        val items = distinctTags(30).reversed().map { tagged(it) }
        val limits = free(items = items)
        assertEquals(setOf("tag25", "tag26", "tag27", "tag28", "tag29"), limits.readOnlyTagKeys)
        assertTrue(limits.isReadOnlyTag("Tag29"))
        assertEquals(LimitBlock.ReadOnlyTag("tag27", 25), limits.checkTags(listOf("tag00"), listOf("tag00", "tag27")))
        // An item keeps a read-only tag through edits, and can lose it.
        assertNull(limits.checkTags(listOf("tag27", "tag00"), listOf("tag27", "tag00")))
        assertNull(limits.checkTags(listOf("tag27", "tag00"), listOf("tag00")))
        val item = tagged("tag27")
        assertNull(limits.checkUpsert(item, item.copy(title = "Edited")))
        // No room for a brand-new tag either.
        assertEquals(LimitBlock.TooManyTags(25), limits.checkTags(emptyList(), listOf("brand new")))
    }

    // ---- Attachments ----------------------------------------------------------------

    private fun withFiles(vararg sizes: Long) = VaultItem(title = "Files", attachments = sizes.mapIndexed { i, s -> Attachment("file$i", s) })

    @Test
    fun freeItems_takeFiveAttachments_ofFiveMegabytesEach() {
        val limits = free()
        assertNull(limits.checkAttachment(withFiles(mb, mb, mb, mb), mb))
        assertEquals(LimitBlock.TooManyAttachments(5), limits.checkAttachment(withFiles(1, 1, 1, 1, 1), 1))
        assertEquals(LimitBlock.AttachmentTooLarge(5 * mb), limits.checkAttachment(withFiles(), 5 * mb + 1))
        assertNull(limits.checkAttachment(withFiles(), 5 * mb))
        assertEquals(LimitBlock.ItemTooLarge(25 * mb), limits.checkAttachment(withFiles(22 * mb), 4 * mb))
    }

    @Test
    fun itemOverTheLimits_keepsItsFilesButGetsNoNewOnes() {
        val crowded = withFiles(1, 1, 1, 1, 1, 1)
        val limits = free()
        assertEquals(LimitBlock.TooManyAttachments(5), limits.checkAttachment(crowded, 1))
        assertEquals(LimitBlock.ItemTooLarge(25 * mb), limits.checkAttachment(withFiles(26 * mb), 1))
        // Nothing else about the item is limited by its files.
        assertNull(limits.checkUpsert(crowded, crowded.copy(title = "Still saves")))
    }

    @Test
    fun pro_keepsTodaysAttachmentLimits() {
        val limits = VaultLimits(Limits.Pro, emptyList(), emptyList())
        assertNull(limits.checkAttachment(withFiles(1, 1, 1, 1, 1, 1), 20 * mb))
        assertEquals(LimitBlock.AttachmentTooLarge(20 * mb), limits.checkAttachment(withFiles(), 20 * mb + 1))
        assertEquals(LimitBlock.ItemTooLarge(64 * mb), limits.checkAttachment(withFiles(50 * mb), 15 * mb))
    }

    // ---- Imports and merges ---------------------------------------------------------

    /** A KeePassXC-style database far past the free limits. */
    private fun bigDatabase() = run {
        val groups = folders(25).map { it.copy(id = java.util.UUID.randomUUID().toString()) }
        var db = groups.fold(newDatabase()) { acc, f -> VaultDocument.upsertFolder(acc, f, at(0)) }
        val items = (0 until 30).map { VaultItem(title = "Entry $it", folderId = groups[it % groups.size].id, tags = listOf("tag%02d".format(it))) }
        db = items.fold(db) { acc, item -> VaultDocument.upsertItem(acc, item, at(1)) }
        val first = items.first().id
        db = (0 until 6).fold(db) { acc, n -> VaultDocument.addAttachment(acc, first, "file$n.txt", ByteArray(1024 * 1024) { n.toByte() }, at(2)).first }
        db
    }

    @Test
    fun kdbxMerge_isNeverLimited_andKeepsEverything() {
        val incoming = reopen(bigDatabase())
        val merged = KdbxMerge.merge(newDatabase(), incoming, at(3)).database
        val projection = VaultDocument.project(reopen(merged))
        assertEquals(25, projection.folders.size)
        assertEquals(30, projection.items.size)
        assertEquals(30, projection.items.flatMap { it.tags }.distinct().size)
        assertEquals(6, projection.items.maxOf { it.attachments.size })

        // Afterwards the extras are read-only, and nothing was dropped to get there.
        val limits = VaultLimits(Limits.Free, projection.folders, projection.items)
        assertEquals(projection.folders.drop(20).map { it.id }.toSet(), limits.readOnlyFolderIds)
        assertEquals(5, limits.readOnlyTagKeys.size)
        assertFalse(limits.canCreateFolder)
    }

    @Test
    fun importingItemsAndFolders_likeAddAll_isNeverLimited() {
        // VaultRepository.addAll (CXF and authenticator imports) applies these directly, unchecked.
        val groups = folders(12).map { it.copy(id = java.util.UUID.randomUUID().toString()) }
        val items = (0 until 40).map { VaultItem(title = "Imported $it", folderId = groups[it % 12].id, tags = listOf("t$it")) }
        val withFolders = groups.fold(newDatabase()) { acc, f -> VaultDocument.upsertFolder(acc, f, at(0)) }
        val db = items.fold(withFolders) { acc, item -> VaultDocument.upsertItem(acc, item, at(1)) }
        val projection = VaultDocument.project(db)
        assertEquals(12, projection.folders.size)
        assertEquals(40, projection.items.size)
        assertEquals(items.map { it.folderId }.toSet(), projection.items.map { it.folderId }.toSet())
    }
}
