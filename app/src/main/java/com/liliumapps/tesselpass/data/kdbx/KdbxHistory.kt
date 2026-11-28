package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.models.BinaryReference
import app.keemobile.kotpass.models.Entry
import okio.ByteString

/**
 * Keeps entry history within the database's HistoryMaxItems and HistoryMaxSize (-1 = no
 * limit), dropping the oldest versions first and never the entry itself. Every place that adds
 * history (edits, attachments, merges) trims through here, so the vault's limits always apply.
 */
object KdbxHistory {

    /** Fixed allowance for an entry's data the size rule doesn't count byte by byte (spec: 128). */
    private const val ENTRY_OVERHEAD = 128L

    /** [maxItems] and [maxSize] from Meta; [binarySize] gives an attachment's decoded size. */
    class Limits(
        val maxItems: Int,
        val maxSize: Long = -1,
        val binarySize: (ByteString) -> Long = { 0L },
    )

    /** The limits [database]'s Meta sets, sizing attachments from its binaries. */
    fun limits(database: KeePassDatabase): Limits {
        val meta = database.content.meta
        val size = VaultDocument.attachmentSize(database)
        return Limits(meta.historyMaxItems, meta.historyMaxSize.toLong()) { size(BinaryReference(it, "")) }
    }

    /** [entry] with its history trimmed to [limits]. */
    fun trim(entry: Entry, limits: Limits): Entry {
        val trimmed = trim(entry, entry.history, limits)
        return if (trimmed.size == entry.history.size) entry else entry.copy(history = trimmed)
    }

    /**
     * [history] (oldest first) for [entry], trimmed: first to [Limits.maxItems] versions, then,
     * newest first, keeping versions until the total size passes [Limits.maxSize].
     *
     * A version's size follows the KDBX spec (UTF-8 strings, attachment names, custom data,
     * auto-type associations, tags, override URL, plus 128 bytes). Attachment content counts
     * once per distinct file, and not at all when the entry itself still uses it, as KeePassXC
     * counts it: the file stores each attachment once, so history sharing it costs nothing more.
     */
    fun trim(entry: Entry, history: List<Entry>, limits: Limits): List<Entry> {
        val kept = if (limits.maxItems >= 0) history.takeLast(limits.maxItems) else history
        if (limits.maxSize < 0 || kept.isEmpty()) return kept
        val counted = entry.binaries.mapTo(mutableSetOf()) { it.hash }
        var total = 0L
        var keepFrom = kept.size
        for (i in kept.indices.reversed()) {
            total += sizeOf(kept[i])
            for (ref in kept[i].binaries) if (counted.add(ref.hash)) total += limits.binarySize(ref.hash)
            if (total > limits.maxSize) break
            keepFrom = i
        }
        return kept.drop(keepFrom)
    }

    /** One version's size by the spec's rule, without attachment content. */
    internal fun sizeOf(entry: Entry): Long {
        fun bytes(text: String?) = text?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0L
        var size = ENTRY_OVERHEAD
        entry.fields.forEach { (key, value) -> size += bytes(key) + bytes(value.content) }
        entry.binaries.forEach { size += bytes(it.name) }
        entry.customData.forEach { (key, value) -> size += bytes(key) + bytes(value.value) }
        entry.autoType?.items?.forEach { size += bytes(it.window) + bytes(it.keystrokeSequence) }
        entry.tags.forEach { size += bytes(it) }
        size += bytes(entry.overrideUrl)
        return size
    }
}
