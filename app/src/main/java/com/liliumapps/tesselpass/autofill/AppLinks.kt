package com.liliumapps.tesselpass.autofill

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import java.security.MessageDigest

/**
 * Which apps and websites a login belongs to, stored in KeePassDX-compatible format (DOC-A1):
 * - App IDs in `AndroidApp`, `AndroidApp_1`, `AndroidApp_2`, … (plus reading `androidapp://` URLs
 *   in `URL`, `URL_n`, `KP2A_URL_n`, and `AndroidApp`).
 * - Each linked app's SHA-256 signing certificate in the matching indexed `AndroidApp Signature`,
 *   `AndroidApp Signature_1`, … field as colon-separated uppercase hex (`AA:BB:…`), while also
 *   reading legacy Tessel Pass `pkg=hex` lines for backwards compatibility.
 * - Non-LOGIN items store `AndroidApp` in `customFields` so `KdbxMapper` preserves it.
 */
object AppLinks {

    const val APP_FIELD = "AndroidApp"
    const val SIGNATURE_FIELD = "AndroidApp Signature"
    private val INDEXED_APP = Regex("AndroidApp(?:_(\\d+))?")
    private val INDEXED_SIG = Regex("AndroidApp Signature(?:_(\\d+))?")

    /** Normalize a raw `AndroidApp` value (stripping optional `androidapp://` prefix). */
    private fun cleanPkg(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val pkg = if (trimmed.startsWith(VaultItem.ANDROID_APP_SCHEME, ignoreCase = true)) {
            trimmed.substring(VaultItem.ANDROID_APP_SCHEME.length).trim('/')
        } else {
            trimmed
        }
        return pkg.takeIf(AutofillMatcher::isValidPackageId)
    }

    /** Normalize a hex SHA-256 signature (colon-separated or plain) to 64 lowercase hex chars, or null. */
    internal fun normalizeSignature(raw: String?): String? {
        val clean = raw?.replace(":", "")?.replace(Regex("\\s+"), "")?.lowercase() ?: return null
        return clean.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /** Format a 64-char hex digest into KeePassDX's colon-separated uppercase hex (`AA:BB:...`). */
    internal fun formatColonHex(hex: String): String {
        val clean = normalizeSignature(hex)?.uppercase() ?: return hex
        return clean.chunked(2).joinToString(":")
    }

    /** Every app ID linked to [item] across `AndroidApp`/`AndroidApp_n` and `androidapp://` URLs. */
    fun appIds(item: VaultItem): List<String> = buildList {
        cleanPkg(item.fields["appId"])?.let(::add)
        item.customFields
            .filter { INDEXED_APP.matches(it.label) }
            .forEach { field -> cleanPkg(field.value)?.let(::add) }
        item.allUrls
            .filter { it.startsWith(VaultItem.ANDROID_APP_SCHEME, ignoreCase = true) }
            .forEach { url -> cleanPkg(url)?.let(::add) }
    }.distinct()

    /**
     * The normalized 64-char lowercase SHA-256 certificate recorded for [pkg], if any.
     * Supports both KeePassDX indexed `AndroidApp` / `AndroidApp Signature` (`_n`) colon-hex pairs
     * and legacy Tessel Pass `pkg=hex` lines.
     */
    fun recordedSignature(item: VaultItem, pkg: String): String? {
        // 1. Indexed KeePassDX slot matching pkg.
        val slotSuffix = findAppSlotSuffix(item, pkg)
        if (slotSuffix != null) {
            val sigLabel = "$SIGNATURE_FIELD$slotSuffix"
            val value = item.customFields.firstOrNull { it.label == sigLabel }?.value
            if (value != null) {
                parseSignatureForPkg(value, pkg)?.let { return it }
            }
        }
        // 2. Legacy multi-line `pkg=hex` fallback in any `AndroidApp Signature` field.
        for (field in item.customFields.filter { it.label == SIGNATURE_FIELD || INDEXED_SIG.matches(it.label) }) {
            for (line in field.value.lines()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("$pkg=")) {
                    normalizeSignature(trimmed.substringAfter('='))?.let { return it }
                }
            }
        }
        return null
    }

    private fun parseSignatureForPkg(value: String, pkg: String): String? {
        if ('=' in value) {
            for (line in value.lines()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("$pkg=")) {
                    return normalizeSignature(trimmed.substringAfter('='))
                }
            }
            return null
        }
        return normalizeSignature(value)
    }

    /** Returns `""` for `AndroidApp`, `"_n"` for `AndroidApp_n`, or null if [pkg] has no slot. */
    private fun findAppSlotSuffix(item: VaultItem, pkg: String): String? {
        if (cleanPkg(item.fields["appId"]) == pkg) return ""
        for (field in item.customFields) {
            val m = INDEXED_APP.matchEntire(field.label) ?: continue
            if (cleanPkg(field.value) == pkg) {
                val n = m.groupValues[1]
                return if (n.isEmpty()) "" else "_$n"
            }
        }
        return null
    }

    /** Link [pkg] to [item] in KeePassDX-compatible indexed format, recording its signing certificate. */
    fun withApp(item: VaultItem, pkg: String, signature: String?, now: Long): VaultItem {
        val cleanSig = signature?.let(::normalizeSignature)
        var result = migrateLegacySignatureLines(item)
        var suffix = findAppSlotSuffix(result, pkg)
        if (suffix == null) {
            val slot0Occupied = cleanPkg(result.fields["appId"]) != null ||
                result.customFields.any { (it.label == APP_FIELD || it.label == SIGNATURE_FIELD) && it.value.isNotBlank() }
            if (!slot0Occupied) {
                suffix = ""
                result = if (result.type == ItemType.LOGIN) {
                    result.copy(fields = result.fields + ("appId" to pkg))
                } else {
                    upsertCustomField(result, APP_FIELD, pkg)
                }
            } else {
                val n = nextAppIndex(result)
                suffix = "_$n"
                result = result.copy(customFields = result.customFields + CustomField("${APP_FIELD}_$n", pkg))
            }
        }
        if (cleanSig != null && recordedSignature(result, pkg) == null) {
            val sigLabel = "$SIGNATURE_FIELD$suffix"
            result = upsertCustomField(result, sigLabel, formatColonHex(cleanSig))
        }
        return result.copy(updatedAt = now)
    }

    /**
     * If an older Tessel Pass vault stored multiple `pkg=hex` lines inside `AndroidApp Signature`,
     * migrate them cleanly into indexed KeePassDX `AndroidApp(_n)` + `AndroidApp Signature(_n)`
     * pairs so no existing app pin is lost when writing KeePassDX format.
     */
    private fun migrateLegacySignatureLines(item: VaultItem): VaultItem {
        val legacyField = item.customFields.firstOrNull { it.label == SIGNATURE_FIELD && '=' in it.value }
            ?: return item
        val pairs = legacyField.value.lines()
            .map { it.trim() }
            .filter { '=' in it }
            .mapNotNull { line ->
                val p = cleanPkg(line.substringBefore('=')) ?: return@mapNotNull null
                val s = normalizeSignature(line.substringAfter('=')) ?: return@mapNotNull null
                p to s
            }
        if (pairs.isEmpty()) return item
        var result = item.copy(customFields = item.customFields.filterNot { it === legacyField })
        for ((p, s) in pairs) {
            var suffix = findAppSlotSuffix(result, p)
            if (suffix == null) {
                val slot0Occupied = cleanPkg(result.fields["appId"]) != null ||
                    result.customFields.any { (it.label == APP_FIELD || it.label == SIGNATURE_FIELD) && it.value.isNotBlank() }
                if (!slot0Occupied) {
                    suffix = ""
                    result = if (result.type == ItemType.LOGIN) {
                        result.copy(fields = result.fields + ("appId" to p))
                    } else {
                        upsertCustomField(result, APP_FIELD, p)
                    }
                } else {
                    val n = nextAppIndex(result)
                    suffix = "_$n"
                    result = result.copy(customFields = result.customFields + CustomField("${APP_FIELD}_$n", p))
                }
            }
            result = upsertCustomField(result, "$SIGNATURE_FIELD$suffix", formatColonHex(s))
        }
        return result
    }

    private fun upsertCustomField(item: VaultItem, label: String, value: String): VaultItem {
        val idx = item.customFields.indexOfFirst { it.label == label }
        return if (idx >= 0) {
            item.copy(customFields = item.customFields.mapIndexed { i, f -> if (i == idx) f.copy(value = value) else f })
        } else {
            item.copy(customFields = item.customFields + CustomField(label, value))
        }
    }

    private fun nextAppIndex(item: VaultItem): Int {
        val usedApp = item.customFields.mapNotNull { INDEXED_APP.matchEntire(it.label)?.groupValues?.get(1)?.toIntOrNull() }
        val usedSig = item.customFields.mapNotNull { INDEXED_SIG.matchEntire(it.label)?.groupValues?.get(1)?.toIntOrNull() }
        return ((usedApp + usedSig).maxOrNull() ?: 0) + 1
    }

    /** Link a website to [item]: its main URL when empty, otherwise an extra URL. */
    fun withWebsite(item: VaultItem, domain: String, now: Long): VaultItem {
        val host = AutofillMatcher.normalizeHost(domain) ?: return item
        if (item.allUrls.any { AutofillMatcher.normalizeHost(it) == host }) return item
        val url = "https://$host"
        val hasUrlField = item.type.schema.any { it.key == "url" }
        val updated = if (hasUrlField && item.fields["url"].isNullOrBlank()) {
            item.copy(fields = item.fields + ("url" to url))
        } else {
            item.copy(customFields = item.customFields + CustomField(nextUrlLabel(item), url))
        }
        return updated.copy(updatedAt = now)
    }

    private fun nextUrlLabel(item: VaultItem): String {
        val used = item.customFields.mapNotNull { Regex("KP2A_URL_(\\d+)").matchEntire(it.label)?.groupValues?.get(1)?.toIntOrNull() }
        return "KP2A_URL_${(used.maxOrNull() ?: 0) + 1}"
    }

    /** All SHA-256 signing certificate digests (lowercase hex) for [pkg], or empty if not installed. */
    fun allSignaturesOf(context: Context, pkg: String): Set<String> = runCatching {
        val info = context.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return emptySet()
        allSignaturesOf(info)
    }.getOrDefault(emptySet())

    /** All SHA-256 signing certificate digests (lowercase hex) in [info]. */
    fun allSignaturesOf(info: SigningInfo): Set<String> {
        val certs = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        return certs.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet()
    }

    /** SHA-256 of [pkg]'s signing certificate, hex; null when the app isn't installed. */
    fun signatureOf(context: Context, pkg: String): String? = runCatching {
        val info = context.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return null
        signatureOf(info)
    }.getOrNull()

    /**
     * SHA-256 of the signing certificate in [info], lowercase hex. For a rotated single-signer
     * history, uses the current (last) certificate; for multi-signer APKs, sorts digests so the
     * selected fingerprint is deterministic across runs.
     */
    fun signatureOf(info: SigningInfo): String? {
        return if (info.hasMultipleSigners()) {
            info.apkContentsSigners.orEmpty().map { sha256Hex(it.toByteArray()) }.sorted().firstOrNull()
        } else {
            info.signingCertificateHistory.orEmpty().lastOrNull()?.let { sha256Hex(it.toByteArray()) }
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * Logins linked to app [pkg] whose recorded certificate (if any) is [signature]: what a
     * native app may receive, through autofill or Credential Manager.
     */
    fun loginsForApp(items: List<VaultItem>, pkg: String, signature: String?): List<VaultItem> =
        items.filter { item ->
            !item.deleted && item.type != ItemType.CARD && item.type != ItemType.NOTE &&
                !item.fields["password"].isNullOrEmpty() && pkg in appIds(item) &&
                recordedSignature(item, pkg).let { it == null || it.equals(signature, ignoreCase = true) }
        }

    /** True if [label] is an `AndroidApp` / `AndroidApp_n` or `AndroidApp Signature(_n)` attribute. */
    fun isAppLinkField(label: String): Boolean = INDEXED_APP.matches(label) || INDEXED_SIG.matches(label)
}
