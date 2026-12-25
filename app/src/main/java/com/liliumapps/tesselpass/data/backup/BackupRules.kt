package com.liliumapps.tesselpass.data.backup

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The rules of automatic backups, apart from Android: what a backup is called, when one is due,
 * and which old ones rotation removes.
 */
object BackupRules {
    /** Choices for how many copies to keep. */
    val KEEP_CHOICES = listOf(5, 10, 30)
    const val DEFAULT_KEEP = 10

    const val DAY_MS = 24 * 60 * 60 * 1000L

    /** After a failed backup, the next save tries again once this has passed. */
    const val RETRY_MS = 60 * 60 * 1000L

    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm", Locale.ROOT)

    /** `<name> yyyy-MM-dd HHmm.kdbx`, optionally with the ` (2)` a second copy in the same minute gets. */
    private val NAME = Regex(""".+ \d{4}-\d{2}-\d{2} \d{4}( \(\d+\))?\.kdbx""")

    /** Max UTF-8 bytes for the vault-name prefix so `<safe> yyyy-MM-dd HHmm (999).kdbx` stays under 255 bytes. */
    private const val MAX_PREFIX_BYTES = 200

    /** `Personal 2026-11-01 0930.kdbx`, in local time; characters files can't hold become `_`. */
    fun fileName(vaultName: String, at: Instant, zone: ZoneId): String {
        val cleaned = vaultName.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").ifEmpty { "Tessel Pass" }
        var safe = cleaned
        while (safe.isNotEmpty() && safe.toByteArray(Charsets.UTF_8).size > MAX_PREFIX_BYTES) {
            safe = safe.dropLast(1)
            if (safe.isNotEmpty() && Character.isHighSurrogate(safe.last())) safe = safe.dropLast(1)
        }
        safe = safe.trim().ifEmpty { "Tessel Pass" }
        return "$safe ${STAMP.format(at.atZone(zone))}.kdbx"
    }

    fun isBackupName(name: String): Boolean = NAME.matches(name)

    /** [name], or `<name> (2).kdbx` and so on if [taken] already has it. */
    fun uniqueName(name: String, taken: Set<String>): String {
        if (name !in taken) return name
        val base = name.removeSuffix(".kdbx")
        var n = 2
        while ("$base ($n).kdbx" in taken) n++
        return "$base ($n).kdbx"
    }

    /**
     * Whether a save should make a backup: at most one a day after a successful one (a clock set
     * back counts as due), and after a failure at most one try an hour.
     */
    fun isDue(config: BackupConfig, now: Long): Boolean {
        val failedAt = config.lastAttemptAt?.takeIf { config.lastFailure != null }
        if (failedAt != null && now - failedAt in 0 until RETRY_MS) return false
        val last = config.lastBackupAt ?: return true
        return now - last !in 0 until DAY_MS
    }

    data class Rotation(
        /** Files to delete, oldest first. */
        val delete: List<String>,
        /** What to remember afterwards: our files still in the folder, oldest first. */
        val remaining: List<String>,
    )

    /**
     * Which of our backups to delete to keep the newest [keep]. Only files in [ours] (the ones
     * this feature wrote for this vault, oldest first) that still look like a backup and are in
     * the folder ([present]) are considered; anything else in the folder is never touched.
     * [protect] (e.g. the vault's own file name) is never deleted.
     */
    fun rotate(ours: List<String>, present: Set<String>, keep: Int, protect: Set<String> = emptySet()): Rotation {
        val candidates = ours.distinct().filter { it in present && isBackupName(it) && it !in protect }
        val delete = candidates.dropLast(keep.coerceAtLeast(1))
        return Rotation(delete = delete, remaining = candidates - delete.toSet())
    }

    /**
     * Write [bytes] to [folder] as a new backup of [vaultName], then rotate. Returns the
     * remembered files afterwards. A file that won't delete is kept in the list to try again
     * next time; a failed write throws and leaves every older backup in place.
     */
    fun backUp(
        folder: BackupFolder,
        vaultName: String,
        bytes: ByteArray,
        ours: List<String>,
        keep: Int,
        now: Instant,
        zone: ZoneId,
        protect: Set<String> = emptySet(),
    ): List<String> {
        val before = folder.list()
        val written = folder.create(uniqueName(fileName(vaultName, now, zone), before), bytes)
        val rotation = rotate(ours + written, before + written, keep, protect)
        val kept = rotation.delete.filterNot { name -> runCatching { folder.delete(name) }.getOrDefault(false) }
        return (kept + rotation.remaining).let { left -> (ours + written).filter { it in left }.distinct() }
    }
}

/** A folder backups go to. Names are display names; the folder may rename a new file. */
interface BackupFolder {
    /** Names of the files in the folder. */
    fun list(): Set<String>

    /** Write [bytes] as a new file called [name]; returns the name it was given. Throws on failure. */
    fun create(name: String, bytes: ByteArray): String

    /** Delete the file called [name]; false if it couldn't be. */
    fun delete(name: String): Boolean
}
