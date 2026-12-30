package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.domain.Duplicates
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.SecurityAnalyzer
import com.liliumapps.tesselpass.domain.VaultItem
import java.util.UUID

/** How to handle imported entries that match an existing entry in the vault. */
enum class DedupMode {
    /** Leave existing items untouched and skip matching imported items. */
    SKIP,
    /** Fill missing fields, TOTP, tags, notes and passkeys into the existing item. */
    MERGE,
    /** Keep both existing and imported items as separate entries. */
    KEEP_BOTH,
}

/** Computed plan ready to write into the vault in one transaction. */
data class DedupPlan(
    val toAdd: List<VaultItem>,
    val toUpdate: List<VaultItem>,
    val foldersToAdd: List<Folder>,
    val attachments: List<ImportedAttachment>,
    val duplicateCount: Int,
    val skippedDuplicates: Int,
    val mergedCount: Int,
    val skippedInvalid: Int,
    /** Attachments left out: missing from the export, or more than the vault can hold. */
    val lostAttachments: Int = 0,
    val unreadablePasskeys: Int = 0,
) {
    /** True when something in the export won't be in the vault, so the file is still needed. */
    val leavesSomethingOut: Boolean get() = skippedInvalid > 0 || lostAttachments > 0 || unreadablePasskeys > 0
}

/**
 * Matches imported items against existing vault items by UUID or content (registrable site/title +
 * username, or type + title for notes/Wi-Fi/cards) and reuses existing folders by path.
 */
object ImportDedup {

    fun plan(
        parsed: ParsedVaultImport,
        existingItems: List<VaultItem>,
        existingFolders: List<Folder>,
        mode: DedupMode,
        nowMillis: Long,
    ): DedupPlan {
        val activeExisting = existingItems.filter { !it.deleted }
        val existingById = activeExisting.associateBy { it.id }
        val existingByKey = linkedMapOf<String, VaultItem>()
        for (item in activeExisting) {
            matchKey(item)?.let { key -> existingByKey.putIfAbsent(key, item) }
        }

        // Reuse existing folders by case-insensitive path so imports don't duplicate "Work", etc.
        val existingFolderByPath = existingFolders.associateBy { it.path.trim().lowercase() }
        val folderIdRemap = mutableMapOf<String, String>()
        val newFolders = mutableListOf<Folder>()
        for (folder in parsed.folders) {
            val match = existingFolderByPath[folder.path.trim().lowercase()]
            if (match != null) {
                folderIdRemap[folder.id] = match.id
            } else {
                folderIdRemap[folder.id] = folder.id
                // Parents come first in the import, so theirs is already mapped.
                newFolders += folder.copy(parentId = folder.parentId?.let { folderIdRemap[it] ?: it })
            }
        }

        val toAdd = mutableListOf<VaultItem>()
        val toUpdateById = linkedMapOf<String, VaultItem>()
        val attachmentIdRemap = mutableMapOf<String, String>()
        val usedIds = existingItems.mapTo(mutableSetOf()) { it.id }

        var duplicateCount = 0
        var skippedDuplicates = 0
        var mergedCount = 0

        for (raw in parsed.items) {
            val remappedFolder = raw.folderId?.let { folderIdRemap[it] ?: it }
            val incoming = raw.copy(folderId = remappedFolder)
            val existingMatch = existingById[incoming.id]
                ?: matchKey(incoming)?.let { existingByKey[it] }

            if (existingMatch != null) {
                duplicateCount++
                when (mode) {
                    DedupMode.SKIP -> {
                        skippedDuplicates++
                    }
                    DedupMode.MERGE -> {
                        val base = toUpdateById[existingMatch.id] ?: existingMatch
                        val merged = Duplicates.merge(base, listOf(incoming)).copy(
                            folderId = base.folderId ?: incoming.folderId,
                            updatedAt = nowMillis,
                        )
                        toUpdateById[existingMatch.id] = merged
                        attachmentIdRemap[raw.id] = existingMatch.id
                        mergedCount++
                    }
                    DedupMode.KEEP_BOTH -> {
                        val freshId = if (usedIds.add(incoming.id)) incoming.id else UUID.randomUUID().toString().also(usedIds::add)
                        toAdd += incoming.copy(id = freshId)
                        attachmentIdRemap[raw.id] = freshId
                    }
                }
            } else {
                val freshId = if (usedIds.add(incoming.id)) incoming.id else UUID.randomUUID().toString().also(usedIds::add)
                toAdd += incoming.copy(id = freshId)
                attachmentIdRemap[raw.id] = freshId
            }
        }

        val keptAttachments = parsed.attachments.mapNotNull { att ->
            val targetId = attachmentIdRemap[att.itemId] ?: return@mapNotNull null
            att.copy(itemId = targetId)
        }
        val fittingAttachments = AttachmentBudget.fit(keptAttachments, existingItems.sumOf { item -> item.attachments.sumOf { it.size } })
        val newFoldersById = newFolders.associateBy { it.id }
        val usedNewFolderIds = mutableSetOf<String>()
        for (item in toAdd + toUpdateById.values) {
            // With every new folder above it.
            var folder = newFoldersById[item.folderId]
            while (folder != null && usedNewFolderIds.add(folder.id)) folder = newFoldersById[folder.parentId]
        }
        val foldersToAdd = newFolders.filter { it.id in usedNewFolderIds }

        return DedupPlan(
            toAdd = toAdd,
            toUpdate = toUpdateById.values.toList(),
            foldersToAdd = foldersToAdd,
            attachments = fittingAttachments,
            duplicateCount = duplicateCount,
            skippedDuplicates = skippedDuplicates,
            mergedCount = mergedCount,
            skippedInvalid = parsed.skipped,
            lostAttachments = parsed.missingAttachments + keptAttachments.size - fittingAttachments.size,
            unreadablePasskeys = parsed.unreadablePasskeys,
        )
    }

    internal fun matchKey(item: VaultItem): String? {
        SecurityAnalyzer.duplicateKey(item)?.let { return it }
        val title = item.title.trim().lowercase()
        if (title.isEmpty()) return null
        return when (item.type) {
            ItemType.WIFI -> "${item.type.name}|${item.fields["ssid"]?.trim()?.lowercase().orEmpty().ifEmpty { title }}"
            ItemType.CARD -> {
                val last4 = item.fields["number"]?.filter(Char::isDigit)?.takeLast(4).orEmpty()
                "${item.type.name}|$title|$last4"
            }
            ItemType.NOTE -> "${item.type.name}|$title"
            else -> "${item.type.name}|$title"
        }
    }
}
