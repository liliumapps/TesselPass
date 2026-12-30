package com.liliumapps.tesselpass.security

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

/**
 * RFC 6238 TOTP / RFC 4226 HOTP generator with a dependency-free Base32 codec, plus an
 * otpauth:// URI parser and builder. Supports SHA1/SHA256/SHA512, configurable digits and period,
 * and Steam Guard codes (KeePassXC's `encoder=steam`).
 */
object Totp {

    data class Config(
        val secretBase32: String,
        val digits: Int = 6,
        val periodSeconds: Int = 30,
        val algorithm: String = "SHA1",
        val issuer: String = "",
        val account: String = "",
        /** Steam Guard: the same HMAC, written in [STEAM_ALPHABET] instead of decimal digits. */
        val steam: Boolean = false,
        /** Non-null for RFC 4226 counter-based HOTP; null for time-based TOTP. */
        val counter: Long? = null,
    ) {
        // Clamp to sane RFC bounds so a malformed secret/URI can never divide-by-zero or
        // overflow Int in 10^digits.
        val safeDigits: Int get() = digits.coerceIn(4, 9)
        val safePeriod: Int get() = periodSeconds.coerceAtLeast(1)
        val isHotp: Boolean get() = counter != null && !steam
    }

    /** Steam Guard's code alphabet, as in KeePassXC and the Steam app. */
    const val STEAM_ALPHABET = "23456789BCDFGHJKMNPQRTVWXY"

    /** Steam Guard codes have five characters. */
    const val STEAM_DIGITS = 5

    /** Generate the current code for [config] at [timeMillis] (or using [Config.counter] for HOTP). */
    fun generate(config: Config, timeMillis: Long): String {
        if (config.isHotp) return generateHotp(config, config.counter ?: 0L)
        val key = Base32.decode(config.secretBase32)
        if (key.isEmpty()) return "".padStart(config.safeDigits, '0')
        val counter = timeMillis / 1000L / config.safePeriod
        val binary = truncate(key, counter, macAlgo(config.algorithm))
        return if (config.steam) steamCode(binary, config.safeDigits) else decimalCode(binary, config.safeDigits)
    }

    /** Generate an RFC 4226 HOTP code for [config] at [counter]. */
    fun generateHotp(config: Config, counter: Long = config.counter ?: 0L): String {
        val key = Base32.decode(config.secretBase32)
        if (key.isEmpty()) return "".padStart(config.safeDigits, '0')
        val binary = truncate(key, counter.coerceAtLeast(0L), macAlgo(config.algorithm))
        return decimalCode(binary, config.safeDigits)
    }

    /** Seconds remaining in the current step. */
    fun secondsRemaining(config: Config, timeMillis: Long): Int {
        val period = config.safePeriod
        val secs = timeMillis / 1000L
        return (period - (secs % period)).toInt()
    }

    fun progress(config: Config, timeMillis: Long): Float {
        val period = config.safePeriod.toFloat()
        val within = (timeMillis / 1000L % config.safePeriod).toFloat()
        return (period - within) / period
    }

    private fun macAlgo(algo: String): String = when (algo.uppercase().replace("-", "")) {
        "SHA256" -> "HmacSHA256"
        "SHA512" -> "HmacSHA512"
        else -> "HmacSHA1"
    }

    /** RFC 4226 dynamic truncation: 31 bits of the HMAC of [counter]. */
    private fun truncate(key: ByteArray, counter: Long, macAlgo: String): Int {
        val mac = Mac.getInstance(macAlgo)
        mac.init(SecretKeySpec(key, "RAW"))
        val buffer = ByteBuffer.allocate(8).putLong(counter).array()
        val hash = mac.doFinal(buffer)
        val offset = hash[hash.size - 1].toInt() and 0x0F
        return ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
    }

    private fun decimalCode(binary: Int, digits: Int): String {
        val otp = binary % 10.0.pow(digits).toInt()
        return otp.toString().padStart(digits, '0')
    }

    /** Least significant character first, as KeePassXC's reversed Steam encoder writes it. */
    private fun steamCode(binary: Int, length: Int): String {
        var value = binary.toLong()
        val base = STEAM_ALPHABET.length
        return buildString {
            repeat(length) {
                append(STEAM_ALPHABET[(value % base).toInt()])
                value /= base
            }
        }
    }

    /**
     * Parse a one-time code link into a [Config]; null if invalid. Accepts `otpauth://totp/...`,
     * Steam Guard as KeePassXC writes it (`encoder=steam`), as Aegis and 2FAS write it
     * (`otpauth://steam/...`), with issuer Steam and five digits, and `steam://<secret>`.
     * Counter-based (`hotp`) links aren't supported.
     */
    fun parseUri(raw: String): Config? {
        return try {
            val trimmed = raw.trim()
            if (trimmed.startsWith(STEAM_SCHEME, ignoreCase = true)) {
                val secret = trimmed.substring(STEAM_SCHEME.length).trim('/').replace(" ", "").uppercase()
                return if (isValidSecret(secret)) steamConfig(secret) else null
            }
            val uri = URI(trimmed)
            if (!uri.scheme.equals("otpauth", ignoreCase = true)) return null
            val host = uri.host?.lowercase()
            if (host != "totp" && host != "steam" && host != "hotp") return null
            val query = parseQuery(uri.rawQuery.orEmpty())
            // KeePassXC marks Steam Guard codes with an encoder; any other encoder is unknown.
            val encoder = query["encoder"]?.lowercase()
            if (encoder != null && encoder != "steam") return null
            val secret = query["secret"]?.replace(" ", "")?.uppercase()
                ?.takeIf { isValidSecret(it) }
                ?: return null
            val hotpCounter = if (host == "hotp") {
                query["counter"]?.toLongOrNull()?.takeIf { it >= 0L } ?: return null
            } else {
                null
            }
            val label = uri.path?.trimStart('/') ?: ""
            val (labelIssuer, account) = if (label.contains(":")) {
                val parts = label.split(":", limit = 2)
                parts[0].trim() to parts[1].trim()
            } else {
                "" to label
            }
            val issuer = query["issuer"] ?: labelIssuer
            val digits = query["digits"]?.toIntOrNull()
            val steam = hotpCounter == null && (encoder == "steam" || host == "steam" ||
                (issuer.equals("Steam", ignoreCase = true) && (digits == null || digits == STEAM_DIGITS)))
            Config(
                secretBase32 = secret,
                digits = digits ?: if (steam) STEAM_DIGITS else 6,
                periodSeconds = query["period"]?.toIntOrNull() ?: 30,
                algorithm = normalizeAlgorithm(query["algorithm"]),
                issuer = issuer,
                account = account,
                steam = steam,
                counter = hotpCounter,
            )
        } catch (e: Exception) {
            null
        }
    }

    private const val STEAM_SCHEME = "steam://"

    /** A Steam Guard code: five characters, 30 s, SHA-1. */
    fun steamConfig(secretBase32: String, issuer: String = "", account: String = "") = Config(
        secretBase32 = secretBase32,
        digits = STEAM_DIGITS,
        issuer = issuer,
        account = account,
        steam = true,
    )

    /**
     * Build the otpauth URI KeePassXC stores in an entry's `otp` attribute.
     * The label is "issuer:account", both percent-encoded; Steam Guard adds `encoder=steam`.
     */
    fun toUri(config: Config): String {
        val issuer = encode(config.issuer)
        val label = if (config.account.isBlank()) issuer else "$issuer:${encode(config.account)}"
        return buildString {
            if (config.isHotp) {
                append("otpauth://hotp/").append(label)
                append("?secret=").append(config.secretBase32.replace(" ", "").uppercase())
                append("&counter=").append((config.counter ?: 0L).coerceAtLeast(0L))
                append("&digits=").append(config.safeDigits)
                if (config.issuer.isNotBlank()) append("&issuer=").append(issuer)
                append("&algorithm=").append(normalizeAlgorithm(config.algorithm))
            } else {
                append("otpauth://totp/").append(label)
                append("?secret=").append(config.secretBase32.replace(" ", "").uppercase())
                append("&period=").append(config.safePeriod)
                append("&digits=").append(config.safeDigits)
                if (config.issuer.isNotBlank()) append("&issuer=").append(issuer)
                if (config.steam) append("&encoder=steam")
                append("&algorithm=").append(normalizeAlgorithm(config.algorithm))
            }
        }
    }

    /** "SHA1" / "SHA256" / "SHA512" from any common spelling ("HMAC-SHA-256", "sha256"). */
    fun normalizeAlgorithm(raw: String?): String =
        when (raw?.uppercase()?.removePrefix("HMAC-")?.replace("-", "")) {
            "SHA256" -> "SHA256"
            "SHA512" -> "SHA512"
            else -> "SHA1"
        }

    private fun parseQuery(raw: String): Map<String, String> =
        raw.split('&')
            .filter { it.isNotEmpty() }
            .associate { part ->
                val name = part.substringBefore('=')
                val value = part.substringAfter('=', "")
                URLDecoder.decode(name, "UTF-8").lowercase() to URLDecoder.decode(value, "UTF-8")
            }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun isValidSecret(secret: String): Boolean {
        val cleaned = secret.replace(" ", "").uppercase()
        return cleaned.isNotEmpty() && cleaned.all { it in Base32.ALPHABET || it == '=' } &&
            Base32.decode(cleaned).isNotEmpty()
    }
}

/** Minimal RFC 4648 Base32 decoder/encoder (no padding required on decode). */
object Base32 {
    const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun decode(input: String): ByteArray {
        val clean = input.trim().replace("=", "").replace(" ", "").uppercase()
        if (clean.isEmpty()) return ByteArray(0)
        var buffer = 0
        var bitsLeft = 0
        val output = ArrayList<Byte>(clean.length * 5 / 8)
        for (c in clean) {
            val value = ALPHABET.indexOf(c)
            if (value < 0) return ByteArray(0) // invalid char
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                output.add(((buffer shr bitsLeft) and 0xFF).toByte())
            }
        }
        return output.toByteArray()
    }

    fun encode(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val sb = StringBuilder()
        var buffer = 0
        var bitsLeft = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                sb.append(ALPHABET[(buffer shr bitsLeft) and 0x1F])
            }
        }
        if (bitsLeft > 0) {
            sb.append(ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        }
        return sb.toString()
    }
}
