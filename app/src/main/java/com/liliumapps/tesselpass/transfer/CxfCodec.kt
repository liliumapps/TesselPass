package com.liliumapps.tesselpass.transfer

import org.json.JSONArray
import org.json.JSONObject
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.UUID

/**
 * The FIDO Credential Exchange Format (CXF 1.0) for moving logins between password managers on
 * one phone (Android's credential transfer). Plain Kotlin over `org.json`, so it's unit-tested.
 *
 * Tessel Pass ⇄ CXF:
 * - username/password → `basic-auth`; one-time code → `totp`; notes → `note`
 * - Wi-Fi → `wifi`; payment card → `credit-card`; a PKCS#8 private key → `ssh-key`
 * - other fields (and custom fields) → `custom-fields`
 * - websites and linked apps (with signing certificates) → the item's `scope`
 * - folders → collections
 * - passkeys (import only for now) → KeePassXC's `KPEX_PASSKEY_*` fields, so Tessel Pass
 *   ([com.liliumapps.tesselpass.credentials.Passkeys]) and KeePassXC on a computer sign in with them.
 */
object CxfCodec {

    val SUPPORTED_TYPES = setOf(BASIC_AUTH, TOTP, NOTE, WIFI, CREDIT_CARD, SSH_KEY, CUSTOM_FIELDS, PASSKEY)

    // ---- Export ------------------------------------------------------------------------

    /** What an export contains, before it's sent. */
    data class ExportPlan(val json: String, val itemCount: Int)

    fun export(
        items: List<VaultItem>,
        folders: List<Folder>,
        vaultId: String,
        vaultName: String,
        requestedTypes: Set<String> = SUPPORTED_TYPES,
        nowSeconds: Long,
    ): ExportPlan {
        val types = requestedTypes
        val exported = JSONArray()
        val exportedIds = mutableSetOf<String>()
        items.filter { !it.deleted }.forEach { item ->
            val credentials = credentialsFor(item, types)
            if (credentials.length() == 0) return@forEach
            val id = itemId(item.id)
            exportedIds += item.id
            exported.put(
                JSONObject()
                    .put("id", id)
                    .put("creationAt", item.createdAt / 1000)
                    .put("modifiedAt", item.updatedAt / 1000)
                    .put("title", item.title.ifBlank { "Untitled" })
                    .apply { if (item.favorite) put("favorite", true) }
                    .apply { scopeFor(item)?.let { put("scope", it) } }
                    .put("credentials", credentials)
                    .apply { if (item.tags.isNotEmpty()) put("tags", JSONArray(item.tags)) },
            )
        }
        val collections = JSONArray()
        folders.forEach { folder ->
            val linked = JSONArray()
            items.filter { it.folderId == folder.id && it.id in exportedIds }.forEach { linked.put(JSONObject().put("item", itemId(it.id))) }
            if (linked.length() > 0) collections.put(JSONObject().put("id", itemId(folder.id)).put("title", folder.name).put("items", linked))
        }
        val account = JSONObject()
            .put("id", b64(sha256(vaultId.toByteArray()).copyOf(16)))
            .put("username", "")
            .put("email", "")
            .put("fullName", vaultName)
            .put("collections", collections)
            .put("items", exported)
        val header = JSONObject()
            .put("version", JSONObject().put("major", 1).put("minor", 0))
            .put("exporterRpId", EXPORTER_RP_ID)
            .put("exporterDisplayName", "Tessel Pass")
            .put("timestamp", nowSeconds)
            .put("accounts", JSONArray().put(account))
        return ExportPlan(header.toString(), exported.length())
    }

    /** Count how many non-deleted items have at least one credential in [requestedTypes]. */
    fun countExportable(items: List<VaultItem>, requestedTypes: Set<String>): Int {
        if (requestedTypes.isEmpty()) return 0
        return items.count { !it.deleted && hasExportableCredential(it, requestedTypes) }
    }

    private fun hasExportableCredential(item: VaultItem, types: Set<String>): Boolean {
        val f = item.fields
        val used = mutableSetOf<String>()
        when (item.type) {
            ItemType.WIFI -> if (WIFI in types) return true
            ItemType.CARD -> if (CREDIT_CARD in types) return true
            else -> {}
        }
        if (item.type != ItemType.WIFI && BASIC_AUTH in types && (!f["username"].isNullOrEmpty() || !f["password"].isNullOrEmpty())) return true
        if (TOTP in types && !item.totpSecret.isNullOrBlank()) return true
        if (SSH_KEY in types && item.type == ItemType.SERVER && sshKey(f["privateKey"]) != null) return true
        if (NOTE in types && item.notes.isNotBlank()) return true
        if (CUSTOM_FIELDS in types) {
            if (item.type == ItemType.WIFI && WIFI in types) used += setOf("ssid", "password", "security")
            if (item.type == ItemType.CARD && CREDIT_CARD in types) used += setOf("number", "cardholder", "brand", "cvv", "pin", "expiry")
            if (item.type != ItemType.WIFI && BASIC_AUTH in types) used += setOf("username", "password")
            if (SSH_KEY in types && item.type == ItemType.SERVER && sshKey(f["privateKey"]) != null) used += "privateKey"
            val hasSchemaExtra = item.type.schema.any { spec ->
                spec.key !in used && spec.key != "url" && spec.key != "appId" && !f[spec.key].isNullOrBlank()
            }
            if (hasSchemaExtra) return true
            val hasCustomExtra = item.customFields.any {
                it.value.isNotBlank() && !VaultItem.EXTRA_URL_FIELD.matches(it.label) && it.label != AppLinks.SIGNATURE_FIELD && !it.label.startsWith(PASSKEY_PREFIX)
            }
            if (hasCustomExtra) return true
        }
        return false
    }

    private fun credentialsFor(item: VaultItem, types: Set<String>): JSONArray {
        val out = JSONArray()
        val f = item.fields
        val used = mutableSetOf<String>()
        fun want(type: String) = type in types

        when (item.type) {
            ItemType.WIFI -> if (want(WIFI)) {
                out.put(
                    JSONObject().put("type", WIFI)
                        .apply { f["ssid"]?.takeIf { it.isNotBlank() }?.let { put("ssid", field("string", it)) } }
                        .apply { f["password"]?.takeIf { it.isNotEmpty() }?.let { put("passphrase", field("concealed-string", it)) } }
                        .apply { wifiSecurity(f["security"])?.let { put("networkSecurityType", field("wifi-network-security-type", it)) } },
                )
                used += setOf("ssid", "password", "security")
            }
            ItemType.CARD -> if (want(CREDIT_CARD)) {
                out.put(
                    JSONObject().put("type", CREDIT_CARD)
                        .apply { f["number"]?.takeIf { it.isNotBlank() }?.let { put("number", field("concealed-string", it.filter(Char::isDigit))) } }
                        .apply { f["cardholder"]?.takeIf { it.isNotBlank() }?.let { put("fullName", field("string", it)) } }
                        .apply { f["brand"]?.takeIf { it.isNotBlank() }?.let { put("cardType", field("string", it)) } }
                        .apply { f["cvv"]?.takeIf { it.isNotBlank() }?.let { put("verificationNumber", field("concealed-string", it)) } }
                        .apply { f["pin"]?.takeIf { it.isNotBlank() }?.let { put("pin", field("concealed-string", it)) } }
                        .apply { yearMonth(f["expiry"])?.let { put("expiryDate", field("year-month", it)) } },
                )
                used += setOf("number", "cardholder", "brand", "cvv", "pin", "expiry")
            }
            else -> {}
        }
        // Username and password, for every type that has them (logins, servers, databases…).
        if (item.type != ItemType.WIFI && want(BASIC_AUTH) && (!f["username"].isNullOrEmpty() || !f["password"].isNullOrEmpty())) {
            out.put(
                JSONObject().put("type", BASIC_AUTH)
                    .apply { f["username"]?.takeIf { it.isNotEmpty() }?.let { put("username", field("string", it)) } }
                    .apply { f["password"]?.takeIf { it.isNotEmpty() }?.let { put("password", field("concealed-string", it)) } },
            )
            used += setOf("username", "password")
        }
        val secret = item.totpSecret
        if (want(TOTP) && !secret.isNullOrBlank()) {
            out.put(
                JSONObject().put("type", TOTP)
                    .put("secret", secret.uppercase().filterNot(Char::isWhitespace))
                    .put("period", item.totpPeriod)
                    .put("digits", item.totpDigits)
                    .put("algorithm", item.totpAlgorithm.lowercase())
                    .apply { f["username"]?.takeIf { it.isNotBlank() }?.let { put("username", it) } }
                    .put("issuer", item.title),
            )
        }
        if (want(SSH_KEY) && item.type == ItemType.SERVER) {
            sshKey(f["privateKey"])?.let { (keyType, der) ->
                out.put(JSONObject().put("type", SSH_KEY).put("keyType", keyType).put("privateKey", b64(der)).put("keyComment", item.title))
                used += "privateKey"
            }
        }
        if (want(NOTE) && item.notes.isNotBlank()) {
            out.put(JSONObject().put("type", NOTE).put("content", field("string", item.notes)))
        }
        if (want(CUSTOM_FIELDS)) {
            val extra = JSONArray()
            item.type.schema.filter { it.key !in used && it.key != "url" && it.key != "appId" }.forEach { spec ->
                f[spec.key]?.takeIf { it.isNotBlank() }?.let { extra.put(field(if (spec.isSecret) "concealed-string" else "string", it, spec.label)) }
            }
            item.customFields
                .filter { it.value.isNotBlank() && !VaultItem.EXTRA_URL_FIELD.matches(it.label) && it.label != AppLinks.SIGNATURE_FIELD && !it.label.startsWith(PASSKEY_PREFIX) }
                .forEach { extra.put(field(if (it.secret) "concealed-string" else "string", it.value, it.label)) }
            if (extra.length() > 0) out.put(JSONObject().put("type", CUSTOM_FIELDS).put("fields", extra))
        }
        return out
    }

    private fun scopeFor(item: VaultItem): JSONObject? {
        val urls = item.allUrls.filterNot { it.startsWith(VaultItem.ANDROID_APP_SCHEME, ignoreCase = true) }
        val apps = AppLinks.appIds(item).map { pkg ->
            JSONObject().put("bundleId", pkg).apply {
                AppLinks.recordedSignature(item, pkg)?.let { hex ->
                    hexToBytes(hex)?.let { put("certificate", JSONObject().put("fingerprint", b64(it)).put("hashAlg", "sha256")) }
                }
            }
        }
        if (urls.isEmpty() && apps.isEmpty()) return null
        return JSONObject().put("urls", JSONArray(urls)).put("androidApps", JSONArray(apps))
    }

    // ---- Import ------------------------------------------------------------------------

    data class ImportResult(val items: List<VaultItem>, val folders: List<Folder>, val skipped: Int)

    /**
     * Items (and folders) from a CXF payload. Unknown credential types are skipped, not failed.
     * Ids are unique in the result: a repeated id gets a fresh one rather than dropping either
     * item, since which copy is newer can't be trusted to decide what the person wants kept.
     */
    fun import(json: String, nowMillis: Long): ImportResult {
        val root = JSONObject(json)
        val items = mutableListOf<VaultItem>()
        val folders = mutableListOf<Folder>()
        var skipped = 0
        val ids = mutableSetOf<String>()
        val accounts = root.optJSONArray("accounts") ?: JSONArray()
        for (a in 0 until accounts.length()) {
            val account = accounts.getJSONObject(a)
            // Collections become folders; remember which folder each item belongs to.
            val folderOf = mutableMapOf<String, String>()
            account.optJSONArray("collections")?.let { collections ->
                for (c in 0 until collections.length()) {
                    val collection = collections.getJSONObject(c)
                    val folder = Folder(name = collection.optString("title").ifBlank { "Imported" }, sortOrder = folders.size)
                    folders += folder
                    collection.optJSONArray("items")?.let { linked ->
                        for (l in 0 until linked.length()) folderOf[linked.getJSONObject(l).optString("item")] = folder.id
                    }
                }
            }
            val accountItems = account.optJSONArray("items") ?: JSONArray()
            for (i in 0 until accountItems.length()) {
                val raw = accountItems.getJSONObject(i)
                val item = runCatching { itemFrom(raw, folderOf[raw.optString("id")], nowMillis) }.getOrNull()
                    // An id seen earlier in the batch gets a fresh one, so neither item overwrites the other.
                    ?.let { if (ids.add(it.id)) it else it.copy(id = UUID.randomUUID().toString().also(ids::add)) }
                if (item == null) skipped++ else items += item
            }
        }
        return ImportResult(items, folders.filter { f -> items.any { it.folderId == f.id } }, skipped)
    }

    private fun itemFrom(raw: JSONObject, folderId: String?, now: Long): VaultItem? {
        val credentials = raw.optJSONArray("credentials") ?: return null
        val fields = linkedMapOf<String, String>()
        val custom = mutableListOf<CustomField>()
        var notes = ""
        var type: ItemType? = null
        var totp: JSONObject? = null
        for (c in 0 until credentials.length()) {
            val cred = credentials.getJSONObject(c)
            when (cred.optString("type")) {
                BASIC_AUTH -> {
                    if (type == null) type = ItemType.LOGIN
                    cred.value("username")?.let { fields["username"] = it }
                    cred.value("password")?.let { fields["password"] = it }
                }
                TOTP -> {
                    val algorithm = cred.optString("algorithm", "sha1").lowercase()
                    // Unknown algorithms must be ignored (CXF 1.0).
                    if (algorithm in setOf("sha1", "sha256", "sha512")) totp = cred
                    if (type == null) type = ItemType.LOGIN
                }
                NOTE -> {
                    notes = listOf(notes, cred.value("content").orEmpty()).filter { it.isNotBlank() }.joinToString("\n\n")
                    if (type == null) type = ItemType.NOTE
                }
                WIFI -> {
                    type = ItemType.WIFI
                    cred.value("ssid")?.let { fields["ssid"] = it }
                    cred.value("passphrase")?.let { fields["password"] = it }
                    cred.value("networkSecurityType")?.let { fields["security"] = wifiLabel(it) }
                }
                CREDIT_CARD -> {
                    type = ItemType.CARD
                    cred.value("number")?.let { fields["number"] = it.chunked(4).joinToString(" ") }
                    cred.value("fullName")?.let { fields["cardholder"] = it }
                    cred.value("cardType")?.let { fields["brand"] = it }
                    cred.value("verificationNumber")?.let { fields["cvv"] = it }
                    cred.value("pin")?.let { fields["pin"] = it }
                    cred.value("expiryDate")?.let { ym -> fields["expiry"] = fromYearMonth(ym) }
                }
                SSH_KEY -> {
                    type = ItemType.SERVER
                    val der = unb64(cred.optString("privateKey")) ?: continue
                    fields["privateKey"] = pem("PRIVATE KEY", der)
                    cred.optString("keyType").takeIf { it.isNotBlank() }?.let { custom += CustomField("SSH key type", it) }
                }
                PASSKEY -> {
                    if (type == null) type = ItemType.LOGIN
                    val key = unb64(cred.optString("key")) ?: continue
                    // KeePassXC's passkey attributes (it signs in with these on a computer).
                    custom += CustomField("KPEX_PASSKEY_USERNAME", cred.optString("username"))
                    custom += CustomField("KPEX_PASSKEY_CREDENTIAL_ID", cred.optString("credentialId").trimEnd('='), secret = true)
                    custom += CustomField("KPEX_PASSKEY_PRIVATE_KEY_PEM", pem("PRIVATE KEY", key), secret = true)
                    custom += CustomField("KPEX_PASSKEY_RELYING_PARTY", cred.optString("rpId"))
                    custom += CustomField("KPEX_PASSKEY_USER_HANDLE", cred.optString("userHandle").trimEnd('='), secret = true)
                    custom += CustomField("KPEX_PASSKEY_FLAG_BE", "1")
                    custom += CustomField("KPEX_PASSKEY_FLAG_BS", "1")
                    if (fields["username"].isNullOrEmpty()) cred.optString("username").takeIf { it.isNotBlank() }?.let { fields["username"] = it }
                }
                CUSTOM_FIELDS -> cred.optJSONArray("fields")?.let { list ->
                    for (k in 0 until list.length()) {
                        val field = list.getJSONObject(k)
                        val value = field.optString("value").takeIf { it.isNotBlank() } ?: continue
                        custom += CustomField(field.optString("label").ifBlank { "Field" }, value, secret = field.optString("fieldType") == "concealed-string")
                    }
                }
                else -> {} // Types Tessel Pass has no place for (addresses, documents, files…).
            }
        }
        val itemType = type ?: if (custom.isNotEmpty()) ItemType.NOTE else return null

        // Websites and apps the login belongs to.
        val scope = raw.optJSONObject("scope")
        val urls = scope?.optJSONArray("urls")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty().filter { it.isNotBlank() }
        if (itemType == ItemType.LOGIN) urls.firstOrNull()?.let { fields["url"] = it }
        urls.drop(if (itemType == ItemType.LOGIN) 1 else 0).forEachIndexed { index, url -> custom += CustomField("KP2A_URL_${index + 1}", url) }

        var item = VaultItem(
            id = uuidFrom(raw.optString("id")) ?: UUID.randomUUID().toString(),
            type = itemType,
            title = raw.optString("title").ifBlank { fields["username"] ?: "Imported" },
            folderId = folderId,
            favorite = raw.optBoolean("favorite", false),
            fields = fields,
            customFields = custom,
            totpSecret = totp?.optString("secret")?.uppercase()?.filterNot(Char::isWhitespace)?.takeIf { it.isNotBlank() },
            totpDigits = totp?.optInt("digits", 6) ?: 6,
            totpPeriod = totp?.optInt("period", 30) ?: 30,
            totpAlgorithm = totp?.optString("algorithm", "sha1")?.uppercase() ?: "SHA1",
            tags = raw.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
            notes = notes,
            createdAt = raw.optLong("creationAt", now / 1000) * 1000,
            updatedAt = raw.optLong("modifiedAt", now / 1000) * 1000,
        )
        scope?.optJSONArray("androidApps")?.let { apps ->
            for (k in 0 until apps.length()) {
                val app = apps.getJSONObject(k)
                val pkg = app.optString("bundleId").takeIf(com.liliumapps.tesselpass.autofill.AutofillMatcher::isValidPackageId) ?: continue
                val cert = app.optJSONObject("certificate")
                    ?.takeIf { it.optString("hashAlg").equals("sha256", ignoreCase = true) }
                    ?.let { unb64(it.optString("fingerprint")) }
                    ?.joinToString("") { "%02x".format(it) }
                item = AppLinks.withApp(item, pkg, cert, item.updatedAt)
            }
        }
        return item
    }

    // ---- Encoding helpers ----------------------------------------------------------------

    private fun field(type: String, value: String, label: String? = null): JSONObject =
        JSONObject().put("fieldType", type).put("value", value).apply { if (label != null) put("label", label) }

    private fun JSONObject.value(name: String): String? = optJSONObject(name)?.optString("value")?.takeIf { it.isNotEmpty() }

    private fun b64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private fun unb64(value: String?): ByteArray? = runCatching { Base64.getUrlDecoder().decode(value?.trim()?.trimEnd('=').orEmpty()) }.getOrNull()?.takeIf { it.isNotEmpty() }

    /** A Tessel Pass id (a UUID) as CXF's 16 raw bytes. */
    private fun itemId(id: String): String = runCatching {
        val uuid = UUID.fromString(id)
        b64(ByteBuffer.allocate(16).putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits).array())
    }.getOrElse { b64(sha256(id.toByteArray()).copyOf(16)) }

    /** CXF's 16 raw id bytes as a UUID; null (so a random one is used) for the zero UUID, which KDBX reserves. */
    private fun uuidFrom(b64id: String): String? {
        val bytes = unb64(b64id)?.takeIf { it.size == 16 } ?: return null
        val buffer = ByteBuffer.wrap(bytes)
        return UUID(buffer.long, buffer.long).takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }?.toString()
    }

    private fun sha256(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun hexToBytes(hex: String): ByteArray? =
        hex.takeIf { it.length % 2 == 0 && it.all { c -> c.isDigit() || c.lowercaseChar() in 'a'..'f' } }?.chunked(2)?.map { it.toInt(16).toByte() }?.toByteArray()

    private fun pem(label: String, der: ByteArray): String =
        "-----BEGIN $label-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) + "\n-----END $label-----"

    /** A PKCS#8 PEM key and its SSH key type; null for other formats (OpenSSH keys stay a field). */
    private fun sshKey(text: String?): Pair<String, ByteArray>? {
        val pem = text?.trim() ?: return null
        if (!pem.startsWith("-----BEGIN PRIVATE KEY-----")) return null
        val der = runCatching { Base64.getMimeDecoder().decode(pem.removePrefix("-----BEGIN PRIVATE KEY-----").substringBefore("-----END")) }.getOrNull() ?: return null
        val keyType = listOf("Ed25519" to "ssh-ed25519", "RSA" to "ssh-rsa", "EC" to "ecdsa-sha2-nistp256").firstOrNull { (algorithm, _) ->
            runCatching { KeyFactory.getInstance(algorithm).generatePrivate(PKCS8EncodedKeySpec(der)) }.isSuccess
        }?.second ?: return null
        return keyType to der
    }

    private fun yearMonth(expiry: String?): String? {
        val m = Regex("""^\s*(\d{1,2})\s*/\s*(\d{2}|\d{4})\s*$""").find(expiry ?: return null) ?: return null
        val month = m.groupValues[1].toInt().takeIf { it in 1..12 } ?: return null
        val year = m.groupValues[2].let { if (it.length == 2) "20$it" else it }
        return "%s-%02d".format(year, month)
    }

    private fun fromYearMonth(value: String): String {
        val m = Regex("""^(\d{4})-(\d{2})""").find(value) ?: return value
        return "${m.groupValues[2]}/${m.groupValues[1].takeLast(2)}"
    }

    private fun wifiSecurity(label: String?): String? {
        val l = label?.lowercase()?.replace(" ", "") ?: return null
        return when {
            "wpa3" in l -> "wpa3-personal"
            "wpa2" in l -> "wpa2-personal"
            "wpa" in l -> "wpa-personal"
            "wep" in l -> "wep"
            "none" in l || "open" in l -> "unsecured"
            else -> null
        }
    }

    private fun wifiLabel(type: String): String = when (type) {
        "wpa3-personal" -> "WPA3"
        "wpa2-personal" -> "WPA2"
        "wpa-personal" -> "WPA"
        "wep" -> "WEP"
        "unsecured" -> "None"
        else -> type
    }

    const val BASIC_AUTH = "basic-auth"
    const val TOTP = "totp"
    const val NOTE = "note"
    const val WIFI = "wifi"
    const val CREDIT_CARD = "credit-card"
    const val SSH_KEY = "ssh-key"
    const val CUSTOM_FIELDS = "custom-fields"
    const val PASSKEY = "passkey"
    private const val PASSKEY_PREFIX = "KPEX_PASSKEY_"

    /** Identifies Tessel Pass as the exporter (a domain-style ID, as CXF expects). */
    const val EXPORTER_RP_ID = "tesselpass.liliumapps.com"
}
