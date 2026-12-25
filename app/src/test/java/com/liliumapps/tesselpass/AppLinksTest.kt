package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.autofill.Browsers
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLinksTest {

    private val sigA = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"
    private val sigB = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
    private val sigAColon = sigA.uppercase().chunked(2).joinToString(":")
    private val sigBColon = sigB.uppercase().chunked(2).joinToString(":")

    private fun login(
        fields: Map<String, String> = mapOf("username" to "alice", "password" to "secret"),
        custom: List<CustomField> = emptyList(),
    ) = VaultItem(type = ItemType.LOGIN, title = "Bank", fields = fields, customFields = custom)

    @Test
    fun withApp_writesKeePassDxIndexedFormatAndColonHex() {
        val first = AppLinks.withApp(login(), "com.example.one", sigA, now = 100L)
        assertEquals("com.example.one", first.fields["appId"])
        assertEquals(sigAColon, first.customFields.first { it.label == AppLinks.SIGNATURE_FIELD }.value)
        assertEquals(sigA, AppLinks.recordedSignature(first, "com.example.one"))

        val second = AppLinks.withApp(first, "com.example.two", sigB, now = 200L)
        assertEquals(listOf("com.example.one", "com.example.two"), AppLinks.appIds(second))
        assertEquals("com.example.two", second.customFields.first { it.label == "AndroidApp_1" }.value)
        assertEquals(sigBColon, second.customFields.first { it.label == "AndroidApp Signature_1" }.value)
        assertEquals(sigA, AppLinks.recordedSignature(second, "com.example.one"))
        assertEquals(sigB, AppLinks.recordedSignature(second, "com.example.two"))
    }

    @Test
    fun legacyMultiLineSignatures_areReadAndMigratedOnWrite() {
        val legacy = login(
            fields = mapOf("username" to "alice", "password" to "secret", "appId" to "com.example.one"),
            custom = listOf(
                CustomField(AppLinks.SIGNATURE_FIELD, "com.example.one=$sigA\ncom.example.two=$sigB"),
            ),
        )
        assertEquals(sigA, AppLinks.recordedSignature(legacy, "com.example.one"))
        assertEquals(sigB, AppLinks.recordedSignature(legacy, "com.example.two"))

        val migrated = AppLinks.withApp(legacy, "com.example.three", sigA, now = 300L)
        assertEquals(listOf("com.example.one", "com.example.two", "com.example.three"), AppLinks.appIds(migrated))
        assertEquals(sigA, AppLinks.recordedSignature(migrated, "com.example.one"))
        assertEquals(sigB, AppLinks.recordedSignature(migrated, "com.example.two"))
        assertEquals(sigA, AppLinks.recordedSignature(migrated, "com.example.three"))
        assertTrue(migrated.customFields.none { '=' in it.value })
    }

    @Test
    fun nonLoginItems_storeAndroidAppInCustomFields() {
        val server = VaultItem(
            type = ItemType.SERVER,
            title = "Prod SSH",
            fields = mapOf("password" to "secret"),
        )
        val linked = AppLinks.withApp(server, "com.example.ssh", sigA, now = 100L)
        assertNull(linked.fields["appId"])
        assertEquals("com.example.ssh", linked.customFields.first { it.label == AppLinks.APP_FIELD }.value)
        assertEquals(listOf("com.example.ssh"), AppLinks.appIds(linked))
        assertEquals(sigA, AppLinks.recordedSignature(linked, "com.example.ssh"))
    }

    @Test
    fun orphanSlot0Signature_isNotBoundToNewApp() {
        val orphaned = login(
            fields = mapOf("username" to "alice", "password" to "secret"),
            custom = listOf(CustomField(AppLinks.SIGNATURE_FIELD, sigAColon)),
        )
        val linked = AppLinks.withApp(orphaned, "com.example.newapp", sigB, now = 100L)
        assertEquals(sigB, AppLinks.recordedSignature(linked, "com.example.newapp"))
    }

    @Test
    fun appIds_readsKeePassAndroidAppSchemeFromUrlsAndCustomFields() {
        val item = login(
            fields = mapOf("password" to "secret", "url" to "androidapp://com.example.url"),
            custom = listOf(
                CustomField("URL_1", "androidapp://com.example.url1"),
                CustomField("KP2A_URL_1", "androidapp://com.example.kp2a"),
                CustomField("AndroidApp_2", "androidapp://com.example.prefixed"),
            ),
        )
        assertEquals(
            listOf("com.example.prefixed", "com.example.url", "com.example.url1", "com.example.kp2a"),
            AppLinks.appIds(item),
        )
    }

    @Test
    fun loginsForApp_enforcesPinnedSignatureAndRecognizesAppLinkFields() {
        val pinned = AppLinks.withApp(login(), "com.example.bank", sigA, now = 100L)
        assertEquals(listOf(pinned), AppLinks.loginsForApp(listOf(pinned), "com.example.bank", sigA))
        assertTrue(AppLinks.loginsForApp(listOf(pinned), "com.example.bank", sigB).isEmpty())
        assertTrue(AppLinks.loginsForApp(listOf(pinned), "com.example.bank", null).isEmpty())

        assertTrue(AppLinks.isAppLinkField("AndroidApp"))
        assertTrue(AppLinks.isAppLinkField("AndroidApp_3"))
        assertTrue(AppLinks.isAppLinkField("AndroidApp Signature"))
        assertTrue(AppLinks.isAppLinkField("AndroidApp Signature_3"))
        assertFalse(AppLinks.isAppLinkField("Notes"))
    }

    @Test
    fun parsePinnedCertificates_onlyIncludesReleaseBrowserDigests() {
        val json = """
            {
              "apps": [
                {
                  "info": {
                    "package_name": "com.android.chrome",
                    "signatures": [
                      { "build": "release", "cert_fingerprint_sha256": "$sigAColon" },
                      { "build": "userdebug", "cert_fingerprint_sha256": "$sigBColon" }
                    ]
                  }
                },
                {
                  "info": {
                    "package_name": "com.google.android.gms",
                    "signatures": [
                      { "build": "release", "cert_fingerprint_sha256": "$sigAColon" }
                    ]
                  }
                },
                {
                  "info": {
                    "package_name": "com.google.android.captiveportallogin",
                    "signatures": [
                      { "build": "release", "cert_fingerprint_sha256": "$sigAColon" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = Browsers.parsePinnedCertificates(json)
        assertEquals(mapOf("com.android.chrome" to setOf(sigA)), parsed)
    }
}
