package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.credentials.Passkey
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderCache
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderFor
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.objects
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.optText
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.parseTotp
import org.json.JSONObject
import java.util.Base64

/** Proton Pass JSON / ZIP (`data.json`) importer: logins, passkeys, TOTP, cards, identities, notes. */
object ProtonPassImport {

    private const val SOURCE = "Proton Pass"

    fun looksLikeProtonPass(root: JSONObject): Boolean =
        root.optJSONObject("vaults") != null && (root.has("version") || root.has("encrypted"))

    fun parse(root: JSONObject, nowMillis: Long): ParsedVaultImport {
        if (root.optBoolean("encrypted", false)) {
            throw ImportFormatException("PGP-encrypted Proton Pass exports aren't supported. Export as unencrypted JSON/ZIP from Proton Pass.")
        }
        val vaultsObj = root.optJSONObject("vaults") ?: throw ImportFormatException("Missing vaults in Proton Pass export")
        val folders = folderCache()
        val items = mutableListOf<VaultItem>()
        var skipped = 0

        val vaultKeys = vaultsObj.keys()
        while (vaultKeys.hasNext()) {
            val vault = vaultsObj.optJSONObject(vaultKeys.next()) ?: continue
            val vaultName = vault.optText("name").trim()
            val folderId = folders.folderFor(vaultName.takeIf { it.isNotEmpty() && !it.equals("Personal", ignoreCase = true) })
            val vaultItems = vault.optJSONArray("items") ?: continue
            for (i in 0 until vaultItems.length()) {
                if (items.size >= PasswordFileImport.MAX_ITEMS) break
                val raw = vaultItems.optJSONObject(i)
                if (raw == null || raw.optInt("state", 1) == 2) { skipped++; continue } // state 2 = trashed
                val parsed = parseItem(raw, folderId, nowMillis)
                if (parsed == null) skipped++ else items += parsed
            }
        }
        return ParsedVaultImport(
            sourceLabel = SOURCE,
            format = ImportFormat.PROTON_PASS,
            items = items,
            folders = folders.values.toList(),
            skipped = skipped,
        )
    }

    private fun parseItem(raw: JSONObject, folderId: String?, nowMillis: Long): List<VaultItem>? {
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
        var totpRaw: String? = null
        val passkeys = mutableListOf<Passkey>()

        val itemType = when (type) {
            "login" -> {
                val user = content.optText("itemUsername").ifBlank { content.optText("itemEmail") }
                if (user.isNotEmpty()) fields["username"] = user
                val email = content.optText("itemEmail")
                if (email.isNotEmpty() && email != user) customFields += CustomField("Email", email)
                content.optText("password").takeIf { it.isNotEmpty() }?.let { fields["password"] = it }
                totpRaw = content.optText("totpUri").takeIf { it.isNotEmpty() }
                val urls = content.optJSONArray("urls")?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }
                }.orEmpty()
                urls.firstOrNull()?.let { fields["url"] = it }
                urls.drop(1).forEachIndexed { idx, extra -> customFields += CustomField("KP2A_URL_${idx + 1}", extra) }

                content.optJSONArray("passkeys").objects().forEach { pk ->
                    val rpId = pk.optText("domain").trim()
                    val credId = pk.optText("credentialId").trim()
                    val keyB64 = pk.optText("key").trim()
                    if (rpId.isNotEmpty() && credId.isNotEmpty() && keyB64.isNotEmpty()) {
                        val der = runCatching { Base64.getDecoder().decode(keyB64) }.getOrNull()
                            ?: runCatching { Base64.getUrlDecoder().decode(keyB64.trimEnd('=')) }.getOrNull()
                        if (der != null && der.isNotEmpty()) {
                            val pem = "-----BEGIN PRIVATE KEY-----\n" +
                                Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) +
                                "\n-----END PRIVATE KEY-----"
                            passkeys += Passkey(
                                rpId = rpId.lowercase(),
                                username = pk.optText("userName").ifBlank { user },
                                credentialId = credId.trimEnd('='),
                                userHandle = pk.optText("userHandle").trimEnd('='),
                                privateKeyPem = pem,
                            )
                        }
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
            else -> ItemType.NOTE
        }

        data.optJSONArray("extraFields")?.let { arr ->
            for (k in 0 until arr.length()) {
                val ef = arr.optJSONObject(k) ?: continue
                val fieldName = ef.optText("fieldName").trim().ifEmpty { "Field" }
                val efData = ef.optJSONObject("data") ?: continue
                when (ef.optText("type").lowercase()) {
                    "totp" -> if (totpRaw == null) totpRaw = efData.optText("totpUri").takeIf { it.isNotEmpty() }
                    "hidden" -> efData.optText("content").takeIf { it.isNotEmpty() }?.let { customFields += CustomField(fieldName, it, secret = true) }
                    else -> efData.optText("content").takeIf { it.isNotEmpty() }?.let { customFields += CustomField(fieldName, it) }
                }
            }
        }

        val totp = parseTotp(totpRaw)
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
        return ImportPasskeys.attach(item, passkeys, updated)
    }
}
