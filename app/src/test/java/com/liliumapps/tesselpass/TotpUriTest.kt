package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.liliumapps.tesselpass.security.Totp

class TotpUriTest {

    @Test
    fun parsesKeePassXcOtpUri() {
        val config = Totp.parseUri("otpauth://totp/My%20Bank:me%40example.com?secret=jbswy3dpehpk3pxp&period=60&digits=8&issuer=My%20Bank&algorithm=SHA256")!!
        assertEquals("JBSWY3DPEHPK3PXP", config.secretBase32)
        assertEquals(60, config.periodSeconds)
        assertEquals(8, config.digits)
        assertEquals("SHA256", config.algorithm)
        assertEquals("My Bank", config.issuer)
        assertEquals("me@example.com", config.account)
    }

    @Test
    fun buildsAUriThatParsesBack() {
        val config = Totp.Config("JBSWY3DPEHPK3PXP", digits = 7, periodSeconds = 45, algorithm = "SHA512", issuer = "A & B", account = "x y")
        assertEquals(config, Totp.parseUri(Totp.toUri(config)))
    }

    @Test
    fun rejectsUnknownEncodersCountersAndMalformedUris() {
        assertNull(Totp.parseUri("otpauth://totp/S?secret=JBSWY3DPEHPK3PXP&encoder=yandex"))
        assertNull(Totp.parseUri("otpauth://hotp/S?secret=JBSWY3DPEHPK3PXP"))
        assertNull(Totp.parseUri("otpauth://totp/S?secret=not-base32!"))
    }
}
