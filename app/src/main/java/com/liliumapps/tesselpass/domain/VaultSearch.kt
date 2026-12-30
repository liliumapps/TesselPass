package com.liliumapps.tesselpass.domain

import com.liliumapps.tesselpass.credentials.Passkeys

/**
 * Full-field vault search and query-operator matcher.
 *
 * Searches across every **non-secret** attribute of an item (title, subtitle, non-secret schema
 * fields, non-secret custom field labels and values, all URLs including `KP2A_URL_n`, Android app
 * ID, folder name & path, attachment filenames, tags, notes, and passkey site/username) while
 * strictly skipping secret fields (passwords, PINs, CVVs, private keys, recovery phrases, TOTP
 * secrets, and protected custom fields).
 *
 * Supports space-separated AND tokens, `"quoted phrases"`, leading `-` negation, and operators:
 * - `tag:<text>`
 * - `url:<text>` / `site:<text>`
 * - `folder:<text>` / `group:<text>` (including `folder:none`)
 * - `type:<text>`
 * - `title:<text>`
 * - `user:<text>` / `username:<text>`
 * - `note:<text>` / `notes:<text>`
 * - `has:totp|otp|2fa|hotp|passkey|attachment|file|url|notes|expiry`
 * - `is:expired|expiring|favorite|fav`
 */
object VaultSearch {

    data class Token(
        val operator: String?,
        val value: String,
        val negated: Boolean = false,
    )

    data class ParsedQuery(
        val tokens: List<Token>,
    ) {
        val isBlank: Boolean get() = tokens.isEmpty()

        /** True when the user explicitly targeted a folder via `folder:` / `group:`. */
        val targetsFolder: Boolean
            get() = tokens.any { !it.negated && (it.operator == "folder" || it.operator == "group") }
    }

    /** Quick operator chips offered while the search bar is focused. */
    val QUICK_OPERATORS: List<String> = listOf(
        "has:totp",
        "has:passkey",
        "has:attachment",
        "is:expired",
        "url:",
        "folder:",
    )

    /** Parse [query] into structured [Token]s, respecting quotes and leading `-` negation. */
    fun parse(query: String): ParsedQuery {
        val raw = query.trim()
        if (raw.isEmpty()) return ParsedQuery(emptyList())
        val tokens = mutableListOf<Token>()
        var i = 0
        val n = raw.length
        while (i < n) {
            while (i < n && raw[i].isWhitespace()) i++
            if (i >= n) break

            var negated = false
            if (raw[i] == '-' && i + 1 < n && !raw[i + 1].isWhitespace()) {
                negated = true
                i++
            }

            // Read either a quoted phrase, or a word that may contain `op:"quoted"` or `op:value`.
            val word = StringBuilder()
            if (raw[i] == '"') {
                i++
                while (i < n && raw[i] != '"') {
                    word.append(raw[i++])
                }
                if (i < n && raw[i] == '"') i++
                val text = word.toString().trim().lowercase()
                if (text.isNotEmpty()) tokens += Token(operator = null, value = text, negated = negated)
            } else {
                var colonIdx = -1
                while (i < n && !raw[i].isWhitespace()) {
                    val ch = raw[i]
                    if (ch == ':' && colonIdx < 0 && word.isNotEmpty()) {
                        colonIdx = word.length
                        word.append(ch)
                        i++
                        // Support key:"quoted value"
                        if (i < n && raw[i] == '"') {
                            i++
                            while (i < n && raw[i] != '"') {
                                word.append(raw[i++])
                            }
                            if (i < n && raw[i] == '"') i++
                            break
                        }
                    } else {
                        word.append(ch)
                        i++
                    }
                }
                val tokenStr = word.toString()
                if (colonIdx > 0) {
                    val op = tokenStr.substring(0, colonIdx).lowercase()
                    val v = tokenStr.substring(colonIdx + 1).trim().lowercase()
                    if (op in KNOWN_OPERATORS) {
                        if (v.isNotEmpty()) {
                            tokens += Token(operator = op, value = v, negated = negated)
                        }
                    } else {
                        val full = tokenStr.lowercase()
                        if (full.isNotEmpty()) tokens += Token(operator = null, value = full, negated = negated)
                    }
                } else {
                    val full = tokenStr.lowercase()
                    if (full.isNotEmpty()) tokens += Token(operator = null, value = full, negated = negated)
                }
            }
        }
        return ParsedQuery(tokens)
    }

    /** Return true if [item] satisfies every token in [parsed]. */
    fun matches(
        item: VaultItem,
        parsed: ParsedQuery,
        foldersById: Map<String, Folder> = emptyMap(),
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        if (parsed.isBlank) return true
        val folder = item.folderId?.let(foldersById::get)
        val passkey by lazy(LazyThreadSafetyMode.NONE) { Passkeys.of(item) }
        return parsed.tokens.all { token ->
            val hit = matchToken(item, folder, passkey, token, now)
            if (token.negated) !hit else hit
        }
    }

    /** Convenience overload that parses [query] and matches [item]. */
    fun matches(
        item: VaultItem,
        query: String,
        foldersById: Map<String, Folder> = emptyMap(),
        now: Long = System.currentTimeMillis(),
    ): Boolean = matches(item, parse(query), foldersById, now)

    private fun matchToken(
        item: VaultItem,
        folder: Folder?,
        passkey: com.liliumapps.tesselpass.credentials.Passkey?,
        token: Token,
        now: Long,
    ): Boolean {
        val q = token.value
        return when (token.operator) {
            "tag" -> item.tags.any { it.lowercase().contains(q) }
            "url", "site" -> item.allUrls.any { it.lowercase().contains(q) } ||
                item.androidAppId?.lowercase()?.contains(q) == true ||
                passkey?.rpId?.lowercase()?.contains(q) == true
            "folder", "group" -> when (q) {
                "none", "unfiled" -> folder == null
                else -> folder != null && (
                    folder.name.lowercase().contains(q) ||
                        folder.path.lowercase().contains(q)
                    )
            }
            "type" -> item.type.name.lowercase().contains(q) ||
                item.type.displayName.lowercase().contains(q)
            "title" -> item.title.lowercase().contains(q)
            "user", "username" -> listOfNotNull(
                item.fields["username"],
                item.fields["email"],
                passkey?.username,
            ).any { it.lowercase().contains(q) }
            "note", "notes" -> item.notes.lowercase().contains(q)
            "has" -> when (q) {
                "totp", "otp", "2fa", "code" -> item.hasTotp
                "hotp" -> item.isHotp
                "passkey", "webauthn" -> passkey != null
                "attachment", "attachments", "file", "files" -> item.attachments.isNotEmpty()
                "url", "urls", "website", "site" -> item.allUrls.isNotEmpty()
                "note", "notes" -> item.notes.isNotBlank()
                "expiry", "expires", "expiration" -> item.expiresAt != null
                else -> false
            }
            "is" -> when (q) {
                "expired" -> item.isExpired(now)
                "expiring" -> item.isExpired(now) || SecurityAnalyzer.expiresSoon(item, now)
                "favorite", "favourite", "fav", "starred" -> item.favorite
                else -> false
            }
            else -> matchesFreeText(item, folder, passkey, q)
        }
    }

    private fun matchesFreeText(
        item: VaultItem,
        folder: Folder?,
        passkey: com.liliumapps.tesselpass.credentials.Passkey?,
        q: String,
    ): Boolean {
        if (item.title.lowercase().contains(q)) return true
        if (item.subtitle.lowercase().contains(q)) return true
        if (item.notes.lowercase().contains(q)) return true
        if (item.tags.any { it.lowercase().contains(q) }) return true
        if (item.allUrls.any { it.lowercase().contains(q) }) return true
        if (item.androidAppId?.lowercase()?.contains(q) == true) return true
        if (folder != null && (folder.name.lowercase().contains(q) || folder.path.lowercase().contains(q))) return true
        if (item.attachments.any { it.name.lowercase().contains(q) }) return true
        if (passkey != null && (passkey.rpId.lowercase().contains(q) || passkey.username.lowercase().contains(q))) return true

        // Every non-secret schema field (e.g. SSID, host, database, bank, email, cardholder, coin, service).
        for (spec in item.type.schema) {
            if (!spec.isSecret) {
                val value = item.fields[spec.key]
                if (!value.isNullOrBlank() && value.lowercase().contains(q)) return true
            }
        }
        // Every non-secret custom field (both label and value), skipping raw KPEX_PASSKEY_* internals.
        for (cf in item.customFields) {
            if (!cf.secret && !Passkeys.isPasskeyField(cf.label)) {
                if (cf.label.lowercase().contains(q) || cf.value.lowercase().contains(q)) return true
            }
        }
        return false
    }

    private val KNOWN_OPERATORS = setOf(
        "tag",
        "url", "site",
        "folder", "group",
        "type",
        "title",
        "user", "username",
        "note", "notes",
        "has",
        "is",
    )
}
