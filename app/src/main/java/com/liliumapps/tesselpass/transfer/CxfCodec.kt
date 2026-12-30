package com.liliumapps.tesselpass.transfer

import org.json.JSONArray
import org.json.JSONObject
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.credentials.WebAuthn
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.interfaces.ECPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Locale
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
 * - passkeys ⇄ KeePassXC's `KPEX_PASSKEY_*` fields, so Tessel Pass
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
        val byFolder = items.filter { !it.deleted && it.id in exportedIds }.groupBy { it.folderId }
        val collections = JSONArray()
        folders.forEach { folder ->
            val folderItems = byFolder[folder.id].orEmpty()
            if (folderItems.isNotEmpty()) {
                val linked = JSONArray()
                folderItems.forEach { linked.put(JSONObject().put("item", itemId(it.id))) }
                collections.put(JSONObject().put("id", itemId(folder.id)).put("title", folder.name).put("items", linked))
            }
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
        if (TOTP in types && !item.totpSecret.isNullOrBlank() && !item.totpSteam && !item.isHotp) return true
        if (PASSKEY in types && passkeyCredential(item) != null) return true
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
                it.value.isNotBlank() && !VaultItem.EXTRA_URL_FIELD.matches(it.label) && !AppLinks.isAppLinkField(it.label) && !Passkeys.isPasskeyField(it.label)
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
        // CXF 1.0 TOTP has no Steam Guard or HOTP counter field; exporting either as TOTP would produce wrong codes.
        if (want(TOTP) && !secret.isNullOrBlank() && !item.totpSteam && !item.isHotp) {
            out.put(
                JSONObject().put("type", TOTP)
                    .put("secret", secret.uppercase(Locale.ROOT).filterNot(Char::isWhitespace))
                    .put("period", item.totpPeriod)
                    .put("digits", item.totpDigits)
                    .put("algorithm", item.totpAlgorithm.lowercase(Locale.ROOT))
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
        if (want(PASSKEY)) {
            passkeyCredential(item)?.let(out::put)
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
                .filter { it.value.isNotBlank() && !VaultItem.EXTRA_URL_FIELD.matches(it.label) && !AppLinks.isAppLinkField(it.label) && !Passkeys.isPasskeyField(it.label) }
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
        if (json.length > MAX_IMPORT_BYTES) throw IllegalArgumentException("CXF export too large")
        val root = JSONObject(json)
        val items = mutableListOf<VaultItem>()
        val folders = mutableListOf<Folder>()
        var skipped = 0
        var processed = 0
        val ids = mutableSetOf<String>()
        val accounts = root.optJSONArray("accounts") ?: JSONArray()
        for (a in 0 until accounts.length()) {
            val account = accounts.optJSONObject(a) ?: continue
            // Collections become folders; remember which folder each item belongs to.
            val folderOf = mutableMapOf<String, String>()
            account.optJSONArray("collections")?.let { collections ->
                for (c in 0 until collections.length()) {
                    val collection = collections.optJSONObject(c) ?: continue
                    val folder = Folder(name = collection.optText("title").ifBlank { "Imported" }, sortOrder = folders.size)
                    folders += folder
                    collection.optJSONArray("items")?.let { linked ->
                        for (l in 0 until linked.length()) {
                            val itemRef = linked.optJSONObject(l)?.optText("item")?.takeIf { it.isNotEmpty() } ?: continue
                            folderOf[itemRef] = folder.id
                        }
                    }
                }
            }
            val accountItems = account.optJSONArray("items") ?: JSONArray()
            for (i in 0 until accountItems.length()) {
                if (++processed > MAX_IMPORT_ITEMS) throw IllegalArgumentException("Too many items in CXF export")
                val raw = accountItems.optJSONObject(i)
                if (raw == null) {
                    skipped++
                    continue
                }
                val rawId = raw.optText("id").takeIf { it.isNotEmpty() }
                val item = runCatching { itemFrom(raw, rawId?.let(folderOf::get), nowMillis) }.getOrNull()
                    // An id seen earlier in the batch gets a fresh one, so neither item overwrites the other.
                    ?.let { if (ids.add(it.id)) it else it.copy(id = UUID.randomUUID().toString().also(ids::add)) }
                if (item == null) skipped++ else items += item
            }
        }
        val usedFolderIds = items.mapNotNullTo(mutableSetOf()) { it.folderId }
        return ImportResult(items, folders.filter { it.id in usedFolderIds }, skipped)
    }

    private fun itemFrom(raw: JSONObject, folderId: String?, now: Long): VaultItem? {
        val credentials = raw.optJSONArray("credentials") ?: return null
        val fields = linkedMapOf<String, String>()
        val custom = mutableListOf<CustomField>()
        var notes = ""
        var type: ItemType? = null
        var totp: JSONObject? = null
        var hasPasskey = false
        for (c in 0 until credentials.length()) {
            val cred = credentials.optJSONObject(c) ?: continue
            when (cred.optText("type")) {
                BASIC_AUTH -> {
                    if (type == null) type = ItemType.LOGIN
                    cred.value("username")?.let { fields["username"] = it }
                    cred.value("password")?.let { fields["password"] = it }
                }
                TOTP -> {
                    val algorithm = (cred.optStringOrNull("algorithm") ?: "sha1").lowercase(Locale.ROOT)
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
                    cred.value("number")?.let { rawNum ->
                        val compact = rawNum.filter { !it.isWhitespace() && it != '-' }
                        fields["number"] = compact.chunked(4).joinToString(" ")
                    }
                    cred.value("fullName")?.let { fields["cardholder"] = it }
                    cred.value("cardType")?.let { fields["brand"] = it }
                    cred.value("verificationNumber")?.let { fields["cvv"] = it }
                    cred.value("pin")?.let { fields["pin"] = it }
                    cred.value("expiryDate")?.let { ym -> fields["expiry"] = fromYearMonth(ym) }
                }
                SSH_KEY -> {
                    type = ItemType.SERVER
                    val der = unb64(cred.optText("privateKey")) ?: continue
                    fields["privateKey"] = pem("PRIVATE KEY", der)
                    cred.optText("keyType").takeIf { it.isNotBlank() }?.let { custom += CustomField("SSH key type", it) }
                }
                PASSKEY -> {
                    val key = unb64(cred.optText("key")) ?: continue
                    val credId = cred.optText("credentialId").trim().trimEnd('=')
                    val rpId = cred.optText("rpId").trim()
                    if (credId.isEmpty() || rpId.isEmpty()) continue
                    if (type == null) type = ItemType.LOGIN
                    // FIDO CXF 1.0 uses camelCase "userName"; accept lowercase "username" for compatibility.
                    val userName = cred.optStringOrNull("userName") ?: cred.optText("username")
                    // KeePassXC's passkey attributes (it signs in with these on a computer).
                    custom += CustomField(Passkeys.USERNAME, userName)
                    custom += CustomField(Passkeys.CREDENTIAL_ID, credId, secret = true)
                    custom += CustomField(Passkeys.PRIVATE_KEY_PEM, pem("PRIVATE KEY", key), secret = true)
                    custom += CustomField(Passkeys.RELYING_PARTY, rpId)
                    custom += CustomField(Passkeys.USER_HANDLE, cred.optText("userHandle").trim().trimEnd('='), secret = true)
                    custom += CustomField(Passkeys.FLAG_BE, "1")
                    custom += CustomField(Passkeys.FLAG_BS, "1")
                    hasPasskey = true
                    if (fields["username"].isNullOrEmpty() && userName.isNotBlank()) fields["username"] = userName
                }
                CUSTOM_FIELDS -> cred.optJSONArray("fields")?.let { list ->
                    for (k in 0 until list.length()) {
                        val field = list.optJSONObject(k) ?: continue
                        val value = field.optText("value").takeIf { it.isNotBlank() } ?: continue
                        custom += CustomField(field.optText("label").ifBlank { "Field" }, value, secret = field.optText("fieldType") == "concealed-string")
                    }
                }
                else -> {} // Types Tessel Pass has no place for (addresses, documents, files…).
            }
        }
        val itemType = type ?: if (custom.isNotEmpty()) ItemType.NOTE else return null

        // Preserve any multi-credential fields that aren't in itemType.schema so KdbxMapper doesn't drop them.
        val schemaKeys = itemType.schema.map { it.key }.toSet()
        val schemaFields = linkedMapOf<String, String>()
        for ((key, value) in fields) {
            if (key in schemaKeys) {
                schemaFields[key] = value
            } else if (value.isNotEmpty()) {
                val label = key.replaceFirstChar { it.uppercase(Locale.ROOT) }
                custom += CustomField(label, value, secret = key in SECRET_FIELD_KEYS)
            }
        }

        // Websites and apps the login belongs to.
        val scope = raw.optJSONObject("scope")
        val urls = scope?.optJSONArray("urls")?.let { a -> (0 until a.length()).mapNotNull { a.optText(it) } }.orEmpty().filter { it.isNotBlank() }
        if (itemType == ItemType.LOGIN) urls.firstOrNull()?.let { schemaFields["url"] = it }
        urls.drop(if (itemType == ItemType.LOGIN) 1 else 0).forEachIndexed { index, url -> custom += CustomField("KP2A_URL_${index + 1}", url) }

        val rawTags = raw.optJSONArray("tags")?.let { a -> (0 until a.length()).mapNotNull { a.optText(it) } }.orEmpty().filter { it.isNotBlank() }
        val tags = if (hasPasskey && rawTags.none { it.equals(Passkeys.TAG, ignoreCase = true) }) {
            rawTags + Passkeys.TAG
        } else {
            rawTags
        }

        var item = VaultItem(
            id = uuidFrom(raw.optText("id")) ?: UUID.randomUUID().toString(),
            type = itemType,
            title = raw.optText("title").ifBlank { schemaFields["username"] ?: fields["username"] ?: "Imported" },
            folderId = folderId,
            favorite = raw.optBoolean("favorite", false),
            fields = schemaFields,
            customFields = custom,
            totpSecret = totp?.optText("secret")?.uppercase(Locale.ROOT)?.filterNot(Char::isWhitespace)?.takeIf { it.isNotBlank() },
            totpDigits = totp?.optInt("digits", 6) ?: 6,
            totpPeriod = totp?.optInt("period", 30) ?: 30,
            totpAlgorithm = (totp?.optStringOrNull("algorithm") ?: "sha1").uppercase(Locale.ROOT),
            tags = tags,
            notes = notes,
            createdAt = raw.optLong("creationAt", now / 1000) * 1000,
            updatedAt = raw.optLong("modifiedAt", now / 1000) * 1000,
        )
        scope?.optJSONArray("androidApps")?.let { apps ->
            for (k in 0 until apps.length()) {
                val app = apps.optJSONObject(k) ?: continue
                val pkg = app.optText("bundleId").takeIf(com.liliumapps.tesselpass.autofill.AutofillMatcher::isValidPackageId) ?: continue
                val cert = app.optJSONObject("certificate")
                    ?.takeIf { it.optText("hashAlg").equals("sha256", ignoreCase = true) }
                    ?.let { unb64(it.optText("fingerprint")) }
                    ?.joinToString("") { "%02x".format(it) }
                item = AppLinks.withApp(item, pkg, cert, item.updatedAt)
            }
        }
        return item
    }

    // ---- Encoding helpers ----------------------------------------------------------------

    private fun field(type: String, value: String, label: String? = null): JSONObject =
        JSONObject().put("fieldType", type).put("value", value).apply { if (label != null) put("label", label) }

    /** AOSP's org.json.JSONObject.optString returns literal "null" for JSON null; guard it explicitly. */
    private fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key)) null else optString(key)

    private fun JSONObject.optText(key: String): String = optStringOrNull(key).orEmpty()

    private fun JSONArray.optText(index: Int): String? = if (isNull(index)) null else optString(index)

    private fun JSONObject.value(name: String): String? = optJSONObject(name)?.optStringOrNull("value")?.takeIf { it.isNotEmpty() }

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

    /** True when [json] parses as a FIDO CXF 1.0 document (object with `version` and `accounts`). */
    fun isCxfDocument(json: String): Boolean = runCatching {
        if (json.length > MAX_IMPORT_BYTES) return false
        val root = JSONObject(json)
        root.optJSONObject("version") != null && root.optJSONArray("accounts") != null
    }.getOrDefault(false)

    /** Display name of the app that exported [json], if present. */
    fun exporterDisplayName(json: String): String? = runCatching {
        JSONObject(json).optStringOrNull("exporterDisplayName")?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun passkeyCredential(item: VaultItem): JSONObject? {
        val passkey = Passkeys.of(item) ?: return null
        if (passkey.hidden) return null
        val keyDer = pkcs8Der(passkey.privateKeyPem) ?: return null
        val credId = WebAuthn.b64decode(passkey.credentialId)?.takeIf { it.isNotEmpty() } ?: return null
        val userHandle = WebAuthn.b64decode(passkey.userHandle) ?: ByteArray(0)
        return JSONObject()
            .put("type", PASSKEY)
            .put("credentialId", b64(credId))
            .put("rpId", passkey.rpId)
            .put("userName", passkey.username)
            .put("userDisplayName", passkey.username)
            .put("userHandle", b64(userHandle))
            .put("key", b64(keyDer))
    }

    private fun pkcs8Der(pem: String?): ByteArray? {
        val clean = pem?.trim() ?: return null
        if (!clean.startsWith("-----BEGIN PRIVATE KEY-----")) return null
        val body = clean.removePrefix("-----BEGIN PRIVATE KEY-----").substringBefore("-----END")
        return runCatching { Base64.getMimeDecoder().decode(body) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** A PKCS#8 PEM key and its SSH key type; null for other formats (OpenSSH keys stay a field). */
    private fun sshKey(text: String?): Pair<String, ByteArray>? {
        val der = pkcs8Der(text) ?: return null
        if (runCatching { KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(der)) }.isSuccess || isEd25519Pkcs8(der)) {
            return "ssh-ed25519" to der
        }
        if (runCatching { KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der)) }.isSuccess) {
            return "ssh-rsa" to der
        }
        val ec = runCatching { KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(der)) as? ECPrivateKey }.getOrNull()
        if (ec != null) {
            val curve = when (ec.params?.curve?.field?.fieldSize) {
                256 -> "ecdsa-sha2-nistp256"
                384 -> "ecdsa-sha2-nistp384"
                521 -> "ecdsa-sha2-nistp521"
                else -> return null
            }
            return curve to der
        }
        return null
    }

    /** Fallback for Android API 30-32 where JCA lacks an "Ed25519" KeyFactory: match PKCS#8 OID 1.3.101.112. */
    private fun isEd25519Pkcs8(der: ByteArray): Boolean {
        if (der.size !in 40..128 || der[0] != 0x30.toByte()) return false
        for (i in 0..der.size - ED25519_ALG_ID.size) {
            if (ED25519_ALG_ID.indices.all { j -> der[i + j] == ED25519_ALG_ID[j] }) return true
        }
        return false
    }

    private fun yearMonth(expiry: String?): String? {
        val m = Regex("""^\s*(\d{1,2})\s*/\s*(\d{2}|\d{4})\s*$""").find(expiry ?: return null) ?: return null
        val month = m.groupValues[1].toInt().takeIf { it in 1..12 } ?: return null
        val year = m.groupValues[2].let { if (it.length == 2) "20$it" else it }
        return "%s-%02d".format(Locale.ROOT, year, month)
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
    const val MAX_IMPORT_BYTES = 32 * 1024 * 1024
    const val MAX_IMPORT_ITEMS = 25_000
    private val SECRET_FIELD_KEYS = setOf("password", "cvv", "pin", "privateKey")
    private val ED25519_ALG_ID = byteArrayOf(0x30, 0x05, 0x06, 0x03, 0x2B, 0x65, 0x70)

    /** Identifies Tessel Pass as the exporter (a domain-style ID, as CXF expects). */
    const val EXPORTER_RP_ID = "tesselpass.liliumapps.com"
}
