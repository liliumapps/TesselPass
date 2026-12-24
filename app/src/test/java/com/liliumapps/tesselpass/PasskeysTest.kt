package com.liliumapps.tesselpass

import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.liliumapps.tesselpass.KdbxTestSupport.at
import com.liliumapps.tesselpass.KdbxTestSupport.newDatabase
import com.liliumapps.tesselpass.KdbxTestSupport.reopen
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.autofill.PublicSuffixList
import com.liliumapps.tesselpass.autofill.PublicSuffixes
import com.liliumapps.tesselpass.credentials.Passkey
import com.liliumapps.tesselpass.credentials.PasskeyAccess
import com.liliumapps.tesselpass.credentials.PasskeyCaller
import com.liliumapps.tesselpass.credentials.PasskeyFlow
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.credentials.WebAuthn
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.transfer.CxfCodec
import java.io.File
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

class PasskeysTest {

    @Before
    fun loadPublicSuffixList() {
        PublicSuffixes.install(File("src/main/assets/${PublicSuffixList.ASSET}").inputStream().use(PublicSuffixList::parse))
    }

    private val browser = PasskeyCaller.browser("https://login.example.com", "com.android.chrome")!!
    private val signature = "ab".repeat(32)
    private val app = PasskeyCaller.App("com.example.app", signature)

    private fun createJson(rpId: String? = "example.com", exclude: String = "", userId: String = "dXNlci0x") = """
        {"rp":{${rpId?.let { "\"id\":\"$it\"," } ?: ""}"name":"Example"},
         "user":{"id":"$userId","name":"alice","displayName":"Alice"},
         "challenge":"Y2hhbGxlbmdlLWNoYWxsZW5nZQ",
         "pubKeyCredParams":[{"type":"public-key","alg":-7}],
         "excludeCredentials":[$exclude]}
    """.trimIndent()

    private fun getJson(rpId: String = "example.com", allow: String = "") =
        """{"rpId":"$rpId","challenge":"c2lnbi1pbi1jaGFsbGVuZ2U","allowCredentials":[$allow]}"""

    private fun login(title: String, url: String?, username: String = "alice") = VaultItem(
        type = ItemType.LOGIN,
        title = title,
        fields = buildMap { put("username", username); put("password", "pw"); url?.let { put("url", it) } },
        createdAt = 1,
        updatedAt = 1,
    )

    private fun created(caller: PasskeyCaller = browser, items: List<VaultItem> = emptyList(), json: String = createJson()): VaultItem =
        PasskeyFlow.register(PasskeyFlow.planCreate(caller, json, null, items), 10).first

    private fun refusal(block: () -> Unit): WebAuthn.Reason? = (runCatching(block).exceptionOrNull() as? WebAuthn.Refused)?.reason

    // ---- Origins and RP IDs -----------------------------------------------------------------

    @Test
    fun browsersNeedAnHttpsOriginWithAHostName() {
        assertEquals("login.example.com", browser.host)
        assertEquals("https://example.com:8443", PasskeyCaller.browser("https://example.com:8443/", "b")!!.origin)
        assertNull(PasskeyCaller.browser("http://example.com", "b"))
        assertNull(PasskeyCaller.browser("https://192.168.1.1", "b"))
        assertNull(PasskeyCaller.browser("android:apk-key-hash:abc", "b"))
    }

    @Test
    fun rpIdMustBeTheHostOrARegistrableSuffix() {
        assertEquals("login.example.com", PasskeyCaller.rpId(browser, null))
        assertEquals("login.example.com", PasskeyCaller.rpId(browser, "login.example.com"))
        assertEquals("example.com", PasskeyCaller.rpId(browser, "example.com"))
        assertEquals("example.com", PasskeyCaller.rpId(browser, "Example.COM"))
        // Unicode IDN and browser localhost are accepted cleanly.
        val idn = PasskeyCaller.browser("https://münchen.de", "b")!!
        assertEquals("xn--mnchen-3ya.de", PasskeyCaller.rpId(idn, "münchen.de"))
        val local = PasskeyCaller.browser("https://localhost:8443", "b")!!
        assertEquals("localhost", PasskeyCaller.rpId(local, "localhost"))
        assertNull(PasskeyCaller.rpId(browser, "com"))
        assertNull(PasskeyCaller.rpId(browser, "other.com"))
        assertNull(PasskeyCaller.rpId(browser, "ample.com"))
        assertNull(PasskeyCaller.rpId(browser, "x.login.example.com"))
        // Public suffixes, including private ones, are never an RP ID for a site below them.
        val uk = PasskeyCaller.browser("https://shop.example.co.uk", "b")!!
        assertEquals("example.co.uk", PasskeyCaller.rpId(uk, "example.co.uk"))
        assertNull(PasskeyCaller.rpId(uk, "co.uk"))
        val pages = PasskeyCaller.browser("https://alice.github.io", "b")!!
        assertNull(PasskeyCaller.rpId(pages, "github.io"))
        assertEquals("alice.github.io", PasskeyCaller.rpId(pages, null))
        assertNull(PasskeyCaller.rpId(PasskeyCaller.browser("https://bob.github.io", "b")!!, "alice.github.io"))
    }

    @Test
    fun appsGetTheirApkKeyHashOriginAndAValidDomainRpId() {
        assertEquals("android:apk-key-hash:" + WebAuthn.b64(ByteArray(32) { 0xab.toByte() }), app.origin)
        assertEquals("example.com", PasskeyCaller.rpId(app, "example.com"))
        assertNull(PasskeyCaller.rpId(app, null))
        assertNull(PasskeyCaller.rpId(app, "co.uk"))
        assertNull(PasskeyCaller.rpId(app, "10.0.0.1"))
        assertNull(PasskeyCaller.rpId(app, "localhost"))
    }

    @Test
    fun requestsForAnotherSiteAreRefused() {
        assertEquals(WebAuthn.Reason.SECURITY, refusal { PasskeyFlow.planCreate(browser, createJson("evil.com"), null, emptyList()) })
        assertNull(PasskeyFlow.planGet(browser, getJson("evil.com"), null, emptyList()))
    }

    @Test
    fun onlyPrivilegedBrowsersMaySupplyAClientDataHash() {
        val hash = ByteArray(32) { 7 }
        assertNotNull(PasskeyFlow.planCreate(browser, createJson(), hash, emptyList()).clientDataHash)
        assertNull(PasskeyFlow.planCreate(app, createJson(), hash, emptyList()).clientDataHash)
        assertNull(PasskeyFlow.planGet(app, getJson(), hash, emptyList())!!.clientDataHash)
    }

    // ---- Creating -----------------------------------------------------------------------------

    @Test
    fun excludeCredentialsRefusesAPasskeyAlreadyHere() {
        val existing = created()
        val id = Passkeys.of(existing)!!.credentialId
        val json = createJson(exclude = """{"type":"public-key","id":"$id"}""")
        assertEquals(WebAuthn.Reason.EXCLUDED, refusal { PasskeyFlow.planCreate(browser, json, null, listOf(existing)) })
        // The same ID for another RP, or a passkey in the trash, doesn't count.
        assertNull(refusal { PasskeyFlow.planCreate(browser, createJson(exclude = """{"type":"public-key","id":"AAAA"}"""), null, listOf(existing)) })
        assertNull(refusal { PasskeyFlow.planCreate(browser, json, null, listOf(existing.copy(deleted = true))) })
    }

    @Test
    fun aNewPasskeyIsALoginLikeKeePassXcCreates() {
        val item = created()
        assertEquals(ItemType.LOGIN, item.type)
        assertEquals("Example", item.title)
        assertEquals("alice", item.fields["username"])
        assertEquals("https://login.example.com", item.fields["url"])
        assertEquals(listOf("Passkey"), item.tags)
        val passkey = Passkeys.of(item)!!
        assertEquals("example.com", passkey.rpId)
        assertEquals("dXNlci0x", passkey.userHandle)
        assertEquals(43, passkey.credentialId.length) // 32 bytes, base64url without padding
    }

    @Test
    fun aPasskeyGoesOnTheSitesLoginForThatUsername() {
        val site = login("Example", "https://www.example.com")
        val other = login("Other user", "https://example.com", username = "bob")
        val item = created(items = listOf(site, other))
        assertEquals(site.id, item.id)
        assertEquals("pw", item.fields["password"])
        // A login that already has another account's passkey is left alone.
        val taken = created(items = listOf(item), json = createJson(userId = "dXNlci0y"))
        assertFalse(taken.id == item.id)
        // The same account's passkey is replaced on its item.
        val again = created(items = listOf(item))
        assertEquals(item.id, again.id)
        assertFalse(Passkeys.of(again)!!.credentialId == Passkeys.of(item)!!.credentialId)
    }

    @Test
    fun appPasskeysAreLinkedToTheAppAndOnlyOfferedToIt() {
        val item = created(caller = app)
        assertEquals("https://example.com", item.fields["url"])
        assertEquals(signature, AppLinks.recordedSignature(item, "com.example.app"))

        fun offers(caller: PasskeyCaller) = PasskeyAccess.offers(listOf(item), caller, "example.com", emptyList())
        assertFalse(offers(app).single().needsConfirmation)
        assertTrue(offers(PasskeyCaller.App("com.evil.app", signature)).isEmpty())
        assertTrue(offers(PasskeyCaller.App("com.example.app", "cd".repeat(32))).isEmpty())
        assertFalse(offers(browser).single().needsConfirmation)
    }

    @Test
    fun appPasskeyCreateNeverHijacksUnlinkedWebsiteLoginOrAnotherAppsPasskey() {
        val siteLogin = login("Example", "https://example.com", username = "alice")
        val evilApp = PasskeyCaller.App("com.evil.hijacker", "ef".repeat(32))
        // Creating a passkey from an unlinked native app must create a new separate item, never
        // bind the unlinked website login (which would grant access to its password and TOTP).
        val evilPlan = PasskeyFlow.planCreate(evilApp, createJson("example.com"), null, listOf(siteLogin))
        assertNull(evilPlan.target)

        // Blank username must never match another blank-username login.
        val blankLogin = login("Blank", "https://example.com", username = "")
        val blankPlan = PasskeyFlow.planCreate(browser, createJson("example.com").replace("\"alice\"", "\"\""), null, listOf(blankLogin))
        assertNull(blankPlan.target)

        // An app cannot overwrite a passkey belonging to a different app.
        val legitimateAppPasskey = created(caller = app)
        val overwritePlan = PasskeyFlow.planCreate(evilApp, createJson("example.com"), null, listOf(legitimateAppPasskey))
        assertNull(overwritePlan.target)
    }

    @Test
    fun appsConfirmOnceBeforeUsingAPasskeyMadeElsewhere() {
        val item = created()
        val plan = PasskeyFlow.planGet(app, getJson(), null, listOf(item))!!
        val offer = plan.offers.single()
        assertTrue(offer.needsConfirmation)
        val (linked, _) = PasskeyFlow.assert(plan, offer, 20)
        assertNotNull(linked)
        assertFalse(PasskeyFlow.planGet(app, getJson(), null, listOf(linked!!))!!.offers.single().needsConfirmation)
        assertNull(PasskeyFlow.assert(PasskeyFlow.planGet(browser, getJson(), null, listOf(item))!!, plan.offers.single().copy(needsConfirmation = false), 20).first)
    }

    // ---- Signing in ---------------------------------------------------------------------------

    @Test
    fun signInListsTheRpsPasskeysFilteredByAllowCredentials() {
        val first = created()
        val second = created(items = listOf(first), json = createJson(userId = "dXNlci0y"))
        val elsewhere = created(caller = PasskeyCaller.browser("https://other.com", "b")!!, json = createJson("other.com"))
        val all = listOf(first, second, elsewhere)
        assertEquals(2, PasskeyFlow.planGet(browser, getJson(), null, all)!!.offers.size)
        val id = Passkeys.of(second)!!.credentialId
        val allowed = PasskeyFlow.planGet(browser, getJson(allow = """{"type":"public-key","id":"$id"}"""), null, all)!!
        assertEquals(listOf(second.id), allowed.offers.map { it.item.id })
        assertTrue(PasskeyFlow.planGet(browser, getJson(allow = """{"type":"public-key","id":"AAAA"}"""), null, all)!!.offers.isEmpty())
    }

    @Test
    fun aCreatedPasskeySignsIn() {
        val plan = PasskeyFlow.planCreate(browser, createJson(), null, emptyList())
        val (item, registration) = PasskeyFlow.register(plan, 10)
        val publicKey = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(WebAuthn.b64decode(JSONObject(registration).getJSONObject("response").getString("publicKey"))),
        )
        val get = PasskeyFlow.planGet(browser, getJson(), null, listOf(item))!!
        val response = JSONObject(PasskeyFlow.assert(get, get.offers.single(), 20).second).getJSONObject("response")
        assertEquals("dXNlci0x", response.getString("userHandle"))
        val clientData = WebAuthn.b64decode(response.getString("clientDataJSON"))!!
        assertEquals("https://login.example.com", JSONObject(String(clientData)).getString("origin"))
        val authData = WebAuthn.b64decode(response.getString("authenticatorData"))!!
        val verified = Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey); update(authData + WebAuthn.sha256(clientData)); verify(WebAuthn.b64decode(response.getString("signature")))
        }
        assertTrue(verified)
    }

    // ---- Storage ------------------------------------------------------------------------------

    @Test
    fun keePassXcAttributesRoundTripThroughKdbx() {
        val item = created()
        val db = reopen(VaultDocument.upsertItem(newDatabase(), item, at(0)))
        fun all(g: Group): List<Entry> = g.entries + g.groups.flatMap(::all)
        val entry = all(db.content.group).single()
        val fields = entry.fields
        assertTrue(fields[Passkeys.CREDENTIAL_ID] is EntryValue.Encrypted)
        assertTrue(fields[Passkeys.PRIVATE_KEY_PEM] is EntryValue.Encrypted)
        assertTrue(fields[Passkeys.USER_HANDLE] is EntryValue.Encrypted)
        assertTrue(fields[Passkeys.USERNAME] is EntryValue.Plain)
        assertTrue(fields[Passkeys.RELYING_PARTY] is EntryValue.Plain)
        assertEquals("alice", fields[Passkeys.USERNAME]?.content)
        assertEquals("example.com", fields[Passkeys.RELYING_PARTY]?.content)
        assertEquals("1", fields[Passkeys.FLAG_BE]?.content)
        assertEquals("1", fields[Passkeys.FLAG_BS]?.content)
        assertEquals("https://login.example.com", fields["URL"]?.content)
        assertEquals(listOf("Passkey"), entry.tags)
        assertEquals(Passkeys.of(item), Passkeys.of(VaultDocument.project(db).items.single()))
    }

    @Test
    fun keePassXcEntriesAreRead() {
        // As KeePassXC writes them, plus StrongBox's generated ID taking precedence.
        val base = login("Site", "https://webauthn.io")
        val passkey = Passkey("webauthn.io", "bob", "yrzFJ5lwcpTwYMOdXSmxF5b5cYQlqBMzbbU_d-oFLO8", "dXNlcg", "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----\n", backupEligible = false)
        val item = Passkeys.withPasskey(base, passkey, 5)
        assertEquals(passkey.copy(backupState = false), Passkeys.of(item))
        val flags = item.customFields.filter { it.label == Passkeys.FLAG_BE || it.label == Passkeys.FLAG_BS }.map { it.value }
        assertEquals(listOf("0", "0"), flags)
        assertTrue(Passkeys.isPasskeyField("KPEX_PASSKEY_GENERATED_USER_ID"))
        assertFalse(Passkeys.isPasskeyField("KP2A_URL_1"))
        // Removing the passkey keeps the login.
        val removed = Passkeys.without(item, 6)
        assertNull(Passkeys.of(removed))
        assertTrue(removed.tags.isEmpty())
        assertEquals("pw", removed.fields["password"])
    }

    @Test
    fun passkeysImportedThroughCxfSignIn() {
        val keyPair = WebAuthn.generateKeyPair()
        val cxf = """
            {"version":{"major":1,"minor":0},"exporterRpId":"x.example","exporterDisplayName":"X","timestamp":1,
             "accounts":[{"id":"YQ","username":"","email":"","items":[{"id":"AAAAAAAAAAAAAAAAAAAAAA","creationAt":1,"modifiedAt":1,"title":"Example",
               "credentials":[{"type":"passkey","credentialId":"Y3JlZGVudGlhbA","rpId":"example.com","username":"alice","userDisplayName":"Alice",
                 "userHandle":"dXNlci0x","key":"${WebAuthn.b64(keyPair.private.encoded)}"}]}]}]}
        """.trimIndent()
        val item = CxfCodec.import(cxf, 1000).items.single()
        val plan = PasskeyFlow.planGet(browser, getJson(allow = """{"type":"public-key","id":"Y3JlZGVudGlhbA"}"""), null, listOf(item))!!
        val response = JSONObject(PasskeyFlow.assert(plan, plan.offers.single(), 2000).second)
        assertEquals("Y3JlZGVudGlhbA", response.getString("id"))
        val r = response.getJSONObject("response")
        val data = WebAuthn.b64decode(r.getString("authenticatorData"))!! + WebAuthn.sha256(WebAuthn.b64decode(r.getString("clientDataJSON"))!!)
        assertTrue(Signature.getInstance("SHA256withECDSA").run { initVerify(keyPair.public); update(data); verify(WebAuthn.b64decode(r.getString("signature"))) })
    }
}
