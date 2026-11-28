package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.security.Base32
import com.liliumapps.tesselpass.transfer.authenticator.GoogleMigration
import com.liliumapps.tesselpass.transfer.authenticator.ImportedToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.Base64

/** Test values only; none of these secrets is a real credential. */
class GoogleMigrationTest {

    /** OtpParameters as raw protobuf values (enums by number). */
    private data class Otp(
        val secret: String,
        val name: String,
        val issuer: String = "",
        val algorithm: Int = 1,
        val digits: Int = 1,
        val type: Int = 2,
        val counter: Long = 0,
    )

    /** A protobuf writer, independent of the decoder under test. */
    private class Proto {
        private val out = ByteArrayOutputStream()
        fun varint(field: Int, value: Long) = apply { raw((field shl 3).toLong()); raw(value) }
        fun bytes(field: Int, value: ByteArray) = apply { raw((field shl 3 or 2).toLong()); raw(value.size.toLong()); out.write(value) }
        private fun raw(value: Long) {
            var v = value
            while (v and 0x7FL.inv() != 0L) {
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun payload(otps: List<Otp>, batchSize: Int = 1, batchIndex: Int = 0, batchId: Int = 7): ByteArray {
        val payload = Proto()
        for (otp in otps) {
            val p = Proto()
                .bytes(1, Base32.decode(otp.secret))
                .bytes(2, otp.name.toByteArray())
                .bytes(3, otp.issuer.toByteArray())
                .varint(4, otp.algorithm.toLong())
                .varint(5, otp.digits.toLong())
                .varint(6, otp.type.toLong())
            if (otp.counter != 0L) p.varint(7, otp.counter)
            payload.bytes(1, p.toByteArray())
        }
        return payload.varint(2, 1).varint(3, batchSize.toLong()).varint(4, batchIndex.toLong()).varint(5, batchId.toLong()).toByteArray()
    }

    private fun link(bytes: ByteArray) =
        "otpauth-migration://offline?data=" + URLEncoder.encode(Base64.getEncoder().encodeToString(bytes), "UTF-8")

    /** A widely published sample transfer link: one TOTP for alice@google.com. */
    @Test
    fun decodesSampleLink() {
        val batch = GoogleMigration.parse("otpauth-migration://offline?data=CjEKCkhlbGxvId6tvu8SGEV4YW1wbGU6YWxpY2VAZ29vZ2xlLmNvbRoHRXhhbXBsZTAC")!!
        val token = batch.file.tokens.single()
        assertEquals("Example", token.issuer)
        assertEquals("alice@google.com", token.account)
        assertEquals("JBSWY3DPEHPK3PXP", token.secretBase32)
        assertEquals(ImportedToken.Kind.TOTP, token.kind)
        assertEquals(6, token.digits)
        assertEquals(1, batch.batchSize)
        assertEquals(0, batch.batchIndex)
    }

    @Test
    fun decodesEveryField() {
        val otps = listOf(
            Otp("JBSWY3DPEHPK3PXP", "me@example.com", "Example"),
            Otp("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", "Work:bob", "", algorithm = 2, digits = 2),
            Otp("KRSXG5CTMVRXEZLU", "sam", "Shop", algorithm = 3, type = 1, counter = 42),
            Otp("MFRGGZDFMZTWQ2LK", "eve", "Odd", algorithm = 4),
        )
        val batch = GoogleMigration.parse(link(payload(otps, batchSize = 3, batchIndex = 1, batchId = 99)))!!
        val tokens = batch.file.tokens
        assertEquals(4, tokens.size)
        assertEquals(3, batch.batchSize)
        assertEquals(1, batch.batchIndex)
        assertEquals(99, batch.batchId)

        assertEquals("Example", tokens[0].issuer)
        assertEquals("me@example.com", tokens[0].account)
        assertEquals("SHA1", tokens[0].algorithm)

        // "Issuer:account" names give the issuer when none is set.
        assertEquals("Work", tokens[1].issuer)
        assertEquals("bob", tokens[1].account)
        assertEquals("SHA256", tokens[1].algorithm)
        assertEquals(8, tokens[1].digits)
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", tokens[1].secretBase32)

        assertEquals(ImportedToken.Kind.HOTP, tokens[2].kind)
        assertEquals("SHA512", tokens[2].algorithm)

        assertEquals("MD5", tokens[3].algorithm)
    }

    @Test
    fun acceptsUnescapedAndUrlSafeData() {
        // Secrets chosen so the Base64 has '+' and '/'.
        val bytes = payload(List(6) { Otp("77777777777777777777777777777777", "n$it", "I") })
        val standard = Base64.getEncoder().encodeToString(bytes)
        assertTrue(standard.contains('+') || standard.contains('/'))
        val raw = "otpauth-migration://offline?data=$standard"
        assertEquals(6, GoogleMigration.parse(raw)!!.file.tokens.size)
        val urlSafe = "otpauth-migration://offline?data=" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        assertEquals(6, GoogleMigration.parse(urlSafe)!!.file.tokens.size)
        assertEquals(6, GoogleMigration.parse(link(bytes))!!.file.tokens.size)
    }

    @Test
    fun skipsUnknownFields() {
        val otp = Proto()
            .bytes(1, Base32.decode("JBSWY3DPEHPK3PXP"))
            .bytes(2, "me".toByteArray())
            .varint(15, 3)
            .bytes(16, "future".toByteArray())
            .toByteArray()
        val bytes = Proto().bytes(1, otp).varint(9, 1).toByteArray()
        val batch = GoogleMigration.parse(link(bytes))!!
        assertEquals("me", batch.file.tokens.single().account)
    }

    @Test
    fun countsTokensWithoutSecretAsUnreadable() {
        val noSecret = Proto().bytes(2, "me".toByteArray()).toByteArray()
        val bytes = Proto().bytes(1, noSecret).toByteArray()
        val batch = GoogleMigration.parse(link(bytes))!!
        assertEquals(0, batch.file.tokens.size)
        assertEquals(1, batch.file.unreadable)
    }

    @Test
    fun rejectsDamagedOrOtherLinks() {
        val bytes = payload(listOf(Otp("JBSWY3DPEHPK3PXP", "me", "Example")))
        assertNotNull(GoogleMigration.parse(link(bytes)))
        assertNull(GoogleMigration.parse(link(bytes.copyOf(bytes.size - 20))))
        assertNull(GoogleMigration.parse("otpauth-migration://offline?data=%%%"))
        assertNull(GoogleMigration.parse("otpauth-migration://offline"))
        assertNull(GoogleMigration.parse("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP"))
        assertNull(GoogleMigration.parse(link(payload(emptyList(), batchSize = 2, batchIndex = 5))))
        // A length that runs past the end.
        assertNull(GoogleMigration.parse(link(byteArrayOf(0x0A, 0x7F, 0x01))))
        // Wire type 3 (groups) isn't valid here.
        assertNull(GoogleMigration.parse(link(byteArrayOf(0x0B))))
    }
}
