package com.liliumapps.tesselpass.domain

/** What Tessel Pass Pro adds. Everything that keeps a vault safe stays free. */
enum class ProFeature {
    /** Rotating copies of the encrypted vault file in a folder the person picks. */
    AUTOMATIC_BACKUPS,

    /** Item templates of the person's own, beside the built-in item types. */
    ITEM_TEMPLATES,

    /** A chosen icon on each item instead of its type's. */
    ITEM_ICONS,

    /** The accents beyond the free ones. */
    EXTRA_THEMES,

    /** [Limits.Pro] instead of [Limits.Free]. */
    HIGHER_LIMITS,

    /** Camera text recognition (OCR) to fill cards, IDs and documents. */
    SCAN_TO_FILL,
}

/**
 * How much a vault can hold. Free vaults get [Free]; with Pro, [Pro]. A vault that already holds
 * more (e.g. a KeePassXC database with 40 folders) keeps all of it: the extras stay visible and
 * readable, but can't be changed, and nothing new can be added past the limit.
 */
data class Limits(
    val attachmentsPerItem: Int,
    /** Largest single attachment. */
    val attachmentBytes: Long,
    /** All of one item's attachments together. */
    val attachmentBytesPerItem: Long,
    val folders: Int,
    val tags: Int,
    val vaults: Int,
) {
    companion object {
        private const val MB = 1024L * 1024L

        val Free = Limits(attachmentsPerItem = 5, attachmentBytes = 5 * MB, attachmentBytesPerItem = 25 * MB, folders = 20, tags = 25, vaults = 2)
        val Pro = Limits(attachmentsPerItem = Int.MAX_VALUE, attachmentBytes = 20 * MB, attachmentBytesPerItem = 64 * MB, folders = Int.MAX_VALUE, tags = Int.MAX_VALUE, vaults = Int.MAX_VALUE)

        fun of(pro: Boolean) = if (pro) Pro else Free
    }
}
