package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.credentials.Passkey
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.domain.Attachment
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.QrPayloads
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.Totp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrAndCloneTest {

    @Test
    fun `wifi QR escapes special characters and maps security modes`() {
        assertEquals(
            "WIFI:T:WPA;S:Cafe\\;Guest\\:5G;P:p\\,a\\\"s\\\\s;;",
            QrPayloads.wifi("Cafe;Guest:5G", "p,a\"s\\s", "WPA2/WPA3"),
        )
        assertEquals(
            "WIFI:T:WEP;S:LegacyNet;P:12345;;",
            QrPayloads.wifi("LegacyNet", "12345", "WEP"),
        )
        assertEquals(
            "WIFI:T:nopass;S:OpenNet;;",
            QrPayloads.wifi("OpenNet", "", "Open"),
        )
        assertEquals(
            "WIFI:T:nopass;S:GuestOnly;;",
            QrPayloads.wifi("GuestOnly", null, "WPA2"),
        )
    }

    @Test
    fun `otp QR URI round-trips TOTP and HOTP items`() {
        val totpItem = VaultItem(
            title = "GitHub",
            fields = mapOf("username" to "alice@example.com"),
            totpSecret = "JBSWY3DPEHPK3PXP",
            totpDigits = 6,
            totpPeriod = 30,
            totpAlgorithm = "SHA1",
        )
        val totpUri = QrPayloads.otpUri(totpItem)!!
        val parsedTotp = Totp.parseUri(totpUri)!!
        assertEquals("JBSWY3DPEHPK3PXP", parsedTotp.secretBase32)
        assertEquals("GitHub", parsedTotp.issuer)
        assertEquals("alice@example.com", parsedTotp.account)
        assertNull(parsedTotp.counter)

        val hotpItem = totpItem.copy(totpCounter = 12L)
        val hotpUri = QrPayloads.otpUri(hotpItem)!!
        val parsedHotp = Totp.parseUri(hotpUri)!!
        assertEquals(12L, parsedHotp.counter)
    }

    @Test
    fun `cloneItem assigns fresh UUID, preserves secrets and TOTP, and strips passkey credentials`() {
        val now = 2_000_000L
        val original = Passkeys.withPasskey(
            VaultItem(
                id = "orig-id",
                type = ItemType.LOGIN,
                title = "Bank",
                folderId = "folder-1",
                fields = mapOf("username" to "alice", "password" to "hunter2"),
                totpSecret = "JBSWY3DPEHPK3PXP",
                tags = listOf("Finance"),
                notes = "Keep safe",
                attachments = listOf(Attachment("doc.pdf", 128)),
                createdAt = 1000L,
                updatedAt = 2000L,
            ),
            Passkey(
                rpId = "bank.example",
                username = "alice",
                credentialId = "Y3JlZDE",
                userHandle = "dXNlcjE",
                privateKeyPem = "PEM",
            ),
            1500L,
        )
        val cloned = QrPayloads.cloneItem(original, "Bank (Copy)", now)
        assertNotEquals(original.id, cloned.id)
        assertEquals("Bank (Copy)", cloned.title)
        assertEquals("folder-1", cloned.folderId)
        assertEquals("hunter2", cloned.fields["password"])
        assertEquals("JBSWY3DPEHPK3PXP", cloned.totpSecret)
        assertEquals(now, cloned.createdAt)
        assertEquals(now, cloned.updatedAt)
        assertTrue(cloned.attachments.isEmpty())
        assertNotNull(Passkeys.of(original))
        assertNull(Passkeys.of(cloned))
    }

    @Test
    fun `cloneItem leaves a counter-based code with the original`() {
        val vpn = VaultItem(id = "vpn", type = ItemType.LOGIN, title = "VPN", fields = mapOf("password" to "pw"), totpSecret = "JBSWY3DPEHPK3PXP", totpCounter = 7L)
        val cloned = QrPayloads.cloneItem(vpn, "VPN (Copy)", 1L)
        assertEquals(null, cloned.totpSecret)
        assertEquals(null, cloned.totpCounter)
        assertEquals("pw", cloned.fields["password"])
    }
}
