package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderCache
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.folderFor
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport.parseTotp

/**
 * RFC 4180 CSV importer supporting Chrome/Brave/Edge, Firefox, Safari/Apple Passwords, LastPass,
 * Dashlane, NordPass, Bitwarden CSV, 1Password CSV, KeePass/KeePassXC CSV, and arbitrary CSV
 * files via [CsvColumnMap].
 */
object CsvImport {

    private val titleAliases = setOf("name", "title", "account", "service", "site", "website name", "entry")
    private val usernameAliases = setOf("username", "login_username", "user", "login", "email", "user name", "account name")
    private val passwordAliases = setOf("password", "login_password", "pass", "pwd", "passphrase", "secret")
    private val urlAliases = setOf("url", "login_uri", "website", "uri", "web address", "origin", "hostname", "domain")
    private val notesAliases = setOf("note", "notes", "extra", "comments", "comment", "memo", "description")
    private val totpAliases = setOf("totp", "otpauth", "login_totp", "otp", "otpsecret", "otp_secret", "2fa", "totp secret")
    private val folderAliases = setOf("folder", "grouping", "group", "category", "vault", "collection")
    private val tagsAliases = setOf("tags", "tag", "labels")
    private val favoriteAliases = setOf("fav", "favorite", "favourite", "starred")

    private const val KEEPASS = "KeePass"

    /** "Work/Clients" (most apps) or "Work\\Clients" (LastPass) as its folders. */
    private fun folderPath(raw: String): List<String> = raw.split('/', '\\').map { it.trim() }.filter { it.isNotEmpty() }

    /** What LastPass writes as the address of a secure note. */
    private const val LASTPASS_NOTE_URL = "http://sn"

    private val secretWords = setOf(
        "pin", "cvv", "cvc", "csc", "pass", "pwd", "password", "passcode", "passphrase", "passwort", "secret", "key", "token", "otp", "totp",
        "seed", "mnemonic", "recovery", "backup", "security", "answer", "ssn", "iban", "cardnumber", "accountnumber", "routingnumber", "privatekey", "apikey",
    )

    /** Noise columns from browser/manager CSVs that add clutter as custom fields. */
    private val ignoredExtraColumns = setOf(
        "httprealm", "formactionorigin", "guid", "timecreated", "timelastused", "timepasswordchanged",
        "reprompt", "type", "archived", "icon", "last modified", "created", "modified",
    )

    fun read(csvText: String, fileName: String, nowMillis: Long): FileImportState {
        val delimiter = detectDelimiter(csvText)
        val rows = parseRows(csvText, delimiter)
        if (rows.size < 2) throw ImportFormatException("CSV file has no data rows")
        val headers = rows.first().map { it.trim() }
        if (headers.all { it.isEmpty() }) throw ImportFormatException("CSV header row is empty")
        val guessed = guessColumns(headers)
        val sourceLabel = detectSourceName(headers) ?: fileName
        // Auto-import when we recognize password or (username + url/title); otherwise let the user map columns.
        val confident = guessed.password >= 0 || (guessed.username >= 0 && (guessed.url >= 0 || guessed.title >= 0))
        if (!confident) {
            return FileImportState.NeedsCsvMapping(
                sourceLabel = sourceLabel,
                headers = headers,
                sampleRows = rows.drop(1).take(3),
                guessed = guessed,
                rawCsv = csvText,
            )
        }
        return FileImportState.Ready(parseWithMapping(rows, headers, guessed, sourceLabel, nowMillis))
    }

    fun parseWithMapping(
        rawCsv: String,
        mapping: CsvColumnMap,
        sourceLabel: String,
        nowMillis: Long,
    ): ParsedVaultImport {
        val delimiter = detectDelimiter(rawCsv)
        val rows = parseRows(rawCsv, delimiter)
        if (rows.size < 2) throw ImportFormatException("CSV file has no data rows")
        val headers = rows.first().map { it.trim() }
        return parseWithMapping(rows, headers, mapping, sourceLabel, nowMillis)
    }

    private fun parseWithMapping(
        rows: List<List<String>>,
        headers: List<String>,
        map: CsvColumnMap,
        sourceLabel: String,
        nowMillis: Long,
    ): ParsedVaultImport {
        val lowerHeaders = headers.map { it.lowercase() }
        val typeIdx = lowerHeaders.indexOf("type")
        val cardNumIdx = lowerHeaders.indexOfFirst { it in setOf("cardnumber", "card number", "number") }
        val cardHolderIdx = lowerHeaders.indexOfFirst { it in setOf("cardholdername", "cardholder") }
        val cardCvcIdx = lowerHeaders.indexOfFirst { it in setOf("cvc", "cvv", "security code") }
        val cardExpIdx = lowerHeaders.indexOfFirst { it in setOf("expirydate", "expiry", "expiration") }

        val mappedIndices = setOf(
            map.title, map.username, map.password, map.url, map.notes,
            map.totp, map.folder, map.tags, map.favorite,
        ).filter { it >= 0 }.toSet()

        val folders = folderCache()
        // KeePassXC starts every group with the database's root group.
        val hasRootGroup = sourceLabel == KEEPASS && rows.drop(1).filterNot { row -> row.all { it.isBlank() } }
            .map { folderPath(it.getOrNull(map.folder).orEmpty()).firstOrNull() }
            .distinct().let { it.size == 1 && it.single() != null }
        val items = mutableListOf<VaultItem>()
        var skipped = 0

        for (row in rows.drop(1)) {
            if (items.size >= PasswordFileImport.MAX_ITEMS) break
            if (row.all { it.isBlank() }) continue

            fun cell(idx: Int): String = if (idx in row.indices) row[idx].trim() else ""

            val rawTitle = cell(map.title)
            val username = cell(map.username)
            // Spaces can be part of a password, so it is taken as written.
            val password = row.getOrNull(map.password)?.takeIf { it.isNotBlank() }.orEmpty()
            val url = cell(map.url)
            val notes = cell(map.notes)
            val totpRaw = cell(map.totp)
            val folderName = cell(map.folder)
            val tagsRaw = cell(map.tags)
            val favRaw = cell(map.favorite)
            val rowType = if (typeIdx >= 0) cell(typeIdx).lowercase() else ""

            val cardNum = if (cardNumIdx >= 0 && cardNumIdx !in mappedIndices) cell(cardNumIdx) else ""
            val isCard = rowType == "card" || rowType == "credit_card" || (cardNum.isNotEmpty() && password.isEmpty() && url.isEmpty())
            val isNote = rowType == "note" || (password.isEmpty() && username.isEmpty() && url.isEmpty() && totpRaw.isEmpty() && !isCard && notes.isNotEmpty())

            if (rawTitle.isEmpty() && username.isEmpty() && password.isEmpty() && url.isEmpty() && notes.isEmpty() && totpRaw.isEmpty() && cardNum.isEmpty()) {
                skipped++
                continue
            }

            val folderId = folders.folderFor(folderPath(folderName).drop(if (hasRootGroup) 1 else 0))
            val totp = parseTotp(totpRaw)
            val tags = tagsRaw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val favorite = favRaw == "1" || favRaw.equals("true", ignoreCase = true) || favRaw.equals("yes", ignoreCase = true)

            val itemType = when {
                isCard -> ItemType.CARD
                isNote -> ItemType.NOTE
                else -> ItemType.LOGIN
            }
            val fields = linkedMapOf<String, String>()
            val consumedExtras = mutableSetOf<Int>()
            when (itemType) {
                ItemType.CARD -> {
                    if (cardNum.isNotEmpty()) { fields["number"] = cardNum; consumedExtras += cardNumIdx }
                    if (cardHolderIdx >= 0) cell(cardHolderIdx).takeIf { it.isNotEmpty() }?.let { fields["cardholder"] = it; consumedExtras += cardHolderIdx }
                    if (cardCvcIdx >= 0) cell(cardCvcIdx).takeIf { it.isNotEmpty() }?.let { fields["cvv"] = it; consumedExtras += cardCvcIdx }
                    if (cardExpIdx >= 0) cell(cardExpIdx).takeIf { it.isNotEmpty() }?.let { fields["expiry"] = it; consumedExtras += cardExpIdx }
                }
                ItemType.LOGIN -> {
                    if (username.isNotEmpty()) fields["username"] = username
                    if (password.isNotEmpty()) fields["password"] = password
                    if (url.isNotEmpty()) fields["url"] = url
                }
                else -> {}
            }

            val customFields = mutableListOf<CustomField>()
            if (itemType != ItemType.LOGIN) {
                // Notes and cards have no place of their own for these.
                if (username.isNotEmpty()) customFields += CustomField("Username", username)
                if (password.isNotEmpty()) customFields += CustomField("Password", password, secret = true)
                if (url.isNotEmpty() && url != LASTPASS_NOTE_URL) customFields += CustomField("KP2A_URL", url)
            }
            for (i in headers.indices) {
                if (i in mappedIndices || i in consumedExtras) continue
                val h = headers[i]
                if (h.isBlank() || h.lowercase() in ignoredExtraColumns) continue
                val v = cell(i)
                if (v.isEmpty()) continue
                // Dashlane exports username2/username3; Bitwarden CSV exports "fields" as "name: value\n..."
                if (h.equals("fields", ignoreCase = true) && ": " in v) {
                    v.lineSequence().forEach { line ->
                        val sep = line.indexOf(": ")
                        if (sep > 0) {
                            val label = line.substring(0, sep).trim()
                            customFields += CustomField(label, line.substring(sep + 2).trim(), secret = looksSecret(label))
                        }
                    }
                } else {
                    customFields += CustomField(h, v, secret = looksSecret(h))
                }
            }
            if (totpRaw.isNotEmpty() && totp == null) {
                customFields += CustomField("TOTP", totpRaw, secret = true)
            }

            val fallbackTitle = url.substringAfter("://").substringBefore('/').removePrefix("www.").ifBlank { username }.ifBlank { "Imported" }
            items += VaultItem(
                type = itemType,
                title = rawTitle.ifBlank { fallbackTitle },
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
                tags = tags,
                notes = notes,
                createdAt = nowMillis,
                updatedAt = nowMillis,
                passwordUpdatedAt = nowMillis,
            )
        }

        return ParsedVaultImport(
            sourceLabel = sourceLabel,
            format = ImportFormat.CSV,
            items = items,
            folders = folders.values.toList(),
            skipped = skipped,
        )
    }

    /** Whether a column of this name holds something to hide, such as "PIN", "cvv2" or "recovery_code". */
    internal fun looksSecret(header: String): Boolean {
        val words = header.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase().split(Regex("[^\\p{L}]+"))
        return words.any { it in secretWords } || words.joinToString("").let { name -> secretWords.any { it.length > 4 && it in name } }
    }

    internal fun guessColumns(headers: List<String>): CsvColumnMap {
        val norm = headers.map { it.trim().lowercase() }
        fun firstMatch(aliases: Set<String>): Int = norm.indexOfFirst { it in aliases }
        return CsvColumnMap(
            title = firstMatch(titleAliases),
            username = firstMatch(usernameAliases),
            password = firstMatch(passwordAliases),
            url = firstMatch(urlAliases),
            notes = firstMatch(notesAliases),
            totp = firstMatch(totpAliases),
            folder = firstMatch(folderAliases),
            tags = firstMatch(tagsAliases),
            favorite = firstMatch(favoriteAliases),
        )
    }

    private fun detectSourceName(headers: List<String>): String? {
        val set = headers.map { it.trim().lowercase() }.toSet()
        return when {
            "httprealm" in set && "formactionorigin" in set -> "Firefox"
            "login_uri" in set && "login_password" in set -> "Bitwarden"
            "grouping" in set && "extra" in set && "totp" in set -> "LastPass"
            "username2" in set && "otpsecret" in set -> "Dashlane"
            "otpauth" in set && "title" in set && "url" in set && "tags" !in set -> "Apple Passwords"
            "otpauth" in set && "archived" in set -> "1Password"
            "cardholdername" in set && "cardnumber" in set && "zipcode" in set -> "NordPass"
            "group" in set && "title" in set && "username" in set && "password" in set -> KEEPASS
            setOf("name", "url", "username", "password").all { it in set } -> "Browser CSV"
            else -> null
        }
    }

    internal fun detectDelimiter(text: String): Char {
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        var commas = 0
        var semicolons = 0
        var tabs = 0
        var inQuotes = false
        for (c in firstLine) {
            when {
                c == '"' -> inQuotes = !inQuotes
                inQuotes -> {}
                c == ',' -> commas++
                c == ';' -> semicolons++
                c == '\t' -> tabs++
            }
        }
        return when {
            semicolons > commas && semicolons >= tabs -> ';'
            tabs > commas && tabs > semicolons -> '\t'
            else -> ','
        }
    }

    /** RFC 4180 CSV parser handling quotes, escaped `""`, CRLF, and multiline values. */
    internal fun parseRows(text: String, delimiter: Char = ','): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val len = text.length
        while (i < len) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < len && text[i + 1] == '"') {
                        field.append('"')
                        i += 2
                    } else {
                        inQuotes = false
                        i++
                    }
                } else {
                    field.append(c)
                    i++
                }
            } else {
                when (c) {
                    '"' -> {
                        if (field.isEmpty()) inQuotes = true else field.append(c)
                        i++
                    }
                    delimiter -> {
                        row += field.toString()
                        field.setLength(0)
                        i++
                    }
                    '\r' -> {
                        row += field.toString()
                        field.setLength(0)
                        rows += row
                        row = mutableListOf()
                        i += if (i + 1 < len && text[i + 1] == '\n') 2 else 1
                    }
                    '\n' -> {
                        row += field.toString()
                        field.setLength(0)
                        rows += row
                        row = mutableListOf()
                        i++
                    }
                    else -> {
                        field.append(c)
                        i++
                    }
                }
            }
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row += field.toString()
            rows += row
        }
        return rows
    }
}
