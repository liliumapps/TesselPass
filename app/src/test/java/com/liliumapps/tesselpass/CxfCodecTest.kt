package com.liliumapps.tesselpass

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.transfer.CxfCodec

/** Test values only; nothing here is a real credential. */
class CxfCodecTest {

    private val folder = Folder(name = "Work")
    private val login = AppLinks.withApp(
        VaultItem(
            type = ItemType.LOGIN,
            title = "Example",
            folderId = folder.id,
            favorite = true,
            fields = mapOf("username" to "alice", "password" to "correct-horse", "url" to "https://example.com"),
            customFields = listOf(CustomField("Recovery codes", "1111 2222", secret = true)),
            totpSecret = "JBSWY3DPEHPK3PXP",
            notes = "Shared with the team",
            tags = listOf("work"),
            createdAt = 1_700_000_000_000,
            updatedAt = 1_700_000_100_000,
        ),
        "com.example.app",
        "ab".repeat(32),
        1_700_000_100_000,
    )
    private val wifi = VaultItem(type = ItemType.WIFI, title = "Home", fields = mapOf("ssid" to "Fjord", "password" to "river-otter", "security" to "WPA2"), createdAt = 1, updatedAt = 1)
    private val card = VaultItem(type = ItemType.CARD, title = "Visa", fields = mapOf("number" to "4111 1111 1111 1111", "cardholder" to "ALICE", "expiry" to "09/28", "cvv" to "123"), createdAt = 1, updatedAt = 1)

    private fun export(types: Set<String> = CxfCodec.SUPPORTED_TYPES) =
        CxfCodec.export(listOf(login, wifi, card), listOf(folder), "vault-1", "Personal", types, nowSeconds = 1_800_000_000)

    @Test
    fun exportFollowsTheCxfShape() {
        val root = JSONObject(export().json)
        assertEquals(1, root.getJSONObject("version").getInt("major"))
        assertEquals("Tessel Pass", root.getString("exporterDisplayName"))
        val account = root.getJSONArray("accounts").getJSONObject(0)
        assertEquals("", account.getString("username"))
        val item = account.getJSONArray("items").getJSONObject(0)
        assertEquals(1_700_000_100L, item.getLong("modifiedAt"))
        val types = (0 until item.getJSONArray("credentials").length()).map { item.getJSONArray("credentials").getJSONObject(it).getString("type") }
        assertEquals(listOf("basic-auth", "totp", "note", "custom-fields"), types)
        val app = item.getJSONObject("scope").getJSONArray("androidApps").getJSONObject(0)
        assertEquals("com.example.app", app.getString("bundleId"))
        assertEquals("sha256", app.getJSONObject("certificate").getString("hashAlg"))
        // Required arrays are present even when empty; binary ids are unpadded base64url.
        assertFalse(item.getString("id").contains("="))
        assertEquals(1, account.getJSONArray("collections").length())
    }

    @Test
    fun onlyRequestedTypesAreSent() {
        val plan = export(setOf(CxfCodec.WIFI))
        assertEquals(1, plan.itemCount)
        assertEquals(1, CxfCodec.countExportable(listOf(login, wifi, card), setOf(CxfCodec.WIFI)))
        assertTrue("river-otter" in plan.json)
        assertFalse("correct-horse" in plan.json)
    }

    @Test
    fun emptyRequestedTypesExportsNothing() {
        val plan = export(emptySet())
        assertEquals(0, plan.itemCount)
        assertEquals(0, CxfCodec.countExportable(listOf(login, wifi, card), emptySet()))
        assertFalse("correct-horse" in plan.json)
        assertFalse("river-otter" in plan.json)
    }

    @Test
    fun roundTripKeepsLoginsWifiCardsAndFolders() {
        val result = CxfCodec.import(export().json, nowMillis = 1)
        assertEquals(0, result.skipped)
        val back = result.items.first { it.title == "Example" }
        assertEquals(login.id, back.id)
        assertEquals("alice", back.fields["username"])
        assertEquals("correct-horse", back.fields["password"])
        assertEquals("https://example.com", back.fields["url"])
        assertEquals("JBSWY3DPEHPK3PXP", back.totpSecret)
        assertEquals("Shared with the team", back.notes)
        assertTrue(back.favorite)
        assertEquals(listOf("work"), back.tags)
        assertTrue(back.customFields.any { it.label == "Recovery codes" && it.secret })
        assertEquals("ab".repeat(32), AppLinks.recordedSignature(back, "com.example.app"))
        assertEquals("Work", result.folders.single().name)
        assertEquals(result.folders.single().id, back.folderId)

        val wifiBack = result.items.first { it.type == ItemType.WIFI }
        assertEquals("Fjord", wifiBack.fields["ssid"])
        assertEquals("WPA2", wifiBack.fields["security"])
        val cardBack = result.items.first { it.type == ItemType.CARD }
        assertEquals("4111 1111 1111 1111", cardBack.fields["number"])
        assertEquals("09/28", cardBack.fields["expiry"])
    }

    @Test
    fun passkeysAreKeptAsKeePassXcFields() {
        val json = """
            {"version":{"major":1,"minor":0},"exporterRpId":"other.example","exporterDisplayName":"Other","timestamp":1,
             "accounts":[{"id":"AA","username":"","email":"","collections":[],"items":[
               {"id":"AQIDBAUGBwgJCgsMDQ4PEA","title":"Site","credentials":[
                 {"type":"passkey","credentialId":"Y3JlZA","rpId":"site.example","userName":"alice","userDisplayName":"Alice","userHandle":"dXNlcg","key":"MIIB"},
                 {"type":"drivers-license","number":{"fieldType":"string","value":"X"}}
               ]}
             ]}]}
        """.trimIndent()
        val item = CxfCodec.import(json, nowMillis = 1).items.single()
        assertEquals("site.example", item.customFields.first { it.label == "KPEX_PASSKEY_RELYING_PARTY" }.value)
        assertEquals("alice", item.customFields.first { it.label == "KPEX_PASSKEY_USERNAME" }.value)
        assertTrue(item.customFields.first { it.label == "KPEX_PASSKEY_PRIVATE_KEY_PEM" }.value.startsWith("-----BEGIN PRIVATE KEY-----"))
        assertTrue(item.customFields.first { it.label == "KPEX_PASSKEY_CREDENTIAL_ID" }.secret)
        assertEquals("alice", item.fields["username"])
        assertTrue("Passkey" in item.tags)
    }

    @Test
    fun invalidPasskeysAndNullJsonFieldsAreHandledSafely() {
        val json = """
            {"version":{"major":1,"minor":0},"exporterRpId":"x","exporterDisplayName":"X","timestamp":1,
             "accounts":[{"id":"AA","username":"","email":"","collections":[
               {"id":"C1","title":null,"items":[{"item":""},{"item":"AQIDBAUGBwgJCgsMDQ4PEA"}]}
             ],"items":[
               {"id":"AQIDBAUGBwgJCgsMDQ4PEA","title":null,"credentials":[
                 {"type":"passkey","credentialId":"","rpId":"site.example","userName":"alice","key":"MIIB"},
                 {"type":"basic-auth","username":{"fieldType":"string","value":"bob"},"password":{"fieldType":"concealed-string","value":"pw"}}
               ]},
               {"id":"BA","title":"Card","credentials":[
                 {"type":"credit-card","number":{"fieldType":"concealed-string","value":"4111 1111 1111 1111"}},
                 {"type":"basic-auth","username":{"fieldType":"string","value":"carduser"},"password":{"fieldType":"concealed-string","value":"cardpw"}}
               ]}
             ]}]}
        """.trimIndent()
        val result = CxfCodec.import(json, nowMillis = 1)
        assertEquals(2, result.items.size)
        val bob = result.items[0]
        assertEquals("bob", bob.title)
        assertTrue(bob.customFields.none { it.label.startsWith("KPEX_PASSKEY") })
        val cardItem = result.items[1]
        assertEquals("4111 1111 1111 1111", cardItem.fields["number"])
        assertTrue(cardItem.customFields.any { it.label == "Username" && it.value == "carduser" })
        assertTrue(cardItem.customFields.any { it.label == "Password" && it.value == "cardpw" && it.secret })
    }

    @Test
    fun exportStripsAppLinkAndLegacyPasskeyFieldsAndSkipsSteamAndHotp() {
        val steamItem = login.copy(
            totpSteam = true,
            customFields = login.customFields + CustomField("KPXC_PASSKEY_USERNAME", "alice"),
        )
        val hotpItem = login.copy(id = "hotp-1", title = "Counter", totpCounter = 5L)
        val plan = CxfCodec.export(listOf(steamItem, hotpItem), emptyList(), "v1", "Personal", CxfCodec.SUPPORTED_TYPES, 1)
        assertFalse("KPXC_PASSKEY_USERNAME" in plan.json)
        assertFalse("AndroidApp Signature" in plan.json)
        assertFalse("\"type\":\"totp\"" in plan.json)
    }

    @Test
    fun unknownAlgorithmsAndEmptyItemsAreSkipped() {
        val json = """
            {"version":{"major":1,"minor":0},"exporterRpId":"x","exporterDisplayName":"X","timestamp":1,
             "accounts":[{"id":"AA","username":"","email":"","collections":[],"items":[
               {"id":"AA","title":"Odd","credentials":[{"type":"totp","secret":"ABC","period":30,"digits":6,"algorithm":"md5"}]},
               {"id":"AB","title":"Nothing","credentials":[{"type":"address","city":{"fieldType":"string","value":"Oslo"}}]}
             ]}]}
        """.trimIndent()
        val result = CxfCodec.import(json, nowMillis = 1)
        assertNull(result.items.first { it.title == "Odd" }.totpSecret)
        assertEquals(1, result.skipped)
    }

    @Test
    fun zeroIdIsReplacedWithARandomUuid() {
        val json = """
            {"version":{"major":1,"minor":0},"exporterRpId":"x","exporterDisplayName":"X","timestamp":1,
             "accounts":[{"id":"AA","username":"","email":"","collections":[],"items":[
               {"id":"AAAAAAAAAAAAAAAAAAAAAA","title":"Zero","credentials":[{"type":"note","content":{"fieldType":"string","value":"n"}}]}
             ]}]}
        """.trimIndent()
        val id = CxfCodec.import(json, nowMillis = 1).items.single().id
        assertTrue(id != java.util.UUID(0L, 0L).toString())
    }

    @Test
    fun repeatedIdsInOneBatch_keepBothItems() {
        val json = """
            {"version":{"major":1,"minor":0},"exporterRpId":"x","exporterDisplayName":"X","timestamp":1,
             "accounts":[{"id":"AA","username":"","email":"","collections":[],"items":[
               {"id":"AQIDBAUGBwgJCgsMDQ4PEA","title":"Newer","modifiedAt":200,"credentials":[{"type":"note","content":{"fieldType":"string","value":"a"}}]},
               {"id":"AQIDBAUGBwgJCgsMDQ4PEA","title":"Older","modifiedAt":100,"credentials":[{"type":"note","content":{"fieldType":"string","value":"b"}}]}
             ]}]}
        """.trimIndent()
        val items = CxfCodec.import(json, nowMillis = 1).items
        assertEquals(listOf("Newer", "Older"), items.map { it.title })
        assertEquals(2, items.map { it.id }.toSet().size)
        assertEquals("01020304-0506-0708-090a-0b0c0d0e0f10", items.first().id)
    }

    @Test
    fun passkeysRoundTripThroughExportAndImport() {
        val passkey = com.liliumapps.tesselpass.credentials.Passkey(
            rpId = "github.com",
            username = "alice",
            credentialId = "Y3JlZGVudGlhbC1pZC0xMjM",
            userHandle = "dXNlci1oYW5kbGUtMTIz",
            privateKeyPem = "-----BEGIN PRIVATE KEY-----\nMIIBAgEBAg==\n-----END PRIVATE KEY-----",
        )
        val hiddenPasskey = passkey.copy(rpId = "hidden.example", hidden = true)
        val withPasskey = com.liliumapps.tesselpass.credentials.Passkeys.withPasskey(
            VaultItem(type = ItemType.LOGIN, title = "GitHub", fields = mapOf("url" to "https://github.com"), createdAt = 1_000, updatedAt = 2_000),
            passkey,
            2_000,
        )
        val withHidden = com.liliumapps.tesselpass.credentials.Passkeys.withPasskey(
            VaultItem(type = ItemType.LOGIN, title = "Hidden", createdAt = 1_000, updatedAt = 2_000),
            hiddenPasskey,
            2_000,
        )

        assertEquals(1, CxfCodec.countExportable(listOf(withPasskey, withHidden), setOf(CxfCodec.PASSKEY)))
        val plan = CxfCodec.export(listOf(withPasskey, withHidden), emptyList(), "v1", "Personal", setOf(CxfCodec.PASSKEY), 1_800_000_000)
        assertEquals(1, plan.itemCount)
        assertTrue(CxfCodec.isCxfDocument(plan.json))
        assertEquals("Tessel Pass", CxfCodec.exporterDisplayName(plan.json))

        val reimported = CxfCodec.import(plan.json, nowMillis = 3_000).items.single()
        val back = com.liliumapps.tesselpass.credentials.Passkeys.of(reimported)!!
        assertEquals("github.com", back.rpId)
        assertEquals("alice", back.username)
        assertEquals("Y3JlZGVudGlhbC1pZC0xMjM", back.credentialId)
        assertEquals("dXNlci1oYW5kbGUtMTIz", back.userHandle)
        assertTrue(back.privateKeyPem.startsWith("-----BEGIN PRIVATE KEY-----"))
        assertFalse(back.hidden)
    }

    @Test
    fun isCxfDocumentRejectsNonCxfJson() {
        assertFalse(CxfCodec.isCxfDocument("{}"))
        assertFalse(CxfCodec.isCxfDocument("""{"items":[]}"""))
        assertFalse(CxfCodec.isCxfDocument("not json"))
    }
}
