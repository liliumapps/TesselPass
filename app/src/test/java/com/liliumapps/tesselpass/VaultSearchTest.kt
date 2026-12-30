package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.credentials.Passkey
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.domain.Attachment
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.domain.VaultSearch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultSearchTest {

    private val now = 1_750_000_000_000L

    private val workFolder = Folder(id = "f1", name = "Clients", parentId = "f0", path = "Work / Clients", depth = 1)
    private val folders = mapOf(workFolder.id to workFolder)

    private val login = VaultItem(
        id = "login-1",
        type = ItemType.LOGIN,
        title = "Acme Portal",
        folderId = workFolder.id,
        favorite = true,
        fields = mapOf(
            "username" to "alice@acme.test",
            "password" to "UltraSecretP@ss99",
            "url" to "https://portal.acme.test",
            "appId" to "com.acme.mobile",
        ),
        customFields = listOf(
            CustomField("KP2A_URL_1", "https://sso.acme-corp.example"),
            CustomField("Account Tier", "Enterprise Gold", secret = false),
            CustomField("Recovery Code", "ZXCV-9876-SECRET", secret = true),
        ),
        totpSecret = "JBSWY3DPEHPK3PXP",
        tags = listOf("Work", "SSO"),
        notes = "VPN required on Tuesdays",
        attachments = listOf(Attachment("client-cert.p12", 2048)),
        expiresAt = now - 86_400_000L, // expired yesterday
    )

    private val wifi = VaultItem(
        id = "wifi-1",
        type = ItemType.WIFI,
        title = "Office Network",
        fields = mapOf(
            "ssid" to "AcmeGuest5G",
            "password" to "WifiSecretKey42",
            "security" to "WPA3",
        ),
    )

    private val passkeyItem = Passkeys.withPasskey(
        VaultItem(
            id = "pk-1",
            type = ItemType.LOGIN,
            title = "GitHub",
            fields = mapOf("username" to "octocat"),
            totpSecret = "JBSWY3DPEHPK3PXP",
            totpCounter = 5L,
        ),
        Passkey(
            rpId = "github.com",
            username = "octo-passkey",
            credentialId = "Y3JlZDE",
            userHandle = "dXNlcjE",
            privateKeyPem = "-----BEGIN PRIVATE KEY-----\nSECRETKEY\n-----END PRIVATE KEY-----",
        ),
        now,
    )

    @Test
    fun `matches non-secret schema fields, extra URLs, folder path, attachments, and passkey metadata`() {
        assertTrue(VaultSearch.matches(login, "sso.acme-corp.example", folders, now))
        assertTrue(VaultSearch.matches(login, "com.acme.mobile", folders, now))
        assertTrue(VaultSearch.matches(login, "enterprise gold", folders, now))
        assertTrue(VaultSearch.matches(login, "account tier", folders, now))
        assertTrue(VaultSearch.matches(login, "work / clients", folders, now))
        assertTrue(VaultSearch.matches(login, "client-cert.p12", folders, now))
        assertTrue(VaultSearch.matches(wifi, "acmeguest5g", folders, now))
        assertTrue(VaultSearch.matches(wifi, "wpa3", folders, now))
        assertTrue(VaultSearch.matches(passkeyItem, "octo-passkey", folders, now))
        assertTrue(VaultSearch.matches(passkeyItem, "github.com", folders, now))
    }

    @Test
    fun `never matches secret fields or protected custom fields`() {
        assertFalse(VaultSearch.matches(login, "UltraSecretP@ss99", folders, now))
        assertFalse(VaultSearch.matches(login, "ZXCV-9876-SECRET", folders, now))
        assertFalse(VaultSearch.matches(login, "JBSWY3DPEHPK3PXP", folders, now))
        assertFalse(VaultSearch.matches(wifi, "WifiSecretKey42", folders, now))
        assertFalse(VaultSearch.matches(passkeyItem, "SECRETKEY", folders, now))
    }

    @Test
    fun `multi-token AND search and quoted phrases`() {
        assertTrue(VaultSearch.matches(login, "acme tuesdays", folders, now))
        assertFalse(VaultSearch.matches(login, "acme wednesdays", folders, now))
        assertTrue(VaultSearch.matches(login, "\"enterprise gold\" acme", folders, now))
        assertFalse(VaultSearch.matches(login, "\"gold enterprise\"", folders, now))
    }

    @Test
    fun `query operators filter accurately`() {
        assertTrue(VaultSearch.matches(login, "tag:sso", folders, now))
        assertFalse(VaultSearch.matches(wifi, "tag:sso", folders, now))

        assertTrue(VaultSearch.matches(login, "url:acme-corp", folders, now))
        assertTrue(VaultSearch.matches(passkeyItem, "site:github.com", folders, now))

        assertTrue(VaultSearch.matches(login, "folder:\"Work / Clients\"", folders, now))
        assertTrue(VaultSearch.matches(wifi, "folder:none", folders, now))
        assertFalse(VaultSearch.matches(login, "folder:none", folders, now))

        assertTrue(VaultSearch.matches(wifi, "type:wifi", folders, now))
        assertFalse(VaultSearch.matches(login, "type:wifi", folders, now))

        assertTrue(VaultSearch.matches(login, "has:totp has:attachment is:expired is:favorite", folders, now))
        assertFalse(VaultSearch.matches(login, "has:hotp", folders, now))
        assertTrue(VaultSearch.matches(passkeyItem, "has:hotp has:passkey", folders, now))
        assertFalse(VaultSearch.matches(wifi, "has:totp", folders, now))
    }

    @Test
    fun `negation excludes matching items`() {
        assertFalse(VaultSearch.matches(login, "-tag:sso", folders, now))
        assertTrue(VaultSearch.matches(wifi, "-tag:sso", folders, now))
        assertFalse(VaultSearch.matches(login, "acme -is:expired", folders, now))
        assertTrue(VaultSearch.matches(passkeyItem, "github -is:expired", folders, now))
    }

    @Test
    fun `targetsFolder detects explicit folder operator`() {
        assertTrue(VaultSearch.parse("folder:archive").targetsFolder)
        assertTrue(VaultSearch.parse("group:old").targetsFolder)
        assertFalse(VaultSearch.parse("-folder:archive").targetsFolder)
        assertFalse(VaultSearch.parse("has:totp acme").targetsFolder)
    }
}
