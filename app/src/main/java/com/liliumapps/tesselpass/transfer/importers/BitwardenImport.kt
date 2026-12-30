package com.liliumapps.tesselpass.transfer.importers

import app.keemobile.kotpass.database.header.KdfParameters
import com.liliumapps.tesselpass.credentials.Passkey
import com.liliumapps.tesselpass.data.kdbx.KdbxKdf
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.Pbkdf2
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderCache
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderFor
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.objects
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.optText
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.parseTotp
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.nio.CharBuffer
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Bitwarden / Vaultwarden JSON importer supporting both unencrypted exports and password-protected
 * encrypted JSON exports (`encrypted: true, passwordProtected: true`, PBKDF2-SHA256 & Argon2id).
 */
object BitwardenImport {

    private const val SOURCE = "Bitwarden"
    private const val MAX_PBKDF2_ITERATIONS = 2_000_000
    private const val MAX_ARGON2_MEMORY_MIB = 1024
    private const val MAX_ARGON2_ITERATIONS = 500
    private const val MAX_ARGON2_PARALLELISM = 64

    fun looksLikeBitwarden(root: JSONObject): Boolean =
        root.optBoolean("encrypted", false) && (root.has("data") || root.has("encKeyValidation_MAC")) ||
            (root.has("items") && (root.has("folders") || root.has("encrypted")))

    fun read(root: JSONObject, nowMillis: Long): FileImportState {
        if (!root.optBoolean("encrypted", false)) {
            return FileImportState.Ready(parsePlain(root, nowMillis))
        }
        if (!root.optBoolean("passwordProtected", false)) {
            throw ImportFormatException("Account-restricted Bitwarden exports can only be opened in Bitwarden. Export with a password or as unencrypted JSON.")
        }
        val kdfType = root.optInt("kdfType", -1)
        val iterations = root.optInt("kdfIterations", 0)
        val memoryMib = root.optInt("kdfMemory", 64)
        val parallelism = root.optInt("kdfParallelism", 4)
        val salt = root.optText("salt")
        val validation = root.optText("encKeyValidation_MAC")
        val data = root.optText("data")
        if (salt.isEmpty() || data.isEmpty()) throw ImportFormatException("Incomplete encrypted Bitwarden export")
        if (kdfType != 0 && kdfType != 1) throw ImportFormatException("Unsupported Bitwarden KDF type")
        if (kdfType == 0 && iterations !in 1..MAX_PBKDF2_ITERATIONS) throw ImportFormatException("Unsupported Bitwarden KDF iterations")
        if (kdfType == 1 && (memoryMib !in 1..MAX_ARGON2_MEMORY_MIB || iterations !in 1..MAX_ARGON2_ITERATIONS || parallelism !in 1..MAX_ARGON2_PARALLELISM)) {
            throw ImportFormatException("Unsupported Bitwarden Argon2 parameters")
        }

        return FileImportState.NeedsPassword(SOURCE, ImportFormat.BITWARDEN_JSON) { password ->
            val decrypted = decryptExport(password, kdfType, iterations, memoryMib, parallelism, salt, validation, data)
            try {
                val inner = runCatching { JSONObject(decrypted.toString(Charsets.UTF_8)) }.getOrNull()
                    ?: throw ImportFormatException("Damaged Bitwarden export payload")
                parsePlain(inner, nowMillis)
            } finally {
                decrypted.fill(0)
            }
        }
    }

    internal fun decryptExport(
        password: CharArray,
        kdfType: Int,
        iterations: Int,
        memoryMib: Int,
        parallelism: Int,
        salt: String,
        validationMac: String,
        data: String,
    ): ByteArray {
        val pwBytes = utf8(password)
        val saltBytes = salt.toByteArray(Charsets.UTF_8)
        val masterKey = try {
            when (kdfType) {
                0 -> Pbkdf2.hmacSha256(pwBytes, saltBytes, iterations, 32)
                1 -> {
                    val saltHash = MessageDigest.getInstance("SHA-256").digest(saltBytes)
                    val params = KdfParameters.Argon2(
                        variant = KdfParameters.Argon2.Variant.Argon2id,
                        salt = saltHash.toByteString(),
                        parallelism = parallelism.coerceIn(1, MAX_ARGON2_PARALLELISM).toUInt(),
                        memory = (memoryMib.coerceIn(1, MAX_ARGON2_MEMORY_MIB).toLong() * 1024L * 1024L).toULong(),
                        iterations = iterations.coerceIn(1, MAX_ARGON2_ITERATIONS).toULong(),
                        version = 0x13u,
                        secretKey = null,
                        associatedData = null,
                    )
                    try {
                        KdbxKdf.checkSupported(params)
                    } catch (e: Exception) {
                        throw ImportFormatException("Unsupported Bitwarden Argon2 parameters", e)
                    }
                    KdbxKdf.transformKey(params, pwBytes)
                }
                else -> throw ImportFormatException("Unsupported KDF")
            }
        } finally {
            pwBytes.fill(0)
        }
        val encKey = hkdfExpandSha256(masterKey, "enc".toByteArray(Charsets.US_ASCII))
        val macKey = hkdfExpandSha256(masterKey, "mac".toByteArray(Charsets.US_ASCII))
        masterKey.fill(0)
        return try {
            if (validationMac.isNotEmpty()) {
                decryptCipherString(validationMac, encKey, macKey).fill(0)
            }
            decryptCipherString(data, encKey, macKey)
        } finally {
            encKey.fill(0)
            macKey.fill(0)
        }
    }

    /** Bitwarden CipherString type 2: `2.<iv_b64>|<ct_b64>|<mac_b64>` (AES-256-CBC + HMAC-SHA256). */
    internal fun decryptCipherString(cipherString: String, encKey: ByteArray, macKey: ByteArray): ByteArray {
        val dot = cipherString.indexOf('.')
        if (dot <= 0) throw ImportFormatException("Bad Bitwarden cipher string")
        if (cipherString.substring(0, dot) != "2") throw ImportFormatException("Unsupported Bitwarden encryption type")
        val parts = cipherString.substring(dot + 1).split('|')
        if (parts.size != 3) throw ImportFormatException("Bad Bitwarden cipher string")
        val decoder = Base64.getDecoder()
        val iv = runCatching { decoder.decode(parts[0]) }.getOrNull() ?: throw ImportFormatException("Bad IV")
        val ct = runCatching { decoder.decode(parts[1]) }.getOrNull() ?: throw ImportFormatException("Bad ciphertext")
        val mac = runCatching { decoder.decode(parts[2]) }.getOrNull() ?: throw ImportFormatException("Bad MAC")
        if (iv.size != 16 || ct.isEmpty() || mac.size != 32) throw ImportFormatException("Bad cipher parameters")

        val hmac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(macKey, "HmacSHA256"))
            update(iv)
            update(ct)
        }.doFinal()
        if (!MessageDigest.isEqual(hmac, mac)) throw ImportWrongPasswordException()

        return try {
            Cipher.getInstance("AES/CBC/PKCS5Padding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv))
                doFinal(ct)
            }
        } catch (e: Exception) {
            throw ImportWrongPasswordException()
        }
    }

    /** RFC 5869 HKDF-Expand with HMAC-SHA256 for 32-byte output: `HMAC-SHA256(prk, info || 0x01)`. */
    internal fun hkdfExpandSha256(prk: ByteArray, info: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(prk, "HmacSHA256"))
            update(info)
            update(0x01.toByte())
            doFinal()
        }

    fun parsePlain(root: JSONObject, nowMillis: Long): ParsedVaultImport {
        val folders = folderCache()
        val folderIdMap = mutableMapOf<String, String>()
        val rawFolders = root.optJSONArray("folders") ?: JSONArray()
        for (i in 0 until rawFolders.length()) {
            val f = rawFolders.optJSONObject(i) ?: continue
            val rawId = f.optText("id")
            val name = f.optText("name").trim()
            if (rawId.isNotEmpty() && name.isNotEmpty()) {
                // Bitwarden nests folders by name: "Work/Clients".
                folders.folderFor(name.split('/'))?.let { folderIdMap[rawId] = it }
            }
        }

        val items = mutableListOf<VaultItem>()
        var skipped = 0
        val rawItems = root.optJSONArray("items") ?: JSONArray()
        for (i in 0 until rawItems.length()) {
            if (items.size >= PasswordFileImport.MAX_ITEMS) break
            val obj = rawItems.optJSONObject(i)
            if (obj == null) { skipped++; continue }
            items += parseItem(obj, folderIdMap, nowMillis)
        }
        return ParsedVaultImport(
            sourceLabel = SOURCE,
            format = ImportFormat.BITWARDEN_JSON,
            items = items,
            folders = folders.values.toList(),
            skipped = skipped,
        )
    }

    private fun parseItem(obj: JSONObject, folderIds: Map<String, String>, nowMillis: Long): List<VaultItem> {
        val bwType = obj.optInt("type", 1)
        val title = obj.optText("name").trim()
        val notes = obj.optText("notes")
        val favorite = obj.optBoolean("favorite", false)
        val folderId = obj.optText("folderId").takeIf { it.isNotEmpty() }?.let(folderIds::get)

        val customFields = mutableListOf<CustomField>()
        obj.optJSONArray("fields")?.let { arr ->
            for (k in 0 until arr.length()) {
                val f = arr.optJSONObject(k) ?: continue
                val name = f.optText("name").trim().ifEmpty { "Field" }
                val value = f.optText("value")
                if (value.isNotEmpty()) {
                    customFields += CustomField(name, value, secret = f.optInt("type", 0) == 1)
                }
            }
        }

        val fields = linkedMapOf<String, String>()
        var totpRaw: String? = null
        val passkeys = mutableListOf<Passkey>()

        val itemType = when (bwType) {
            1 -> {
                val login = obj.optJSONObject("login")
                if (login != null) {
                    login.optText("username").takeIf { it.isNotEmpty() }?.let { fields["username"] = it }
                    login.optText("password").takeIf { it.isNotEmpty() }?.let { fields["password"] = it }
                    totpRaw = login.optText("totp").takeIf { it.isNotEmpty() }
                    val uris = mutableListOf<String>()
                    login.optJSONArray("uris")?.let { arr ->
                        for (u in 0 until arr.length()) {
                            arr.optJSONObject(u)?.optText("uri")?.trim()?.takeIf { it.isNotEmpty() }?.let(uris::add)
                        }
                    }
                    uris.firstOrNull()?.let { fields["url"] = it }
                    uris.drop(1).forEachIndexed { idx, extra -> customFields += CustomField("KP2A_URL_${idx + 1}", extra) }

                    // Bitwarden FIDO2 passkey export
                    login.optJSONArray("fido2Credentials").objects().forEach { pk ->
                        val rpId = pk.optText("rpId").trim()
                        val credId = ImportPasskeys.bitwardenCredentialId(pk.optText("credentialId"))
                        val keyValue = pk.optText("keyValue").trim()
                        if (rpId.isNotEmpty() && credId != null && keyValue.isNotEmpty()) {
                            val pem = if (keyValue.startsWith("-----BEGIN")) keyValue else {
                                runCatching {
                                    val der = runCatching { Base64.getUrlDecoder().decode(keyValue.trimEnd('=')) }.getOrNull()
                                        ?: Base64.getDecoder().decode(keyValue)
                                    "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) + "\n-----END PRIVATE KEY-----"
                                }.getOrNull()
                            }
                            if (pem != null) {
                                passkeys += Passkey(
                                    rpId = rpId.lowercase(),
                                    username = pk.optText("userName").ifBlank { fields["username"].orEmpty() },
                                    credentialId = credId,
                                    userHandle = ImportPasskeys.base64Url(pk.optText("userHandle")).orEmpty(),
                                    privateKeyPem = pem,
                                )
                            }
                        }
                    }
                }
                ItemType.LOGIN
            }
            2 -> ItemType.NOTE
            3 -> {
                val card = obj.optJSONObject("card")
                if (card != null) {
                    card.optText("cardholderName").takeIf { it.isNotEmpty() }?.let { fields["cardholder"] = it }
                    card.optText("number").takeIf { it.isNotEmpty() }?.let { fields["number"] = it }
                    card.optText("brand").takeIf { it.isNotEmpty() }?.let { fields["brand"] = it }
                    card.optText("code").takeIf { it.isNotEmpty() }?.let { fields["cvv"] = it }
                    val month = card.optText("expMonth").padStart(2, '0')
                    val year = card.optText("expYear").takeLast(2)
                    if (month.any { it != '0' } && year.isNotEmpty()) fields["expiry"] = "$month/$year"
                }
                ItemType.CARD
            }
            4 -> {
                val id = obj.optJSONObject("identity")
                if (id != null) {
                    val fullName = listOf(id.optText("firstName"), id.optText("middleName"), id.optText("lastName"))
                        .filter { it.isNotBlank() }.joinToString(" ")
                    if (fullName.isNotEmpty()) fields["fullName"] = fullName
                    id.optText("email").takeIf { it.isNotEmpty() }?.let { fields["email"] = it }
                    id.optText("phone").takeIf { it.isNotEmpty() }?.let { fields["phone"] = it }
                    id.optText("company").takeIf { it.isNotEmpty() }?.let { fields["company"] = it }
                    id.optText("passportNumber").takeIf { it.isNotEmpty() }?.let { fields["passport"] = it }
                    id.optText("ssn").takeIf { it.isNotEmpty() }?.let { fields["ssn"] = it }
                    val addr = listOf(
                        id.optText("address1"), id.optText("address2"), id.optText("address3"),
                        listOf(id.optText("city"), id.optText("state"), id.optText("postalCode")).filter { it.isNotBlank() }.joinToString(" "),
                        id.optText("country"),
                    ).filter { it.isNotBlank() }.joinToString("\n")
                    if (addr.isNotEmpty()) fields["address"] = addr
                    id.optText("licenseNumber").takeIf { it.isNotEmpty() }?.let { customFields += CustomField("License Number", it, secret = true) }
                }
                ItemType.IDENTITY
            }
            5 -> {
                val ssh = obj.optJSONObject("sshKey")
                if (ssh != null) {
                    ssh.optText("privateKey").takeIf { it.isNotEmpty() }?.let { fields["privateKey"] = it }
                    ssh.optText("publicKey").takeIf { it.isNotEmpty() }?.let { customFields += CustomField("Public Key", it) }
                }
                ItemType.SERVER
            }
            else -> ItemType.NOTE
        }

        val totp = parseTotp(totpRaw)
        if (totpRaw != null && totp == null) {
            customFields += CustomField("TOTP", totpRaw, secret = true)
        }

        val item = VaultItem(
            type = itemType,
            title = title.ifBlank { fields["username"] ?: "Imported" },
            folderId = folderId,
            favorite = favorite,
            fields = fields,
            customFields = customFields,
            totpSecret = totp?.secretBase32,
            totpDigits = totp?.digits ?: 6,
            totpPeriod = totp?.periodSeconds ?: 30,
            totpAlgorithm = totp?.algorithm ?: "SHA1",
            totpSteam = totp?.steam == true,
            totpCounter = totp?.counter,
            notes = notes,
            createdAt = nowMillis,
            updatedAt = nowMillis,
            passwordUpdatedAt = nowMillis,
        )
        return ImportPasskeys.attach(item, passkeys, nowMillis)
    }

    private fun utf8(chars: CharArray): ByteArray {
        val buf = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(chars))
        val out = ByteArray(buf.remaining())
        buf.get(out)
        if (buf.hasArray()) buf.array().fill(0)
        return out
    }
}
