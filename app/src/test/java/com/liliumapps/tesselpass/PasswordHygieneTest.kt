package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.KdbxTestSupport.at
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.credentials.Passkey
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Duplicates
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.IssueKind
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.SecurityAnalyzer
import com.liliumapps.tesselpass.domain.VaultItem
import java.util.concurrent.TimeUnit

/** Expiring soon, duplicate entries and merging them, and moving many items at once. */
class PasswordHygieneTest {

    private val now = TimeUnit.DAYS.toMillis(20_000)
    private fun days(n: Int) = TimeUnit.DAYS.toMillis(n.toLong())

    private fun login(title: String, username: String, url: String, password: String = "Correct-Horse-Battery-9", updatedAt: Long = now) =
        VaultItem(
            type = ItemType.LOGIN,
            title = title,
            fields = mapOf("username" to username, "password" to password, "url" to url),
            createdAt = updatedAt,
            updatedAt = updatedAt,
            passwordUpdatedAt = updatedAt,
        )

    @Test
    fun expiringSoonIsAHeadsUpNotAnIssue() {
        val soon = login("Soon", "a", "https://a.example", password = "tundra-Walrus-Opal-71").copy(expiresAt = now + days(10))
        val later = login("Later", "b", "https://b.example", password = "quiver-Mango-Basalt-38").copy(expiresAt = now + days(90))
        val gone = login("Gone", "c", "https://c.example", password = "lantern-Fjord-Cobalt-52").copy(expiresAt = now - days(1))
        val report = SecurityAnalyzer.analyze(listOf(soon, later, gone), now)
        assertEquals(listOf(soon.id), report.expiringSoon.map { it.itemId })
        assertEquals(10, report.expiringSoon.single().count)
        assertEquals(IssueKind.EXPIRING_SOON, report.expiringSoon.single().kind)
        assertEquals(listOf(gone.id), report.expired.map { it.itemId })
        // Only the expired one counts as an issue (the passwords are strong and unique).
        assertEquals(1, report.issueCount)
        assertTrue(SecurityAnalyzer.expiresSoon(soon, now))
        assertFalse(SecurityAnalyzer.expiresSoon(gone, now))
    }

    @Test
    fun findsTheSameAccountSavedTwice() {
        val a = login("GitHub", "Octo", "https://www.github.com/login", updatedAt = now - days(5))
        val b = login("github", "octo", "github.com", password = "other-Password-42", updatedAt = now)
        val otherUser = login("GitHub", "someone", "https://github.com")
        val otherType = a.copy(id = "x", type = ItemType.SERVER, fields = mapOf("host" to "github.com", "username" to "octo"))
        val trashed = b.copy(id = "y", deleted = true)
        val groups = SecurityAnalyzer.duplicates(listOf(a, b, otherUser, otherType, trashed))
        assertEquals(1, groups.size)
        // Newest first.
        assertEquals(listOf(b.id, a.id), groups.single().items.map { it.itemId })
    }

    @Test
    fun needsASiteOrUsernameToCallItADuplicate() {
        val note1 = VaultItem(type = ItemType.NOTE, title = "Recipe")
        val note2 = VaultItem(type = ItemType.NOTE, title = "Recipe")
        assertNull(SecurityAnalyzer.duplicateKey(note1))
        assertTrue(SecurityAnalyzer.duplicates(listOf(note1, note2)).isEmpty())
        assertEquals("example.com", SecurityAnalyzer.hostOf("https://user@Example.com:8443/path?q=1"))
        assertEquals("[2001:db8::1]", SecurityAnalyzer.hostOf("https://[2001:db8::1]:8443/login"))
        assertEquals("[2001:db8::2]", SecurityAnalyzer.hostOf("https://[2001:db8::2]/login"))
    }

    @Test
    fun expiredCardInEmptySecretVaultReducesScoreAndExcludedDuplicatesAreSkipped() {
        val expiredCard = VaultItem(
            type = ItemType.CARD,
            title = "Visa",
            fields = mapOf("number" to "4111 1111 1111 1111"),
            expiresAt = now - days(1),
        )
        val report = SecurityAnalyzer.analyze(listOf(expiredCard), now)
        assertEquals(1, report.expired.size)
        assertTrue(report.score < 100)

        val a = login("GitHub", "octo", "https://github.com").copy(excludeFromReports = true)
        val b = login("GitHub", "octo", "https://github.com")
        assertTrue(SecurityAnalyzer.duplicates(listOf(a, b)).isEmpty())
    }

    @Test
    fun mergingKeepsTheChosenValuesAndFillsGaps() {
        val keep = login("GitHub", "octo", "https://github.com", password = "keep-Password-1")
            .copy(fields = mapOf("username" to "octo", "password" to "keep-Password-1", "url" to "https://github.com"), tags = listOf("Work"), notes = "main")
        val other = login("GitHub", "octo", "https://github.com", password = "old-Password-2").copy(
            tags = listOf("work", "dev"),
            notes = "recovery codes in the safe",
            totpSecret = "JBSWY3DPEHPK3PXP",
            customFields = listOf(CustomField("Team", "core")),
            favorite = true,
            fields = mapOf("username" to "octo", "password" to "old-Password-2", "url" to "https://github.com", "appId" to "com.github.android"),
        )
        val merged = Duplicates.merge(keep, listOf(other))
        assertEquals("keep-Password-1", merged.fields["password"])
        assertEquals("com.github.android", merged.fields["appId"])
        assertEquals(listOf("Work", "dev"), merged.tags)
        assertEquals("main\n\nrecovery codes in the safe", merged.notes)
        assertEquals("JBSWY3DPEHPK3PXP", merged.totpSecret)
        assertEquals(listOf(CustomField("Team", "core")), merged.customFields)
        assertTrue(merged.favorite)
        // Merging again changes nothing more.
        assertEquals(merged, Duplicates.merge(merged, listOf(other)))
    }

    @Test
    fun mergingPreservesAppSignaturesAndDoesNotCorruptPasskeys() {
        val sigA = "aa".repeat(32)
        val sigB = "bb".repeat(32)
        val keep = Passkeys.withPasskey(
            AppLinks.withApp(login("GitHub", "octo", "https://github.com"), "com.app.a", sigA, now),
            Passkey("github.com", "octo", "keep-cred-id", "user-a", "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----"),
            now,
        )
        val other = AppLinks.withApp(login("GitHub", "octo", "https://github.com"), "com.app.b", sigB, now).copy(
            customFields = AppLinks.withApp(login("GitHub", "octo", "https://github.com"), "com.app.b", sigB, now).customFields +
                CustomField("KPEX_PASSKEY_GENERATED_USER_ID", "evil-override-id"),
        )
        val merged = Duplicates.merge(keep, listOf(other))
        assertEquals(sigA, AppLinks.recordedSignature(merged, "com.app.a"))
        assertEquals(sigB, AppLinks.recordedSignature(merged, "com.app.b"))
        assertEquals("keep-cred-id", Passkeys.of(merged)?.credentialId)
    }

    @Test
    fun movingAnItemKeepsItsHistory() {
        val folder = Folder(name = "Work")
        val item = login("GitHub", "octo", "https://github.com")
        var db = VaultDocument.upsertFolder(newDatabase(), folder, at(0))
        db = VaultDocument.upsertItem(db, item, at(0))
        db = VaultDocument.upsertItem(db, item.copy(fields = item.fields + ("password" to "changed-Password-3")), at(1))
        val before = VaultDocument.passwordHistory(db, item.id)
        db = VaultDocument.moveItem(db, item.id, folder.id, at(2))
        val moved = VaultDocument.project(db).items.single { it.id == item.id }
        assertEquals(folder.id, moved.folderId)
        assertEquals("changed-Password-3", moved.fields["password"])
        assertEquals(before, VaultDocument.passwordHistory(db, item.id))
        // And back out of any folder.
        db = VaultDocument.moveItem(db, item.id, null, at(3))
        assertNull(VaultDocument.project(db).items.single { it.id == item.id }.folderId)
    }

    @Test
    fun deletesAnOldPasswordOrTheWholeHistory() {
        val item = login("GitHub", "octo", "https://github.com", password = "first-Password-1")
        var db = VaultDocument.upsertItem(newDatabase(), item, at(0))
        db = VaultDocument.upsertItem(db, item.copy(fields = item.fields + ("password" to "second-Password-2")), at(10))
        db = VaultDocument.upsertItem(db, item.copy(fields = item.fields + ("password" to "third-Password-3")), at(20))
        assertEquals(listOf("second-Password-2", "first-Password-1"), VaultDocument.passwordHistory(db, item.id).map { it.first })

        val withoutFirst = VaultDocument.deleteFromHistory(db, item.id, "first-Password-1")
        assertEquals(listOf("second-Password-2"), VaultDocument.passwordHistory(withoutFirst, item.id).map { it.first })
        assertEquals("third-Password-3", VaultDocument.project(withoutFirst).items.single().fields["password"])

        val cleared = VaultDocument.deleteFromHistory(db, item.id, null)
        assertTrue(VaultDocument.passwordHistory(cleared, item.id).isEmpty())
        assertEquals("third-Password-3", VaultDocument.project(cleared).items.single().fields["password"])
    }

    @Test
    fun customFieldKindsSurviveASave() {
        val item = VaultItem(
            type = ItemType.LOGIN,
            title = "Club",
            customFields = listOf(
                CustomField("Member page", "https://club.example/me").withKind(FieldKind.URL),
                CustomField("Contact", "desk@club.example").withKind(FieldKind.EMAIL),
                CustomField("Locker", "4417").withKind(FieldKind.NUMBER),
                CustomField("Directions", "Gate B\nSecond floor").withKind(FieldKind.MULTILINE),
                CustomField("PIN", "0000").withKind(FieldKind.SECRET),
                CustomField("Plain", "text"),
                CustomField("Renewal", "2031-04-15").withKind(FieldKind.DATE),
                CustomField("Front desk", "+1 555 0100").withKind(FieldKind.PHONE),
            ),
        )
        val db = KdbxTestSupport.reopen(VaultDocument.upsertItem(newDatabase(), item, at(0)))
        val back = VaultDocument.project(db).items.single().customFields.associate { it.label to it.kind }
        assertEquals(
            mapOf(
                "Member page" to FieldKind.URL, "Contact" to FieldKind.EMAIL, "Locker" to FieldKind.NUMBER,
                "Directions" to FieldKind.MULTILINE, "PIN" to FieldKind.SECRET, "Plain" to FieldKind.TEXT,
                "Renewal" to FieldKind.DATE, "Front desk" to FieldKind.PHONE,
            ),
            back,
        )
        assertTrue(VaultDocument.project(db).items.single().customFields.single { it.label == "PIN" }.secret)
        // Changing only a kind is saved (it's Tessel Pass metadata, not a new version).
        val relabelled = item.copy(customFields = item.customFields.map { if (it.label == "Locker") it.withKind(FieldKind.TEXT) else it })
        val db2 = VaultDocument.upsertItem(db, relabelled, at(10))
        assertEquals(FieldKind.TEXT, VaultDocument.project(db2).items.single().customFields.single { it.label == "Locker" }.kind)
    }
}
