package com.liliumapps.tesselpass.transfer.authenticator

import com.liliumapps.tesselpass.security.Pbkdf2
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64

/**
 * 2FAS Authenticator's `.2fas` backup. A plain backup lists `services`; an encrypted one holds
 * them in `servicesEncrypted`, `"<ciphertext+tag>:<salt>:<iv>"` (Base64 each), AES-256-GCM under
 * a PBKDF2-HMAC-SHA256 key (10,000 iterations) from the backup password.
 */
object TwoFasImport {

    private const val ITERATIONS = 10_000

    fun read(json: String): OtpBackup {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw OtpFormatException("Not JSON", e)
        }
        if (!root.has("services") && !root.has("servicesEncrypted")) throw OtpFormatException("Not a 2FAS backup")
        val encrypted = root.text("servicesEncrypted")
        if (encrypted.isEmpty()) return OtpBackup.Plain(services(root.optJSONArray("services") ?: JSONArray()))
        val parts = encrypted.split(':')
        if (parts.size < 3) throw OtpFormatException("Bad encrypted services")
        val (data, salt, iv) = try {
            parts.take(3).map { Base64.getMimeDecoder().decode(it) }
        } catch (e: IllegalArgumentException) {
            throw OtpFormatException("Bad Base64", e)
        }
        if (iv.isEmpty() || data.size < 16) throw OtpFormatException("Bad encrypted services")
        return OtpBackup.Encrypted { password -> decrypt(data, salt, iv, password) }
    }

    private fun decrypt(data: ByteArray, salt: ByteArray, iv: ByteArray, password: CharArray): OtpImportFile {
        val passwordBytes = OtpCrypto.utf8(password)
        val key = try {
            Pbkdf2.hmacSha256(passwordBytes, salt, ITERATIONS, 32)
        } finally {
            passwordBytes.fill(0)
        }
        val plain = try {
            OtpCrypto.gcmDecrypt(key, iv, data)
        } finally {
            key.fill(0)
        }
        return try {
            services(JSONArray(plain.toString(Charsets.UTF_8)))
        } catch (e: JSONException) {
            throw OtpFormatException("Bad services", e)
        } finally {
            plain.fill(0)
        }
    }

    /** `[ { name, secret, otp: { account, issuer, digits, period, algorithm, tokenType } } ]`. */
    internal fun services(services: JSONArray): OtpImportFile {
        val tokens = mutableListOf<ImportedToken>()
        var unreadable = 0
        for (i in 0 until services.length()) {
            val token = services.optJSONObject(i)?.let(::token)
            if (token != null) tokens += token else unreadable++
        }
        return OtpImportFile(tokens, unreadable)
    }

    private fun token(service: JSONObject): ImportedToken? {
        val secret = service.text("secret").replace(" ", "").trimEnd('=').uppercase()
        if (OtpImport.secretKey(secret) == null) return null
        val otp = service.optJSONObject("otp") ?: JSONObject()
        val kind = when (otp.text("tokenType").uppercase()) {
            "", "TOTP" -> ImportedToken.Kind.TOTP
            "STEAM" -> ImportedToken.Kind.STEAM
            "HOTP" -> ImportedToken.Kind.HOTP
            else -> ImportedToken.Kind.UNSUPPORTED
        }
        return ImportedToken(
            issuer = service.text("name").ifBlank { otp.text("issuer") },
            account = otp.text("account"),
            secretBase32 = secret,
            kind = kind,
            algorithm = otp.text("algorithm").ifEmpty { "SHA1" }.uppercase(),
            digits = otp.optInt("digits", 6),
            period = otp.optInt("period", 30),
            counter = otp.optLong("counter", 0L).coerceAtLeast(0L),
        )
    }
}
