package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.autofill.PublicSuffixList
import com.liliumapps.tesselpass.autofill.PublicSuffixes
import com.liliumapps.tesselpass.credentials.Caller
import com.liliumapps.tesselpass.credentials.CallerOrigin
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import java.io.File

class CallerOriginTest {

    @Before
    fun loadPublicSuffixList() {
        PublicSuffixes.install(File("src/main/assets/${PublicSuffixList.ASSET}").inputStream().use(PublicSuffixList::parse))
    }

    private fun login(title: String, url: String?, updated: Long = 1) = VaultItem(
        type = ItemType.LOGIN,
        title = title,
        fields = buildMap { put("username", "alice"); put("password", "pw-$title"); url?.let { put("url", it) } },
        createdAt = 1,
        updatedAt = updated,
    )

    private val exact = login("Exact", "https://accounts.example.com", updated = 1)
    private val domain = login("Domain", "https://example.com", updated = 9)
    private val other = login("Other", "https://other.example")
    private val app = AppLinks.withApp(login("App", null), "com.example.app", null, 1)

    @Test
    fun websitesGetTheirSiteLoginsExactHostFirst() {
        val logins = CallerOrigin.logins(listOf(domain, other, exact, app), Caller.Website("accounts.example.com", "com.android.chrome"))
        assertEquals(listOf("Exact", "Domain"), logins.map { it.title })
    }

    @Test
    fun appsGetOnlyTheirLinkedLogins() {
        val logins = CallerOrigin.logins(listOf(domain, other, exact, app), Caller.App("com.example.app", null))
        assertEquals(listOf("App"), logins.map { it.title })
        assertEquals(emptyList<VaultItem>(), CallerOrigin.logins(listOf(domain, app), Caller.App("com.evil.app", null)))
    }

    @Test
    fun blocklistKeysOnSiteOrApp() {
        assertEquals("example.com", CallerOrigin.blockKey(Caller.Website("example.com", "com.android.chrome")))
        assertEquals("com.example.app", CallerOrigin.blockKey(Caller.App("com.example.app", null)))
    }
}
