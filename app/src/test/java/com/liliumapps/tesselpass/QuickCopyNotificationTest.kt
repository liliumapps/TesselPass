package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.security.Totp
import com.liliumapps.tesselpass.util.QuickCopyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickCopyNotificationTest {

    @Test
    fun `resolves username, password, and live TOTP only for matching token`() {
        val state = QuickCopyState()
        val cfg = Totp.Config(secretBase32 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")
        val payload = state.set(
            itemId = "id-1",
            title = "Example",
            username = "alice@example.com",
            password = "s3cret-value",
            totpConfig = cfg,
            clipboardClearSeconds = 45,
        )
        assertNotNull(payload)
        payload!!
        assertTrue(payload.hasUsername)
        assertTrue(payload.hasPassword)
        assertTrue(payload.hasCode)

        val user = state.resolveCopy(payload.token, QuickCopyState.CopyTarget.USERNAME)!!
        assertEquals("alice@example.com", user.value)
        assertFalse(user.sensitive)
        assertEquals(0, user.clearAfterSeconds)

        val pass = state.resolveCopy(payload.token, QuickCopyState.CopyTarget.PASSWORD)!!
        assertEquals("s3cret-value", pass.value)
        assertTrue(pass.sensitive)
        assertEquals(45, pass.clearAfterSeconds)

        val code = state.resolveCopy(payload.token, QuickCopyState.CopyTarget.CODE, nowMillis = 59_000L)!!
        assertEquals(Totp.generate(cfg, 59_000L), code.value)
        assertTrue(code.sensitive)
        assertEquals(45, code.clearAfterSeconds)

        // Wrong or null token is rejected.
        assertNull(state.resolveCopy("wrong-token", QuickCopyState.CopyTarget.PASSWORD))
        assertNull(state.resolveCopy(null, QuickCopyState.CopyTarget.PASSWORD))
    }

    @Test
    fun `clear wipes active state and ignores empty entries`() {
        val state = QuickCopyState()
        assertNull(state.set("id-1", "Empty Note", username = "", password = "   ", totpConfig = null, clipboardClearSeconds = 30))

        val payload = state.set("id-1", "Bank", username = "bob", password = null, totpConfig = null, clipboardClearSeconds = 30)!!
        assertFalse(payload.hasPassword)
        assertNull(state.resolveCopy(payload.token, QuickCopyState.CopyTarget.PASSWORD))

        // Clearing with mismatched token keeps active entry; matching token or clear() wipes it.
        assertFalse(state.clearIfMatches("other"))
        assertNotNull(state.current())
        assertTrue(state.clearIfMatches(payload.token))
        assertNull(state.current())
        assertNull(state.resolveCopy(payload.token, QuickCopyState.CopyTarget.USERNAME))
    }

    @Test
    fun `a counter based code moves on after each copy`() {
        val state = QuickCopyState()
        val cfg = Totp.Config(secretBase32 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", counter = 0)
        val token = state.set("id-1", "VPN", username = null, password = null, totpConfig = cfg, clipboardClearSeconds = 30)!!.token
        assertEquals("755224", state.resolveCopy(token, QuickCopyState.CopyTarget.CODE)!!.value)
        assertNull(state.codeUsed("other"))
        assertEquals("id-1", state.codeUsed(token))
        assertEquals("287082", state.resolveCopy(token, QuickCopyState.CopyTarget.CODE)!!.value)
    }
}
