package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.security.Base32
import com.liliumapps.tesselpass.security.Totp

/**
 * RFC 6238 / RFC 4426 test-vector coverage for the TOTP engine and Base32 codec.
 * The classic vector: ASCII secret "12345678901234567890" (Base32
 * "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"), SHA1, 8 digits.
 */
class TotpTest {

    private val secret = Base32.encode("12345678901234567890".toByteArray())

    private fun codeAt(seconds: Long): String {
        val config = Totp.Config(secretBase32 = secret, digits = 8, periodSeconds = 30, algorithm = "SHA1")
        return Totp.generate(config, seconds * 1000L)
    }

    @Test
    fun base32_roundTrip() {
        val original = "12345678901234567890"
        val encoded = Base32.encode(original.toByteArray())
        assertEquals(original, String(Base32.decode(encoded)))
    }

    @Test
    fun rfc6238_vectors_sha1() {
        assertEquals("94287082", codeAt(59))
        assertEquals("07081804", codeAt(1111111109))
        assertEquals("14050471", codeAt(1111111111))
        assertEquals("89005924", codeAt(1234567890))
    }

    // Note: parseUri() relies on android.net.Uri, which is stubbed (returns null) in plain
    // JVM unit tests. It's covered by on-device verification instead. Keeping the pure-math
    // and codec paths here where they run without the Android framework.

    @Test
    fun malformedConfig_doesNotCrash() {
        // period 0 and digits 0 would divide-by-zero / overflow without clamping.
        val bad = Totp.Config(secretBase32 = secret, digits = 0, periodSeconds = 0)
        val code = Totp.generate(bad, 59_000L)
        assertTrue(code.isNotEmpty())
        // secondsRemaining must not throw.
        Totp.secondsRemaining(bad, 59_000L)
    }
}
