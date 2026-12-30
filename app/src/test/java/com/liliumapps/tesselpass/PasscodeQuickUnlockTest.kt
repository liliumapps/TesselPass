package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.security.KeyMaterial
import com.liliumapps.tesselpass.security.PasscodeQuickUnlock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PasscodeQuickUnlockTest {

    private val material = KeyMaterial.join(ByteArray(32) { it.toByte() }, ByteArray(32) { (it + 64).toByte() })
    private val seedDigest = ByteArray(32) { (0xAA).toByte() }

    @Test
    fun `seals and unseals with matching PIN`() {
        val quick = PasscodeQuickUnlock(iterations = 100)
        assertTrue(quick.start("v1", PasscodeQuickUnlock.Kind.PIN, "2580".toCharArray(), material, seedDigest))
        assertTrue(quick.isActive("v1"))
        assertEquals(PasscodeQuickUnlock.SessionInfo(PasscodeQuickUnlock.Kind.PIN, 4), quick.activeInfo("v1"))

        val res = quick.unseal("v1", "2580".toCharArray())
        assertTrue(res is PasscodeQuickUnlock.UnsealResult.Success)
        val ok = res as PasscodeQuickUnlock.UnsealResult.Success
        assertArrayEquals(material, ok.material)
        assertArrayEquals(seedDigest, ok.seedDigest)
    }

    @Test
    fun `three wrong attempts wipe session and force master password`() {
        val quick = PasscodeQuickUnlock(iterations = 100)
        assertTrue(quick.start("v1", PasscodeQuickUnlock.Kind.PIN, "123456".toCharArray(), material, null))

        val r1 = quick.unseal("v1", "000000".toCharArray())
        assertEquals(PasscodeQuickUnlock.UnsealResult.WrongPasscode(2), r1)
        assertTrue(quick.isActive("v1"))

        val r2 = quick.unseal("v1", "999999".toCharArray())
        assertEquals(PasscodeQuickUnlock.UnsealResult.WrongPasscode(1), r2)
        assertTrue(quick.isActive("v1"))

        val r3 = quick.unseal("v1", "111111".toCharArray())
        assertEquals(PasscodeQuickUnlock.UnsealResult.Exhausted, r3)
        assertFalse(quick.isActive("v1"))
        assertEquals(PasscodeQuickUnlock.End.TOO_MANY_FAILURES, quick.lastEnd)

        // Even the real PIN no longer works once exhausted.
        assertEquals(PasscodeQuickUnlock.UnsealResult.Unavailable, quick.unseal("v1", "123456".toCharArray()))
    }

    @Test
    fun `success resets failure counter`() {
        val quick = PasscodeQuickUnlock(iterations = 100)
        assertTrue(quick.start("v1", PasscodeQuickUnlock.Kind.LAST_CHARS, "w0rd".toCharArray(), material, null))

        assertEquals(PasscodeQuickUnlock.UnsealResult.WrongPasscode(2), quick.unseal("v1", "nope".toCharArray()))
        assertTrue(quick.unseal("v1", "w0rd".toCharArray()) is PasscodeQuickUnlock.UnsealResult.Success)
        // Next failure starts back at 2 remaining.
        assertEquals(PasscodeQuickUnlock.UnsealResult.WrongPasscode(2), quick.unseal("v1", "nope".toCharArray()))
    }

    @Test
    fun `switching vault or closing app ends session`() {
        val quick = PasscodeQuickUnlock(iterations = 100)
        quick.start("v1", PasscodeQuickUnlock.Kind.PIN, "4321".toCharArray(), material, null)
        quick.select("v1")
        assertTrue(quick.isActive("v1"))

        quick.select("v2")
        assertFalse(quick.isActive("v1"))
        assertEquals(PasscodeQuickUnlock.End.VAULT_SWITCHED, quick.lastEnd)

        quick.start("v2", PasscodeQuickUnlock.Kind.PIN, "4321".toCharArray(), material, null)
        quick.end(PasscodeQuickUnlock.End.APP_CLOSED)
        assertFalse(quick.isActive("v2"))
        assertEquals(PasscodeQuickUnlock.End.APP_CLOSED, quick.lastEnd)
    }

    @Test
    fun `extractLastChars and pin validation enforce bounds`() {
        assertNull(PasscodeQuickUnlock.extractLastChars("ab".toCharArray(), 4))
        assertNull(PasscodeQuickUnlock.extractLastChars("abcdef".toCharArray(), 2))
        assertArrayEquals("cdef".toCharArray(), PasscodeQuickUnlock.extractLastChars("abcdef".toCharArray(), 4))

        assertFalse(PasscodeQuickUnlock.isValidPin("123"))
        assertTrue(PasscodeQuickUnlock.isValidPin("1234"))
        assertTrue(PasscodeQuickUnlock.isValidPin("12345678"))
        assertFalse(PasscodeQuickUnlock.isValidPin("123456789"))
        assertFalse(PasscodeQuickUnlock.isValidPin("12ab"))
    }
}
