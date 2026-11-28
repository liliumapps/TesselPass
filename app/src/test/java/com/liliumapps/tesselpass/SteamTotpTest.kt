package com.liliumapps.tesselpass

import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryFields
import app.keemobile.kotpass.models.EntryValue
import com.liliumapps.tesselpass.data.kdbx.KdbxHistory
import com.liliumapps.tesselpass.data.kdbx.KdbxMapper
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.security.Totp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

/** Steam Guard codes, checked against KeePassXC's tests (tests/TestTotp.cpp, testSteamTotp). */
class SteamTotpTest {

    /** KeePassXC's throw-away Steam account secret; a test value, not a real credential. */
    private val secret = "63BEDWCQZKTQWPESARIERL5DTTQFCJTK"
    private val keepassXcUri = "otpauth://totp/test:test@example.com?secret=$secret&issuer=Valve&algorithm=SHA1&digits=5&period=30&encoder=steam"

    @Test
    fun generatesKeePassXcSteamVector() {
        val config = Totp.parseUri(keepassXcUri)!!
        assertTrue(config.steam)
        assertEquals(5, config.digits)
        assertEquals(30, config.periodSeconds)
        assertEquals("FR8RV", Totp.generate(config, 1_511_200_518_000L))
        assertEquals("9P3VP", Totp.generate(config, 1_511_200_714_000L))
    }

    @Test
    fun codesUseTheSteamAlphabet() {
        val config = Totp.steamConfig(secret)
        for (t in 0L until 50L) {
            val code = Totp.generate(config, t * 30_000L)
            assertEquals(5, code.length)
            assertTrue(code.all { it in Totp.STEAM_ALPHABET })
        }
    }

    @Test
    fun acceptsTheWaysAppsWriteSteam() {
        assertTrue(Totp.parseUri("steam://$secret")!!.steam)
        assertTrue(Totp.parseUri("steam://${secret.lowercase()}/")!!.steam)
        // Aegis and 2FAS
        assertTrue(Totp.parseUri("otpauth://steam/Steam:me?secret=$secret&issuer=Steam&digits=5")!!.steam)
        // Issuer Steam with Steam's five characters
        assertTrue(Totp.parseUri("otpauth://totp/Steam:me?secret=$secret&issuer=Steam")!!.steam)
        assertTrue(Totp.parseUri("otpauth://totp/Steam:me?secret=$secret&digits=5")!!.steam)
        // …but six digits are an ordinary code
        assertFalse(Totp.parseUri("otpauth://totp/Steam:me?secret=$secret&issuer=Steam&digits=6")!!.steam)
        assertFalse(Totp.parseUri("otpauth://totp/Valve:me?secret=$secret&digits=5")!!.steam)
        assertEquals(5, Totp.parseUri("steam://$secret")!!.digits)
        assertNull(Totp.parseUri("steam://not-base32!"))
    }

    @Test
    fun uriRoundTripKeepsSteam() {
        val config = Totp.steamConfig(secret, issuer = "Valve", account = "me")
        val uri = Totp.toUri(config)
        assertTrue(uri.contains("encoder=steam"))
        assertTrue(uri.contains("digits=5"))
        assertEquals(config, Totp.parseUri(uri))
    }

    private fun entry(fields: Map<String, EntryValue>) = Entry(
        uuid = UUID.randomUUID(),
        fields = EntryFields(linkedMapOf<String, EntryValue>("Title" to EntryValue.Plain("Steam")) + fields),
    )

    private fun protected(value: String) = EntryValue.Encrypted(EncryptedValue.fromString(value))

    /** KeePassXC's `otp` attribute with `encoder=steam` reads as Steam and is written back the same way. */
    @Test
    fun keepassXcOtpAttributeRoundTrip() {
        val item = KdbxMapper.toItem(entry(mapOf(KdbxMapper.OTP to protected(keepassXcUri))), folderId = null, deleted = false)
        assertTrue(item.totpSteam)
        assertEquals(secret, item.totpSecret)
        assertTrue(item.customFields.isEmpty())
        val written = KdbxMapper.toEntry(null, item, Instant.EPOCH, history = KdbxHistory.Limits(10))
        val otp = written.fields[KdbxMapper.OTP]!!.content
        assertTrue(otp.contains("encoder=steam"))
        assertTrue(otp.contains("digits=5"))
        assertTrue(otp.contains("period=30"))
        val reread = KdbxMapper.toItem(written, folderId = null, deleted = false)
        assertTrue(reread.totpSteam)
        assertEquals("FR8RV", Totp.generate(Totp.parseUri(otp)!!, 1_511_200_518_000L))
    }

    /** KeePassXC's older form: `TOTP Seed` plus `TOTP Settings` "30;S"; rewritten as `otp`. */
    @Test
    fun legacyTotpSettingsSteam() {
        val legacy = entry(
            mapOf(
                "TOTP Seed" to protected(secret),
                "TOTP Settings" to EntryValue.Plain("30;S"),
            ),
        )
        val item = KdbxMapper.toItem(legacy, folderId = null, deleted = false)
        assertTrue(item.totpSteam)
        assertEquals(5, item.totpDigits)
        assertTrue(item.customFields.isEmpty())
        val written = KdbxMapper.toEntry(legacy, item.copy(type = ItemType.LOGIN), Instant.EPOCH, history = KdbxHistory.Limits(10))
        assertFalse(written.fields.containsKey("TOTP Seed"))
        assertFalse(written.fields.containsKey("TOTP Settings"))
        assertTrue(written.fields[KdbxMapper.OTP]!!.content.contains("encoder=steam"))
    }

    @Test
    fun ordinaryCodesStayOrdinary() {
        val item = KdbxMapper.toItem(
            entry(mapOf(KdbxMapper.OTP to protected("otpauth://totp/Example:me?secret=JBSWY3DPEHPK3PXP&issuer=Example"))),
            folderId = null,
            deleted = false,
        )
        assertFalse(item.totpSteam)
        val otp = KdbxMapper.toEntry(null, item, Instant.EPOCH, history = KdbxHistory.Limits(10)).fields[KdbxMapper.OTP]!!.content
        assertFalse(otp.contains("encoder"))
    }
}
