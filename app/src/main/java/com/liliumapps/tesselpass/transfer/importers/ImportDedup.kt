package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.SecurityAnalyzer
import com.liliumapps.tesselpass.domain.VaultItem
import java.util.UUID

/** How to handle imported entries that match an existing entry in the vault. */
enum class DedupMode {
    /** Leave existing items untouched and skip matching imported items. */
    SKIP,
    /** Add what the existing item lacks, keeping values that differ as extra fields (see [ImportMerge]). */
    MERGE,
    /** Keep both existing and imported items as separate entries. */
    KEEP_BOTH,
}

/** What importing does with one entry of the file. */
enum class ImportStatus {
    /** Added as a new entry. */
    NEW,
    /** The vault's entry gets something from it. */
    UPDATED,
    /** The vault already has all of it. */
    UNCHANGED,
    /** The vault has this entry, and what differs in the file is left out ([DedupMode.SKIP]). */
    DIFFERS,
}

/** One entry of the file, for the preview. Names only: never a password, code or note text. */
data class ImportEntry(val title: String, val detail: String, val type: ItemType, val status: ImportStatus)

/** What the file holds, whatever is then done with it. */
data class ImportStats(
    /** Most common type first. */
    val types: List<Pair<ItemType, Int>> = emptyList(),
    val passwords: Int = 0,
    val codes: Int = 0,
    val passkeys: Int = 0,
    val attachments: Int = 0,
    val folders: Int = 0,
) {
    companion object {
        fun of(parsed: ParsedVaultImport) = ImportStats(
            types = parsed.items.groupingBy { it.type }.eachCount().toList().sortedByDescending { it.second },
            passwords = parsed.items.count { !it.fields["password"].isNullOrEmpty() },
            codes = parsed.items.count { it.hasTotp },
            passkeys = parsed.items.count { Passkeys.of(it) != null } + parsed.unreadablePasskeys,
            attachments = parsed.attachments.size + parsed.missingAttachments,
            folders = parsed.folders.size,
        )
    }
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
    /** Of [skippedDuplicates], those holding something the vault's entry doesn't. */
    val skippedDifferent: Int = 0,
    /** Every readable entry of the file, in its order. */
    val entries: List<ImportEntry> = emptyList(),
    val stats: ImportStats = ImportStats(),
) {
    fun count(status: ImportStatus): Int = entries.count { it.status == status }

    /** True when something in the export won't be in the vault, so the file is still needed. */
    val leavesSomethingOut: Boolean get() = skippedInvalid > 0 || lostAttachments > 0 || unreadablePasskeys > 0 || skippedDifferent > 0
}

/**
 * Matches imported items against existing vault items by UUID or content (registrable site/title +
 * username, or type + title for Wi-Fi/cards, plus the text for notes) and reuses existing folders by path.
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
        val attachments = mutableListOf<ImportedAttachment>()
        val attachmentsByItem = parsed.attachments.groupBy { it.itemId }
        val passkeyIds = activeExisting.mapNotNullTo(mutableSetOf()) { Passkeys.of(it)?.credentialId }
        val usedIds = existingItems.mapTo(mutableSetOf()) { it.id }

        val entries = mutableListOf<ImportEntry>()
        var duplicateCount = 0
        var skippedDuplicates = 0
        var skippedDifferent = 0
        var mergedCount = 0

        for (raw in parsed.items) {
            val remappedFolder = raw.folderId?.let { folderIdRemap[it] ?: it }
            val incoming = raw.copy(folderId = remappedFolder)
            val existingMatch = existingById[incoming.id]
                ?: matchKey(incoming)?.let { existingByKey[it] }

            val incomingAttachments = attachmentsByItem[raw.id].orEmpty()
            if (existingMatch != null && mode != DedupMode.KEEP_BOTH) {
                duplicateCount++
                val base = toUpdateById[existingMatch.id] ?: existingMatch
                val merged = ImportMerge.merge(base, incoming)
                val newAttachments = incomingAttachments.filter { att ->
                    existingMatch.attachments.none { it.name == att.name && it.size == att.content.size.toLong() }
                }
                // An entry holds one passkey, so a different one gets an entry of its own.
                val otherPasskey = Passkeys.of(incoming)?.takeIf { it.credentialId !in passkeyIds && it.credentialId != Passkeys.of(merged)?.credentialId }
                if (merged === base && newAttachments.isEmpty() && otherPasskey == null) {
                    entries += entry(incoming, ImportStatus.UNCHANGED)
                    skippedDuplicates++
                } else if (mode == DedupMode.SKIP) {
                    entries += entry(incoming, ImportStatus.DIFFERS)
                    skippedDuplicates++
                    skippedDifferent++
                } else {
                    entries += entry(incoming, ImportStatus.UPDATED)
                    mergedCount++
                    toUpdateById[existingMatch.id] = merged.copy(folderId = base.folderId ?: incoming.folderId, updatedAt = nowMillis)
                    attachments += newAttachments.map { it.copy(itemId = existingMatch.id) }
                    otherPasskey?.let { toAdd += ImportPasskeys.itemFor(it, incoming, nowMillis) }
                }
            } else {
                entries += entry(incoming, ImportStatus.NEW)
                if (existingMatch != null) duplicateCount++
                val freshId = if (usedIds.add(incoming.id)) incoming.id else UUID.randomUUID().toString().also(usedIds::add)
                toAdd += incoming.copy(id = freshId)
                attachments += incomingAttachments.map { it.copy(itemId = freshId) }
            }
            Passkeys.of(incoming)?.let { passkeyIds += it.credentialId }
        }

        val fittingAttachments = AttachmentBudget.fit(attachments, existingItems.sumOf { item -> item.attachments.sumOf { it.size } })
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
            skippedDifferent = skippedDifferent,
            mergedCount = mergedCount,
            skippedInvalid = parsed.skipped,
            lostAttachments = parsed.missingAttachments + attachments.size - fittingAttachments.size,
            unreadablePasskeys = parsed.unreadablePasskeys,
            entries = entries,
            stats = ImportStats.of(parsed),
        )
    }

    private fun entry(item: VaultItem, status: ImportStatus) = ImportEntry(
        title = item.title,
        // A note's second line in lists is its own text, which can be the secret.
        detail = if (item.type == ItemType.NOTE) "" else item.subtitle,
        type = item.type,
        status = status,
    )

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
            // Notes often share a title, so only the same text is the same note.
            ItemType.NOTE -> "${item.type.name}|$title|${item.notes.trim()}"
            else -> "${item.type.name}|$title"
        }
    }
}
