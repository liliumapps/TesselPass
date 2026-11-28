package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.autofill.AutofillMatcher

class AutofillMatcherTest {

    @Test
    fun browserMatchesTheSavedSiteAndItsSubdomains() {
        fun strength(saved: String, page: String) = AutofillMatcher.strength(
            savedUrl = saved, savedAppId = null, targetPackage = "com.android.chrome",
            webDomains = setOf(page), trustedWebClient = true,
        )
        assertEquals(AutofillMatcher.Strength.HOST, strength("https://accounts.example.com/login", "accounts.example.com"))
        assertEquals(AutofillMatcher.Strength.DOMAIN, strength("https://example.com", "login.example.com"))
        assertEquals(AutofillMatcher.Strength.DOMAIN, strength("shop.example.co.uk", "www.example.co.uk"))
        // Lookalikes and other sites under the same public suffix don't match.
        assertNull(strength("https://example.com", "evil-example.com"))
        assertNull(strength("https://example.com", "example.com.evil.net"))
        assertNull(strength("https://good.co.uk", "bad.co.uk"))
        assertNull(strength("https://192.168.1.1", "192.168.1.2"))
    }

    @Test
    fun untrustedWebViewCannotClaimSavedWebOrigin() {
        assertFalse(
            AutofillMatcher.matches(
                savedUrl = "https://example.com",
                savedAppId = null,
                targetPackage = "dev.attacker.fake",
                webDomains = setOf("example.com"),
                trustedWebClient = false,
            ),
        )
    }

    @Test
    fun nativeAppRequiresExplicitExactPackage() {
        assertTrue(
            AutofillMatcher.matches(
                savedUrl = null,
                savedAppId = "com.example.app",
                targetPackage = "com.example.app",
                webDomains = emptySet(),
                trustedWebClient = false,
            ),
        )
        assertFalse(
            AutofillMatcher.matches(
                savedUrl = null,
                savedAppId = "com.example.app",
                targetPackage = "com.example.fake",
                webDomains = emptySet(),
                trustedWebClient = false,
            ),
        )
    }
}
