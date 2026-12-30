package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.Totp
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderCache
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderFor
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.optText
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.parseTotp
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset

/**
 * 1Password `.1pux` importer (ZIP archive containing `export.data` JSON and optional `files/`
 * attachments). Preserves item types, sections, TOTP, tags, folders (vaults), and attachments.
 */
object OnePasswordImport {

    private const val SOURCE = "1Password"
    private const val ARCHIVED_TAG = "Archived"

    /** Value types read by name; an empty one must not fall through to its raw number. */
    private val structuredTypes = setOf("monthYear", "date", "email", "address", "file", "totp", "sshKey")

    fun parse(zipEntries: Map<String, ByteArray>, nowMillis: Long): ParsedVaultImport {
        val rawData = zipEntries["export.data"] ?: throw ImportFormatException("Missing export.data in .1pux archive")
        val root = runCatching { JSONObject(PasswordFileImport.stripBom(rawData.toString(Charsets.UTF_8))) }.getOrNull()
            ?: throw ImportFormatException("Damaged export.data in .1pux archive")

        val filesByDocId = buildMap {
            for ((path, content) in zipEntries) {
                if (path.startsWith("files/")) {
                    val base = path.substringAfterLast('/')
                    val sep = base.indexOf("__")
                    if (sep > 0) put(base.substring(0, sep), base.substring(sep + 2) to content)
                }
            }
        }

        val folders = folderCache()
        val items = mutableListOf<VaultItem>()
        val attachments = mutableListOf<ImportedAttachment>()
        var missingAttachments = 0
        var skipped = 0

        val accounts = root.optJSONArray("accounts") ?: JSONArray()
        for (a in 0 until accounts.length()) {
            val vaults = accounts.optJSONObject(a)?.optJSONArray("vaults") ?: continue
            for (v in 0 until vaults.length()) {
                val vault = vaults.optJSONObject(v) ?: continue
                val vaultName = vault.optJSONObject("attrs")?.optText("name").orEmpty()
                val folderId = folders.folderFor(vaultName.takeIf { it.isNotBlank() && !it.equals("Private", ignoreCase = true) })
                val vaultItems = vault.optJSONArray("items") ?: continue
                for (i in 0 until vaultItems.length()) {
                    if (items.size >= PasswordFileImport.MAX_ITEMS) break
                    val raw = vaultItems.optJSONObject(i)
                    if (raw == null || raw.optText("state") == "trashed") { skipped++; continue }
                    val parsed = parseItem(raw, folderId, filesByDocId, nowMillis)
                    if (parsed == null) {
                        skipped++
                    } else {
                        items += parsed.first
                        attachments += parsed.second
                        missingAttachments += parsed.third
                    }
                }
            }
        }
        return ParsedVaultImport(
            sourceLabel = SOURCE,
            format = ImportFormat.ONE_PASSWORD_1PUX,
            items = items,
            folders = folders.values.toList(),
            attachments = attachments,
            skipped = skipped,
            missingAttachments = missingAttachments,
        )
    }

    private fun parseItem(
        raw: JSONObject,
        folderId: String?,
        filesByDocId: Map<String, Pair<String, ByteArray>>,
        nowMillis: Long,
    ): Triple<VaultItem, List<ImportedAttachment>, Int>? {
        val overview = raw.optJSONObject("overview") ?: return null
        val details = raw.optJSONObject("details") ?: JSONObject()
        val category = raw.optText("categoryUuid")
        val title = overview.optText("title").trim()
        val notes = details.optText("notesPlain")
        val favorite = raw.optInt("favIndex", 0) > 0
        val created = raw.optLong("createdAt", nowMillis / 1000) * 1000
        val updated = raw.optLong("updatedAt", nowMillis / 1000) * 1000
        val tags = overview.optJSONArray("tags")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }
        }.orEmpty()

        val urls = mutableListOf<String>()
        overview.optText("url").trim().takeIf { it.isNotEmpty() }?.let(urls::add)
        overview.optJSONArray("urls")?.let { arr ->
            for (u in 0 until arr.length()) {
                val uStr = arr.optJSONObject(u)?.optText("url")?.trim().orEmpty()
                if (uStr.isNotEmpty() && uStr !in urls) urls += uStr
            }
        }

        val fields = linkedMapOf<String, String>()
        val customFields = mutableListOf<CustomField>()
        var totp: Totp.Config? = null
        val itemAttachments = mutableListOf<Pair<String, ByteArray>>()
        var missing = 0
        fun attach(docId: String, fileName: String) {
            val bytes = filesByDocId[docId]?.second
            if (bytes != null) itemAttachments += fileName to bytes else missing++
        }

        // Standard loginFields (username / password)
        details.optJSONArray("loginFields")?.let { arr ->
            for (k in 0 until arr.length()) {
                val lf = arr.optJSONObject(k) ?: continue
                val value = lf.optText("value")
                if (value.isEmpty()) continue
                when (lf.optText("designation").lowercase()) {
                    "username" -> fields["username"] = value
                    "password" -> fields["password"] = value
                    else -> {
                        val name = lf.optText("name").ifBlank { lf.optText("id") }.ifBlank { "Field" }
                        val secret = lf.optText("fieldType").equals("P", ignoreCase = true)
                        customFields += CustomField(name, value, secret = secret)
                    }
                }
            }
        }
        // Single password item (category 005)
        details.optText("password").takeIf { it.isNotEmpty() && "password" !in fields }?.let { fields["password"] = it }

        val itemType = when (category) {
            "001", "005" -> ItemType.LOGIN
            "002" -> ItemType.CARD
            "003" -> ItemType.NOTE
            "004", "106" -> ItemType.IDENTITY
            "101" -> ItemType.BANK
            "102" -> ItemType.DATABASE
            "109" -> ItemType.WIFI
            "110", "114" -> ItemType.SERVER
            "112" -> ItemType.API_KEY
            else -> if (fields.containsKey("password") || fields.containsKey("username") || urls.isNotEmpty()) ItemType.LOGIN else ItemType.NOTE
        }

        // Sections (credit cards, identities, Wi-Fi, TOTP, SSH keys, custom fields, files)
        val rawMap = linkedMapOf<String, String>()
        details.optJSONArray("sections")?.let { sections ->
            for (s in 0 until sections.length()) {
                val sec = sections.optJSONObject(s) ?: continue
                val secFields = sec.optJSONArray("fields") ?: continue
                for (f in 0 until secFields.length()) {
                    val field = secFields.optJSONObject(f) ?: continue
                    val id = field.optText("id").lowercase()
                    val label = field.optText("title").ifBlank { id }.ifBlank { "Field" }
                    val valueObj = field.optJSONObject("value") ?: continue
                    val totpValue = valueObj.optString("totp", "").takeIf { it.isNotEmpty() && !valueObj.isNull("totp") }
                    if (totpValue != null) {
                        // An item generates one code; further secrets stay as hidden fields.
                        val config = if (totp == null) parseTotp(totpValue) else null
                        if (config != null) totp = config else customFields += CustomField(label, totpValue, secret = true)
                        continue
                    }
                    val fileObj = valueObj.optJSONObject("file")
                    if (fileObj != null) {
                        val docId = fileObj.optText("documentId")
                        val fileName = fileObj.optText("fileName").ifBlank { "attachment" }
                        attach(docId, fileName)
                        continue
                    }
                    val extracted = extractTypedValue(valueObj) ?: continue
                    val textVal = extracted.value
                    if (textVal.isBlank()) continue
                    rawMap[id] = textVal
                    if (!mapKnownSectionField(itemType, id, textVal, fields)) {
                        customFields += extracted.copy(label = label)
                    }
                }
            }
        }
        // Top-level document attachment (1Password Document category 006)
        details.optJSONObject("documentAttributes")?.let { doc ->
            val docId = doc.optText("documentId")
            val fileName = doc.optText("fileName").ifBlank { title.ifBlank { "document" } }
            attach(docId, fileName)
        }

        if (itemType == ItemType.IDENTITY && "fullName" !in fields) {
            val full = listOf(rawMap["firstname"], rawMap["initial"], rawMap["lastname"]).filterNotNull().filter { it.isNotBlank() }.joinToString(" ")
            if (full.isNotEmpty()) fields["fullName"] = full
        }
        if (itemType == ItemType.LOGIN) {
            urls.firstOrNull()?.let { fields["url"] = it }
            urls.drop(1).forEachIndexed { idx, extra -> customFields += CustomField("KP2A_URL_${idx + 1}", extra) }
        } else {
            urls.forEachIndexed { idx, extra -> customFields += CustomField("KP2A_URL_${idx + 1}", extra) }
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
            // Archived items come along, marked so they can be found (or deleted) together.
            tags = if (raw.optText("state") == "archived") tags + ARCHIVED_TAG else tags,
            notes = notes,
            createdAt = created,
            updatedAt = updated,
            passwordUpdatedAt = updated,
        )
        return Triple(item, itemAttachments.map { (name, bytes) -> ImportedAttachment(item.id, name, bytes) }, missing)
    }

    private fun extractTypedValue(valueObj: JSONObject): CustomField? {
        val secretKeys = listOf("concealed", "creditCardNumber", "sshKey")
        for (key in secretKeys) {
            if (!valueObj.isNull(key)) {
                if (key == "sshKey") {
                    val pk = valueObj.optJSONObject(key)?.optText("privateKey").orEmpty()
                    if (pk.isNotEmpty()) return CustomField("", pk, secret = true)
                } else {
                    val v = valueObj.optText(key)
                    if (v.isNotEmpty()) return CustomField("", v, secret = true)
                }
            }
        }
        // Newer exports write an email as {"email_address": …, "provider": …}.
        valueObj.optJSONObject("email")?.optText("email_address")?.takeIf { it.isNotEmpty() }?.let { return CustomField("", it, kind = FieldKind.EMAIL) }
        if (valueObj.opt("date") is Number) {
            val day = Instant.ofEpochSecond(valueObj.optLong("date")).atZone(ZoneOffset.UTC).toLocalDate()
            return CustomField("", day.toString(), kind = FieldKind.DATE)
        }
        if (!valueObj.isNull("monthYear")) {
            val my = valueObj.optInt("monthYear", 0)
            if (my > 100) {
                val year = (my / 100) % 100
                val month = my % 100
                return CustomField("", "%02d/%02d".format(java.util.Locale.ROOT, month, year))
            }
        }
        valueObj.optJSONObject("address")?.let { a ->
            val lines = listOf(a.optText("street"), a.optText("city"), a.optText("state"), a.optText("zip"), a.optText("country"))
                .filter { it.isNotBlank() }
            if (lines.isNotEmpty()) return CustomField("", lines.joinToString("\n"), kind = FieldKind.MULTILINE)
        }
        // string, url, phone, menu, gender, creditCardType… and any plain type added since.
        for (key in valueObj.keys()) {
            val value = valueObj.opt(key)
            if (key !in structuredTypes && (value is String || value is Number) && value.toString().isNotEmpty()) return CustomField("", value.toString())
        }
        return null
    }

    private fun mapKnownSectionField(type: ItemType, id: String, value: String, out: MutableMap<String, String>): Boolean = when (type) {
        ItemType.CARD -> when (id) {
            "ccnum" -> { out["number"] = value; true }
            "cardholder" -> { out["cardholder"] = value; true }
            "type" -> { out["brand"] = value; true }
            "expiry" -> { out["expiry"] = value; true }
            "cvv" -> { out["cvv"] = value; true }
            "pin" -> { out["pin"] = value; true }
            else -> false
        }
        ItemType.WIFI -> when (id) {
            "network_name" -> { out["ssid"] = value; true }
            "wireless_password" -> { out["password"] = value; true }
            "wireless_security" -> { out["security"] = value; true }
            else -> false
        }
        ItemType.IDENTITY -> when (id) {
            "email" -> { out["email"] = value; true }
            "defphone", "cellphone", "homephone" -> { out.putIfAbsent("phone", value); true }
            "address" -> { out["address"] = value; true }
            "company" -> { out["company"] = value; true }
            "number" -> { out["passport"] = value; true }
            else -> false
        }
        ItemType.BANK -> when (id) {
            "bankname" -> { out["bank"] = value; true }
            "owner" -> { out["holder"] = value; true }
            "accountno" -> { out["account"] = value; true }
            "routingno", "swift" -> { out.putIfAbsent("routing", value); true }
            "iban" -> { out["iban"] = value; true }
            "telephonepin" -> { out["pin"] = value; true }
            else -> false
        }
        ItemType.DATABASE -> when (id) {
            "database_type" -> { out["engine"] = value; true }
            "hostname" -> { out["host"] = value; true }
            "port" -> { out["port"] = value; true }
            "database" -> { out["database"] = value; true }
            "username" -> { out["username"] = value; true }
            "password" -> { out["password"] = value; true }
            else -> false
        }
        ItemType.SERVER -> when (id) {
            "url", "hostname" -> { out["host"] = value; true }
            "port" -> { out["port"] = value; true }
            "username" -> { out["username"] = value; true }
            "password" -> { out["password"] = value; true }
            "private_key" -> { out["privateKey"] = value; true }
            else -> false
        }
        ItemType.API_KEY -> when (id) {
            "hostname", "url" -> { out["endpoint"] = value; true }
            "credential" -> { out["key"] = value; true }
            "username" -> { out["service"] = value; true }
            else -> false
        }
        else -> false
    }
}
