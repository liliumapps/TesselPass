package com.liliumapps.tesselpass.debugtools

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The emulator's answers match HMAC-SHA1 test vectors (RFC 2202) and the variable-input rule. */
class FakeYubiKeyTest {
    private fun hex(s: String) = FakeYubiKey.hexToBytes(s)!!

    @Test
    fun answersWithHmacSha1() {
        // RFC 2202 test case 2: key "Jefe", data "what do ya want for nothing?".
        val slot = FakeYubiKey.Slot(secretHex = "4a656665", variableInput = false)
        val response = FakeYubiKey.respond(slot, "what do ya want for nothing?".toByteArray())
        assertArrayEquals(hex("effcdf6ae5eb2fa2d27416d5f184df9c259a7c79"), response)
    }

    @Test
    fun variableInput_ignoresTrailingPadding() {
        val fixed = FakeYubiKey.Slot(secretHex = "4a656665", variableInput = false)
        val variable = fixed.copy(variableInput = true)
        val message = "what do ya want for nothing?".toByteArray()
        val padded = message + ByteArray(64 - message.size) { (64 - message.size).toByte() }
        assertArrayEquals(FakeYubiKey.respond(fixed, message), FakeYubiKey.respond(variable, padded))
    }

    @Test
    fun noSecret_noAnswer() {
        assertNull(FakeYubiKey.respond(FakeYubiKey.Slot("", true), byteArrayOf(1)))
        assertNull(FakeYubiKey.respond(FakeYubiKey.Slot("zz", true), byteArrayOf(1)))
    }
}
