package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.constants.GroupOverride
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.models.CustomDataValue
import app.keemobile.kotpass.models.DeletedObject
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.TimeData
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.domain.ItemTemplate
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.KdbxField
import com.liliumapps.tesselpass.domain.TemplateField
import com.liliumapps.tesselpass.domain.VaultItem
import java.time.Instant
import java.util.UUID

/**
 * Item templates the KeePass way: entries in the group `Meta.EntryTemplatesGroup` names, each
 * field an attribute with an empty value (protected when secret), as KeePass 2 and KeePassXC
 * keep them. Field kinds and order live in the entry's CustomData ([DATA_FIELDS]). The group
 * isn't a folder: [VaultDocument.project] leaves it out of items, folders and counts.
 */
object KdbxTemplates {

    /** On a template entry: one line per field, `KIND<TAB>mono<TAB>name`, in order. */
    const val DATA_FIELDS = "TesselPass.TemplateFields"

    /** The name of the group Tessel Pass creates (the vault file's own wording, like "Recycle Bin"). */
    const val GROUP_NAME = "Templates"

    private val ZERO_UUID = UUID(0L, 0L)

    /** The templates group, if the database names one that exists outside the recycle bin. */
    fun groupId(database: KeePassDatabase): UUID? {
        val id = database.content.meta.entryTemplatesGroup?.takeIf { it != ZERO_UUID } ?: return null
        val root = database.content.group
        if (id == root.uuid || KdbxTree.findGroup(root, id) == null) return null
        return id.takeIf { !KdbxTree.isInRecycleBin(root, it, KdbxTree.recycleBinId(database)) }
    }

    /** The database's templates, sorted by name. */
    fun templates(database: KeePassDatabase): List<ItemTemplate> {
        val id = groupId(database) ?: return emptyList()
        val group = KdbxTree.findGroup(database.content.group, id) ?: return emptyList()
        val icons = database.content.meta.customIcons
        return KdbxTree.allEntries(group)
            .map { entry -> toTemplate(entry) { icons[it]?.data } }
            .sortedBy { it.name.lowercase() }
    }

    fun toTemplate(entry: Entry, customIcon: (UUID) -> ByteArray? = { null }): ItemTemplate {
        val attributes = entry.fields
        val saved = entry.customData[DATA_FIELDS]?.value.orEmpty().lineSequence().mapNotNull(::decodeField).toList()
        val savedNames = saved.map { it.label }.toSet()
        // Fields as saved (if still there), then attributes added elsewhere, e.g. in KeePassXC.
        val added = attributes.filter { (key, value) ->
            key !in savedNames && key != KdbxField.TITLE && key != KdbxField.NOTES &&
                !(key in KdbxField.standard && value.content.isEmpty())
        }.map { (key, value) -> TemplateField(key, if (value is app.keemobile.kotpass.models.EntryValue.Encrypted) FieldKind.SECRET else FieldKind.TEXT) }
        return ItemTemplate(
            id = entry.uuid.toString(),
            name = attributes[KdbxField.TITLE]?.content.orEmpty(),
            icon = KdbxIcons.iconOf(entry, customIcon),
            fields = saved.filter { it.label in attributes } + added,
        )
    }

    /** Add or update [template]; the templates group is created (and named in Meta) when missing. */
    fun upsert(database: KeePassDatabase, template: ItemTemplate, now: Instant): KeePassDatabase {
        val fields = template.normalizedFields()
        val (withGroup, groupId) = ensureGroup(database, now)
        val (db, item) = KdbxIcons.store(
            withGroup,
            VaultItem(
                id = template.id,
                type = ItemType.NOTE,
                title = template.name.trim(),
                customFields = fields.map { CustomField(it.label, "", secret = it.isSecret) },
                icon = template.icon,
            ),
            now,
        )
        val root = db.content.group
        val located = KdbxTree.locate(root, KdbxMapper.uuidOf(template.id), KdbxTree.recycleBinId(db))
        val previous = located?.entry?.takeIf { located.parent == groupId }
        val written = KdbxMapper.toEntry(previous, item, now, KdbxHistory.limits(db), KdbxMapper.protectedFields(db.content.meta.memoryProtection))
        val encoded = fields.joinToString("\n", transform = ::encodeField)
        val entry = written.copy(
            customData = written.customData - KdbxMapper.DATA_TYPE - KdbxMapper.DATA_TEMPLATE +
                (DATA_FIELDS to CustomDataValue(encoded, now)),
        )
        val newRoot = if (previous == null) KdbxTree.addEntry(root, groupId, entry) else KdbxTree.replaceEntry(root, entry)
        return KdbxIcons.prune(KdbxTree.withRoot(db, newRoot), KdbxIcons.iconsOf(previous))
    }

    /** Delete a template for good. Items made from it keep their fields and stay as they are. */
    fun delete(database: KeePassDatabase, id: String, now: Instant): KeePassDatabase {
        val groupId = groupId(database) ?: return database
        val group = KdbxTree.findGroup(database.content.group, groupId) ?: return database
        val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: return database
        val entry = KdbxTree.allEntries(group).firstOrNull { it.uuid == uuid } ?: return database
        val root = KdbxTree.removeEntry(database.content.group, uuid)
        val updated = database.modifyContent {
            copy(group = root, deletedObjects = deletedObjects + DeletedObject(uuid, now))
        }
        return KdbxIcons.prune(updated, KdbxIcons.iconsOf(entry))
    }

    /** The database with a templates group, and its UUID. */
    fun ensureGroup(database: KeePassDatabase, now: Instant): Pair<KeePassDatabase, UUID> {
        groupId(database)?.let { return database to it }
        // Like KeePassXC's own templates group: no searching and no auto-type inside it.
        val group = Group(
            uuid = UUID.randomUUID(),
            name = GROUP_NAME,
            times = TimeData.create(now),
            enableAutoType = GroupOverride.Disabled,
            enableSearching = GroupOverride.Disabled,
        )
        val updated = database.modifyContent {
            copy(
                meta = meta.copy(entryTemplatesGroup = group.uuid, entryTemplatesGroupChanged = now),
                group = this.group.copy(groups = this.group.groups + group),
            )
        }
        return updated to group.uuid
    }

    /**
     * After a merge: take [incoming]'s templates group when it was set more recently and the group
     * is now in the database, so a templates group made in KeePassXC isn't listed as a folder.
     */
    fun adoptGroup(database: KeePassDatabase, incoming: KeePassDatabase): KeePassDatabase {
        val theirs = incoming.content.meta
        val ours = database.content.meta
        val id = theirs.entryTemplatesGroup?.takeIf { it != ZERO_UUID && it != ours.entryTemplatesGroup } ?: return database
        val newer = groupId(database) == null ||
            (theirs.entryTemplatesGroupChanged ?: Instant.EPOCH) > (ours.entryTemplatesGroupChanged ?: Instant.EPOCH)
        if (!newer || KdbxTree.findGroup(database.content.group, id) == null) return database
        return database.modifyContent {
            copy(meta = meta.copy(entryTemplatesGroup = id, entryTemplatesGroupChanged = theirs.entryTemplatesGroupChanged))
        }
    }

    internal fun encodeField(field: TemplateField): String =
        listOf(field.kind.name, if (field.monospace) "mono" else "", field.label.replace(Regex("[\\t\\n\\r]"), " ")).joinToString("\t")

    internal fun decodeField(line: String): TemplateField? {
        val parts = line.split('\t', limit = 3)
        if (parts.size < 3 || parts[2].isEmpty()) return null
        val kind = FieldKind.entries.firstOrNull { it.name == parts[0] } ?: FieldKind.TEXT
        return TemplateField(parts[2], kind, monospace = parts[1] == "mono")
    }
}
