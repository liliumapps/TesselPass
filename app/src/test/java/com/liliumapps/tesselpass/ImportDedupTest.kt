package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.credentials.Passkey
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.domain.Attachment
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.transfer.importers.AttachmentBudget
import com.liliumapps.tesselpass.transfer.importers.DedupMode
import com.liliumapps.tesselpass.transfer.importers.ImportDedup
import com.liliumapps.tesselpass.transfer.importers.ImportFormat
import com.liliumapps.tesselpass.transfer.importers.ImportStats
import com.liliumapps.tesselpass.transfer.importers.ImportStatus
import com.liliumapps.tesselpass.transfer.importers.ImportedAttachment
import com.liliumapps.tesselpass.transfer.importers.ParsedVaultImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ImportDedupTest {

    private val workFolder = Folder(id = "existing-work", name = "Work")
    private val existingGithub = VaultItem(
        id = "existing-gh",
        type = ItemType.LOGIN,
        title = "GitHub",
        folderId = workFolder.id,
        fields = mapOf("username" to "alice", "password" to "current-pw", "url" to "https://github.com"),
        createdAt = 100,
        updatedAt = 200,
    )

    private fun parsed(items: List<VaultItem>, folders: List<Folder> = emptyList(), attachments: List<ImportedAttachment> = emptyList()) =
        ParsedVaultImport("Bitwarden", ImportFormat.BITWARDEN_JSON, items, folders, attachments)

    @Test
    fun skipModeSkipsContentDuplicatesAndReusesExistingFolderByName() {
        val impWork = Folder(id = "imp-work", name = "work")
        val impDup = VaultItem(
            id = "new-uuid-1",
            type = ItemType.LOGIN,
            title = "GitHub",
            folderId = impWork.id,
            fields = mapOf("username" to "alice", "password" to "old-pw", "url" to "https://www.github.com/login"),
            totpSecret = "JBSWY3DPEHPK3PXP",
        )
        val impFresh = VaultItem(
            id = "new-uuid-2",
            type = ItemType.LOGIN,
            title = "GitLab",
            folderId = impWork.id,
            fields = mapOf("username" to "alice", "password" to "pw2", "url" to "https://gitlab.com"),
        )
        val plan = ImportDedup.plan(parsed(listOf(impDup, impFresh), listOf(impWork)), listOf(existingGithub), listOf(workFolder), DedupMode.SKIP, 500L)
        assertEquals(1, plan.duplicateCount)
        assertEquals(1, plan.skippedDuplicates)
        assertEquals(1, plan.skippedDifferent)
        assertEquals(true, plan.leavesSomethingOut)
        assertEquals(0, plan.mergedCount)
        assertEquals(1, plan.toAdd.size)
        assertEquals("GitLab", plan.toAdd.single().title)
        assertEquals(workFolder.id, plan.toAdd.single().folderId)
        assertEquals(0, plan.foldersToAdd.size)
    }

    @Test
    fun mergeModePreservesExistingPasswordAddsTotpAndRemapsAttachments() {
        val impDup = VaultItem(
            id = "imp-gh",
            type = ItemType.LOGIN,
            title = "GitHub",
            fields = mapOf("username" to "alice", "password" to "other-pw", "url" to "https://github.com"),
            totpSecret = "JBSWY3DPEHPK3PXP",
            tags = listOf("dev"),
            notes = "Imported note",
        )
        val att = ImportedAttachment("imp-gh", "recovery.txt", "1234".toByteArray())
        val plan = ImportDedup.plan(parsed(listOf(impDup), attachments = listOf(att)), listOf(existingGithub), listOf(workFolder), DedupMode.MERGE, 500L)
        assertEquals(0, plan.toAdd.size)
        assertEquals(1, plan.toUpdate.size)
        assertEquals(1, plan.mergedCount)
        val merged = plan.toUpdate.single()
        assertEquals(existingGithub.id, merged.id)
        assertEquals("current-pw", merged.fields["password"])
        assertEquals("JBSWY3DPEHPK3PXP", merged.totpSecret)
        assertEquals(listOf("dev"), merged.tags)
        assertEquals("Imported note", merged.notes)
        // The file's password differs, so it stays available rather than being dropped.
        assertEquals("other-pw", merged.customFields.single { it.label == "Password (imported)" && it.secret }.value)
        assertEquals(existingGithub.id, plan.attachments.single().itemId)
    }

    @Test
    fun keepBothModeGeneratesFreshUuidOnIdCollision() {
        val sameId = existingGithub.copy(title = "GitHub Copy")
        val plan = ImportDedup.plan(parsed(listOf(sameId)), listOf(existingGithub), listOf(workFolder), DedupMode.KEEP_BOTH, 500L)
        assertEquals(1, plan.duplicateCount)
        assertEquals(1, plan.toAdd.size)
        assertNotEquals(existingGithub.id, plan.toAdd.single().id)
    }

    @Test
    fun foldersMatchByPathAndNewOnesComeWithTheirParents() {
        val nestedWork = Folder(id = "home-work", name = "Work", parentId = "home", path = "Home / Work", depth = 1)
        val impWork = Folder(id = "imp-work", name = "Work")
        val impClients = Folder(id = "imp-clients", name = "Clients", parentId = impWork.id, path = "Work / Clients", depth = 1)
        val note = VaultItem(id = "n", type = ItemType.NOTE, title = "N", folderId = impClients.id, notes = "x")
        val import = parsed(listOf(note), listOf(impWork, impClients))

        val fresh = ImportDedup.plan(import, emptyList(), listOf(nestedWork), DedupMode.SKIP, 500L)
        assertEquals(listOf("imp-work", "imp-clients"), fresh.foldersToAdd.map { it.id })

        val reused = ImportDedup.plan(import, emptyList(), listOf(workFolder, nestedWork), DedupMode.SKIP, 500L)
        assertEquals(listOf("imp-clients" to workFolder.id), reused.foldersToAdd.map { it.id to it.parentId })
    }

    @Test
    fun attachmentsThatDontFitAreCountedAndLaterOnesStillImport() {
        val note = VaultItem(id = "n", type = ItemType.NOTE, title = "N", notes = "x")
        val full = VaultItem(id = "f", title = "Full", attachments = listOf(Attachment("a", AttachmentBudget.MAX_VAULT - 10L)))
        val import = parsed(
            listOf(note),
            attachments = listOf(ImportedAttachment("n", "big", ByteArray(11)), ImportedAttachment("n", "small", ByteArray(10)), ImportedAttachment("n", "none left", ByteArray(1))),
        ).copy(missingAttachments = 1)
        val plan = ImportDedup.plan(import, listOf(full), emptyList(), DedupMode.SKIP, 500L)
        assertEquals(listOf("small"), plan.attachments.map { it.name })
        assertEquals(3, plan.lostAttachments)
        assertEquals(true, plan.leavesSomethingOut)
    }

    @Test
    fun importingTheSameThingAgainChangesNothing() {
        val incoming = existingGithub.copy(
            id = "imp",
            fields = existingGithub.fields + ("password" to "other-pw"),
            customFields = listOf(CustomField("PIN", "1", secret = true)),
            totpSecret = "JBSWY3DPEHPK3PXP",
        )
        val first = ImportDedup.plan(parsed(listOf(incoming)), listOf(existingGithub), listOf(workFolder), DedupMode.MERGE, 500L).toUpdate.single()
        for (mode in listOf(DedupMode.SKIP, DedupMode.MERGE)) {
            val again = ImportDedup.plan(parsed(listOf(incoming)), listOf(first), listOf(workFolder), mode, 600L)
            assertEquals(emptyList<VaultItem>(), again.toUpdate + again.toAdd)
            assertEquals(1, again.skippedDuplicates)
            assertEquals(0, again.skippedDifferent)
        }
    }

    @Test
    fun differentFieldsCodesAndPasskeysAreAllKept() {
        fun passkey(id: String) = Passkey("github.com", "alice", id, "dXNlcg", "key-$id")
        val existing = Passkeys.withPasskey(
            existingGithub.copy(totpSecret = "KRSXG5CTMVRXEZLU", customFields = listOf(CustomField("PIN", "1", secret = true))), passkey("AQID"), 100L,
        )
        val incoming = Passkeys.withPasskey(
            existingGithub.copy(
                id = "imp",
                fields = existingGithub.fields + ("url" to "https://www.github.com/login"),
                totpSecret = "JBSWY3DPEHPK3PXP",
                customFields = listOf(CustomField("PIN", "2", secret = true)),
            ),
            passkey("BAUG"),
            100L,
        )
        val plan = ImportDedup.plan(parsed(listOf(incoming)), listOf(existing), listOf(workFolder), DedupMode.MERGE, 500L)
        val merged = plan.toUpdate.single()
        assertEquals("KRSXG5CTMVRXEZLU", merged.totpSecret)
        assertEquals("AQID", Passkeys.of(merged)!!.credentialId)
        assertEquals("2", merged.customFields.single { it.label == "PIN (imported)" && it.secret }.value)
        assertEquals(true, merged.customFields.single { it.label == "TOTP (imported)" && it.secret }.value.contains("JBSWY3DPEHPK3PXP"))
        assertEquals(listOf("https://github.com"), merged.allUrls)
        assertEquals("BAUG", Passkeys.of(plan.toAdd.single())!!.credentialId)

        val again = ImportDedup.plan(parsed(listOf(incoming)), listOf(merged, plan.toAdd.single()), listOf(workFolder), DedupMode.MERGE, 600L)
        assertEquals(emptyList<VaultItem>(), again.toUpdate + again.toAdd)
    }

    @Test
    fun notesWithTheSameTitleButOtherTextAreBothKept() {
        val note = VaultItem(id = "n1", type = ItemType.NOTE, title = "Codes", notes = "one")
        val plan = ImportDedup.plan(parsed(listOf(note.copy(id = "n2", notes = "two"), note.copy(id = "n3"))), listOf(note), emptyList(), DedupMode.SKIP, 500L)
        assertEquals(listOf("two"), plan.toAdd.map { it.notes })
        assertEquals(1, plan.skippedDuplicates)
    }

    @Test
    fun previewListsEveryEntryWithWhatHappensToItAndNoSecrets() {
        fun login(id: String, title: String, password: String, url: String) = VaultItem(
            id = id, type = ItemType.LOGIN, title = title, fields = mapOf("username" to "alice", "password" to password, "url" to url),
        )
        val same = login("a", "GitHub", "current-pw", "https://github.com")
        val different = login("b", "GitHub", "secret-one", "https://github.com")
        val fresh = login("c", "GitLab", "secret-two", "https://gitlab.com").copy(totpSecret = "JBSWY3DPEHPK3PXP")
        val note = VaultItem(id = "d", type = ItemType.NOTE, title = "Safe", notes = "secret-three")
        val file = parsed(
            listOf(same, different, fresh, note),
            listOf(Folder(id = "f", name = "Work")),
            listOf(ImportedAttachment("c", "a.txt", ByteArray(3))),
        ).copy(missingAttachments = 2, unreadablePasskeys = 1)
        fun plan(mode: DedupMode) = ImportDedup.plan(file, listOf(existingGithub), listOf(workFolder), mode, 500L)

        val merge = plan(DedupMode.MERGE)
        assertEquals(listOf(ImportStatus.UNCHANGED, ImportStatus.UPDATED, ImportStatus.NEW, ImportStatus.NEW), merge.entries.map { it.status })
        assertEquals(listOf(ImportStatus.UNCHANGED, ImportStatus.DIFFERS, ImportStatus.NEW, ImportStatus.NEW), plan(DedupMode.SKIP).entries.map { it.status })
        assertEquals(4, plan(DedupMode.KEEP_BOTH).count(ImportStatus.NEW))
        assertEquals("alice", merge.entries.first().detail)
        assertEquals(false, listOf("current-pw", "secret-", "JBSWY3").any { it in merge.entries.toString() })

        assertEquals(listOf(ItemType.LOGIN to 3, ItemType.NOTE to 1), merge.stats.types)
        assertEquals(ImportStats(merge.stats.types, passwords = 3, codes = 1, passkeys = 1, attachments = 3, folders = 1), merge.stats)
    }
}
