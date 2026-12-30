package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.Limits
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.Totp
import com.liliumapps.tesselpass.transfer.CxfCodec
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** Supported offline password manager export formats. */
enum class ImportFormat {
    CSV,
    BITWARDEN_JSON,
    ONE_PASSWORD_1PUX,
    PROTON_PASS,
    KEEPASS_XML,
    CXF_JSON,
}

/** A file attachment extracted from an offline export (e.g. 1Password .1pux). */
data class ImportedAttachment(
    val itemId: String,
    val name: String,
    val content: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is ImportedAttachment && itemId == other.itemId && name == other.name && content.contentEquals(other.content)

    override fun hashCode(): Int = 31 * (31 * itemId.hashCode() + name.hashCode()) + content.contentHashCode()
}

/** Decoded items, folders and optional attachments from an offline export file. */
data class ParsedVaultImport(
    val sourceLabel: String,
    val format: ImportFormat,
    val items: List<VaultItem>,
    val folders: List<Folder>,
    val attachments: List<ImportedAttachment> = emptyList(),
    val skipped: Int = 0,
    /** Attachments the export lists but doesn't hold, or holds too large to read. */
    val missingAttachments: Int = 0,
    /** Passkeys left out because their key is damaged or of a kind Tessel Pass can't sign with. */
    val unreadablePasskeys: Int = 0,
)

/** What fits of an import's attachments: each up to [MAX_EACH], the vault's together up to [MAX_VAULT]. */
object AttachmentBudget {
    val MAX_EACH = Limits.Pro.attachmentBytes
    const val MAX_VAULT = 64L * 1024 * 1024

    fun fit(attachments: List<ImportedAttachment>, usedBytes: Long): List<ImportedAttachment> {
        var total = usedBytes
        return attachments.filter { att ->
            // One that doesn't fit is left out; smaller ones after it may still fit.
            (att.content.size <= MAX_EACH && total + att.content.size <= MAX_VAULT).also { if (it) total += att.content.size }
        }
    }
}

/** Column indexes chosen for a generic CSV file (-1 means unused). */
data class CsvColumnMap(
    val title: Int = -1,
    val username: Int = -1,
    val password: Int = -1,
    val url: Int = -1,
    val notes: Int = -1,
    val totp: Int = -1,
    val folder: Int = -1,
    val tags: Int = -1,
    val favorite: Int = -1,
) {
    val hasMinimumFields: Boolean get() = title >= 0 || username >= 0 || password >= 0 || url >= 0
}

/** Result of reading a file before confirmation: ready, needs a password, or needs CSV mapping. */
sealed interface FileImportState {
    data class Ready(val parsed: ParsedVaultImport) : FileImportState

    class NeedsPassword(
        val sourceLabel: String,
        val format: ImportFormat,
        private val open: (CharArray) -> ParsedVaultImport,
    ) : FileImportState {
        fun decrypt(password: CharArray): ParsedVaultImport = open(password)
    }

    data class NeedsCsvMapping(
        val sourceLabel: String,
        val headers: List<String>,
        val sampleRows: List<List<String>>,
        val guessed: CsvColumnMap,
        val rawCsv: String,
    ) : FileImportState
}

/** The file isn't a supported export, or is damaged. */
class ImportFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The password entered for an encrypted export (e.g. Bitwarden encrypted JSON) didn't unlock it. */
class ImportWrongPasswordException : Exception("Wrong password")

/**
 * Auto-detecting offline importer for password manager export files:
 * - FIDO CXF 1.0 `.json`
 * - Bitwarden / Vaultwarden `.json` (plain & password-protected encrypted)
 * - 1Password `.1pux` (ZIP + JSON + attachments)
 * - Proton Pass `.zip` or `.json`
 * - KeePass 2.x `.xml`
 * - Browser & manager CSV (Chrome, Brave, Edge, Firefox, Safari/Apple Passwords, LastPass,
 *   Dashlane, NordPass, Bitwarden CSV, 1Password CSV, KeePassXC CSV, or custom CSV mapping)
 */
object PasswordFileImport {

    const val MAX_FILE_BYTES = 64 * 1024 * 1024
    const val MAX_TEXT_BYTES = 32 * 1024 * 1024
    const val MAX_ITEMS = 25_000
    const val MAX_SINGLE_ATTACHMENT_BYTES = 20 * 1024 * 1024
    const val MAX_TOTAL_ATTACHMENT_BYTES = 48 * 1024 * 1024

    fun read(bytes: ByteArray, fileName: String, nowMillis: Long = System.currentTimeMillis()): FileImportState {
        if (bytes.isEmpty()) throw ImportFormatException("Empty file")
        if (bytes.size > MAX_FILE_BYTES) throw ImportFormatException("File too large")

        if (looksLikeZip(bytes)) {
            return readZip(bytes, fileName, nowMillis)
        }
        if (bytes.size > MAX_TEXT_BYTES) throw ImportFormatException("Text export too large")
        val text = stripBom(bytes.toString(Charsets.UTF_8)).trimStart()
        if (text.isEmpty()) throw ImportFormatException("Empty file")

        if (text.startsWith("{")) {
            return readJson(text, fileName, nowMillis)
        }
        if (text.startsWith("<")) {
            return FileImportState.Ready(KeepassXmlImport.parse(text, nowMillis))
        }
        return CsvImport.read(text, fileName, nowMillis)
    }

    private fun readJson(text: String, fileName: String, nowMillis: Long): FileImportState {
        if (CxfCodec.isCxfDocument(text)) {
            val res = CxfCodec.import(text, nowMillis)
            val source = CxfCodec.exporterDisplayName(text) ?: fileName
            return FileImportState.Ready(
                ParsedVaultImport(
                    sourceLabel = source,
                    format = ImportFormat.CXF_JSON,
                    items = res.items,
                    folders = res.folders,
                    skipped = res.skipped,
                ),
            )
        }
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw ImportFormatException("Invalid JSON file", e)
        }
        return when {
            BitwardenImport.looksLikeBitwarden(root) -> BitwardenImport.read(root, nowMillis)
            ProtonPassImport.looksLikeProtonPass(root) -> FileImportState.Ready(ProtonPassImport.parse(root, nowMillis))
            else -> throw ImportFormatException("Unrecognised JSON export format")
        }
    }

    private fun readZip(bytes: ByteArray, fileName: String, nowMillis: Long): FileImportState {
        val entries = linkedMapOf<String, ByteArray>()
        var totalBytes = 0L
        var entryCount = 0
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (++entryCount > MAX_ITEMS * 2) throw ImportFormatException("Too many entries in archive")
                    if (!entry.isDirectory) {
                        val name = entry.name.replace('\\', '/').trimStart('/')
                        if (".." in name.split('/')) {
                            zis.closeEntry()
                            continue
                        }
                        val isDataFile = name == "export.data" || name.endsWith("/data.json") || name == "data.json"
                        val cap = if (isDataFile) MAX_TEXT_BYTES else MAX_SINGLE_ATTACHMENT_BYTES
                        val remaining = (MAX_TOTAL_ATTACHMENT_BYTES + MAX_TEXT_BYTES) - totalBytes
                        if (remaining <= 0) {
                            zis.closeEntry()
                            continue
                        }
                        val data = readZipEntryBounded(zis, minOf(cap.toLong(), remaining).toInt())
                        if (data != null) {
                            totalBytes += data.size
                            entries[name] = data
                        }
                    }
                    zis.closeEntry()
                }
            }
        } catch (e: ImportFormatException) {
            throw e
        } catch (e: Exception) {
            throw ImportFormatException("Damaged archive", e)
        }

        if ("export.data" in entries) {
            return FileImportState.Ready(OnePasswordImport.parse(entries, nowMillis))
        }
        val protonEntry = entries.entries.firstOrNull { (name, _) -> name == "data.json" || name.endsWith("/data.json") }
        if (protonEntry != null) {
            val json = stripBom(protonEntry.value.toString(Charsets.UTF_8))
            val root = runCatching { JSONObject(json) }.getOrNull()
                ?: throw ImportFormatException("Invalid Proton Pass data.json")
            if (ProtonPassImport.looksLikeProtonPass(root)) {
                return FileImportState.Ready(ProtonPassImport.parse(root, nowMillis, entries))
            }
        }
        throw ImportFormatException("Unsupported archive format ($fileName)")
    }

    private fun readZipEntryBounded(zis: ZipInputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8_192)
        var total = 0
        while (true) {
            val n = zis.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    internal fun looksLikeZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()

    internal fun stripBom(text: String): String =
        if (text.startsWith("\uFEFF")) text.substring(1) else text

    internal fun parseTotp(raw: String?): Totp.Config? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (clean.startsWith("otpauth://", ignoreCase = true) || clean.startsWith("steam://", ignoreCase = true)) {
            return Totp.parseUri(clean)
        }
        val compact = clean.replace(" ", "").replace("-", "").uppercase()
        return compact.takeIf(Totp::isValidSecret)?.let { Totp.Config(it) }
    }

    internal fun JSONObject.optText(key: String): String = if (isNull(key)) "" else optString(key)
    internal fun JSONObject.optTextOrNull(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
    internal fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)
    internal fun JSONArray.optText(index: Int): String? = if (isNull(index)) null else optString(index)

    internal fun folderCache(): MutableMap<String, Folder> = linkedMapOf()

    /** The top-level folder named [rawName], made on first use; null for a blank name. */
    internal fun MutableMap<String, Folder>.folderFor(rawName: String?): String? = folderFor(listOfNotNull(rawName))

    /** The folder at the end of [path], with every folder above it, made on first use. */
    internal fun MutableMap<String, Folder>.folderFor(path: List<String>): String? {
        var parent: Folder? = null
        var key = ""
        for (name in path.map { it.trim() }.filter { it.isNotEmpty() }) {
            key += "\u0000" + name.lowercase()
            val above = parent
            parent = getOrPut(key) {
                Folder(
                    name = name,
                    sortOrder = size,
                    parentId = above?.id,
                    path = if (above == null) name else "${above.path} / $name",
                    depth = if (above == null) 0 else above.depth + 1,
                )
            }
        }
        return parent?.id
    }
}
