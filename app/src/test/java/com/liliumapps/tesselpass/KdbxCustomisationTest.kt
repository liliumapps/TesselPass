package com.liliumapps.tesselpass

import app.keemobile.kotpass.constants.GroupOverride
import app.keemobile.kotpass.constants.PredefinedIcon
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.modifiers.modifyMeta
import app.keemobile.kotpass.models.CustomIcon
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import com.liliumapps.tesselpass.KdbxTestSupport.at
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.KdbxTestSupport.reopen
import com.liliumapps.tesselpass.data.kdbx.KdbxMapper
import com.liliumapps.tesselpass.data.kdbx.KdbxMerge
import com.liliumapps.tesselpass.data.kdbx.KdbxTemplates
import com.liliumapps.tesselpass.data.kdbx.KdbxTree
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemIcon
import com.liliumapps.tesselpass.domain.ItemTemplate
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.TemplateField
import com.liliumapps.tesselpass.domain.VaultItem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Item icons and item templates in the vault file (Tessel Pass Pro customisation). */
class KdbxCustomisationTest {

    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3)
    private val otherPng = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 9, 9)

    private fun login(icon: ItemIcon? = null) = VaultItem(
        type = ItemType.LOGIN,
        title = "Bank",
        fields = mapOf("username" to "me", "password" to "pw"),
        icon = icon,
        createdAt = at(0).toEpochMilli(),
        updatedAt = at(0).toEpochMilli(),
    )

    private fun entryOf(database: KeePassDatabase, id: String): Entry =
        KdbxTree.allEntries(database.content.group).single { it.uuid.toString() == id }

    private fun item(database: KeePassDatabase, id: String) = VaultDocument.project(database).items.single { it.id == id }

    // ---- Standard icons ---------------------------------------------------------------

    @Test
    fun symbol_isWrittenAsTheClosestStandardIcon_andReadBackExactly() {
        val bitcoin = login(ItemIcon.Symbol("bitcoin"))
        val database = reopen(VaultDocument.upsertItem(newDatabase(), bitcoin, at(0)))
        val entry = entryOf(database, bitcoin.id)
        assertEquals(PredefinedIcon.Money, entry.icon)
        assertNull(entry.customIconUuid)
        assertEquals("bitcoin", entry.customData[KdbxMapper.DATA_ICON]?.value)
        assertEquals(ItemIcon.Symbol("bitcoin"), item(database, bitcoin.id).icon)
    }

    @Test
    fun noIcon_isKeePassDefaultKey() {
        val plain = login()
        val database = VaultDocument.upsertItem(newDatabase(), plain, at(0))
        assertEquals(PredefinedIcon.Key, entryOf(database, plain.id).icon)
        assertNull(item(database, plain.id).icon)
    }

    @Test
    fun keePassXcStandardIcons_readAsTheirOwnSymbol() {
        val plain = login()
        var database = VaultDocument.upsertItem(newDatabase(), plain, at(0))
        val edited = entryOf(database, plain.id).copy(icon = PredefinedIcon.HomeBanking)
        database = KdbxTree.withRoot(database, KdbxTree.replaceEntry(database.content.group, edited))
        // KeePass names ID 37 "HomeBanking"; its image, and the spec, is a percentage.
        assertEquals(ItemIcon.Symbol("percent"), item(database, plain.id).icon)
    }

    @Test
    fun iconChangedInKeePassXc_winsOverTheSavedSymbol() {
        val star = login(ItemIcon.Symbol("star"))
        var database = VaultDocument.upsertItem(newDatabase(), star, at(0))
        val edited = entryOf(database, star.id).copy(icon = PredefinedIcon.Email)
        database = KdbxTree.withRoot(database, KdbxTree.replaceEntry(database.content.group, edited))
        assertEquals(ItemIcon.Symbol("email"), item(database, star.id).icon)
    }

    @Test
    fun readingAndSavingUnchanged_keepsTheEntryAsItIs() {
        val plain = login()
        var database = VaultDocument.upsertItem(newDatabase(), plain, at(0))
        val edited = entryOf(database, plain.id).copy(icon = PredefinedIcon.Notepad)
        database = KdbxTree.withRoot(database, KdbxTree.replaceEntry(database.content.group, edited))
        val again = VaultDocument.upsertItem(database, item(database, plain.id), at(100))
        assertEquals(edited, entryOf(again, plain.id))
    }

    @Test
    fun changingTheIcon_keepsTheOldVersionInHistory() {
        val plain = login()
        val database = VaultDocument.upsertItem(newDatabase(), plain, at(0))
        val updated = VaultDocument.upsertItem(database, plain.copy(icon = ItemIcon.Symbol("bank")), at(60))
        val entry = entryOf(updated, plain.id)
        assertEquals(PredefinedIcon.Money, entry.icon) // "bank" is written as the money icon
        assertEquals(1, entry.history.size)
        assertEquals(PredefinedIcon.Key, entry.history.single().icon)
    }

    // ---- Custom icons -----------------------------------------------------------------

    @Test
    fun image_isStoredOnceAsACustomIcon_andSurvivesTheFile() {
        val iconId = UUID.randomUUID().toString()
        val first = login(ItemIcon.Image(iconId, png))
        val second = login(ItemIcon.Image(UUID.randomUUID().toString(), png.copyOf()))
        var database = VaultDocument.upsertItem(newDatabase(), first, at(0))
        database = reopen(VaultDocument.upsertItem(database, second, at(0)))
        val icons = database.content.meta.customIcons
        assertEquals(1, icons.size)
        assertArrayEquals(png, icons[UUID.fromString(iconId)]?.data)
        // The same picture picked again refers to the stored one.
        assertEquals(UUID.fromString(iconId), entryOf(database, second.id).customIconUuid)
        assertEquals(ItemIcon.Image(iconId, png), item(database, first.id).icon)
        assertNull(entryOf(database, first.id).customData[KdbxMapper.DATA_ICON])
    }

    @Test
    fun customIconsFromKeePassXc_displayAsTheyAre() {
        val plain = login()
        val iconId = UUID.randomUUID()
        var database = VaultDocument.upsertItem(newDatabase(), plain, at(0))
            .modifyMeta { copy(customIcons = customIcons + (iconId to CustomIcon(png, "favicon", at(0)))) }
        val edited = entryOf(database, plain.id).copy(customIconUuid = iconId, icon = PredefinedIcon.World)
        database = KdbxTree.withRoot(database, KdbxTree.replaceEntry(database.content.group, edited))
        assertEquals(ItemIcon.Image(iconId.toString(), png), item(database, plain.id).icon)
        // Favoriting goes through the item without the image; the icon stays.
        database = VaultDocument.setFavorite(database, plain.id, true, at(10))
        assertEquals(iconId, entryOf(database, plain.id).customIconUuid)
        assertEquals(PredefinedIcon.World, entryOf(database, plain.id).icon)
    }

    @Test
    fun replacedIcon_isDroppedOnceNothingUsesIt() {
        val iconId = UUID.randomUUID().toString()
        val first = login(ItemIcon.Image(iconId, png))
        var database = VaultDocument.upsertItem(newDatabase().modifyMeta { copy(historyMaxItems = 0) }, first, at(0))
        database = VaultDocument.upsertItem(database, first.copy(icon = ItemIcon.Image(UUID.randomUUID().toString(), otherPng)), at(60))
        val icons = database.content.meta.customIcons
        assertEquals(1, icons.size)
        assertArrayEquals(otherPng, icons.values.single().data)
    }

    @Test
    fun replacedIcon_staysWhileHistoryOrAnotherItemUsesIt() {
        val iconId = UUID.randomUUID().toString()
        val first = login(ItemIcon.Image(iconId, png))
        var database = VaultDocument.upsertItem(newDatabase(), first, at(0))
        database = VaultDocument.upsertItem(database, first.copy(icon = ItemIcon.Symbol("star")), at(60))
        assertTrue(UUID.fromString(iconId) in database.content.meta.customIcons)

        // Once the history version goes too, so does the icon.
        database = VaultDocument.moveToTrash(database, first.id, at(70))
        database = VaultDocument.deleteForever(database, first.id, at(80))
        assertTrue(database.content.meta.customIcons.isEmpty())
    }

    @Test
    fun unusedIconsThatWereNeverOurs_areLeftAlone() {
        val stray = UUID.randomUUID()
        var database = newDatabase().modifyMeta { copy(customIcons = customIcons + (stray to CustomIcon(png, "", at(0)))) }
        val plain = login(ItemIcon.Image(UUID.randomUUID().toString(), otherPng))
        database = VaultDocument.upsertItem(database, plain, at(0))
        database = VaultDocument.upsertItem(database, plain.copy(icon = null), at(10))
        assertTrue(stray in database.content.meta.customIcons)
    }

    @Test
    fun merge_bringsTheCustomIconsOfMergedEntries() {
        val plain = login()
        val iconId = UUID.randomUUID()
        val local = VaultDocument.upsertItem(newDatabase(), plain, at(0))
        var theirs = local.modifyMeta { copy(customIcons = customIcons + (iconId to CustomIcon(png, "", at(5)))) }
        val edited = entryOf(theirs, plain.id).copy(customIconUuid = iconId, times = entryOf(theirs, plain.id).times?.copy(lastModificationTime = at(10)))
        theirs = KdbxTree.withRoot(theirs, KdbxTree.replaceEntry(theirs.content.group, edited))
        val merged = KdbxMerge.merge(local, theirs, at(20)).database
        assertEquals(ItemIcon.Image(iconId.toString(), png), item(merged, plain.id).icon)
    }

    // ---- Templates --------------------------------------------------------------------

    private val library = ItemTemplate(
        name = "Library card",
        icon = ItemIcon.Symbol("book"),
        fields = listOf(
            TemplateField("Library", FieldKind.TEXT),
            TemplateField("Card number", FieldKind.TEXT, monospace = true),
            TemplateField("PIN", FieldKind.SECRET, monospace = true),
            TemplateField("Website", FieldKind.URL),
            TemplateField("Address", FieldKind.MULTILINE),
        ),
    )

    @Test
    fun template_isAKeePassTemplateEntry_andRoundTripsThroughTheFile() {
        val database = reopen(KdbxTemplates.upsert(newDatabase(), library, at(0)))
        val groupId = database.content.meta.entryTemplatesGroup
        val group = KdbxTree.findGroup(database.content.group, groupId!!)!!
        assertEquals(KdbxTemplates.GROUP_NAME, group.name)
        assertEquals(GroupOverride.Disabled, group.enableSearching)
        val entry = group.entries.single()
        assertEquals("Library card", entry.fields["Title"]?.content)
        assertEquals("", entry.fields["PIN"]?.content)
        assertTrue(entry.fields["PIN"] is EntryValue.Encrypted)
        assertTrue(entry.fields["Library"] is EntryValue.Plain)
        assertNull(entry.customData[KdbxMapper.DATA_TYPE])

        val read = VaultDocument.project(database).templates.single()
        assertEquals(library, read)
    }

    @Test
    fun templatesGroup_isNotAFolder_andItsEntriesAreNotItems() {
        var database = VaultDocument.upsertItem(newDatabase(), login(), at(0))
        database = VaultDocument.upsertFolder(database, Folder(name = "Work"), at(0))
        database = KdbxTemplates.upsert(database, library, at(0))
        val projection = VaultDocument.project(database)
        assertEquals(listOf("Work"), projection.folders.map { it.name })
        assertEquals(listOf("Bank"), projection.items.map { it.title })
        assertEquals(1, projection.templates.size)
    }

    @Test
    fun templatesMadeInKeePassXc_showTheirAttributes() {
        val groupId = UUID.randomUUID()
        val template = Entry(
            uuid = UUID.randomUUID(),
            fields = app.keemobile.kotpass.models.EntryFields(
                linkedMapOf(
                    "Title" to EntryValue.Plain("Router"),
                    "UserName" to EntryValue.Plain(""),
                    "Password" to EntryValue.Plain(""),
                    "Admin URL" to EntryValue.Plain(""),
                    "Admin password" to EntryValue.Encrypted(app.keemobile.kotpass.cryptography.EncryptedValue.fromString("")),
                ),
            ),
        )
        var database = newDatabase()
        database = KdbxTree.withRoot(database, KdbxTree.addGroup(database.content.group, database.content.group.uuid, Group(uuid = groupId, name = "Templates", entries = listOf(template))))
            .modifyMeta { copy(entryTemplatesGroup = groupId) }
        val read = VaultDocument.project(database)
        assertTrue(read.items.isEmpty())
        assertEquals(
            listOf(TemplateField("Admin URL", FieldKind.TEXT), TemplateField("Admin password", FieldKind.SECRET)),
            read.templates.single().fields,
        )
    }

    @Test
    fun templateNames_areMadeUniqueAndBlankFieldsDropped() {
        val messy = ItemTemplate(name = "Messy", fields = listOf(TemplateField(" PIN "), TemplateField("PIN"), TemplateField(" "), TemplateField("Notes")))
        val database = KdbxTemplates.upsert(newDatabase(), messy, at(0))
        assertEquals(listOf("PIN", "PIN (2)", "Notes (2)"), VaultDocument.project(database).templates.single().fields.map { it.label })
    }

    @Test
    fun itemFromTemplate_keepsItsFieldsAsCustomFields_inTheTemplatesOrder() {
        var database = KdbxTemplates.upsert(newDatabase(), library, at(0))
        val template = VaultDocument.project(database).templates.single()
        val card = template.newItem().let { item ->
            item.copy(
                title = "City library",
                customFields = item.customFields.map { if (it.label == "PIN") it.copy(value = "1234") else it } + CustomField("Extra", "x"),
                createdAt = at(0).toEpochMilli(),
            )
        }
        database = reopen(VaultDocument.upsertItem(database, card, at(0)))
        val entry = entryOf(database, card.id)
        assertEquals(template.id, entry.customData[KdbxMapper.DATA_TEMPLATE]?.value)
        assertTrue(entry.fields["PIN"] is EntryValue.Encrypted)
        assertEquals("1234", entry.fields["PIN"]?.content)

        val read = item(database, card.id)
        assertEquals(template.id, read.templateId)
        assertEquals(ItemIcon.Symbol("book"), read.icon)
        val bound = template.bind(read.customFields)
        assertEquals(template.fields, bound.map { it.first })
        assertEquals("1234", read.customFields[bound.single { it.first.label == "PIN" }.second!!].value)
        assertEquals(listOf("Extra"), read.customFields.indices.filter { i -> bound.none { it.second == i } }.map { read.customFields[it].label })
    }

    @Test
    fun deletingATemplate_leavesItsItemsAsTheyAre() {
        var database = KdbxTemplates.upsert(newDatabase(), library, at(0))
        val card = library.newItem().copy(title = "City library", createdAt = at(0).toEpochMilli())
        database = VaultDocument.upsertItem(database, card, at(0))
        val before = entryOf(database, card.id)
        database = KdbxTemplates.delete(database, library.id, at(10))
        val projection = VaultDocument.project(database)
        assertTrue(projection.templates.isEmpty())
        assertEquals(before, entryOf(database, card.id))
        assertTrue(database.content.deletedObjects.any { it.id.toString() == library.id })
    }

    @Test
    fun editingATemplate_updatesItInPlace() {
        var database = KdbxTemplates.upsert(newDatabase(), library, at(0))
        val renamed = library.copy(name = "Library", fields = library.fields.take(2), icon = ItemIcon.Image(UUID.randomUUID().toString(), png))
        database = KdbxTemplates.upsert(database, renamed, at(60))
        val read = VaultDocument.project(database).templates.single()
        assertEquals("Library", read.name)
        assertEquals(library.fields.take(2), read.fields)
        assertEquals(renamed.icon, read.icon)
        assertFalse(database.content.meta.customIcons.isEmpty())
        database = KdbxTemplates.upsert(database, renamed.copy(icon = null), at(120))
        // The old version in the template's history still uses the image.
        assertFalse(database.content.meta.customIcons.isEmpty())
    }

    @Test
    fun mergeAdoptsTheTemplatesGroupSetElsewhere() {
        val local = VaultDocument.upsertItem(newDatabase(), login(), at(0))
        val theirs = KdbxTemplates.upsert(local, library, at(10))
        val merged = KdbxMerge.merge(local, theirs, at(20)).database
        assertEquals(listOf("Library card"), VaultDocument.project(merged).templates.map { it.name })
        assertEquals(listOf("Bank"), VaultDocument.project(merged).items.map { it.title })
    }
}
