package com.liliumapps.tesselpass.transfer.authenticator

import com.liliumapps.tesselpass.security.Base32
import java.util.Base64

/**
 * Google Authenticator's "Transfer accounts" QR codes: `otpauth-migration://offline?data=…`, the
 * data a Base64 MigrationPayload protobuf, decoded here by hand. A large export is split over
 * several codes that share a batch id.
 */
object GoogleMigration {

    private const val SCHEME = "otpauth-migration://"

    /** More codes than any export has; guards the progress count against odd values. */
    private const val MAX_BATCH = 100

    /** Longer than any QR code can hold. */
    private const val MAX_LINK_LENGTH = 8 * 1024

    /** One QR code's share of an export. */
    data class Batch(
        val file: OtpImportFile,
        val batchSize: Int,
        val batchIndex: Int,
        val batchId: Int,
    )

    fun isMigrationLink(text: String): Boolean = text.trim().startsWith(SCHEME, ignoreCase = true)

    /** The batch in a migration link, or null if [link] isn't one or is damaged. */
    fun parse(link: String): Batch? {
        val trimmed = link.trim()
        if (!isMigrationLink(trimmed) || trimmed.length > MAX_LINK_LENGTH) return null
        val query = trimmed.substringAfter('?', "")
        val data = query.split('&').firstOrNull { it.startsWith("data=") }?.substringAfter('=') ?: return null
        return runCatching { decode(base64(percentDecode(data))) }.getOrNull()
    }

    // ---- Protobuf ---------------------------------------------------------------------

    private const val VARINT = 0
    private const val FIXED64 = 1
    private const val LENGTH = 2
    private const val FIXED32 = 5

    /** MigrationPayload { repeated OtpParameters = 1; version = 2; batch_size = 3; batch_index = 4; batch_id = 5 }. */
    internal fun decode(payload: ByteArray): Batch {
        if (payload.size > MAX_LINK_LENGTH) throw OtpFormatException("Payload too large")
        val reader = ProtoReader(payload, 0, payload.size)
        val tokens = mutableListOf<ImportedToken>()
        var unreadable = 0
        var batchSize = 1
        var batchIndex = 0
        var batchId = 0
        while (reader.hasMore()) {
            val (field, wire) = reader.tag()
            when {
                field == 1 && wire == LENGTH -> {
                    val (start, end) = reader.bytesRange()
                    val token = runCatching { otpParameters(ProtoReader(payload, start, end)) }.getOrNull()
                    if (token != null) tokens += token else unreadable++
                }
                field == 3 && wire == VARINT -> batchSize = reader.varint().toInt()
                field == 4 && wire == VARINT -> batchIndex = reader.varint().toInt()
                field == 5 && wire == VARINT -> batchId = reader.varint().toInt()
                else -> reader.skip(wire)
            }
        }
        // Single-code exports may leave the batch fields out (0).
        val size = batchSize.coerceAtLeast(1)
        if (size > MAX_BATCH || batchIndex !in 0 until size) throw OtpFormatException("Bad batch")
        return Batch(OtpImportFile(tokens, unreadable), size, batchIndex, batchId)
    }

    /**
     * OtpParameters { bytes secret = 1; string name = 2; string issuer = 3; Algorithm algorithm = 4;
     * DigitCount digits = 5; OtpType type = 6; int64 counter = 7 }.
     */
    private fun otpParameters(reader: ProtoReader): ImportedToken? {
        var secret = ByteArray(0)
        var name = ""
        var issuer = ""
        var algorithm = 0
        var digits = 0
        var type = 0
        var counter = 0L
        try {
            while (reader.hasMore()) {
                val (field, wire) = reader.tag()
                when {
                    field == 1 && wire == LENGTH -> {
                        secret.fill(0)
                        secret = reader.bytes()
                    }
                    field == 2 && wire == LENGTH -> name = reader.bytes().toString(Charsets.UTF_8)
                    field == 3 && wire == LENGTH -> issuer = reader.bytes().toString(Charsets.UTF_8)
                    field == 4 && wire == VARINT -> algorithm = reader.varint().toInt()
                    field == 5 && wire == VARINT -> digits = reader.varint().toInt()
                    field == 6 && wire == VARINT -> type = reader.varint().toInt()
                    field == 7 && wire == VARINT -> counter = reader.varint().coerceAtLeast(0L)
                    else -> reader.skip(wire)
                }
            }
            if (secret.isEmpty()) return null
            // The name is often "Issuer:account".
            var account = name.trim()
            if (account.contains(':')) {
                val prefix = account.substringBefore(':').trim()
                if (issuer.isBlank() || prefix.equals(issuer.trim(), ignoreCase = true)) {
                    if (issuer.isBlank()) issuer = prefix
                    account = account.substringAfter(':').trim()
                }
            }
            val algo = when (algorithm) {
                0, 1 -> "SHA1"
                2 -> "SHA256"
                3 -> "SHA512"
                else -> "MD5"
            }
            val kind = when (type) {
                1 -> ImportedToken.Kind.HOTP
                0, 2 -> ImportedToken.Kind.TOTP
                else -> ImportedToken.Kind.UNSUPPORTED
            }
            val length = when (digits) {
                0, 1 -> 6
                2 -> 8
                else -> -1
            }
            val base32 = Base32.encode(secret)
            return ImportedToken(issuer = issuer.trim(), account = account, secretBase32 = base32, kind = kind, algorithm = algo, digits = length, counter = counter)
        } finally {
            secret.fill(0)
        }
    }

    /** A bounded protobuf reader over `bytes[start, end)`. */
    private class ProtoReader(private val bytes: ByteArray, private var pos: Int, private val end: Int) {
        fun hasMore() = pos < end

        fun tag(): Pair<Int, Int> {
            val key = varint()
            val field = (key ushr 3).toInt()
            if (field < 1) throw OtpFormatException("Bad field")
            return field to (key and 7).toInt()
        }

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                if (pos >= end) throw OtpFormatException("Truncated")
                val b = bytes[pos++].toInt()
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            throw OtpFormatException("Varint too long")
        }

        fun bytesRange(): Pair<Int, Int> {
            val length = varint()
            if (length < 0 || length > end - pos) throw OtpFormatException("Truncated")
            val start = pos
            pos += length.toInt()
            return start to pos
        }

        fun bytes(): ByteArray = bytesRange().let { (start, stop) -> bytes.copyOfRange(start, stop) }

        fun skip(wire: Int) {
            when (wire) {
                VARINT -> varint()
                FIXED64 -> advance(8)
                LENGTH -> bytesRange()
                FIXED32 -> advance(4)
                else -> throw OtpFormatException("Unsupported wire type")
            }
        }

        private fun advance(n: Int) {
            if (n > end - pos) throw OtpFormatException("Truncated")
            pos += n
        }
    }

    // ---- Link encoding ----------------------------------------------------------------

    /** Undo %XX escapes only: a literal '+' in the data is Base64, not a space. */
    private fun percentDecode(value: String): String {
        if ('%' !in value) return value
        val out = java.io.ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                out.write(value.substring(i + 1, i + 3).toInt(16))
                i += 3
            } else {
                out.write(c.code)
                i++
            }
        }
        return out.toString(Charsets.US_ASCII.name())
    }

    /** Standard or URL-safe Base64, padded or not; a space is a '+' that lost its escape. */
    private fun base64(value: String): ByteArray {
        val clean = value.trim().replace(' ', '+').replace('-', '+').replace('_', '/').trimEnd('=')
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        return Base64.getDecoder().decode(padded)
    }
}
