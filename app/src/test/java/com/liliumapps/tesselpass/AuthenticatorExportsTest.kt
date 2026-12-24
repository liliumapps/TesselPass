package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.security.Pbkdf2
import com.liliumapps.tesselpass.security.Scrypt
import com.liliumapps.tesselpass.transfer.authenticator.AegisImport
import com.liliumapps.tesselpass.transfer.authenticator.ImportedToken
import com.liliumapps.tesselpass.transfer.authenticator.OtpBackup
import com.liliumapps.tesselpass.transfer.authenticator.OtpFormatException
import com.liliumapps.tesselpass.transfer.authenticator.OtpWrongPasswordException
import com.liliumapps.tesselpass.transfer.authenticator.TwoFasImport
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Aegis and 2FAS exports, plain and encrypted, built here the way the apps write them (Aegis'
 * docs/vault.md, 2FAS' backup format). Test values only; nothing here is a real credential.
 */
class AuthenticatorExportsTest {

    private val random = SecureRandom()
    private fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** AES-256-GCM ciphertext with its 16-byte tag at the end. */
    private fun gcm(key: ByteArray, nonce: ByteArray, plain: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            doFinal(plain)
        }

    private fun open(backup: OtpBackup, password: String = "") = when (backup) {
        is OtpBackup.Plain -> backup.file
        is OtpBackup.Encrypted -> backup.decrypt(password.toCharArray())
    }

    // ---- Aegis ------------------------------------------------------------------------

    private fun aegisEntry(type: String, issuer: String, name: String, secret: String, algo: String = "SHA1", digits: Int = 6, period: Int = 30) =
        JSONObject()
            .put("type", type)
            .put("uuid", "3ae6f1ad-2e65-4ed2-a953-1ec0dff2386d")
            .put("name", name)
            .put("issuer", issuer)
            .put("note", JSONObject.NULL)
            .put("icon", JSONObject.NULL)
            .put("info", JSONObject().put("secret", secret).put("algo", algo).put("digits", digits).put("period", period).put("counter", 0))

    private val aegisDb = JSONObject()
        .put("version", 3)
        .put(
            "entries",
            JSONArray()
                .put(aegisEntry("totp", "Deno", "Mason", "4SJHB4GSD43FZBAI7C2HLRJGPQ"))
                .put(aegisEntry("totp", "SPDX", "James", "5OM4WOOGPLQEF6UGN3CPEOOLWU", "SHA256", 7, 20))
                .put(aegisEntry("hotp", "Issuu", "James", "YOOMIXWS5GN6RTBPUFFWKTW5M4"))
                .put(aegisEntry("steam", "Steam", "Sophia", "JRZCL47CMXVOQMNPZR2F7J4RGI", digits = 5))
                .put(aegisEntry("motp", "Mo", "Pin", "JBSWY3DPEHPK3PXP", "MD5", 6, 10))
                .put(JSONObject().put("type", "totp").put("info", JSONObject().put("secret", "not base32!"))),
        )
        .put("groups", JSONArray())

    private fun checkAegisTokens(tokens: List<ImportedToken>) {
        assertEquals(5, tokens.size)
        assertEquals(ImportedToken("Deno", "Mason", "4SJHB4GSD43FZBAI7C2HLRJGPQ", ImportedToken.Kind.TOTP), tokens[0])
        assertEquals(ImportedToken("SPDX", "James", "5OM4WOOGPLQEF6UGN3CPEOOLWU", ImportedToken.Kind.TOTP, "SHA256", 7, 20), tokens[1])
        assertEquals(ImportedToken.Kind.HOTP, tokens[2].kind)
        assertEquals(ImportedToken.Kind.STEAM, tokens[3].kind)
        assertEquals(ImportedToken.Kind.UNSUPPORTED, tokens[4].kind)
        // A null note reads as no note, not "null".
        assertEquals("", tokens[0].note)
    }

    @Test
    fun aegisPlain() {
        val export = JSONObject().put("version", 1).put("header", JSONObject().put("slots", JSONObject.NULL).put("params", JSONObject.NULL)).put("db", aegisDb)
        val file = open(AegisImport.read(export.toString()))
        checkAegisTokens(file.tokens)
        assertEquals(1, file.unreadable)
    }

    /** An encrypted Aegis export as docs/decrypt.py reads it, with light scrypt parameters. */
    private fun aegisEncrypted(password: String, n: Int = 1024, r: Int = 8, p: Int = 1, extraSlots: List<JSONObject> = emptyList()): String {
        val masterKey = bytes(32)
        val salt = bytes(32)
        val slotKey = Scrypt.derive(password.toByteArray(), salt, n, r, p, 32)
        val keyNonce = bytes(12)
        val wrapped = gcm(slotKey, keyNonce, masterKey)
        val slot = JSONObject()
            .put("type", 1)
            .put("uuid", "a8325752-c1be-458a-9b3e-5e0a8154d9ec")
            .put("key", hex(wrapped.copyOfRange(0, 32)))
            .put("key_params", JSONObject().put("nonce", hex(keyNonce)).put("tag", hex(wrapped.copyOfRange(32, 48))))
            .put("n", n).put("r", r).put("p", p)
            .put("salt", hex(salt))
        val biometric = JSONObject().put("type", 2).put("key", hex(bytes(32)))
        val dbNonce = bytes(12)
        val sealed = gcm(masterKey, dbNonce, aegisDb.toString().toByteArray())
        val slots = JSONArray().put(biometric)
        extraSlots.forEach { slots.put(it) }
        slots.put(slot)
        return JSONObject()
            .put("version", 1)
            .put(
                "header",
                JSONObject()
                    .put("slots", slots)
                    .put("params", JSONObject().put("nonce", hex(dbNonce)).put("tag", hex(sealed.copyOfRange(sealed.size - 16, sealed.size)))),
            )
            .put("db", Base64.getEncoder().encodeToString(sealed.copyOfRange(0, sealed.size - 16)))
            .toString()
    }

    @Test
    fun aegisEncrypted() {
        val backup = AegisImport.read(aegisEncrypted("correct horse"))
        assertTrue(backup is OtpBackup.Encrypted)
        val file = open(backup, "correct horse")
        checkAegisTokens(file.tokens)
        assertEquals(1, file.unreadable)
    }

    @Test
    fun aegisTriesEveryPasswordSlot() {
        val other = JSONObject(JSONObject(aegisEncrypted("another")).getJSONObject("header").getJSONArray("slots").getJSONObject(1).toString())
        val file = open(AegisImport.read(aegisEncrypted("correct horse", extraSlots = listOf(other))), "correct horse")
        assertEquals(5, file.tokens.size)
    }

    @Test(expected = OtpWrongPasswordException::class)
    fun aegisWrongPassword() {
        open(AegisImport.read(aegisEncrypted("correct horse")), "wrong")
    }

    /** A hostile export asking for 2 GiB of scrypt memory is refused before anything runs. */
    @Test(expected = OtpFormatException::class)
    fun aegisRefusesAbsurdScryptParameters() {
        val json = JSONObject(aegisEncrypted("x", n = 16, r = 1))
        val slot = json.getJSONObject("header").getJSONArray("slots").getJSONObject(1)
        slot.put("n", 1 shl 24).put("r", 128)
        AegisImport.read(json.toString())
    }

    @Test(expected = OtpFormatException::class)
    fun aegisRefusesTooManyPasswordSlots() {
        val dummy = JSONObject(JSONObject(aegisEncrypted("other")).getJSONObject("header").getJSONArray("slots").getJSONObject(1).toString())
        AegisImport.read(aegisEncrypted("correct horse", extraSlots = List(8) { JSONObject(dummy.toString()) }))
    }

    @Test
    fun aegisSkipsMalformedSlotAndOpensValidSlot() {
        val malformed = JSONObject()
            .put("type", 1)
            .put("key", "not-valid-hex!")
            .put("key_params", JSONObject().put("nonce", "00".repeat(12)).put("tag", "00".repeat(16)))
            .put("n", 1024).put("r", 8).put("p", 1)
            .put("salt", "00".repeat(32))
        val file = open(AegisImport.read(aegisEncrypted("correct horse", extraSlots = listOf(malformed))), "correct horse")
        assertEquals(5, file.tokens.size)
    }

    @Test(expected = OtpFormatException::class)
    fun aegisCorruptDbAfterValidKeyIsFormatError() {
        val json = JSONObject(aegisEncrypted("correct horse"))
        // Flip the db ciphertext while leaving the password slot intact.
        val corrupted = Base64.getDecoder().decode(json.getString("db")).also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        json.put("db", Base64.getEncoder().encodeToString(corrupted))
        open(AegisImport.read(json.toString()), "correct horse")
    }

    @Test(expected = OtpFormatException::class)
    fun aegisRejectsOtherJson() {
        AegisImport.read("""{"services": []}""")
    }

    // ---- 2FAS -------------------------------------------------------------------------

    private fun service(name: String, secret: String, account: String, tokenType: String?, algorithm: String = "SHA1", digits: Int = 6, period: Int = 30) =
        JSONObject()
            .put("name", name)
            .put("secret", secret)
            .put("updatedAt", 1702934567518L)
            .put(
                "otp",
                JSONObject()
                    .put("label", account).put("account", account).put("issuer", name)
                    .put("digits", digits).put("period", period).put("algorithm", algorithm)
                    .apply { if (tokenType != null) put("tokenType", tokenType) },
            )

    private val services = JSONArray()
        .put(service("Deno", "4SJHB4GSD43FZBAI7C2HLRJGPQ", "Mason", "TOTP"))
        .put(service("Airbnb", "7ELGJSGXNCCTV3O6LKJWYFV2RA", "Elijah", null, "SHA512", 8, 50))
        .put(service("Issuu", "YOOMIXWS5GN6RTBPUFFWKTW5M4", "James", "HOTP"))
        .put(service("Steam", "JRZCL47CMXVOQMNPZR2F7J4RGI", "Sophia", "STEAM", digits = 5))
        .put(JSONObject().put("name", "Broken"))

    private fun checkTwoFasTokens(tokens: List<ImportedToken>) {
        assertEquals(4, tokens.size)
        assertEquals(ImportedToken("Deno", "Mason", "4SJHB4GSD43FZBAI7C2HLRJGPQ", ImportedToken.Kind.TOTP), tokens[0])
        assertEquals(ImportedToken("Airbnb", "Elijah", "7ELGJSGXNCCTV3O6LKJWYFV2RA", ImportedToken.Kind.TOTP, "SHA512", 8, 50), tokens[1])
        assertEquals(ImportedToken.Kind.HOTP, tokens[2].kind)
        assertEquals(ImportedToken.Kind.STEAM, tokens[3].kind)
    }

    @Test
    fun twoFasPlain() {
        val backup = JSONObject().put("services", services).put("groups", JSONArray()).put("schemaVersion", 4)
        val file = open(TwoFasImport.read(backup.toString()))
        checkTwoFasTokens(file.tokens)
        assertEquals(1, file.unreadable)
    }

    /** `servicesEncrypted` as 2FAS writes it: ciphertext+tag, salt and IV, each Base64, joined by ':'. */
    private fun twoFasEncrypted(password: String): String {
        val salt = bytes(256)
        val iv = bytes(12)
        val key = Pbkdf2.hmacSha256(password.toByteArray(), salt, 10_000, 32)
        val sealed = gcm(key, iv, services.toString().toByteArray())
        val b64 = Base64.getEncoder()
        return JSONObject()
            .put("services", JSONArray())
            .put("groups", JSONArray())
            .put("schemaVersion", 4)
            .put("servicesEncrypted", "${b64.encodeToString(sealed)}:${b64.encodeToString(salt)}:${b64.encodeToString(iv)}")
            .put("reference", "unused")
            .toString()
    }

    @Test
    fun twoFasEncrypted() {
        val backup = TwoFasImport.read(twoFasEncrypted("pässwörd"))
        assertTrue(backup is OtpBackup.Encrypted)
        val file = open(backup, "pässwörd")
        checkTwoFasTokens(file.tokens)
        assertEquals(1, file.unreadable)
    }

    @Test(expected = OtpWrongPasswordException::class)
    fun twoFasWrongPassword() {
        open(TwoFasImport.read(twoFasEncrypted("right")), "wrong")
    }

    /** The JDK's PBKDF2 agrees with ours on a UTF-8 password, as 2FAS derives its key. */
    @Test
    fun pbkdf2MatchesTheJdk() {
        val salt = bytes(32)
        val jdk = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(javax.crypto.spec.PBEKeySpec("pässwörd".toCharArray(), salt, 10_000, 256)).encoded
        assertEquals(hex(jdk), hex(Pbkdf2.hmacSha256("pässwörd".toByteArray(Charsets.UTF_8), salt, 10_000, 32)))
    }

    @Test(expected = OtpFormatException::class)
    fun twoFasRejectsOtherJson() {
        TwoFasImport.read("""{"db": {}}""")
    }
}
