package com.liliumapps.tesselpass.transfer.authenticator

import com.liliumapps.tesselpass.autofill.AutofillMatcher
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.Base32
import com.liliumapps.tesselpass.security.Totp
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.CharBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** One token read from another authenticator app's export. */
data class ImportedToken(
    val issuer: String,
    val account: String,
    val secretBase32: String,
    val kind: Kind,
    val algorithm: String = "SHA1",
    val digits: Int = 6,
    val period: Int = 30,
    val note: String = "",
    val counter: Long = 0L,
) {
    enum class Kind { TOTP, STEAM, HOTP, UNSUPPORTED }

    override fun toString(): String = "ImportedToken($kind)"
}

/** What an export held: the tokens, and how many entries couldn't be read at all. */
data class OtpImportFile(val tokens: List<ImportedToken>, val unreadable: Int = 0)

/** An export as read from disk: ready, or waiting for its password. */
sealed interface OtpBackup {
    data class Plain(val file: OtpImportFile) : OtpBackup

    /** [decrypt] throws [OtpWrongPasswordException] for a wrong password. */
    class Encrypted(private val open: (CharArray) -> OtpImportFile) : OtpBackup {
        fun decrypt(password: CharArray): OtpImportFile = open(password)
    }
}

class OtpWrongPasswordException : Exception("Wrong password")

/** The file isn't an export this importer understands, or is damaged. */
class OtpFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** What an import will do, shown before anything is written. */
data class OtpImportPlan(
    val items: List<VaultItem>,
    /** Every entry in the export, readable or not. */
    val found: Int,
    /** Secrets the vault (or an earlier token in the same export) already has. */
    val duplicates: Int,
    /** Counter-based (HOTP) tokens, which Tessel Pass can't generate. */
    val counterBased: Int,
    /** Other kinds (mOTP, Yandex…), or algorithms and lengths Tessel Pass can't generate. */
    val unsupported: Int,
    val unreadable: Int,
    /** Existing Login items updated in place by attaching a matched TOTP code. */
    val attachedItems: List<VaultItem> = emptyList(),
) {
    val skipped: Int get() = duplicates + counterBased + unsupported + unreadable
    val totalImported: Int get() = items.size + attachedItems.size
}

/** Turns exported tokens into Login items (or attaches them to matching existing logins). */
object OtpImport {

    private val algorithms = setOf("SHA1", "SHA256", "SHA512")

    /**
     * The import of [file] into a vault holding [existing]: a token is skipped when its secret
     * is already on an item that isn't in the trash. When [attachToExisting] is true, tokens that
     * unambiguously match an existing Login without a one-time code are attached to it instead of
     * creating a duplicate entry. [fallbackTitle] names tokens with neither issuer nor account.
     */
    fun plan(
        file: OtpImportFile,
        existing: List<VaultItem>,
        fallbackTitle: String,
        now: Long,
        attachToExisting: Boolean = false,
    ): OtpImportPlan {
        val seen = existing.asSequence()
            .filter { !it.deleted }
            .mapNotNull { it.totpSecret?.let(::secretKey) }
            .toMutableSet()
        val eligibleLogins = if (attachToExisting) {
            existing.filter { !it.deleted && it.type == ItemType.LOGIN && !it.hasTotp }
        } else {
            emptyList()
        }
        val claimedIds = mutableSetOf<String>()
        var duplicates = 0
        var counterBased = 0
        var unsupported = 0
        var unreadable = file.unreadable
        val items = mutableListOf<VaultItem>()
        val attached = mutableListOf<VaultItem>()
        for (token in file.tokens) {
            when {
                !isSupported(token) -> unsupported++
                else -> {
                    val key = secretKey(token.secretBase32)
                    when {
                        key == null -> unreadable++
                        !seen.add(key) -> duplicates++
                        else -> {
                            val match = if (attachToExisting) {
                                findMatchingLogin(token, eligibleLogins, claimedIds)
                            } else {
                                null
                            }
                            if (match != null) {
                                claimedIds += match.id
                                attached += attachToken(match, token, key, now)
                            } else {
                                items += toItem(token, fallbackTitle, now)
                            }
                        }
                    }
                }
            }
        }
        return OtpImportPlan(
            items = items,
            found = file.tokens.size + file.unreadable,
            duplicates = duplicates,
            counterBased = counterBased,
            unsupported = unsupported,
            unreadable = unreadable,
            attachedItems = attached,
        )
    }

    private fun findMatchingLogin(
        token: ImportedToken,
        candidates: List<VaultItem>,
        claimedIds: Set<String>,
    ): VaultItem? {
        val available = candidates.filter { it.id !in claimedIds }
        if (available.isEmpty()) return null
        val issuer = normalizeBrand(token.issuer)
        val issuerWords = words(token.issuer)
        val issuerDomain = siteDomain(token.issuer)
        val account = token.account.trim().lowercase()

        // Whole names only: "Meta" is not "MetaMask", and "X" is not every site with an x in it.
        fun exactSite(item: VaultItem): Boolean =
            issuer.isNotEmpty() && (normalizeBrand(item.title) == issuer || item.allUrls.any { siteName(it) == issuer || (issuerDomain != null && siteDomain(it) == issuerDomain) })

        fun siteMatches(item: VaultItem): Boolean =
            exactSite(item) || (issuerWords.isNotEmpty() && words(item.title).take(issuerWords.size) == issuerWords)

        fun userMatches(item: VaultItem): Boolean {
            if (account.isEmpty()) return false
            val user = item.fields["username"].orEmpty().trim().lowercase()
            return user.isNotEmpty() && user == account
        }

        // Priority 1: Both site/issuer AND username match.
        val both = available.filter { siteMatches(it) && userMatches(it) }
        if (both.size == 1) return both.single()
        if (both.size > 1) return both.filter(::exactSite).maxByOrNull { it.updatedAt }

        // Priority 2: Site/issuer matches uniquely, and username doesn't conflict.
        if (issuer.isNotEmpty()) {
            val bySite = available.filter { siteMatches(it) }
            if (bySite.size == 1) {
                val itemUser = bySite.single().fields["username"].orEmpty().trim().lowercase()
                if (account.isEmpty() || itemUser.isEmpty() || itemUser == account) {
                    return bySite.single()
                }
            }
        }
        return null
    }

    private fun normalizeBrand(raw: String): String =
        raw.lowercase().filter(Char::isLetterOrDigit)

    private fun words(raw: String): List<String> =
        raw.lowercase().split(wordBreak).filter { it.isNotEmpty() }

    private val wordBreak = Regex("[^\\p{L}\\p{N}]+")

    /** `github.com` for `https://gist.github.com/x`; null when [url] names no website. */
    private fun siteDomain(url: String): String? =
        AutofillMatcher.normalizeHost(url)?.takeIf { '.' in it }?.let { AutofillMatcher.registrableDomain(it) ?: it }

    /** `github` for `https://gist.github.com/x`. */
    private fun siteName(url: String): String? =
        siteDomain(url)?.substringBefore('.')?.let(::normalizeBrand)

    private fun attachToken(existing: VaultItem, token: ImportedToken, key: String, now: Long): VaultItem {
        val steam = token.kind == ImportedToken.Kind.STEAM
        val hotp = token.kind == ImportedToken.Kind.HOTP
        return existing.copy(
            totpSecret = key,
            totpDigits = if (steam) Totp.STEAM_DIGITS else token.digits,
            totpPeriod = token.period,
            totpAlgorithm = if (steam) "SHA1" else token.algorithm,
            totpSteam = steam,
            totpCounter = if (hotp) token.counter.coerceAtLeast(0L) else null,
            updatedAt = now,
        )
    }

    /** The same secret however it's written (case, spaces, padding); null if it isn't Base32. */
    fun secretKey(base32: String): String? =
        Base32.decode(base32).takeIf { it.isNotEmpty() }?.let(Base32::encode)

    private fun isSupported(token: ImportedToken): Boolean = when (token.kind) {
        ImportedToken.Kind.TOTP -> token.algorithm in algorithms && token.digits in 4..9 && token.period in 1..86_400
        ImportedToken.Kind.HOTP -> token.algorithm in algorithms && token.digits in 4..9 && token.counter >= 0L
        ImportedToken.Kind.STEAM -> token.period in 1..86_400
        else -> false
    }

    fun toItem(token: ImportedToken, fallbackTitle: String, now: Long): VaultItem {
        val steam = token.kind == ImportedToken.Kind.STEAM
        val hotp = token.kind == ImportedToken.Kind.HOTP
        return VaultItem(
            type = ItemType.LOGIN,
            title = token.issuer.trim().ifBlank { token.account.trim() }.ifBlank { fallbackTitle },
            fields = token.account.trim().takeIf { it.isNotEmpty() }?.let { mapOf("username" to it) }.orEmpty(),
            totpSecret = secretKey(token.secretBase32),
            totpDigits = if (steam) Totp.STEAM_DIGITS else token.digits,
            totpPeriod = token.period,
            totpAlgorithm = if (steam) "SHA1" else token.algorithm,
            totpSteam = steam,
            totpCounter = if (hotp) token.counter.coerceAtLeast(0L) else null,
            notes = token.note.trim(),
            createdAt = now,
            updatedAt = now,
            passwordUpdatedAt = now,
        )
    }
}

/** A JSON string value; "" when it's missing or null (where `optString` says "null"). */
internal fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)

/** AES-256-GCM and password helpers shared by the encrypted formats. */
internal object OtpCrypto {

    /** Decrypt [ciphertextAndTag]; a wrong key shows up as [OtpWrongPasswordException]. */
    fun gcmDecrypt(key: ByteArray, nonce: ByteArray, ciphertextAndTag: ByteArray): ByteArray {
        if (key.size != 32 || nonce.isEmpty() || ciphertextAndTag.size < 16) throw OtpFormatException("Bad encryption parameters")
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                doFinal(ciphertextAndTag)
            }
        } catch (e: AEADBadTagException) {
            throw OtpWrongPasswordException()
        }
    }

    /** UTF-8 bytes of [password] without making a String; the caller clears them. */
    fun utf8(password: CharArray): ByteArray {
        val buffer: ByteBuffer = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(password))
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        if (buffer.hasArray()) buffer.array().fill(0)
        return bytes
    }

    fun hex(value: String): ByteArray {
        val clean = value.trim()
        if (clean.length % 2 != 0) throw OtpFormatException("Bad hex")
        return ByteArray(clean.length / 2) {
            val hi = Character.digit(clean[it * 2], 16)
            val lo = Character.digit(clean[it * 2 + 1], 16)
            if (hi < 0 || lo < 0) throw OtpFormatException("Bad hex")
            ((hi shl 4) or lo).toByte()
        }
    }
}
