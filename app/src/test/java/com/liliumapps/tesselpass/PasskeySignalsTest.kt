package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.autofill.PublicSuffixList
import com.liliumapps.tesselpass.autofill.PublicSuffixes
import com.liliumapps.tesselpass.credentials.PasskeyAccess
import com.liliumapps.tesselpass.credentials.PasskeyCaller
import com.liliumapps.tesselpass.credentials.PasskeyFlow
import com.liliumapps.tesselpass.credentials.PasskeySignals
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.credentials.RecentSignIns
import com.liliumapps.tesselpass.domain.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class PasskeySignalsTest {

    @Before
    fun loadPublicSuffixList() {
        PublicSuffixes.install(File("src/main/assets/${PublicSuffixList.ASSET}").inputStream().use(PublicSuffixList::parse))
    }

    private val browser = PasskeyCaller.browser("https://login.example.com", "com.android.chrome")!!
    private val otherBrowser = PasskeyCaller.browser("https://evil.com", "com.android.chrome")!!
    private val appSig = "ab".repeat(32)
    private val app = PasskeyCaller.App("com.example.app", appSig)
    private val evilApp = PasskeyCaller.App("com.evil.app", "cd".repeat(32))

    private fun createPasskey(caller: PasskeyCaller = browser, userId: String = "dXNlci0x", username: String = "alice"): VaultItem {
        val json = """
            {"rp":{"id":"example.com","name":"Example"},
             "user":{"id":"$userId","name":"$username","displayName":"Alice"},
             "challenge":"Y2hhbGxlbmdlLWNoYWxsZW5nZQ",
             "pubKeyCredParams":[{"type":"public-key","alg":-7}]}
        """.trimIndent()
        return PasskeyFlow.register(PasskeyFlow.planCreate(caller, json, null, emptyList()), 10).first
    }

    @Test
    fun unknownCredentialSignalHidesPasskeyForAuthorizedCallerOnly() {
        val item = createPasskey(browser)
        val credId = Passkeys.of(item)!!.credentialId
        val json = """{"rpId":"example.com","credentialId":"$credId"}"""

        // Unauthorized site or unlinked native app cannot hide the browser passkey.
        assertTrue(PasskeySignals.applyUnknownCredential(listOf(item), otherBrowser, json, 20).isEmpty())
        assertTrue(PasskeySignals.applyUnknownCredential(listOf(item), evilApp, json, 20).isEmpty())

        // Authorized browser hides it, and hidden passkeys are excluded from sign-in offers.
        val updated = PasskeySignals.applyUnknownCredential(listOf(item), browser, json, 20).single()
        assertTrue(Passkeys.of(updated)!!.hidden)
        assertTrue(PasskeyAccess.offers(listOf(updated), browser, "example.com", emptyList()).isEmpty())
    }

    @Test
    fun allAcceptedCredentialIdsSignalHidesAndUnhidesPasskeys() {
        val first = createPasskey(browser, userId = "dXNlci0x")
        val second = createPasskey(browser, userId = "dXNlci0x")
        val id1 = Passkeys.of(first)!!.credentialId
        val id2 = Passkeys.of(second)!!.credentialId

        // Only id1 is accepted -> second gets hidden.
        val hideSecond = PasskeySignals.applyAllAcceptedCredentialIds(
            listOf(first, second),
            browser,
            """{"rpId":"example.com","userId":"dXNlci0x","allAcceptedCredentialIds":["$id1"]}""",
            30,
        )
        assertEquals(listOf(second.id), hideSecond.map { it.id })
        val hiddenSecond = hideSecond.single()
        assertTrue(Passkeys.of(hiddenSecond)!!.hidden)

        // Later id2 is accepted again -> second gets unhidden.
        val unhideSecond = PasskeySignals.applyAllAcceptedCredentialIds(
            listOf(first, hiddenSecond),
            browser,
            """{"rpId":"example.com","userId":"dXNlci0x","allAcceptedCredentialIds":["$id1","$id2"]}""",
            40,
        )
        assertEquals(listOf(second.id), unhideSecond.map { it.id })
        assertFalse(Passkeys.of(unhideSecond.single())!!.hidden)
    }

    @Test
    fun currentUserDetailsSignalRenamesUsername() {
        val appItem = createPasskey(app, userId = "dXNlci0x", username = "old@example.com")
        val json = """{"rpId":"example.com","userId":"dXNlci0x","name":"new@example.com","displayName":"New Alice"}"""

        // Different app cannot rename.
        assertTrue(PasskeySignals.applyCurrentUserDetails(listOf(appItem), evilApp, json, 50).isEmpty())

        // Linked app renames cleanly.
        val renamed = PasskeySignals.applyCurrentUserDetails(listOf(appItem), app, json, 50).single()
        assertEquals("new@example.com", Passkeys.of(renamed)!!.username)
    }

    @Test
    fun recentSignInsMatchesWithinWindowAndClearsOnLock() {
        val tracker = RecentSignIns()
        tracker.recordWeb("accounts.example.com", "Alice", nowElapsedMs = 1_000L)
        assertTrue(tracker.wasUsedRecently(browser, "example.com", "alice", nowElapsedMs = 2_000L))
        assertFalse(tracker.wasUsedRecently(browser, "other.com", "alice", nowElapsedMs = 2_000L))
        assertFalse(tracker.wasUsedRecently(browser, "example.com", "bob", nowElapsedMs = 2_000L))
        assertFalse(tracker.wasUsedRecently(browser, "example.com", "alice", nowElapsedMs = 1_000L + RecentSignIns.WINDOW_MS + 1))

        tracker.recordApp("com.example.app", appSig, "alice", nowElapsedMs = 10_000L)
        assertTrue(tracker.wasUsedRecently(app, "example.com", "alice", nowElapsedMs = 12_000L))
        assertFalse(tracker.wasUsedRecently(evilApp, "example.com", "alice", nowElapsedMs = 12_000L))

        tracker.clear()
        assertFalse(tracker.wasUsedRecently(app, "example.com", "alice", nowElapsedMs = 12_000L))
    }
}
