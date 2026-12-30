package com.liliumapps.tesselpass.transfer.authenticator

import com.liliumapps.tesselpass.security.Scrypt
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64

/**
 * Aegis Authenticator's JSON export (docs/vault.md in the Aegis repository). A plain export has
 * `db.entries`; an encrypted one has password slots in `header.slots`, each holding the master
 * key wrapped with AES-256-GCM under an scrypt key, and `db` as Base64 AES-256-GCM ciphertext
 * under the master key.
 */
object AegisImport {

    private const val PASSWORD_SLOT = 1
    private const val MAX_PASSWORD_SLOTS = 8
    private const val GCM_TAG_BYTES = 16
    private const val MASTER_KEY_BYTES = 32

    fun read(json: String): OtpBackup {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw OtpFormatException("Not JSON", e)
        }
        val db = root.opt("db")
        val header = root.optJSONObject("header")
        return when {
            db is JSONObject -> OtpBackup.Plain(entries(db))
            db is String && header != null -> encrypted(header, db)
            else -> throw OtpFormatException("Not an Aegis export")
        }
    }

    private fun encrypted(header: JSONObject, db: String): OtpBackup {
        val slots = header.optJSONArray("slots") ?: throw OtpFormatException("No slots")
        val params = header.optJSONObject("params") ?: throw OtpFormatException("No params")
        val passwordSlots = (0 until slots.length())
            .mapNotNull { slots.optJSONObject(it) }
            .filter { it.optInt("type", -1) == PASSWORD_SLOT }
        if (passwordSlots.isEmpty()) throw OtpFormatException("No password slot")
        if (passwordSlots.size > MAX_PASSWORD_SLOTS) throw OtpFormatException("Too many password slots")
        // A hostile file could ask for gigabytes of scrypt memory; such slots are never tried.
        val usable = passwordSlots.filter { Scrypt.isAcceptable(it.optInt("n"), it.optInt("r"), it.optInt("p")) }
        if (usable.isEmpty()) throw OtpFormatException("Unsupported scrypt parameters")
        val ciphertext = try {
            Base64.getMimeDecoder().decode(db)
        } catch (e: IllegalArgumentException) {
            throw OtpFormatException("Bad Base64", e)
        }
        val nonce = OtpCrypto.hex(params.text("nonce"))
        val tag = OtpCrypto.hex(params.text("tag"))
        if (nonce.isEmpty() || tag.size != GCM_TAG_BYTES) throw OtpFormatException("Bad encryption parameters")
        return OtpBackup.Encrypted { password -> decrypt(usable, ciphertext, nonce, tag, password) }
    }

    private fun decrypt(slots: List<JSONObject>, ciphertext: ByteArray, nonce: ByteArray, tag: ByteArray, password: CharArray): OtpImportFile {
        val passwordBytes = OtpCrypto.utf8(password)
        try {
            var triedValidSlot = false
            for (slot in slots) {
                if (Thread.currentThread().isInterrupted) throw OtpFormatException("Cancelled")
                val masterKey = try {
                    val unwrapped = unwrap(slot, passwordBytes)
                    triedValidSlot = true
                    unwrapped
                } catch (_: OtpFormatException) {
                    // One malformed slot must not prevent another valid slot from unlocking the backup.
                    continue
                } ?: continue
                try {
                    val plain = try {
                        OtpCrypto.gcmDecrypt(masterKey, nonce, ciphertext + tag)
                    } catch (e: OtpWrongPasswordException) {
                        // The password already unwrapped the master key, so a GCM failure here means the db is damaged.
                        throw OtpFormatException("Corrupt vault content", e)
                    }
                    try {
                        return entries(JSONObject(plain.toString(Charsets.UTF_8)))
                    } catch (e: JSONException) {
                        throw OtpFormatException("Bad vault content", e)
                    } finally {
                        plain.fill(0)
                    }
                } finally {
                    masterKey.fill(0)
                }
            }
            if (!triedValidSlot) throw OtpFormatException("Malformed password slot")
            throw OtpWrongPasswordException()
        } finally {
            passwordBytes.fill(0)
        }
    }

    /** The master key from [slot], or null when the password doesn't open it. */
    private fun unwrap(slot: JSONObject, password: ByteArray): ByteArray? {
        val keyParams = slot.optJSONObject("key_params") ?: throw OtpFormatException("Missing key_params")
        val salt = OtpCrypto.hex(slot.text("salt"))
        val keyNonce = OtpCrypto.hex(keyParams.text("nonce"))
        val wrappedKey = OtpCrypto.hex(slot.text("key"))
        val keyTag = OtpCrypto.hex(keyParams.text("tag"))
        if (salt.isEmpty() || keyNonce.isEmpty() || wrappedKey.size != MASTER_KEY_BYTES || keyTag.size != GCM_TAG_BYTES) {
            throw OtpFormatException("Bad slot parameters")
        }
        val derived = Scrypt.derive(
            password,
            salt,
            slot.optInt("n"),
            slot.optInt("r"),
            slot.optInt("p"),
            MASTER_KEY_BYTES,
        )
        return try {
            OtpCrypto.gcmDecrypt(
                derived,
                keyNonce,
                wrappedKey + keyTag,
            )
        } catch (e: OtpWrongPasswordException) {
            null
        } finally {
            derived.fill(0)
        }
    }

    /** `{ "entries": [ { type, name, issuer, note, info: { secret, algo, digits, period } } ] }`. */
    internal fun entries(db: JSONObject): OtpImportFile {
        val entries = db.optJSONArray("entries") ?: JSONArray()
        val tokens = mutableListOf<ImportedToken>()
        var unreadable = 0
        for (i in 0 until entries.length()) {
            val token = entries.optJSONObject(i)?.let(::token)
            if (token != null) tokens += token else unreadable++
        }
        return OtpImportFile(tokens, unreadable)
    }

    private fun token(entry: JSONObject): ImportedToken? {
        val info = entry.optJSONObject("info") ?: return null
        val secret = info.text("secret").replace(" ", "").trimEnd('=').uppercase()
        if (OtpImport.secretKey(secret) == null) return null
        val kind = when (entry.text("type").lowercase()) {
            "totp" -> ImportedToken.Kind.TOTP
            "steam" -> ImportedToken.Kind.STEAM
            "hotp" -> ImportedToken.Kind.HOTP
            else -> ImportedToken.Kind.UNSUPPORTED
        }
        return ImportedToken(
            issuer = entry.text("issuer"),
            account = entry.text("name"),
            secretBase32 = secret,
            kind = kind,
            algorithm = info.text("algo").ifEmpty { "SHA1" }.uppercase(),
            digits = info.optInt("digits", 6),
            period = info.optInt("period", 30),
            note = entry.text("note"),
            counter = info.optLong("counter", 0L).coerceAtLeast(0L),
        )
    }
}
