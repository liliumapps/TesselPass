package com.liliumapps.tesselpass

import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryFields
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.KdbxTestSupport.at
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.KdbxTestSupport.reopen
import com.liliumapps.tesselpass.data.kdbx.KdbxHistory
import com.liliumapps.tesselpass.data.kdbx.KdbxMapper
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import java.util.UUID

class VaultDocumentTest {

    private val login = VaultItem(
        type = ItemType.LOGIN,
        title = "GitHub",
        fields = mapOf("username" to "octo", "password" to "s3cret!", "url" to "https://github.com", "appId" to "com.github.android"),
        customFields = listOf(CustomField("Recovery code", "abcd-efgh", secret = true), CustomField("Team", "core")),
        totpSecret = "JBSWY3DPEHPK3PXP",
        totpPeriod = 60,
        totpDigits = 8,
        totpAlgorithm = "SHA256",
        tags = listOf("work", "dev"),
        notes = "line one\nline two",
        favorite = true,
        createdAt = at(0).toEpochMilli(),
        updatedAt = at(0).toEpochMilli(),
    )

    private fun entryOf(database: KeePassDatabase, id: String): Entry =
        allEntries(database.content.group).single { it.uuid.toString() == id }

    private fun allEntries(group: Group): List<Entry> = group.entries + group.groups.flatMap(::allEntries)

    @Test
    fun login_isStoredInKeePassXcFields() {
        val database = VaultDocument.upsertItem(newDatabase(), login, at(0))
        val fields = entryOf(database, login.id).fields
        assertEquals("GitHub", fields["Title"]?.content)
        assertEquals("octo", fields["UserName"]?.content)
        assertEquals("s3cret!", fields["Password"]?.content)
        assertTrue(fields["Password"] is EntryValue.Encrypted)
        assertEquals("https://github.com", fields["URL"]?.content)
        assertEquals("line one\nline two", fields["Notes"]?.content)
        assertEquals("com.github.android", fields["AndroidApp"]?.content)
        assertTrue(fields["Recovery code"] is EntryValue.Encrypted)
        assertTrue(fields["Team"] is EntryValue.Plain)
        val otp = fields["otp"]?.content.orEmpty()
        assertTrue(otp, otp.startsWith("otpauth://totp/GitHub:octo?secret=JBSWY3DPEHPK3PXP"))
        assertTrue(otp, otp.contains("period=60") && otp.contains("digits=8") && otp.contains("algorithm=SHA256"))
        assertEquals(listOf("work", "dev"), entryOf(database, login.id).tags)
    }

    @Test
    fun everyItemType_roundTripsThroughAKdbxFile() {
        var database = newDatabase()
        val items = ItemType.entries.map { type ->
            VaultItem(
                type = type,
                title = type.displayName,
                fields = type.schema.associate { it.key to "${type.name}-${it.key}" },
                customFields = listOf(CustomField("Extra", "value", secret = false)),
                notes = "notes for ${type.name}",
                createdAt = at(0).toEpochMilli(),
            )
        }
        items.forEach { database = VaultDocument.upsertItem(database, it, at(0)) }
        val projected = VaultDocument.project(reopen(database)).items.associateBy { it.id }
        for (item in items) {
            val back = projected.getValue(item.id)
            assertEquals(item.type, back.type)
            assertEquals(item.title, back.title)
            assertEquals(item.fields, back.fields)
            assertEquals(item.customFields, back.customFields)
            assertEquals(item.notes, back.notes)
        }
    }

    @Test
    fun login_roundTripsIncludingTotpAndFavorite() {
        val back = VaultDocument.project(reopen(VaultDocument.upsertItem(newDatabase(), login, at(0)))).items.single()
        assertEquals(login.copy(passwordUpdatedAt = back.passwordUpdatedAt), back)
        assertEquals(at(0).toEpochMilli(), back.passwordUpdatedAt)
    }

    @Test
    fun keePassXcEntry_withoutTesselPassData_readsAsLogin() {
        val entry = Entry(
            uuid = UUID.randomUUID(),
            fields = EntryFields.of(
                "Title" to EntryValue.Plain("Mail"),
                "UserName" to EntryValue.Plain("me@example.com"),
                "Password" to EntryValue.Encrypted(EncryptedValue.fromString("pw")),
                "URL" to EntryValue.Plain(""),
                "Notes" to EntryValue.Plain(""),
                "PIN" to EntryValue.Encrypted(EncryptedValue.fromString("1234")),
                "otp" to EntryValue.Encrypted(EncryptedValue.fromString("otpauth://totp/Mail:me?secret=JBSWY3DPEHPK3PXP&period=30&digits=6&issuer=Mail")),
            ),
        )
        val item = KdbxMapper.toItem(entry, folderId = null, deleted = false)
        assertEquals(ItemType.LOGIN, item.type)
        assertEquals("me@example.com", item.fields["username"])
        assertEquals("pw", item.fields["password"])
        assertEquals(listOf(CustomField("PIN", "1234", secret = true)), item.customFields)
        assertEquals("JBSWY3DPEHPK3PXP", item.totpSecret)
    }

    @Test
    fun legacyKeePassXcTotp_isReadAndRewrittenAsOtp() {
        val entry = Entry(
            uuid = UUID.randomUUID(),
            fields = EntryFields.createDefault() + listOf(
                "TOTP Seed" to EntryValue.Encrypted(EncryptedValue.fromString("JBSWY3DPEHPK3PXP")),
                "TOTP Settings" to EntryValue.Plain("60;8"),
            ),
        )
        val item = KdbxMapper.toItem(entry, null, false)
        assertEquals("JBSWY3DPEHPK3PXP", item.totpSecret)
        assertEquals(60, item.totpPeriod)
        assertEquals(8, item.totpDigits)
        assertTrue(item.customFields.isEmpty())
        val written = KdbxMapper.toEntry(entry, item, at(1), KdbxHistory.Limits(10)).fields
        assertTrue(written["otp"]?.content.orEmpty().contains("period=60"))
        assertNull(written["TOTP Seed"])
    }

    @Test
    fun steamTotp_isAWorkingCode() {
        val uri = "otpauth://totp/Steam:me?secret=JBSWY3DPEHPK3PXP&period=30&digits=5&encoder=steam"
        val entry = Entry(
            uuid = UUID.randomUUID(),
            fields = EntryFields.createDefault() + ("otp" to EntryValue.Encrypted(EncryptedValue.fromString(uri))),
        )
        val item = KdbxMapper.toItem(entry, null, false)
        assertEquals("JBSWY3DPEHPK3PXP", item.totpSecret)
        assertTrue(item.totpSteam)
        assertTrue(item.customFields.isEmpty())
        assertTrue(KdbxMapper.toEntry(entry, item, at(1), KdbxHistory.Limits(10)).fields["otp"]?.content.orEmpty().contains("encoder=steam"))
    }

    @Test
    fun customFieldNamedLikeASchemaField_getsAUniqueKey() {
        val item = login.copy(customFields = listOf(CustomField("AndroidApp", "dup"), CustomField("Title", "dup2")))
        val fields = KdbxMapper.toEntry(null, item, at(0), KdbxHistory.Limits(10)).fields
        assertEquals("com.github.android", fields["AndroidApp"]?.content)
        assertEquals("dup", fields["AndroidApp (2)"]?.content)
        assertEquals("dup2", fields["Title (2)"]?.content)
    }

    @Test
    fun edits_pushHistory_andDrivePasswordHistory() {
        var database = VaultDocument.upsertItem(newDatabase(), login, at(0))
        database = VaultDocument.upsertItem(database, login.copy(notes = "edited", updatedAt = at(10).toEpochMilli()), at(10))
        database = VaultDocument.upsertItem(database, login.copy(fields = login.fields + ("password" to "n3w"), updatedAt = at(20).toEpochMilli()), at(20))
        database = reopen(database)
        assertEquals(2, entryOf(database, login.id).history.size)
        assertEquals(listOf("s3cret!" to at(20).toEpochMilli()), VaultDocument.passwordHistory(database, login.id))
        assertEquals(at(20).toEpochMilli(), VaultDocument.project(database).items.single().passwordUpdatedAt)
    }

    @Test
    fun unchangedSave_andFavoriteToggle_addNoHistory() {
        var database = VaultDocument.upsertItem(newDatabase(), login, at(0))
        database = VaultDocument.upsertItem(database, login, at(5))
        database = VaultDocument.setFavorite(database, login.id, favorite = false, now = at(6))
        assertTrue(entryOf(database, login.id).history.isEmpty())
        assertFalse(VaultDocument.project(database).items.single().favorite)
    }

    @Test
    fun history_isCappedAtMetaHistoryMaxItems() {
        var database = VaultDocument.upsertItem(newDatabase(), login, at(0))
        repeat(15) { i ->
            database = VaultDocument.upsertItem(database, login.copy(notes = "v$i"), at(i + 1L))
        }
        assertEquals(database.content.meta.historyMaxItems, entryOf(database, login.id).history.size)
    }

    @Test
    fun trash_usesTheRecycleBin_andRestoresToTheFolder() {
        val folder = Folder(name = "Work")
        var database = VaultDocument.upsertFolder(newDatabase(), folder, at(0))
        database = VaultDocument.upsertItem(database, login.copy(folderId = folder.id), at(0))
        database = VaultDocument.moveToTrash(database, login.id, at(10))

        val binId = database.content.meta.recycleBinUuid!!
        val bin = database.content.group.groups.single { it.uuid == binId }
        assertEquals(login.id, bin.entries.single().uuid.toString())
        val trashed = VaultDocument.project(reopen(database)).items.single()
        assertTrue(trashed.deleted)
        assertEquals(at(10).toEpochMilli(), trashed.deletedAt)
        assertEquals(folder.id, trashed.folderId)

        database = VaultDocument.restoreFromTrash(database, login.id, at(20))
        val restored = VaultDocument.project(database).items.single()
        assertFalse(restored.deleted)
        assertEquals(folder.id, restored.folderId)
        // The bin is a KeePass group, not a folder.
        assertEquals(listOf("Work"), VaultDocument.project(database).folders.map { it.name })
    }

    @Test
    fun deleteForever_recordsADeletedObject() {
        var database = VaultDocument.upsertItem(newDatabase(), login, at(0))
        database = VaultDocument.moveToTrash(database, login.id, at(1))
        database = VaultDocument.emptyTrash(database, at(2))
        assertTrue(VaultDocument.project(database).items.isEmpty())
        assertTrue(database.content.deletedObjects.any { it.id.toString() == login.id })
    }

    @Test
    fun deleteFolder_movesItemsToTheRoot() {
        val folder = Folder(name = "Work")
        var database = VaultDocument.upsertFolder(newDatabase(), folder, at(0))
        database = VaultDocument.upsertItem(database, login.copy(folderId = folder.id), at(0))
        database = VaultDocument.deleteFolder(database, folder.id, at(5))
        val projection = VaultDocument.project(database)
        assertTrue(projection.folders.isEmpty())
        assertNull(projection.items.single().folderId)
        assertTrue(database.content.deletedObjects.any { it.id.toString() == folder.id })
    }

    @Test
    fun folderMetadata_survivesASave() {
        val folder = Folder(name = "Family", colorIndex = 3, iconKey = "home", sortOrder = 2)
        val back = VaultDocument.project(reopen(VaultDocument.upsertFolder(newDatabase(), folder, at(0)))).folders.single()
        assertEquals(folder, back)
    }

    @Test
    fun nestedGroupsFromOtherClients_areListedAsFolders() {
        val child = Group(uuid = UUID.randomUUID(), name = "Child", entries = listOf(KdbxMapper.toEntry(null, login, at(0), KdbxHistory.Limits(10))))
        val parent = Group(uuid = UUID.randomUUID(), name = "Parent", groups = listOf(child))
        val database = newDatabase().modifyContent { copy(group = group.copy(groups = group.groups + parent)) }
        val projection = VaultDocument.project(database)
        assertEquals(setOf("Parent", "Child"), projection.folders.map { it.name }.toSet())
        assertEquals(child.uuid.toString(), projection.items.single().folderId)
    }

    @Test
    fun unmodelledEntryData_survivesAnEdit() {
        val base = KdbxMapper.toEntry(null, login, at(0), KdbxHistory.Limits(10))
        val withExtras = base.copy(foregroundColor = "#FF0000", overrideUrl = "cmd://x")
        val database = newDatabase().modifyContent { copy(group = group.copy(entries = listOf(withExtras))) }
        val edited = VaultDocument.upsertItem(database, login.copy(notes = "changed"), at(5))
        val entry = entryOf(reopen(edited), login.id)
        assertEquals("#FF0000", entry.foregroundColor)
        assertEquals("cmd://x", entry.overrideUrl)
    }
}
