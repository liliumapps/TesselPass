package com.liliumapps.tesselpass

import app.keemobile.kotpass.constants.MemoryProtectionFlag
import app.keemobile.kotpass.database.modifiers.modifyMeta
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.KdbxTestSupport.at
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.KdbxTestSupport.reopen
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.SecurityAnalyzer
import com.liliumapps.tesselpass.domain.VaultItem

class KdbxStandardFieldsTest {

    private val item = VaultItem(
        title = "Bank",
        fields = mapOf("username" to "me", "password" to "123"),
        createdAt = at(0).toEpochMilli(),
    )

    private fun entry(db: app.keemobile.kotpass.database.KeePassDatabase): Entry {
        fun all(g: Group): List<Entry> = g.entries + g.groups.flatMap(::all)
        return all(db.content.group).single()
    }

    @Test
    fun attachments_roundTripAndKeepHistory() {
        var db = VaultDocument.upsertItem(newDatabase(), item, at(0))
        val pdf = "%PDF-1.7 statement".toByteArray()
        val (withFile, name) = VaultDocument.addAttachment(db, item.id, "statement.pdf", pdf, at(10))
        db = reopen(withFile)
        assertEquals("statement.pdf", name)
        val projected = VaultDocument.project(db).items.single()
        assertEquals(listOf("statement.pdf"), projected.attachments.map { it.name })
        assertEquals(pdf.size.toLong(), projected.attachments.single().size)
        assertArrayEquals(pdf, VaultDocument.attachmentContent(db, item.id, "statement.pdf"))
        assertEquals(1, entry(db).history.size)

        // Same name again gets a unique one, as KeePass requires.
        val (_, second) = VaultDocument.addAttachment(db, item.id, "statement.pdf", "other".toByteArray(), at(20))
        assertEquals("statement (2).pdf", second)

        // Removing keeps the content for the history version that still references it.
        db = reopen(VaultDocument.removeAttachment(db, item.id, "statement.pdf", at(30)))
        assertTrue(VaultDocument.project(db).items.single().attachments.isEmpty())
        assertEquals(2, entry(db).history.size)
        assertEquals("statement.pdf", entry(db).history.last().binaries.single().name)
    }

    @Test
    fun editingAnItem_keepsItsAttachments() {
        var db = VaultDocument.upsertItem(newDatabase(), item, at(0))
        db = VaultDocument.addAttachment(db, item.id, "a.txt", "hi".toByteArray(), at(5)).first
        db = VaultDocument.upsertItem(db, item.copy(notes = "edited"), at(10))
        assertEquals(listOf("a.txt"), VaultDocument.project(reopen(db)).items.single().attachments.map { it.name })
    }

    @Test
    fun expiry_roundTrips_andCanBeCleared() {
        val expires = at(86_400).toEpochMilli()
        var db = reopen(VaultDocument.upsertItem(newDatabase(), item.copy(expiresAt = expires), at(0)))
        val back = VaultDocument.project(db).items.single()
        assertEquals(expires, back.expiresAt)
        assertTrue(back.isExpired(at(90_000).toEpochMilli()))
        assertTrue(entry(db).times!!.expires)

        db = VaultDocument.upsertItem(db, back.copy(expiresAt = null), at(10))
        assertNull(VaultDocument.project(db).items.single().expiresAt)
        assertFalse(entry(db).times!!.expires)
    }

    @Test
    fun excludeFromReports_isKdbxQualityCheck_andSkippedByTheReport() {
        val db = reopen(VaultDocument.upsertItem(newDatabase(), item.copy(excludeFromReports = true), at(0)))
        assertFalse(entry(db).qualityCheck)
        val items = VaultDocument.project(db).items
        assertTrue(items.single().excludeFromReports)
        assertEquals(0, SecurityAnalyzer.analyze(items, at(0).toEpochMilli()).total)
    }

    @Test
    fun memoryProtectionSettings_areHonoured() {
        val base = newDatabase().modifyMeta {
            copy(memoryProtection = setOf(MemoryProtectionFlag.Password, MemoryProtectionFlag.UserName))
        }
        val fields = entry(VaultDocument.upsertItem(base, item, at(0))).fields
        assertTrue(fields["UserName"] is EntryValue.Encrypted)
        assertTrue(fields["Password"] is EntryValue.Encrypted)
        assertTrue(fields["Title"] is EntryValue.Plain)
    }

    @Test
    fun extraUrlsAndAndroidAppUrls_areRecognised() {
        val withUrls = item.copy(
            fields = item.fields + ("url" to "https://bank.example"),
            customFields = listOf(
                CustomField("KP2A_URL", "https://login.bank.example"),
                CustomField("KP2A_URL_1", "androidapp://com.bank.app"),
                CustomField("Other", "https://ignored.example"),
            ),
        )
        assertEquals(
            listOf("https://bank.example", "https://login.bank.example", "androidapp://com.bank.app"),
            withUrls.allUrls,
        )
        assertEquals("com.bank.app", withUrls.androidAppId)
    }
}
