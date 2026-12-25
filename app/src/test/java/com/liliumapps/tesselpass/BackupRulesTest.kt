package com.liliumapps.tesselpass

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import com.liliumapps.tesselpass.data.backup.BackupConfig
import com.liliumapps.tesselpass.data.backup.BackupFailure
import com.liliumapps.tesselpass.data.backup.BackupFolder
import com.liliumapps.tesselpass.data.backup.BackupRules
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class BackupRulesTest {

    private val utc: ZoneId = ZoneOffset.UTC
    private val t0: Instant = Instant.parse("2026-11-01T09:30:12Z")
    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour

    /** A folder in memory that, like most providers, renames a clashing new file. */
    private class FakeFolder(initial: Map<String, ByteArray> = emptyMap()) : BackupFolder {
        val files = initial.toMutableMap()
        var failWrites = false
        val undeletable = mutableSetOf<String>()

        override fun list(): Set<String> = files.keys.toSet()

        override fun create(name: String, bytes: ByteArray): String {
            if (failWrites) throw IOException("full")
            val used = BackupRules.uniqueName(name, files.keys)
            files[used] = bytes.copyOf()
            return used
        }

        override fun delete(name: String): Boolean {
            if (name in undeletable) return false
            return files.remove(name) != null
        }
    }

    // ---- Naming ---------------------------------------------------------------------

    @Test
    fun name_isVaultNameAndLocalMinute() {
        assertEquals("Personal 2026-11-01 0930.kdbx", BackupRules.fileName("Personal", t0, utc))
        assertEquals("Personal 2026-11-01 1500.kdbx", BackupRules.fileName("Personal", t0, ZoneId.of("Asia/Kolkata")))
        assertEquals("Work_Home 2026-11-01 0930.kdbx", BackupRules.fileName(" Work/Home ", t0, utc))
        assertEquals("Tessel Pass 2026-11-01 0930.kdbx", BackupRules.fileName("  ", t0, utc))
    }

    @Test
    fun name_capsLongMultiByteVaultNamesTo255Utf8Bytes() {
        val longName = "a" + "🔐".repeat(60)
        val generated = BackupRules.fileName(longName, t0, utc)
        assertTrue(generated.toByteArray(Charsets.UTF_8).size <= 255)
        assertTrue(generated.endsWith(" 2026-11-01 0930.kdbx"))
        assertTrue(BackupRules.isBackupName(generated))
        assertFalse("Truncated name must not contain a lone UTF-16 surrogate", generated.any(Char::isHighSurrogate) && generated.indexOfFirst(Char::isHighSurrogate) == generated.lastIndex)
        // Verify every surrogate is properly paired.
        for (i in generated.indices) {
            if (Character.isHighSurrogate(generated[i])) {
                assertTrue(i + 1 < generated.length && Character.isLowSurrogate(generated[i + 1]))
            }
        }
    }

    @Test
    fun backupNames_areRecognised() {
        assertTrue(BackupRules.isBackupName("Personal 2026-11-01 0930.kdbx"))
        assertTrue(BackupRules.isBackupName("Personal 2026-11-01 0930 (2).kdbx"))
        assertFalse(BackupRules.isBackupName("Personal.kdbx"))
        assertFalse(BackupRules.isBackupName("Personal 2026-11-01.kdbx"))
        assertFalse(BackupRules.isBackupName("Personal 2026-11-01 0930.kdbx.txt"))
        assertFalse(BackupRules.isBackupName("2026-11-01 0930.kdbx"))
    }

    @Test
    fun sameMinute_getsANumber() {
        val name = "Personal 2026-11-01 0930.kdbx"
        assertEquals(name, BackupRules.uniqueName(name, emptySet()))
        assertEquals("Personal 2026-11-01 0930 (2).kdbx", BackupRules.uniqueName(name, setOf(name)))
        assertEquals("Personal 2026-11-01 0930 (3).kdbx", BackupRules.uniqueName(name, setOf(name, "Personal 2026-11-01 0930 (2).kdbx")))
    }

    // ---- Once a day -----------------------------------------------------------------

    @Test
    fun atMostOnceADay() {
        val now = t0.toEpochMilli()
        assertTrue(BackupRules.isDue(BackupConfig(folderUri = "x"), now))
        val backedUp = BackupConfig(folderUri = "x", lastBackupAt = now - 23 * hour, lastAttemptAt = now - 23 * hour)
        assertFalse(BackupRules.isDue(backedUp, now))
        assertTrue(BackupRules.isDue(backedUp, now + hour))
        // A clock set back doesn't stop backups for good.
        assertTrue(BackupRules.isDue(backedUp.copy(lastBackupAt = now + day), now))
    }

    @Test
    fun afterAFailure_triesAgainAtMostHourly() {
        val now = t0.toEpochMilli()
        val failed = BackupConfig(folderUri = "x", lastBackupAt = now - 3 * day, lastAttemptAt = now - 10 * 60 * 1000L, lastFailure = BackupFailure.WRITE_FAILED)
        assertFalse(BackupRules.isDue(failed, now))
        assertTrue(BackupRules.isDue(failed, now + hour))
        // A failure that has since been cleared doesn't hold anything back.
        assertTrue(BackupRules.isDue(failed.copy(lastFailure = null), now))
    }

    // ---- Rotation -------------------------------------------------------------------

    private fun stamp(n: Int) = "Personal 2026-10-%02d 0900.kdbx".format(n)

    @Test
    fun rotation_deletesOnlyOurOldestBackups() {
        val ours = (1..7).map(::stamp)
        val lookalike = "Personal 2026-09-01 0900.kdbx" // same pattern, but not ours
        val present = ours.toSet() + lookalike + "Personal.kdbx" + "notes.txt"
        val rotation = BackupRules.rotate(ours, present, keep = 5)
        assertEquals(listOf(stamp(1), stamp(2)), rotation.delete)
        assertEquals((3..7).map(::stamp), rotation.remaining)
    }

    @Test
    fun rotation_ignoresRememberedNamesThatAreGoneOrDontLookLikeBackups() {
        val ours = listOf("Personal.kdbx", stamp(1), stamp(2), stamp(3))
        val rotation = BackupRules.rotate(ours, present = setOf("Personal.kdbx", stamp(2), stamp(3)), keep = 1, protect = setOf(stamp(2)))
        assertEquals(emptyList<String>(), rotation.delete)
        assertEquals(listOf(stamp(3)), rotation.remaining)
    }

    @Test
    fun backUp_writesAnExactCopy_andRotatesOnlyOurs() {
        val other = "Personal 2026-09-01 0900.kdbx"
        val folder = FakeFolder(mapOf(other to byteArrayOf(9), "Personal.kdbx" to byteArrayOf(8)) + (1..5).associate { stamp(it) to byteArrayOf(it.toByte()) })
        val vault = ByteArray(4096) { (it * 31).toByte() }
        val files = BackupRules.backUp(folder, "Personal", vault, ours = (1..5).map(::stamp), keep = 5, now = t0, zone = utc)

        val written = "Personal 2026-11-01 0930.kdbx"
        assertArrayEquals(vault, folder.files[written])
        assertEquals((2..5).map(::stamp) + written, files)
        assertFalse(stamp(1) in folder.files)
        assertTrue(other in folder.files)
        assertTrue("Personal.kdbx" in folder.files)
    }

    @Test
    fun backUp_twiceInAMinute_keepsBoth() {
        val folder = FakeFolder()
        val first = BackupRules.backUp(folder, "Personal", byteArrayOf(1), emptyList(), keep = 5, now = t0, zone = utc)
        val second = BackupRules.backUp(folder, "Personal", byteArrayOf(2), first, keep = 5, now = t0, zone = utc)
        assertEquals(listOf("Personal 2026-11-01 0930.kdbx", "Personal 2026-11-01 0930 (2).kdbx"), second)
        assertEquals(2, folder.files.size)
    }

    @Test
    fun failedWrite_leavesEveryBackupInPlace() {
        val folder = FakeFolder((1..6).associate { stamp(it) to byteArrayOf(1) })
        folder.failWrites = true
        try {
            BackupRules.backUp(folder, "Personal", byteArrayOf(1), (1..6).map(::stamp), keep = 5, now = t0, zone = utc)
            fail("expected the write to fail")
        } catch (_: IOException) {
        }
        assertEquals(6, folder.files.size)
    }

    @Test
    fun aBackupThatWontDelete_isRememberedForNextTime() {
        val folder = FakeFolder((1..3).associate { stamp(it) to byteArrayOf(1) })
        folder.undeletable += stamp(1)
        val files = BackupRules.backUp(folder, "Personal", byteArrayOf(2), (1..3).map(::stamp), keep = 2, now = t0, zone = utc)
        assertEquals(listOf(stamp(1), stamp(3), "Personal 2026-11-01 0930.kdbx"), files)
        assertFalse(stamp(2) in folder.files)
    }
}
