package com.liliumapps.tesselpass.transfer.authenticator

import com.liliumapps.tesselpass.security.Totp
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Additional offline authenticator export readers:
 * - Plain `otpauth://` / `steam://` URI lists (Ente Auth plain, FreeOTP+, Stratum, Bitwarden Auth)
 * - andOTP (plain JSON array & password-encrypted `.json.aes` binary)
 * - Raivo OTP (JSON array)
 * - Bitwarden Authenticator (JSON)
 * - Proton Authenticator (JSON)
 * - Stratum / Authenticator Pro (plain JSON)
 * - Plus automatic fallback to Aegis & 2FAS if chosen via "Other authenticator file".
 */
object ExtraOtpImports {

    private const val MAX_PBKDF2_ITERATIONS = 2_000_000

    fun readAuto(bytes: ByteArray): OtpBackup {
        if (bytes.isEmpty()) throw OtpFormatException("Empty authenticator export")
        // Encrypted andOTP binary: 4-byte BE iterations + 12-byte salt + 12-byte IV + ciphertext + 16-byte GCM tag.
        val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
        if (text.startsWith("[")) {
            return readJsonArray(text)
        }
        if (text.startsWith("{")) {
            return readJsonObject(text)
        }
        if (looksLikeUriList(text)) {
            return OtpBackup.Plain(parseUriList(text))
        }
        if (looksLikeEncryptedAndOtp(bytes)) {
            return encryptedAndOtp(bytes)
        }
        throw OtpFormatException("Unsupported authenticator export")
    }

    /** Parse one or more `otpauth://` or `steam://` URIs (one per line or whitespace-separated). */
    fun parseUriList(text: String): OtpImportFile {
        val tokens = mutableListOf<ImportedToken>()
        var unreadable = 0
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (!line.startsWith("otpauth://", ignoreCase = true) && !line.startsWith("steam://", ignoreCase = true)) {
                continue
            }
            val parsed = parseSingleOtpUri(line)
            if (parsed != null) tokens += parsed else unreadable++
        }
        if (tokens.isEmpty() && unreadable == 0) throw OtpFormatException("No otpauth URIs found")
        return OtpImportFile(tokens, unreadable)
    }

    internal fun parseSingleOtpUri(raw: String): ImportedToken? {
        val trimmed = raw.trim()
        if (trimmed.startsWith("steam://", ignoreCase = true)) {
            val config = Totp.parseUri(trimmed) ?: return null
            return ImportedToken(config.issuer.ifBlank { "Steam" }, config.account, config.secretBase32, ImportedToken.Kind.STEAM, config.algorithm, config.digits, config.periodSeconds)
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("otpauth", ignoreCase = true)) return null
        val host = uri.host?.lowercase() ?: return null
        if (host == "hotp") {
            val query = parseQuery(uri.rawQuery.orEmpty())
            val secret = query["secret"]?.replace(" ", "")?.uppercase() ?: return null
            val (labelIssuer, account) = splitLabel(uri.path?.trimStart('/').orEmpty())
            return ImportedToken(
                issuer = query["issuer"] ?: labelIssuer,
                account = account,
                secretBase32 = secret,
                kind = ImportedToken.Kind.HOTP,
                algorithm = Totp.normalizeAlgorithm(query["algorithm"]),
                digits = query["digits"]?.toIntOrNull() ?: 6,
                counter = query["counter"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            )
        }
        val config = Totp.parseUri(trimmed) ?: return null
        val kind = if (config.steam) ImportedToken.Kind.STEAM else ImportedToken.Kind.TOTP
        return ImportedToken(
            issuer = config.issuer,
            account = config.account,
            secretBase32 = config.secretBase32,
            kind = kind,
            algorithm = config.algorithm,
            digits = config.digits,
            period = config.periodSeconds,
        )
    }

    private fun looksLikeUriList(text: String): Boolean =
        text.lineSequence().any {
            val l = it.trim()
            l.startsWith("otpauth://", ignoreCase = true) || l.startsWith("steam://", ignoreCase = true)
        }

    private fun readJsonArray(text: String): OtpBackup {
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: throw OtpFormatException("Invalid JSON array")
        val tokens = mutableListOf<ImportedToken>()
        var unreadable = 0
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i)
            if (obj == null) { unreadable++; continue }
            val tok = parseAndOtpOrRaivo(obj)
            if (tok != null) tokens += tok else unreadable++
        }
        if (tokens.isEmpty() && unreadable == 0) throw OtpFormatException("Empty authenticator backup")
        return OtpBackup.Plain(OtpImportFile(tokens, unreadable))
    }

    /** Handles both andOTP (`label`/`period`/`type`) and Raivo OTP (`account`/`timer`/`kind`). */
    private fun parseAndOtpOrRaivo(obj: JSONObject): ImportedToken? {
        val secret = obj.text("secret").replace(" ", "").trimEnd('=').uppercase()
        if (OtpImport.secretKey(secret) == null) return null
        val rawKind = obj.text("type").ifBlank { obj.text("kind") }.uppercase()
        val kind = when (rawKind) {
            "", "TOTP" -> ImportedToken.Kind.TOTP
            "STEAM" -> ImportedToken.Kind.STEAM
            "HOTP" -> ImportedToken.Kind.HOTP
            else -> ImportedToken.Kind.UNSUPPORTED
        }
        val issuer = obj.text("issuer")
        val rawAccount = obj.text("account").ifBlank { obj.text("label") }
        val (splitIssuer, account) = if (issuer.isBlank() && ":" in rawAccount) splitLabel(rawAccount) else issuer to rawAccount
        val digits = obj.optInt("digits", 6).takeIf { it > 0 } ?: 6
        val period = obj.optInt("period", 0).takeIf { it > 0 } ?: obj.optInt("timer", 30).takeIf { it > 0 } ?: 30
        val algo = Totp.normalizeAlgorithm(obj.text("algorithm").ifBlank { "SHA1" })
        return ImportedToken(
            issuer = splitIssuer,
            account = account,
            secretBase32 = secret,
            kind = kind,
            algorithm = algo,
            digits = digits,
            period = period,
            counter = obj.optLong("counter", 0L).coerceAtLeast(0L),
        )
    }

    private fun readJsonObject(text: String): OtpBackup {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: throw OtpFormatException("Invalid JSON")
        // Aegis fallback
        if (root.has("db")) return AegisImport.read(text)
        // 2FAS fallback
        if (root.has("services") || root.has("servicesEncrypted")) return TwoFasImport.read(text)
        // Stratum / Authenticator Pro plain JSON
        root.optJSONArray("Authenticators")?.let { arr ->
            return OtpBackup.Plain(parseStratum(arr))
        }
        // Proton Authenticator JSON
        root.optJSONArray("entries")?.let { arr ->
            return OtpBackup.Plain(parseProtonAuth(arr))
        }
        // Bitwarden Authenticator JSON
        root.optJSONArray("items")?.let { arr ->
            if (root.optBoolean("encrypted", false)) {
                throw OtpFormatException("Encrypted Bitwarden Authenticator exports aren't supported yet")
            }
            return OtpBackup.Plain(parseBitwardenAuth(arr))
        }
        throw OtpFormatException("Unrecognised authenticator JSON format")
    }

    private fun parseStratum(arr: JSONArray): OtpImportFile {
        val tokens = mutableListOf<ImportedToken>()
        var unreadable = 0
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i)
            if (obj == null) { unreadable++; continue }
            val secret = obj.text("Secret").replace(" ", "").trimEnd('=').uppercase()
            if (OtpImport.secretKey(secret) == null) { unreadable++; continue }
            // Stratum AuthenticatorType enum: 1 = HOTP, 2 = TOTP, 4 = Steam
            val kind = when (obj.optInt("Type", 2)) {
                2 -> ImportedToken.Kind.TOTP
                4 -> ImportedToken.Kind.STEAM
                1 -> ImportedToken.Kind.HOTP
                else -> ImportedToken.Kind.UNSUPPORTED
            }
            val algo = when (obj.optInt("Algorithm", 0)) {
                1 -> "SHA256"
                2 -> "SHA512"
                else -> "SHA1"
            }
            tokens += ImportedToken(
                issuer = obj.text("Issuer"),
                account = obj.text("Username"),
                secretBase32 = secret,
                kind = kind,
                algorithm = algo,
                digits = obj.optInt("Digits", 6),
                period = obj.optInt("Period", 30),
                counter = obj.optLong("Counter", 0L).coerceAtLeast(0L),
            )
        }
        return OtpImportFile(tokens, unreadable)
    }

    private fun parseProtonAuth(arr: JSONArray): OtpImportFile {
        val tokens = mutableListOf<ImportedToken>()
        var unreadable = 0
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i)
            val content = obj?.optJSONObject("content") ?: obj
            val uri = content?.text("uri").orEmpty()
            val tok = if (uri.isNotEmpty()) {
                parseSingleOtpUri(uri)?.let { base ->
                    val name = content?.text("name").orEmpty()
                    if (base.issuer.isBlank() && name.isNotBlank()) base.copy(issuer = name) else base
                }
            } else null
            if (tok != null) tokens += tok else unreadable++
        }
        return OtpImportFile(tokens, unreadable)
    }

    private fun parseBitwardenAuth(arr: JSONArray): OtpImportFile {
        val tokens = mutableListOf<ImportedToken>()
        var unreadable = 0
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i)
            if (obj == null) { unreadable++; continue }
            // Bitwarden Authenticator nests the code like a Bitwarden login; older files have it flat.
            val login = obj.optJSONObject("login")
            val raw = login?.text("totp").orEmpty().ifBlank { obj.text("totp") }.ifBlank { obj.text("key") }
            val tok = when {
                raw.startsWith("otpauth://", ignoreCase = true) || raw.startsWith("steam://", ignoreCase = true) ->
                    parseSingleOtpUri(raw)?.let { base ->
                        val name = obj.text("name")
                        if (base.issuer.isBlank() && name.isNotBlank()) base.copy(issuer = name) else base
                    }
                OtpImport.secretKey(raw) != null -> ImportedToken(
                    issuer = obj.text("name"),
                    account = login?.text("username").orEmpty().ifBlank { obj.text("account") },
                    secretBase32 = raw.replace(" ", "").uppercase(),
                    kind = ImportedToken.Kind.TOTP,
                )
                else -> null
            }
            if (tok != null) tokens += tok else unreadable++
        }
        return OtpImportFile(tokens, unreadable)
    }

    private fun looksLikeEncryptedAndOtp(bytes: ByteArray): Boolean {
        if (bytes.size < 4 + 12 + 12 + 16 + 2) return false
        val iterations = ByteBuffer.wrap(bytes, 0, 4).int
        return iterations in 1_000..MAX_PBKDF2_ITERATIONS
    }

    private fun encryptedAndOtp(bytes: ByteArray): OtpBackup {
        val iterations = ByteBuffer.wrap(bytes, 0, 4).int
        val salt = bytes.copyOfRange(4, 16)
        val iv = bytes.copyOfRange(16, 28)
        val ciphertext = bytes.copyOfRange(28, bytes.size)
        return OtpBackup.Encrypted { password ->
            val spec = PBEKeySpec(password, salt, iterations, 256)
            val key = try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
            val plain = try {
                OtpCrypto.gcmDecrypt(key, iv, ciphertext)
            } finally {
                key.fill(0)
            }
            try {
                when (val inner = readJsonArray(plain.toString(Charsets.UTF_8))) {
                    is OtpBackup.Plain -> inner.file
                    else -> throw OtpFormatException("Unexpected nested encryption")
                }
            } finally {
                plain.fill(0)
            }
        }
    }

    private fun splitLabel(label: String): Pair<String, String> =
        if (":" in label) {
            val parts = label.split(":", limit = 2)
            parts[0].trim() to parts[1].trim()
        } else {
            "" to label.trim()
        }

    private fun parseQuery(raw: String): Map<String, String> =
        raw.split('&').filter { it.isNotEmpty() }.associate { part ->
            val k = part.substringBefore('=')
            val v = part.substringAfter('=', "")
            URLDecoder.decode(k, "UTF-8").lowercase() to URLDecoder.decode(v, "UTF-8")
        }
}
