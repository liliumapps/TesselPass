package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import com.liliumapps.tesselpass.autofill.AutofillMatcher
import com.liliumapps.tesselpass.autofill.PublicSuffixList
import com.liliumapps.tesselpass.autofill.PublicSuffixes
import java.io.File

class PublicSuffixListTest {

    private lateinit var list: PublicSuffixList

    @Before
    fun load() {
        list = File("src/main/assets/${PublicSuffixList.ASSET}").inputStream().use(PublicSuffixList::parse)
        PublicSuffixes.install(list)
    }

    @Test
    fun registrableDomainsFollowTheList() {
        assertEquals("example.com", list.registrableDomain("login.example.com"))
        assertEquals("example.co.uk", list.registrableDomain("www.example.co.uk"))
        assertEquals("example.co.in", list.registrableDomain("kite.example.co.in"))
        // Private suffixes: each GitHub Pages or Blogspot site is its own domain.
        assertEquals("alice.github.io", list.registrableDomain("alice.github.io"))
        assertEquals("bob.blogspot.com", list.registrableDomain("bob.blogspot.com"))
        // Wildcard and exception rules (*.ck, !www.ck).
        assertEquals("shop.foo.ck", list.registrableDomain("shop.foo.ck"))
        assertEquals("www.ck", list.registrableDomain("www.ck"))
        // A public suffix has no registrable domain.
        assertNull(list.registrableDomain("github.io"))
        assertNull(list.registrableDomain("co.uk"))
    }

    @Test
    fun siblingSitesUnderAPrivateSuffixDontMatch() {
        fun strength(saved: String, page: String) =
            AutofillMatcher.strength(saved, null, "com.android.chrome", setOf(page), trustedWebClient = true)
        assertNull(strength("https://alice.github.io", "bob.github.io"))
        assertNull(strength("https://github.io", "bob.github.io"))
        assertEquals(AutofillMatcher.Strength.DOMAIN, strength("https://example.co.uk", "login.example.co.uk"))
        assertEquals(AutofillMatcher.Strength.HOST, strength("https://alice.github.io", "alice.github.io"))
    }
}
