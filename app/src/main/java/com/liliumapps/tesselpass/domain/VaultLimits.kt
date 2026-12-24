package com.liliumapps.tesselpass.domain

/** Why a change goes past the vault's [Limits]. */
sealed interface LimitBlock {
    /** The vault already has [max] folders. */
    data class TooManyFolders(val max: Int) : LimitBlock

    /** The folder is beyond the first [max] and so read-only. */
    data class ReadOnlyFolder(val max: Int) : LimitBlock

    /** The vault already has [max] distinct tags. */
    data class TooManyTags(val max: Int) : LimitBlock

    /** [tag] is beyond the first [max] tags, so it can't be added to more items. */
    data class ReadOnlyTag(val tag: String, val max: Int) : LimitBlock

    /** The item already has [max] attachments. */
    data class TooManyAttachments(val max: Int) : LimitBlock

    /** The file is larger than [maxBytes]. */
    data class AttachmentTooLarge(val maxBytes: Long) : LimitBlock

    /** The item's attachments would total more than [maxBytes]. */
    data class ItemTooLarge(val maxBytes: Long) : LimitBlock
}

/**
 * What a person can still add to a vault under [limits], given what it holds now. Only actions
 * the person takes are checked; imports and merges are never limited.
 *
 * A vault can hold more than its limits (an import, a KeePassXC merge, Pro turned off). Nothing
 * is hidden or removed; the extras are read-only:
 *  - Folders: the first [Limits.folders] in the order the vault lists them (folder sort order,
 *    then name) can be changed and filled. The rest can be opened, their items edited and moved
 *    out, and the folder deleted, but not renamed or used as a destination.
 *  - Tags: the first [Limits.tags] distinct tags (ignoring case) on items outside the trash, A to
 *    Z, can be added to more items. The rest stay on their items and can be removed.
 *  - Attachments: an item over the count or size limits keeps its files but gets no new ones.
 */
class VaultLimits(val limits: Limits, folders: List<Folder>, items: List<VaultItem>) {

    private val folderCount = folders.size

    /** Ids of the folders past [Limits.folders], in the order given. */
    val readOnlyFolderIds: Set<String> = folders.drop(limits.folders).map { it.id }.toSet()

    /** Every distinct non-blank user tag outside the trash, by [tagKey], A to Z. */
    private val tagKeys: List<String> = items.asSequence()
        .filter { !it.deleted }
        .flatMap { it.tags }
        .map(::tagKey)
        .filter { it.isNotEmpty() && it !in SYSTEM_TAG_KEYS }
        .distinct()
        .sorted()
        .toList()

    private val writableTagKeys: Set<String> = tagKeys.take(limits.tags).toSet()

    /** Tags (by [tagKey]) that can't be added to more items. */
    val readOnlyTagKeys: Set<String> = tagKeys.drop(limits.tags).toSet()

    val canCreateFolder: Boolean get() = folderCount < limits.folders

    fun isReadOnlyFolder(id: String?): Boolean = id != null && id in readOnlyFolderIds

    fun isReadOnlyTag(tag: String): Boolean = tagKey(tag) in readOnlyTagKeys

    fun checkNewFolder(): LimitBlock? = if (canCreateFolder) null else LimitBlock.TooManyFolders(limits.folders)

    /** Renaming or recolouring folder [id]. */
    fun checkFolderChange(id: String): LimitBlock? =
        if (isReadOnlyFolder(id)) LimitBlock.ReadOnlyFolder(limits.folders) else null

    /** Putting an item that is in [from] into folder [to]. Staying put or leaving is always fine. */
    fun checkMove(to: String?, from: String?): LimitBlock? =
        if (to != from && isReadOnlyFolder(to)) LimitBlock.ReadOnlyFolder(limits.folders) else null

    /** Changing an item's tags from [before] to [after]: only tags not already on it count. */
    fun checkTags(before: List<String>, after: List<String>): LimitBlock? {
        val had = before.map(::tagKey).toSet()
        var room = limits.tags - tagKeys.size
        val vault = tagKeys.toSet()
        for (tag in after.distinctBy(::tagKey)) {
            val key = tagKey(tag)
            when {
                key.isEmpty() || key in SYSTEM_TAG_KEYS || key in had || key in writableTagKeys -> Unit
                key in vault -> return LimitBlock.ReadOnlyTag(tag, limits.tags)
                room > 0 -> room--
                else -> return LimitBlock.TooManyTags(limits.tags)
            }
        }
        return null
    }

    /** Saving [after] over [before] (null for a new item). */
    fun checkUpsert(before: VaultItem?, after: VaultItem): LimitBlock? =
        checkMove(after.folderId, before?.folderId) ?: checkTags(before?.tags.orEmpty(), after.tags)

    /** Attaching a file of [size] bytes to [item]. */
    fun checkAttachment(item: VaultItem, size: Long): LimitBlock? = when {
        item.attachments.size >= limits.attachmentsPerItem -> LimitBlock.TooManyAttachments(limits.attachmentsPerItem)
        size > limits.attachmentBytes -> LimitBlock.AttachmentTooLarge(limits.attachmentBytes)
        item.attachments.sumOf { it.size } + size > limits.attachmentBytesPerItem -> LimitBlock.ItemTooLarge(limits.attachmentBytesPerItem)
        else -> null
    }

    companion object {
        /** Tags are the same tag whatever their case, as in the item editor. */
        fun tagKey(tag: String): String = tag.trim().lowercase()

        /** System-managed tags (like KeePassXC's Passkey tag) never block free-tier tag limits. */
        private val SYSTEM_TAG_KEYS = setOf("passkey")
    }
}
