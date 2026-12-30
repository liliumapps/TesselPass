package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.autofill.PublicSuffixList
import com.liliumapps.tesselpass.autofill.PublicSuffixes
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.transfer.authenticator.ExtraOtpImports
import com.liliumapps.tesselpass.transfer.authenticator.ImportedToken
import com.liliumapps.tesselpass.transfer.authenticator.OtpBackup
import com.liliumapps.tesselpass.transfer.authenticator.OtpImport
import com.liliumapps.tesselpass.transfer.authenticator.OtpImportFile
import com.liliumapps.tesselpass.transfer.authenticator.OtpWrongPasswordException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class ExtraOtpImportTest {

    @Test
    fun attachesMatchedTokensToExistingLoginsWithoutCreatingDuplicates() {
        val github = VaultItem(
            id = "gh-1",
            type = ItemType.LOGIN,
            title = "GitHub",
            fields = mapOf("username" to "alice", "password" to "pw", "url" to "https://github.com"),
        )
        val bank = VaultItem(
            id = "bank-1",
            type = ItemType.LOGIN,
            title = "Northstar",
            fields = mapOf("username" to "alice", "password" to "pw2", "url" to "https://northstar.example"),
        )
        val file = OtpImportFile(
            listOf(
                ImportedToken("GitHub", "alice", "JBSWY3DPEHPK3PXP", ImportedToken.Kind.TOTP),
                ImportedToken("Cloudflare", "ops@example.com", "KRSXG5CTMVRXEZLU", ImportedToken.Kind.TOTP),
            ),
        )
        val plan = OtpImport.plan(file, listOf(github, bank), "Fallback", now = 5_000L, attachToExisting = true)
        assertEquals(1, plan.attachedItems.size)
        assertEquals("gh-1", plan.attachedItems.single().id)
        assertEquals("JBSWY3DPEHPK3PXP", plan.attachedItems.single().totpSecret)
        assertEquals("pw", plan.attachedItems.single().fields["password"])
        assertEquals(1, plan.items.size)
        assertEquals("Cloudflare", plan.items.single().title)
    }

    @Test
    fun plainUriListAndEnteExportParseCleanly() {
        val txt = """
            # Exported from Ente Auth
            otpauth://totp/GitHub:alice?secret=JBSWY3DPEHPK3PXP&issuer=GitHub
            otpauth://steam/Steam:gamer?secret=ONSWG4TFOQ&digits=5
        """.trimIndent()
        val backup = ExtraOtpImports.readAuto(txt.toByteArray()) as OtpBackup.Plain
        assertEquals(2, backup.file.tokens.size)
        assertEquals("GitHub", backup.file.tokens[0].issuer)
        assertEquals("alice", backup.file.tokens[0].account)
        assertEquals(ImportedToken.Kind.STEAM, backup.file.tokens[1].kind)
    }

    @Test
    fun andOtpEncryptedAndPlainJsonParseCleanly() {
        val json = """[{"secret":"JBSWY3DPEHPK3PXP","issuer":"GitLab","label":"alice","digits":6,"type":"TOTP","algorithm":"SHA256","period":30}]"""
        val plain = ExtraOtpImports.readAuto(json.toByteArray()) as OtpBackup.Plain
        assertEquals("GitLab", plain.file.tokens.single().issuer)
        assertEquals("SHA256", plain.file.tokens.single().algorithm)

        val iterations = 1_500
        val salt = ByteArray(12) { (it + 1).toByte() }
        val iv = ByteArray(12) { (it + 21).toByte() }
        val pw = "andotp-pass".toCharArray()
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(pw, salt, iterations, 256)).encoded
        val ct = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            doFinal(json.toByteArray())
        }
        val blob = ByteBuffer.allocate(4 + 12 + 12 + ct.size)
            .putInt(iterations).put(salt).put(iv).put(ct).array()

        val encrypted = ExtraOtpImports.readAuto(blob) as OtpBackup.Encrypted
        try {
            encrypted.decrypt("wrong".toCharArray())
            fail("Expected OtpWrongPasswordException")
        } catch (_: OtpWrongPasswordException) {
            // expected
        }
        val unlocked = encrypted.decrypt("andotp-pass".toCharArray())
        assertEquals("GitLab", unlocked.tokens.single().issuer)
    }

    @Test
    fun raivoBitwardenProtonAndStratumJsonParseCleanly() {
        val raivo = """[{"kind":"TOTP","issuer":"AWS","account":"root","secret":"JBSWY3DPEHPK3PXP","timer":"30","digits":"6","algorithm":"SHA1"}]"""
        val rFile = (ExtraOtpImports.readAuto(raivo.toByteArray()) as OtpBackup.Plain).file
        assertEquals("AWS", rFile.tokens.single().issuer)

        val proton = """{"version":1,"entries":[{"content":{"name":"Fastmail","uri":"otpauth://totp/Fastmail:u@fm.fm?secret=JBSWY3DPEHPK3PXP"}}]}"""
        val pFile = (ExtraOtpImports.readAuto(proton.toByteArray()) as OtpBackup.Plain).file
        assertEquals("Fastmail", pFile.tokens.single().issuer)

        val stratum = """{"Authenticators":[{"Type":2,"Issuer":"Stripe","Username":"dev","Secret":"JBSWY3DPEHPK3PXP","Algorithm":1,"Digits":6,"Period":30}]}"""
        val sFile = (ExtraOtpImports.readAuto(stratum.toByteArray()) as OtpBackup.Plain).file
        assertEquals("Stripe", sFile.tokens.single().issuer)
        assertEquals("SHA256", sFile.tokens.single().algorithm)

        val bw = """{"encrypted":false,"items":[{"name":"Linear","totp":"JBSWY3DPEHPK3PXP"}]}"""
        val bFile = (ExtraOtpImports.readAuto(bw.toByteArray()) as OtpBackup.Plain).file
        assertEquals("Linear", bFile.tokens.single().issuer)
        assertTrue(bFile.tokens.single().kind == ImportedToken.Kind.TOTP)
    }

    @Test
    fun bitwardenAuthenticatorExportWithNestedCodesIsRead() {
        val json = """{"encrypted":false,"items":[
            {"id":"1","name":"Linear","type":1,"login":{"totp":"JBSWY3DPEHPK3PXP"},"favorite":false},
            {"id":"2","name":"GitHub","type":1,"login":{"totp":"otpauth://totp/GitHub:alice?secret=KRSXG5CTMVRXEZLU&issuer=GitHub"}}
        ]}"""
        val file = (ExtraOtpImports.readAuto(json.toByteArray()) as OtpBackup.Plain).file
        assertEquals(0, file.unreadable)
        assertEquals(listOf("Linear", "GitHub"), file.tokens.map { it.issuer })
        assertEquals("alice", file.tokens[1].account)
    }

    @Test
    fun codesAttachOnlyToLoginsWithTheSameWholeName() {
        PublicSuffixes.install(java.io.File("src/main/assets/${PublicSuffixList.ASSET}").inputStream().use(PublicSuffixList::parse))
        fun login(title: String, url: String, user: String = "") =
            VaultItem(id = title, type = ItemType.LOGIN, title = title, fields = mapOf("username" to user, "url" to url))
        fun target(issuer: String, vararg logins: VaultItem) = OtpImport.plan(
            OtpImportFile(listOf(ImportedToken(issuer, "", "JBSWY3DPEHPK3PXP", ImportedToken.Kind.TOTP))),
            logins.toList(), "Fallback", now = 1L, attachToExisting = true,
        ).attachedItems.singleOrNull()?.id

        assertEquals(null, target("Meta", login("MetaMask", "https://metamask.io")))
        assertEquals(null, target("Apple", login("Pineapple Shop", "https://pineapple.example")))
        assertEquals(null, target("Proton", login("P", "https://p.example")))
        assertEquals("GitHub work", target("GitHub", login("GitHub work", "")))
        assertEquals("Code", target("GitHub", login("Code", "https://gist.github.com/x")))
        assertEquals("Code", target("github.com", login("Code", "https://github.com")))
    }
}
