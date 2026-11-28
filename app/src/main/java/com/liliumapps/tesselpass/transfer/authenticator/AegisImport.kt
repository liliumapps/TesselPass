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
        // A hostile file could ask for gigabytes of scrypt memory; such slots are never tried.
        val usable = passwordSlots.filter { Scrypt.isAcceptable(it.optInt("n"), it.optInt("r"), it.optInt("p")) }
        if (usable.isEmpty()) throw OtpFormatException("Unsupported scrypt parameters")
        val ciphertext = try {
            Base64.getMimeDecoder().decode(db)
        } catch (e: IllegalArgumentException) {
            throw OtpFormatException("Bad Base64", e)
        }
        val nonce = OtpCrypto.hex(params.optString("nonce"))
        val tag = OtpCrypto.hex(params.optString("tag"))
        return OtpBackup.Encrypted { password -> decrypt(usable, ciphertext, nonce, tag, password) }
    }

    private fun decrypt(slots: List<JSONObject>, ciphertext: ByteArray, nonce: ByteArray, tag: ByteArray, password: CharArray): OtpImportFile {
        val passwordBytes = OtpCrypto.utf8(password)
        try {
            for (slot in slots) {
                val masterKey = unwrap(slot, passwordBytes) ?: continue
                try {
                    val plain = OtpCrypto.gcmDecrypt(masterKey, nonce, ciphertext + tag)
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
            throw OtpWrongPasswordException()
        } finally {
            passwordBytes.fill(0)
        }
    }

    /** The master key from [slot], or null when the password doesn't open it. */
    private fun unwrap(slot: JSONObject, password: ByteArray): ByteArray? {
        val keyParams = slot.optJSONObject("key_params") ?: return null
        val derived = Scrypt.derive(
            password,
            OtpCrypto.hex(slot.optString("salt")),
            slot.optInt("n"),
            slot.optInt("r"),
            slot.optInt("p"),
            32,
        )
        return try {
            OtpCrypto.gcmDecrypt(
                derived,
                OtpCrypto.hex(keyParams.optString("nonce")),
                OtpCrypto.hex(slot.optString("key")) + OtpCrypto.hex(keyParams.optString("tag")),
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
        )
    }
}
