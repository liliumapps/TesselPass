package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.KdbxField
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderCache
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderFor
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.parseTotp
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory

/**
 * KeePass 2.x XML (`.xml`) importer with XXE hardening. Preserves groups as folders, standard and
 * custom fields (with `Protected="True"`), tags, TOTP (`otp` / `TOTP Seed` / `TimeOtp-*`), and
 * expiry timestamps.
 */
object KeepassXmlImport {

    private const val SOURCE = "KeePass XML"

    fun parse(xmlText: String, nowMillis: Long): ParsedVaultImport {
        if (xmlText.contains("<!DOCTYPE", ignoreCase = true) || xmlText.contains("<!ENTITY", ignoreCase = true)) {
            throw ImportFormatException("XML DTD declarations are not allowed")
        }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = try {
            factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlText.toByteArray(Charsets.UTF_8)))
        } catch (e: Exception) {
            throw ImportFormatException("Invalid KeePass XML file", e)
        }
        val rootEl = doc.documentElement
        if (rootEl == null || rootEl.tagName != "KeePassFile") {
            throw ImportFormatException("Not a KeePass 2 XML export")
        }
        val meta = childElement(rootEl, "Meta")
        val recycleBinUuid = meta?.let { childText(it, "RecycleBinUUID") }.orEmpty()
        val templatesUuid = meta?.let { childText(it, "EntryTemplatesGroup") }.orEmpty()

        val rootGroup = childElement(rootEl, "Root")?.let { childElement(it, "Group") }
            ?: throw ImportFormatException("Missing Root/Group in KeePass XML")

        val folders = folderCache()
        val items = mutableListOf<VaultItem>()

        fun walkGroup(group: Element, isRoot: Boolean, parentPath: String) {
            val uuid = childText(group, "UUID")
            if (uuid.isNotEmpty() && (uuid == recycleBinUuid || uuid == templatesUuid)) return
            val groupName = childText(group, "Name").trim()
            val path = when {
                isRoot -> ""
                parentPath.isEmpty() -> groupName
                groupName.isEmpty() -> parentPath
                else -> "$parentPath / $groupName"
            }
            val folderId = if (isRoot) null else folders.folderFor(path)

            for (entry in childElements(group, "Entry")) {
                if (items.size >= PasswordFileImport.MAX_ITEMS) return
                parseEntry(entry, folderId, nowMillis)?.let(items::add)
            }
            for (sub in childElements(group, "Group")) {
                walkGroup(sub, isRoot = false, parentPath = path)
            }
        }
        walkGroup(rootGroup, isRoot = true, parentPath = "")

        return ParsedVaultImport(
            sourceLabel = SOURCE,
            format = ImportFormat.KEEPASS_XML,
            items = items,
            folders = folders.values.toList(),
        )
    }

    private fun parseEntry(entry: Element, folderId: String?, nowMillis: Long): VaultItem? {
        val stringMap = linkedMapOf<String, Pair<String, Boolean>>()
        for (str in childElements(entry, "String")) {
            val key = childText(str, "Key").trim()
            val valEl = childElement(str, "Value")
            val value = valEl?.textContent.orEmpty()
            val isProtected = valEl?.getAttribute("Protected").equals("True", ignoreCase = true) ||
                valEl?.getAttribute("ProtectInMemory").equals("True", ignoreCase = true)
            if (key.isNotEmpty()) stringMap[key] = value to isProtected
        }

        val title = stringMap[KdbxField.TITLE]?.first.orEmpty()
        val username = stringMap[KdbxField.USER_NAME]?.first.orEmpty()
        val password = stringMap[KdbxField.PASSWORD]?.first.orEmpty()
        val url = stringMap[KdbxField.URL]?.first.orEmpty()
        val notes = stringMap[KdbxField.NOTES]?.first.orEmpty()

        val totp = parseKeepassOtp(stringMap)
        val totpConsumed = if (totp != null) {
            setOf(
                "otp", "TOTP Seed", "TOTP Settings",
                "TimeOtp-Secret-Base32", "TimeOtp-Period", "TimeOtp-Length", "TimeOtp-Algorithm",
                "HmacOtp-Secret-Base32", "HmacOtp-Counter", "HmacOtp-Length", "HmacOtp-Algorithm",
            )
        } else {
            emptySet()
        }

        val fields = linkedMapOf<String, String>()
        if (username.isNotEmpty()) fields["username"] = username
        if (password.isNotEmpty()) fields["password"] = password
        if (url.isNotEmpty()) fields["url"] = url

        val customFields = stringMap.entries
            .filter { (k, v) -> k !in KdbxField.standard && k !in totpConsumed && v.first.isNotEmpty() }
            .map { (k, v) -> CustomField(k, v.first, secret = v.second) }

        if (title.isBlank() && fields.isEmpty() && notes.isBlank() && customFields.isEmpty() && totp == null) {
            return null
        }

        val tags = childText(entry, "Tags").split(';', ',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val times = childElement(entry, "Times")
        val created = times?.let { parseIsoTime(childText(it, "CreationTime")) } ?: nowMillis
        val modified = times?.let { parseIsoTime(childText(it, "LastModificationTime")) } ?: created
        val expires = times?.let { childText(it, "Expires").equals("True", ignoreCase = true) } == true
        val expiryAt = if (expires) times?.let { parseIsoTime(childText(it, "ExpiryTime")) } else null

        val itemType = if (fields.isEmpty() && totp == null && notes.isNotBlank()) ItemType.NOTE else ItemType.LOGIN
        return VaultItem(
            type = itemType,
            title = title.ifBlank { username.ifBlank { "Imported" } },
            folderId = folderId,
            fields = if (itemType == ItemType.LOGIN) fields else emptyMap(),
            customFields = customFields,
            totpSecret = totp?.secretBase32,
            totpDigits = totp?.digits ?: 6,
            totpPeriod = totp?.periodSeconds ?: 30,
            totpAlgorithm = totp?.algorithm ?: "SHA1",
            totpSteam = totp?.steam == true,
            totpCounter = totp?.counter,
            tags = tags,
            notes = notes,
            createdAt = created,
            updatedAt = modified,
            passwordUpdatedAt = modified,
            expiresAt = expiryAt,
        )
    }

    private fun parseKeepassOtp(stringMap: Map<String, Pair<String, Boolean>>): com.liliumapps.tesselpass.security.Totp.Config? {
        stringMap["otp"]?.first?.takeIf { it.isNotBlank() }?.let { return parseTotp(it) }
        stringMap["TOTP Seed"]?.first?.takeIf { it.isNotBlank() }?.let { seed ->
            val base = parseTotp(seed) ?: return null
            val settings = stringMap["TOTP Settings"]?.first?.trim().orEmpty()
            val parts = settings.split(';')
            val period = parts.getOrNull(0)?.toIntOrNull()?.coerceAtLeast(1) ?: base.periodSeconds
            val digitsRaw = parts.getOrNull(1)?.trim()
            val steam = digitsRaw.equals("S", ignoreCase = true)
            val digits = if (steam) com.liliumapps.tesselpass.security.Totp.STEAM_DIGITS else digitsRaw?.toIntOrNull() ?: base.digits
            return base.copy(periodSeconds = period, digits = digits, steam = steam)
        }
        stringMap["TimeOtp-Secret-Base32"]?.first?.takeIf { it.isNotBlank() }?.let { secret ->
            val base = parseTotp(secret) ?: return null
            val period = stringMap["TimeOtp-Period"]?.first?.trim()?.toIntOrNull()?.coerceAtLeast(1) ?: 30
            val digits = stringMap["TimeOtp-Length"]?.first?.trim()?.toIntOrNull() ?: 6
            val algo = com.liliumapps.tesselpass.security.Totp.normalizeAlgorithm(stringMap["TimeOtp-Algorithm"]?.first)
            return base.copy(periodSeconds = period, digits = digits, algorithm = algo)
        }
        stringMap["HmacOtp-Secret-Base32"]?.first?.takeIf { it.isNotBlank() }?.let { secret ->
            val base = parseTotp(secret) ?: return null
            val counter = stringMap["HmacOtp-Counter"]?.first?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val digits = stringMap["HmacOtp-Length"]?.first?.trim()?.toIntOrNull() ?: 6
            val algo = com.liliumapps.tesselpass.security.Totp.normalizeAlgorithm(stringMap["HmacOtp-Algorithm"]?.first)
            return base.copy(digits = digits, algorithm = algo, counter = counter)
        }
        return null
    }

    private fun parseIsoTime(raw: String): Long? =
        raw.trim().takeIf { it.isNotEmpty() }?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    private fun childElements(parent: Element, tag: String): List<Element> {
        val out = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && (n as Element).tagName == tag) out += n
        }
        return out
    }

    private fun childElement(parent: Element, tag: String): Element? = childElements(parent, tag).firstOrNull()
    private fun childText(parent: Element, tag: String): String = childElement(parent, tag)?.textContent.orEmpty()
}
