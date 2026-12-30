package com.liliumapps.tesselpass.domain

import com.liliumapps.tesselpass.security.PasswordStrength
import java.util.concurrent.TimeUnit

/**
 * A single flagged item in the security dashboard. The UI words the detail from [level]
 * (weak: how weak) and [count] (reused: items sharing the password; short: its length;
 * old: days since it changed).
 */
data class SecurityIssue(
    val itemId: String,
    val title: String,
    val kind: IssueKind,
    val level: PasswordStrength.Level? = null,
    val count: Int = 0,
)

enum class IssueKind(val label: String, val weight: Int) {
    WEAK("Weak password", 12),
    REUSED("Reused password", 15),
    OLD("Old password", 6),
    SHORT("Too short", 8),
    EXPIRED("Expired", 6),
    /** Expires within [SecurityAnalyzer.EXPIRING_SOON_DAYS]; a heads-up, not counted in the score. */
    EXPIRING_SOON("Expires soon", 0),
    /** Saved more than once; see [DuplicateGroup]. Not counted in the score. */
    DUPLICATE("Duplicate", 0),
}

/**
 * Entries that look like the same account saved more than once: same type, site and username.
 * [items] are newest first. Not a security problem, so not counted in the score.
 */
data class DuplicateGroup(val key: String, val items: List<SecurityIssue>)

data class SecurityReport(
    val score: Int,                        // 0..100
    val total: Int,
    val weak: List<SecurityIssue>,
    val reused: List<SecurityIssue>,
    val old: List<SecurityIssue>,
    val short: List<SecurityIssue>,
    val expired: List<SecurityIssue> = emptyList(),
    /** Not yet expired, but will be within [SecurityAnalyzer.EXPIRING_SOON_DAYS]; [SecurityIssue.count] is days left. */
    val expiringSoon: List<SecurityIssue> = emptyList(),
    val duplicates: List<DuplicateGroup> = emptyList(),
) {
    /** Number of distinct items with at least one issue (an item can be both weak and short). */
    val issueCount: Int
        get() = (weak + reused + old + short + expired).map { it.itemId }.distinct().size
    val grade: String
        get() = when {
            score >= 90 -> "A"
            score >= 75 -> "B"
            score >= 60 -> "C"
            score >= 40 -> "D"
            else -> "E"
        }
}

/**
 * Analyzes decrypted items for common password-hygiene problems. Items marked "exclude from
 * reports" (KeePassXC's QualityCheck = false) are skipped, as KeePassXC's own report does.
 */
object SecurityAnalyzer {

    private val OLD_THRESHOLD_MS = TimeUnit.DAYS.toMillis(180)

    /** How far ahead an expiry date counts as "expires soon". */
    const val EXPIRING_SOON_DAYS = 30
    private val EXPIRING_SOON_MS = TimeUnit.DAYS.toMillis(EXPIRING_SOON_DAYS.toLong())

    /** True when [item] isn't expired yet but will be within [EXPIRING_SOON_DAYS] of [now]. */
    fun expiresSoon(item: VaultItem, now: Long): Boolean {
        val at = item.expiresAt ?: return false
        return at > now && at - now <= EXPIRING_SOON_MS
    }

    /** Whole days until [item] expires, rounded up (1 for "later today"). */
    fun daysLeft(item: VaultItem, now: Long): Int {
        val at = item.expiresAt ?: return 0
        return ((at - now + TimeUnit.DAYS.toMillis(1) - 1) / TimeUnit.DAYS.toMillis(1)).toInt().coerceAtLeast(0)
    }

    /**
     * What makes two entries the same account: type, site (its host without "www.", else the
     * title) and username, ignoring case. Null for entries with neither a site nor a username,
     * which can't be told apart from merely similar ones.
     */
    fun duplicateKey(item: VaultItem): String? {
        val username = (item.fields["username"] ?: item.fields["email"]).orEmpty().trim().lowercase()
        val host = item.url?.let(::hostOf)
        if (username.isEmpty() && host == null) return null
        val site = host ?: item.title.trim().lowercase().ifEmpty { return null }
        return "${item.type.name}|$site|$username"
    }

    /** The host of [url], lowercased and without "www."; null when there isn't one. */
    internal fun hostOf(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(VaultItem.ANDROID_APP_SCHEME, ignoreCase = true)) {
            return trimmed.takeIf { it.isNotEmpty() }?.lowercase()
        }
        val noScheme = trimmed.substringAfter("://", trimmed)
        val authority = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@')
        val host = if (authority.startsWith('[')) {
            val end = authority.indexOf(']')
            if (end > 1) authority.substring(0, end + 1).lowercase() else return null
        } else {
            authority.substringBefore(':').lowercase().removePrefix("www.")
        }
        return host.ifEmpty { null }
    }

    /** Groups of [items] (in the vault, not the trash or excluded from reports) that look like the same account. */
    fun duplicates(items: List<VaultItem>): List<DuplicateGroup> =
        items.filter { !it.deleted && !it.excludeFromReports }
            .mapNotNull { item -> duplicateKey(item)?.let { it to item } }
            .groupBy({ it.first }, { it.second })
            .filter { it.value.size > 1 }
            .map { (key, group) ->
                DuplicateGroup(
                    key,
                    group.sortedByDescending { it.updatedAt }
                        .map { SecurityIssue(it.id, it.title, IssueKind.DUPLICATE, count = group.size) },
                )
            }
            .sortedBy { it.items.first().title.lowercase() }

    fun analyze(items: List<VaultItem>, now: Long): SecurityReport {
        val active = items.filter { !it.deleted && !it.excludeFromReports }
        // Only real passwords and keys: a card's CVV or a PIN is short by design, and pure
        // KeePass {REF:...} references point to another entry's password rather than reusing a copy.
        fun secretOf(item: VaultItem) = (item.fields["password"] ?: item.fields["key"])
            ?.takeUnless(FieldReferences::isPureReference)
        val withSecret = active.filter { !secretOf(it).isNullOrEmpty() }

        val weak = mutableListOf<SecurityIssue>()
        val reused = mutableListOf<SecurityIssue>()
        val old = mutableListOf<SecurityIssue>()
        val short = mutableListOf<SecurityIssue>()

        // Reuse detection.
        val bySecret = withSecret.groupBy { secretOf(it) }
        val reusedSecrets = bySecret.filter { it.value.size > 1 }.keys

        for (item in withSecret) {
            val secret = secretOf(item)!!
            val eval = PasswordStrength.evaluate(secret)
            when (eval.level) {
                PasswordStrength.Level.Critical, PasswordStrength.Level.Weak ->
                    weak += SecurityIssue(item.id, item.title, IssueKind.WEAK, level = eval.level)
                else -> {}
            }
            if (secret.length < 8) {
                short += SecurityIssue(item.id, item.title, IssueKind.SHORT, count = secret.length)
            }
            if (secret in reusedSecrets) {
                val count = bySecret[secret]!!.size
                reused += SecurityIssue(item.id, item.title, IssueKind.REUSED, count = count)
            }
            val age = item.passwordUpdatedAt.takeIf { it > 0 } ?: item.updatedAt
            if (age > 0 && now - age > OLD_THRESHOLD_MS) {
                val days = TimeUnit.MILLISECONDS.toDays(now - age)
                old += SecurityIssue(item.id, item.title, IssueKind.OLD, count = days.toInt())
            }
        }

        val expired = active
            .filter { it.isExpired(now) }
            .map { SecurityIssue(it.id, it.title, IssueKind.EXPIRED) }
        val expiringSoon = active
            .filter { expiresSoon(it, now) }
            .sortedBy { it.expiresAt }
            .map { SecurityIssue(it.id, it.title, IssueKind.EXPIRING_SOON, count = daysLeft(it, now)) }

        // Score: start at 100, subtract weighted penalties, floor at 0.
        val penalty = expired.size * IssueKind.EXPIRED.weight +
            weak.size * IssueKind.WEAK.weight +
            reused.distinctBy { it.itemId }.size * IssueKind.REUSED.weight +
            old.size * IssueKind.OLD.weight +
            short.size * IssueKind.SHORT.weight
        val denom = maxOf(withSecret.size, expired.size, 1) * 20
        val score = if (withSecret.isEmpty() && expired.isEmpty()) 100
        else (100 - (penalty * 100.0 / denom)).toInt().coerceIn(0, 100)

        return SecurityReport(
            score = score,
            total = withSecret.size,
            weak = weak,
            reused = reused.distinctBy { it.itemId },
            old = old,
            short = short,
            expired = expired,
            expiringSoon = expiringSoon,
            duplicates = duplicates(items),
        )
    }
}
