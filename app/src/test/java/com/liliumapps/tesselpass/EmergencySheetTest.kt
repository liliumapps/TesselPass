package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.data.backup.EmergencySheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencySheetTest {

    @Test
    fun `renders offline printable HTML with escaped metadata and zero external links`() {
        val fp = EmergencySheet.keyFileFingerprint(ByteArray(32) { it.toByte() })
        val html = EmergencySheet.renderHtml(
            EmergencySheet.Metadata(
                vaultName = "Family <Main> & \"Backup\"",
                fileLocation = "family.kdbx",
                formatSummary = "KDBX 4.x · ChaCha20 · Argon2id",
                keyFileName = "family.keyx",
                keyFileFingerprint = fp,
                yubiKeySlot = 2,
                generatedDate = "2026-12-30",
            ),
        )
        assertTrue(html.contains("<!DOCTYPE html>"))
        assertTrue(html.contains("Family &lt;Main&gt; &amp; &quot;Backup&quot;"))
        assertTrue(html.contains("family.kdbx"))
        assertTrue(html.contains("KDBX 4.x · ChaCha20 · Argon2id"))
        assertTrue(html.contains("family.keyx"))
        assertTrue(html.contains(fp))
        assertTrue(html.contains("slot 2"))
        // Strictly offline: no http(s) links or scripts.
        assertFalse(html.contains("http://"))
        assertFalse(html.contains("https://"))
        assertFalse(html.contains("<script"))
    }

    @Test
    fun `keyFileFingerprint is deterministic and distinct for different keys`() {
        val fp1 = EmergencySheet.keyFileFingerprint(ByteArray(32) { 1 })
        val fp1Again = EmergencySheet.keyFileFingerprint(ByteArray(32) { 1 })
        val fp2 = EmergencySheet.keyFileFingerprint(ByteArray(32) { 2 })
        assertEquals(fp1, fp1Again)
        assertNotEquals(fp1, fp2)
        // 8 groups of 4 hex chars separated by dashes (39 chars total).
        assertEquals(39, fp1.length)
    }

    @Test
    fun `the whole sheet is in the language of the labels`() {
        val html = EmergencySheet.renderHtml(
            EmergencySheet.Metadata(
                vaultName = "V", fileLocation = "v.kdbx", formatSummary = "KDBX 4.1",
                labels = EmergencySheet.Labels(language = "de", generated = "Erstellt: heute", details = "Tresordetails", none = "Keine", keyFile = "Schlüssel & Datei"),
            ),
        )
        assertTrue(html.contains("<html lang=\"de\">"))
        assertTrue(html.contains("Erstellt: heute"))
        assertTrue(html.contains("<h2>Tresordetails</h2>"))
        assertTrue(html.contains("<td>Keine</td>"))
        assertTrue(html.contains("Schlüssel &amp; Datei"))
        assertFalse(html.contains("Generated:"))
    }
}
