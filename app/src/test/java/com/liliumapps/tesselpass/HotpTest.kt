package com.liliumapps.tesselpass

import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryFields
import app.keemobile.kotpass.models.EntryValue
import com.liliumapps.tesselpass.data.kdbx.KdbxHistory
import com.liliumapps.tesselpass.data.kdbx.KdbxMapper
import com.liliumapps.tesselpass.security.Base32
import com.liliumapps.tesselpass.security.Totp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

class HotpTest {

    // RFC 4226 Appendix D official test vectors for secret "12345678901234567890"
    private val rfcSecret = Base32.encode("12345678901234567890".toByteArray(Charsets.US_ASCII))
    private val rfcExpected = listOf(
        "755224", "287082", "359152", "969429", "338314",
        "254676", "287922", "162583", "399871", "520489",
    )

    @Test
    fun matchesRfc4226TestVectors() {
        rfcExpected.forEachIndexed { idx, expected ->
            val cfg = Totp.Config(secretBase32 = rfcSecret, counter = idx.toLong())
            assertEquals("Counter $idx", expected, Totp.generate(cfg, timeMillis = 0L))
        }
    }

    @Test
    fun hotpUriRoundTripsWithCounter() {
        val cfg = Totp.Config(
            secretBase32 = rfcSecret,
            digits = 8,
            algorithm = "SHA256",
            issuer = "Yubico",
            account = "alice",
            counter = 42L,
        )
        val uri = Totp.toUri(cfg)
        assertTrue(uri.startsWith("otpauth://hotp/"))
        assertTrue("counter=42" in uri)
        val back = Totp.parseUri(uri)!!
        assertEquals(42L, back.counter)
        assertEquals(8, back.digits)
        assertEquals("SHA256", back.algorithm)
        assertEquals("Yubico", back.issuer)
        assertEquals("alice", back.account)
    }

    @Test
    fun keepass2HmacOtpAttributesRoundTripThroughKdbxMapper() {
        val entry = Entry(
            uuid = UUID.randomUUID(),
            fields = EntryFields(
                linkedMapOf(
                    "Title" to EntryValue.Plain("Hardware Token"),
                    "HmacOtp-Secret-Base32" to EntryValue.Plain(rfcSecret),
                    "HmacOtp-Counter" to EntryValue.Plain("3"),
                    "HmacOtp-Length" to EntryValue.Plain("6"),
                    "HmacOtp-Algorithm" to EntryValue.Plain("HMAC-SHA-1"),
                ),
            ),
        )
        val item = KdbxMapper.toItem(entry, folderId = null, deleted = false)
        assertTrue(item.isHotp)
        assertEquals(3L, item.totpCounter)
        assertEquals("969429", Totp.generate(Totp.Config(item.totpSecret!!, item.totpDigits, item.totpPeriod, item.totpAlgorithm, counter = item.totpCounter), 0L))

        val written = KdbxMapper.toEntry(entry, item.copy(totpCounter = 4L), Instant.now(), KdbxHistory.Limits(10, 1024 * 1024))
        val back = KdbxMapper.toItem(written, folderId = null, deleted = false)
        assertEquals(4L, back.totpCounter)
        assertEquals("338314", Totp.generate(Totp.Config(back.totpSecret!!, back.totpDigits, back.totpPeriod, back.totpAlgorithm, counter = back.totpCounter), 0L))
    }
}
