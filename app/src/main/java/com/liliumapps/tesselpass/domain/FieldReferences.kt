package com.liliumapps.tesselpass.domain

import com.liliumapps.tesselpass.security.Totp

/**
 * Resolves standard KeePass field references and entry placeholders:
 * - `{REF:<WantedField>@<SearchIn>:<Text>}` where fields are `T` (Title), `U` (UserName),
 *   `P` (Password), `A` (URL), `N` (Notes), `I` (UUID), and `SearchIn` also accepts `O` (other/custom fields).
 * - Entry self-placeholders: `{TITLE}`, `{USERNAME}`, `{PASSWORD}`, `{URL}`, `{NOTES}`,
 *   `{S:<CustomField>}`, and `{TOTP}`.
 *
 * Resolution is cycle-safe (capped at [MAX_DEPTH]) and non-destructive: the raw reference text
 * stays untouched in KDBX on disk and in the editor while display, copy, autofill and Credential
 * Manager use the resolved value.
 */
object FieldReferences {

    private const val MAX_DEPTH = 8

    private val refPattern = Regex("""\{REF:([TUPANI])@([TUPANIO]):([^}]+)\}""", RegexOption.IGNORE_CASE)
    private val customFieldPattern = Regex("""\{S:([^}]+)\}""", RegexOption.IGNORE_CASE)
    private val simplePlaceholderPattern = Regex("""\{(TITLE|USERNAME|PASSWORD|URL|NOTES|TOTP)\}""", RegexOption.IGNORE_CASE)

    /** True when [value] contains any KeePass `{REF:...}` or `{...}` placeholder. */
    fun hasReference(value: String): Boolean {
        if ('{' !in value) return false
        return refPattern.containsMatchIn(value) ||
            customFieldPattern.containsMatchIn(value) ||
            simplePlaceholderPattern.containsMatchIn(value)
    }

    /** True when the entire trimmed value is a single `{REF:...}` reference. */
    fun isPureReference(value: String): Boolean {
        val trimmed = value.trim()
        return trimmed.startsWith("{REF:", ignoreCase = true) &&
            trimmed.endsWith("}") &&
            refPattern.matches(trimmed)
    }

    /** Resolve references inside [value] in the context of [owner] and all active vault [items]. */
    fun resolve(
        value: String,
        owner: VaultItem,
        items: List<VaultItem>,
        nowMillis: Long? = null,
    ): String {
        if ('{' !in value) return value
        return resolveInternal(value, owner, items, nowMillis, depth = 0, visited = emptySet())
    }

    private fun resolveInternal(
        value: String,
        owner: VaultItem,
        items: List<VaultItem>,
        nowMillis: Long?,
        depth: Int,
        visited: Set<String>,
    ): String {
        if ('{' !in value || depth >= MAX_DEPTH) return value
        var current = value

        // 1. Cross-entry {REF:Wanted@SearchIn:Text}
        if (refPattern.containsMatchIn(current)) {
            current = refPattern.replace(current) { match ->
                val wanted = match.groupValues[1].uppercase()[0]
                val searchIn = match.groupValues[2].uppercase()[0]
                val query = match.groupValues[3]
                val key = "$wanted@$searchIn:$query".lowercase()
                if (key in visited) return@replace match.value
                val target = findEntry(items, searchIn, query) ?: return@replace match.value
                val raw = readStandardField(target, wanted) ?: return@replace match.value
                resolveInternal(raw, target, items, nowMillis, depth + 1, visited + key)
            }
        }

        // 2. Self custom-field placeholders {S:FieldName}
        if (customFieldPattern.containsMatchIn(current)) {
            current = customFieldPattern.replace(current) { match ->
                val fieldName = match.groupValues[1]
                val key = "s:${owner.id}:$fieldName".lowercase()
                if (key in visited) return@replace match.value
                val raw = readNamedField(owner, fieldName) ?: return@replace match.value
                resolveInternal(raw, owner, items, nowMillis, depth + 1, visited + key)
            }
        }

        // 3. Self standard placeholders {TITLE}, {USERNAME}, {PASSWORD}, {URL}, {NOTES}, {TOTP}
        if (simplePlaceholderPattern.containsMatchIn(current)) {
            current = simplePlaceholderPattern.replace(current) { match ->
                val token = match.groupValues[1].uppercase()
                val key = "self:${owner.id}:$token"
                if (key in visited) return@replace match.value
                val raw = when (token) {
                    "TITLE" -> owner.title
                    "USERNAME" -> owner.fields["username"].orEmpty()
                    "PASSWORD" -> owner.fields["password"].orEmpty()
                    "URL" -> owner.url.orEmpty()
                    "NOTES" -> owner.notes
                    "TOTP" -> if (owner.hasTotp && nowMillis != null) {
                        val cfg = Totp.Config(
                            secretBase32 = owner.totpSecret.orEmpty(),
                            digits = owner.totpDigits,
                            periodSeconds = owner.totpPeriod,
                            algorithm = owner.totpAlgorithm,
                            steam = owner.totpSteam,
                            counter = owner.totpCounter,
                        )
                        runCatching { Totp.generate(cfg, nowMillis) }.getOrDefault(match.value)
                    } else {
                        return@replace match.value
                    }
                    else -> return@replace match.value
                }
                resolveInternal(raw, owner, items, nowMillis, depth + 1, visited + key)
            }
        }

        return current
    }

    private fun findEntry(items: List<VaultItem>, searchIn: Char, query: String): VaultItem? {
        val active = items.filter { !it.deleted }
        if (searchIn == 'I') {
            val cleanQuery = query.replace("-", "").trim().lowercase()
            return active.firstOrNull { it.id.replace("-", "").lowercase() == cleanQuery }
        }
        val q = query.trim()
        if (q.isEmpty()) return null
        // Exact case-insensitive match first, then substring match (KeePass 2 behavior).
        val exact = active.firstOrNull { candidateMatches(it, searchIn, q, exact = true) }
        if (exact != null) return exact
        return active.firstOrNull { candidateMatches(it, searchIn, q, exact = false) }
    }

    private fun candidateMatches(item: VaultItem, searchIn: Char, query: String, exact: Boolean): Boolean {
        fun match(text: String?): Boolean {
            if (text.isNullOrEmpty()) return false
            return if (exact) text.equals(query, ignoreCase = true) else text.contains(query, ignoreCase = true)
        }
        return when (searchIn) {
            'T' -> match(item.title)
            'U' -> match(item.fields["username"])
            'P' -> match(item.fields["password"])
            'A' -> item.allUrls.any(::match)
            'N' -> match(item.notes)
            'O' -> item.customFields.any { match(it.value) } || item.fields.values.any(::match)
            else -> false
        }
    }

    private fun readStandardField(item: VaultItem, code: Char): String? = when (code) {
        'T' -> item.title
        'U' -> item.fields["username"].orEmpty()
        'P' -> item.fields["password"].orEmpty()
        'A' -> item.url.orEmpty()
        'N' -> item.notes
        'I' -> item.id.replace("-", "").uppercase()
        else -> null
    }

    private fun readNamedField(item: VaultItem, name: String): String? {
        item.customFields.firstOrNull { it.label.equals(name, ignoreCase = true) }?.let { return it.value }
        val spec = item.type.schema.firstOrNull {
            it.attribute.equals(name, ignoreCase = true) || it.key.equals(name, ignoreCase = true) || it.label.equals(name, ignoreCase = true)
        }
        return spec?.let { item.fields[it.key] }
    }
}
