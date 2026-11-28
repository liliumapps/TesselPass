package com.liliumapps.tesselpass.domain

import java.util.UUID

/** One field of an [ItemTemplate]: its name (the KeePass attribute) and how it's edited. */
data class TemplateField(
    val label: String,
    val kind: FieldKind = FieldKind.TEXT,
    val monospace: Boolean = false,
) {
    val isSecret: Boolean get() = kind == FieldKind.SECRET
}

/**
 * An item kind of the person's own (Tessel Pass Pro), beside the built-in [ItemType]s. Stored the
 * KeePass way: an entry in the database's templates group whose attributes are the fields, with
 * empty values. Items made from it keep the fields as custom fields, so KeePassXC shows them, plus
 * a reference to the template ([VaultItem.templateId]).
 */
data class ItemTemplate(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val icon: ItemIcon? = null,
    val fields: List<TemplateField> = emptyList(),
) {
    /**
     * The fields as they can be stored: names trimmed, blank ones dropped, and repeated or
     * reserved names (Title, Notes) made unique ("PIN (2)"), since each is a KeePass attribute.
     */
    fun normalizedFields(): List<TemplateField> {
        val taken = mutableSetOf(KdbxField.TITLE, KdbxField.NOTES)
        return fields.mapNotNull { field ->
            val label = field.label.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            var unique = label
            var n = 2
            while (unique in taken) unique = "$label (${n++})"
            taken += unique
            field.copy(label = unique)
        }
    }

    /** A new, empty item of this kind, in [folderId]. */
    fun newItem(folderId: String? = null): VaultItem = VaultItem(
        type = ItemType.NOTE,
        folderId = folderId,
        customFields = fields.map { CustomField(it.label, "", secret = it.isSecret) },
        icon = icon,
        templateId = id,
    )

    /**
     * Which of an item's [customFields] each template field is, in the template's order: the
     * index of the first custom field with that name, or null when the item doesn't have it.
     */
    fun bind(customFields: List<CustomField>): List<Pair<TemplateField, Int?>> {
        val used = mutableSetOf<Int>()
        return fields.map { field ->
            val index = customFields.indices.firstOrNull { it !in used && customFields[it].label == field.label }
            if (index != null) used += index
            field to index
        }
    }
}
