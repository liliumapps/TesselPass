package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.transfer.authenticator.ImportedToken
import com.liliumapps.tesselpass.transfer.authenticator.ImportedToken.Kind
import com.liliumapps.tesselpass.transfer.authenticator.OtpImport
import com.liliumapps.tesselpass.transfer.authenticator.OtpImportFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Test values only; nothing here is a real credential. */
class OtpImportPlanTest {

    private fun token(secret: String, kind: Kind = Kind.TOTP, issuer: String = "Example", account: String = "me", algorithm: String = "SHA1", digits: Int = 6) =
        ImportedToken(issuer, account, secret, kind, algorithm, digits)

    @Test
    fun skipsSecretsAlreadyInTheVault() {
        val vault = listOf(
            VaultItem(title = "Mine", totpSecret = "JBSWY3DPEHPK3PXP"),
            VaultItem(title = "Trashed", totpSecret = "KRSXG5CTMVRXEZLU", deleted = true),
            VaultItem(title = "No code"),
        )
        val file = OtpImportFile(
            listOf(
                token("jbsw y3dp ehpk 3pxp"), // same secret, written differently
                token("KRSXG5CTMVRXEZLU"), // only in the trash
                token("MFRGGZDFMZTWQ2LK"),
                token("MFRGGZDFMZTWQ2LK===="), // listed twice in the export
            ),
            unreadable = 1,
        )
        val plan = OtpImport.plan(file, vault, "Fallback", now = 1_000L)
        assertEquals(5, plan.found)
        assertEquals(2, plan.items.size)
        assertEquals(2, plan.duplicates)
        assertEquals(1, plan.unreadable)
        assertEquals(3, plan.skipped)
        assertEquals(listOf("KRSXG5CTMVRXEZLU", "MFRGGZDFMZTWQ2LK"), plan.items.map { it.totpSecret })
    }

    @Test
    fun skipsWhatTesselPassCantGenerate() {
        val file = OtpImportFile(
            listOf(
                token("JBSWY3DPEHPK3PXP", Kind.HOTP),
                token("KRSXG5CTMVRXEZLU", Kind.UNSUPPORTED),
                token("MFRGGZDFMZTWQ2LK", algorithm = "MD5"),
                token("GEZDGNBVGY3TQOJQ", digits = 10),
                token("GEZDGNBVGY3TQOJR", digits = -1),
                token("ONSWG4TFOQ", Kind.STEAM),
            ),
        )
        val plan = OtpImport.plan(file, emptyList(), "Fallback", now = 0L)
        assertEquals(0, plan.counterBased)
        assertEquals(4, plan.unsupported)
        assertEquals(2, plan.items.size)
        assertTrue(plan.items[0].isHotp)
        assertEquals(0L, plan.items[0].totpCounter)
        assertTrue(plan.items[1].totpSteam)
        assertEquals(5, plan.items[1].totpDigits)
    }

    @Test
    fun makesLoginItems() {
        val now = 1_700_000_000_000L
        val withIssuer = OtpImport.toItem(ImportedToken("GitHub", "octocat", "jbswy3dpehpk3pxp", Kind.TOTP, "SHA256", 8, 60, note = "work"), "Aegis", now)
        assertEquals(ItemType.LOGIN, withIssuer.type)
        assertEquals("GitHub", withIssuer.title)
        assertEquals("octocat", withIssuer.fields["username"])
        assertEquals("JBSWY3DPEHPK3PXP", withIssuer.totpSecret)
        assertEquals("SHA256", withIssuer.totpAlgorithm)
        assertEquals(8, withIssuer.totpDigits)
        assertEquals(60, withIssuer.totpPeriod)
        assertFalse(withIssuer.totpSteam)
        assertEquals("work", withIssuer.notes)
        assertEquals(now, withIssuer.createdAt)

        val nameOnly = OtpImport.toItem(ImportedToken("", "me@example.com", "JBSWY3DPEHPK3PXP", Kind.TOTP), "Aegis", now)
        assertEquals("me@example.com", nameOnly.title)

        val neither = OtpImport.toItem(ImportedToken(" ", "", "JBSWY3DPEHPK3PXP", Kind.TOTP), "2FAS", now)
        assertEquals("2FAS", neither.title)
        assertNull(neither.fields["username"])
    }

    @Test
    fun secretKeyIgnoresHowTheSecretIsWritten() {
        assertEquals(OtpImport.secretKey("JBSWY3DPEHPK3PXP"), OtpImport.secretKey("jbsw y3dp ehpk 3pxp"))
        assertNull(OtpImport.secretKey("not base32!"))
        assertNull(OtpImport.secretKey(""))
    }
}
