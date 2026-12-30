package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.credentials.Passkey
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.Totp
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderCache
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderFor
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.objects
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.optText
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.parseTotp
import org.json.JSONObject

/** Proton Pass JSON / ZIP (`data.json`) importer: logins, passkeys, TOTP, cards, identities, notes. */
object ProtonPassImport {

    private const val SOURCE = "Proton Pass"
    private const val MAX_FOLDER_DEPTH = 32
    private val WIFI_SECURITY = mapOf(1 to "WPA", 2 to "WPA2", 3 to "WPA3", 4 to "WEP")
    private val ISO_DAY = Regex("""^\d{4}-\d{2}-\d{2}""")

    /** Identity details with a field of their own; the rest become custom fields. */
    private val identityFields = setOf(
        "fullName", "email", "phoneNumber", "organization", "passportNumber", "socialSecurityNumber",
        "streetAddress", "city", "stateOrProvince", "zipOrPostalCode", "countryOrRegion",
    )
    private val identityLists = listOf("extraPersonalDetails", "extraAddressDetails", "extraContactDetails", "extraWorkDetails")

    /** "secondPhoneNumber" as "Second phone number". */
    private fun labelOf(key: String): String =
        key.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase().replaceFirstChar { it.uppercase() }

    fun looksLikeProtonPass(root: JSONObject): Boolean =
        root.optJSONObject("vaults") != null && (root.has("version") || root.has("encrypted"))

    /** [zipEntries] are the export's other files, by path, when it came as a ZIP. */
    fun parse(root: JSONObject, nowMillis: Long, zipEntries: Map<String, ByteArray> = emptyMap()): ParsedVaultImport {
        if (root.optBoolean("encrypted", false)) {
            throw ImportFormatException("PGP-encrypted Proton Pass exports aren't supported. Export as unencrypted JSON/ZIP from Proton Pass.")
        }
        val vaultsObj = root.optJSONObject("vaults") ?: throw ImportFormatException("Missing vaults in Proton Pass export")
        val folders = folderCache()
        val items = mutableListOf<VaultItem>()
        val attachments = mutableListOf<ImportedAttachment>()
        var missingAttachments = 0
        var skipped = 0
        var unreadablePasskeys = 0

        val vaultKeys = vaultsObj.keys()
        while (vaultKeys.hasNext()) {
            val vault = vaultsObj.optJSONObject(vaultKeys.next()) ?: continue
            val vaultName = vault.optText("name").trim()
            val vaultPath = listOfNotNull(vaultName.takeIf { it.isNotEmpty() && !it.equals("Personal", ignoreCase = true) })
            val subfolders = vault.optJSONArray("folders").objects().associateBy { it.optText("folderId") }
            fun pathOf(id: String): List<String> = generateSequence(subfolders[id]) { subfolders[it.optText("parentFolderId")] }
                .take(MAX_FOLDER_DEPTH).map { it.optText("name") }.toList().asReversed()
            val vaultItems = vault.optJSONArray("items") ?: continue
            for (i in 0 until vaultItems.length()) {
                if (items.size >= PasswordFileImport.MAX_ITEMS) break
                val raw = vaultItems.optJSONObject(i)
                if (raw == null || raw.optInt("state", 1) == 2) { skipped++; continue } // state 2 = trashed
                val parsed = parseItem(raw, folders.folderFor(vaultPath + pathOf(raw.optText("folderId"))), nowMillis)
                if (parsed == null) {
                    skipped++
                } else {
                    items += parsed.items
                    raw.optJSONArray("files")?.let { files ->
                        for (f in 0 until files.length()) {
                            val path = files.optString(f).trimStart('/')
                            val content = zipEntries.entries.firstOrNull { (name, _) -> name == path || name.endsWith("/$path") }?.value
                            if (path.isEmpty() || content == null) {
                                missingAttachments++
                            } else {
                                attachments += ImportedAttachment(parsed.items.first().id, path.substringAfterLast('/'), content)
                            }
                        }
                    }
                    unreadablePasskeys += parsed.unreadablePasskeys
                }
            }
        }
        return ParsedVaultImport(
            sourceLabel = SOURCE,
            format = ImportFormat.PROTON_PASS,
            items = items,
            folders = folders.values.toList(),
            attachments = attachments,
            skipped = skipped,
            missingAttachments = missingAttachments,
            unreadablePasskeys = unreadablePasskeys,
        )
    }

    private class Parsed(val items: List<VaultItem>, val unreadablePasskeys: Int)

    private fun parseItem(raw: JSONObject, folderId: String?, nowMillis: Long): Parsed? {
        val data = raw.optJSONObject("data") ?: return null
        val metadata = data.optJSONObject("metadata") ?: JSONObject()
        val content = data.optJSONObject("content") ?: JSONObject()
        val type = data.optText("type").lowercase()
        val title = metadata.optText("name").trim()
        val notes = metadata.optText("note")
        val created = raw.optLong("createTime", nowMillis / 1000) * 1000
        val updated = raw.optLong("modifyTime", nowMillis / 1000) * 1000

        val fields = linkedMapOf<String, String>()
        val customFields = mutableListOf<CustomField>()
        var totp: Totp.Config? = null
        val passkeys = mutableListOf<Passkey>()
        var unreadablePasskeys = 0

        val itemType = when (type) {
            "login" -> {
                val user = content.optText("itemUsername").ifBlank { content.optText("itemEmail") }
                if (user.isNotEmpty()) fields["username"] = user
                val email = content.optText("itemEmail")
                if (email.isNotEmpty() && email != user) customFields += CustomField("Email", email)
                content.optText("password").takeIf { it.isNotEmpty() }?.let { fields["password"] = it }
                val totpUri = content.optText("totpUri")
                totp = parseTotp(totpUri)
                if (totp == null && totpUri.isNotBlank()) customFields += CustomField("TOTP", totpUri, secret = true)
                // Newer exports list addresses in autofillUrls, which wins over the older urls.
                val urls = content.optJSONArray("autofillUrls").objects().map { it.optText("url").trim() }.filter { it.isNotEmpty() }
                    .ifEmpty {
                        content.optJSONArray("urls")?.let { arr -> (0 until arr.length()).map { arr.optString(it).trim() } }
                            .orEmpty().filter { it.isNotEmpty() }
                    }
                urls.firstOrNull()?.let { fields["url"] = it }
                urls.drop(1).forEachIndexed { idx, extra -> customFields += CustomField("KP2A_URL_${idx + 1}", extra) }

                content.optJSONArray("passkeys").objects().forEach { pk ->
                    val rpId = pk.optText("rpId").ifBlank { pk.optText("domain") }.trim()
                    val credentialId = ImportPasskeys.base64Url(pk.optText("credentialId"))
                    val pem = ProtonPasskeyContent.privateKeyPem(pk.optText("content"))
                    if (rpId.isEmpty() || credentialId == null || pem == null) {
                        unreadablePasskeys++
                    } else {
                        passkeys += Passkey(
                            rpId = rpId.lowercase(),
                            username = pk.optText("userName").ifBlank { user },
                            credentialId = credentialId,
                            userHandle = ImportPasskeys.base64Url(pk.optText("userHandle").ifBlank { pk.optText("userId") }).orEmpty(),
                            privateKeyPem = pem,
                        )
                    }
                }
                ItemType.LOGIN
            }
            "creditcard" -> {
                content.optText("cardholderName").takeIf { it.isNotEmpty() }?.let { fields["cardholder"] = it }
                content.optText("number").takeIf { it.isNotEmpty() }?.let { fields["number"] = it }
                content.optText("verificationNumber").takeIf { it.isNotEmpty() }?.let { fields["cvv"] = it }
                content.optText("pin").takeIf { it.isNotEmpty() }?.let { fields["pin"] = it }
                val exp = content.optText("expirationDate")
                val m = Regex("""^(\d{4})-(\d{2})""").find(exp)
                if (m != null) fields["expiry"] = "${m.groupValues[2]}/${m.groupValues[1].takeLast(2)}" else if (exp.isNotEmpty()) fields["expiry"] = exp
                ItemType.CARD
            }
            "identity" -> {
                content.optText("fullName").takeIf { it.isNotEmpty() }?.let { fields["fullName"] = it }
                content.optText("email").takeIf { it.isNotEmpty() }?.let { fields["email"] = it }
                content.optText("phoneNumber").takeIf { it.isNotEmpty() }?.let { fields["phone"] = it }
                content.optText("organization").takeIf { it.isNotEmpty() }?.let { fields["company"] = it }
                content.optText("passportNumber").takeIf { it.isNotEmpty() }?.let { fields["passport"] = it }
                content.optText("socialSecurityNumber").takeIf { it.isNotEmpty() }?.let { fields["ssn"] = it }
                val addr = listOf(content.optText("streetAddress"), content.optText("city"), content.optText("stateOrProvince"), content.optText("zipOrPostalCode"), content.optText("countryOrRegion"))
                    .filter { it.isNotBlank() }.joinToString("\n")
                if (addr.isNotEmpty()) fields["address"] = addr
                ItemType.IDENTITY
            }
            "note", "alias" -> {
                if (type == "alias") {
                    raw.optText("aliasEmail").takeIf { it.isNotEmpty() }?.let { customFields += CustomField("Alias", it) }
                }
                ItemType.NOTE
            }
            "wifi" -> {
                content.optText("ssid").takeIf { it.isNotEmpty() }?.let { fields["ssid"] = it }
                content.optText("password").takeIf { it.isNotEmpty() }?.let { fields["password"] = it }
                WIFI_SECURITY[content.optInt("security")]?.let { fields["security"] = it }
                ItemType.WIFI
            }
            "sshkey" -> {
                content.optText("privateKey").takeIf { it.isNotEmpty() }?.let { fields["privateKey"] = it }
                content.optText("publicKey").takeIf { it.isNotEmpty() }?.let { customFields += CustomField("Public Key", it) }
                ItemType.SERVER
            }
            else -> ItemType.NOTE
        }
        if (type == "identity") {
            for (key in content.keys()) {
                if (key in identityFields) continue
                val value = content.optString(key).takeIf { content.opt(key) is String && it.isNotBlank() } ?: continue
                customFields += CustomField(labelOf(key), value, secret = key == "licenseNumber")
            }
        }

        val sections = content.optJSONArray("sections").objects() + content.optJSONArray("extraSections").objects()
        val extraFields = data.optJSONArray("extraFields").objects() +
            identityLists.flatMap { content.optJSONArray(it).objects() } +
            sections.flatMap { it.optJSONArray("sectionFields").objects() }
        for (ef in extraFields) {
            val fieldName = ef.optText("fieldName").trim().ifEmpty { "Field" }
            val efData = ef.optJSONObject("data") ?: continue
            when (ef.optText("type").lowercase()) {
                "totp" -> efData.optText("totpUri").takeIf { it.isNotEmpty() }?.let { uri ->
                    // An item generates one code; further secrets stay as hidden fields.
                    val config = if (totp == null) parseTotp(uri) else null
                    if (config != null) totp = config else customFields += CustomField(fieldName, uri, secret = true)
                }
                "hidden" -> efData.optText("content").takeIf { it.isNotEmpty() }?.let { customFields += CustomField(fieldName, it, secret = true) }
                "timestamp" -> efData.optText("timestamp").takeIf { it.isNotEmpty() }?.let { raw ->
                    val day = ISO_DAY.find(raw)?.value
                    customFields += CustomField(fieldName, day ?: raw, kind = if (day != null) FieldKind.DATE else FieldKind.TEXT)
                }
                else -> efData.optText("content").takeIf { it.isNotEmpty() }?.let { customFields += CustomField(fieldName, it) }
            }
        }

        val item = VaultItem(
            type = itemType,
            title = title.ifBlank { fields["username"] ?: "Imported" },
            folderId = folderId,
            fields = fields,
            customFields = customFields,
            totpSecret = totp?.secretBase32,
            totpDigits = totp?.digits ?: 6,
            totpPeriod = totp?.periodSeconds ?: 30,
            totpAlgorithm = totp?.algorithm ?: "SHA1",
            totpSteam = totp?.steam == true,
            totpCounter = totp?.counter,
            notes = notes,
            createdAt = created,
            updatedAt = updated,
            passwordUpdatedAt = updated,
        )
        return Parsed(ImportPasskeys.attach(item, passkeys, updated), unreadablePasskeys)
    }
}
