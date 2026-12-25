package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.liliumapps.tesselpass.autofill.AutofillMatcher
import com.liliumapps.tesselpass.autofill.PublicSuffixList
import com.liliumapps.tesselpass.autofill.PublicSuffixes
import java.io.File

class AutofillMatcherTest {

    @Before
    fun loadPublicSuffixList() {
        PublicSuffixes.install(File("src/main/assets/${PublicSuffixList.ASSET}").inputStream().use(PublicSuffixList::parse))
    }

    @Test
    fun browserMatchesTheSavedSiteAndItsSubdomains() {
        fun strength(saved: String, page: String, scheme: String? = "https") = AutofillMatcher.strength(
            savedUrl = saved, savedAppId = null, targetPackage = "com.android.chrome",
            webDomains = setOf(page), trustedWebClient = true, pageScheme = scheme,
        )
        assertEquals(AutofillMatcher.Strength.HOST, strength("https://accounts.example.com/login", "accounts.example.com"))
        assertEquals(AutofillMatcher.Strength.DOMAIN, strength("https://example.com", "login.example.com"))
        assertEquals(AutofillMatcher.Strength.DOMAIN, strength("shop.example.co.uk", "www.example.co.uk"))
        // Lookalikes and other sites under the same public suffix don't match.
        assertNull(strength("https://example.com", "evil-example.com"))
        assertNull(strength("https://example.com", "example.com.evil.net"))
        assertNull(strength("https://good.co.uk", "bad.co.uk"))
        assertNull(strength("https://192.168.1.1", "192.168.1.2"))
        // Never downgrade an https (or scheme-less) credential onto cleartext http.
        assertNull(strength("https://bank.example", "bank.example", scheme = "http"))
        assertNull(strength("bank.example", "bank.example", scheme = "http"))
        assertEquals(AutofillMatcher.Strength.HOST, strength("http://192.168.1.1", "192.168.1.1", scheme = "http"))
    }

    @Test
    fun missingPublicSuffixListFailsClosed() {
        PublicSuffixes.clearForTest()
        try {
            assertNull(AutofillMatcher.registrableDomain("alice.github.io"))
            assertNull(AutofillMatcher.registrableDomain("login.example.com"))
            // Exact host still matches, but sibling subdomains fail closed.
            assertEquals(
                AutofillMatcher.Strength.HOST,
                AutofillMatcher.strength("https://alice.github.io", null, "com.android.chrome", setOf("alice.github.io"), true),
            )
            assertNull(
                AutofillMatcher.strength("https://alice.github.io", null, "com.android.chrome", setOf("bob.github.io"), true),
            )
        } finally {
            loadPublicSuffixList()
        }
    }

    @Test
    fun ipv6HostLiteralsNormalizeCleanly() {
        assertEquals("[::1]", AutofillMatcher.normalizeHost("https://[::1]:8443/login"))
        assertEquals("[2001:db8::1]", AutofillMatcher.normalizeHost("2001:db8::1"))
        assertEquals(
            AutofillMatcher.Strength.HOST,
            AutofillMatcher.strength("https://[::1]:8443", null, "com.android.chrome", setOf("[::1]"), true),
        )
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

    @Test
    fun normalizeHost_handlesUnicodeIdnAndRejectsUserInfo() {
        assertEquals("xn--bcher-kva.example", AutofillMatcher.normalizeHost("https://bücher.example/login"))
        assertEquals("xn--mnchen-3ya.de", AutofillMatcher.normalizeHost("https://münchen.de:8443"))
        assertEquals(null, AutofillMatcher.normalizeHost("https://user@bücher.example"))
    }
}
