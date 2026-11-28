package com.liliumapps.tesselpass.autofill

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.os.Build
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import java.security.MessageDigest

/**
 * Which apps and websites a login belongs to, stored the way KeePass clients read them: the
 * `AndroidApp` field, `androidapp://` URLs in `KP2A_URL_n` fields, extra website URLs in
 * `KP2A_URL_n`, and the linked app's signing certificate in `AndroidApp Signature` so another
 * app installed under the same package name can't receive the login.
 */
object AppLinks {

    const val SIGNATURE_FIELD = "AndroidApp Signature"

    /** Every app ID linked to [item]. */
    fun appIds(item: VaultItem): List<String> =
        (listOfNotNull(item.fields["appId"]?.trim()?.takeIf { it.isNotEmpty() }) +
            item.allUrls.filter { it.startsWith(VaultItem.ANDROID_APP_SCHEME, ignoreCase = true) }
                .map { it.substring(VaultItem.ANDROID_APP_SCHEME.length).trim('/') })
            .filter(AutofillMatcher::isValidPackageId)
            .distinct()

    /** The certificate recorded for [pkg] when it was linked, if any (`pkg=SHA256` lines). */
    fun recordedSignature(item: VaultItem, pkg: String): String? =
        item.customFields.filter { it.label == SIGNATURE_FIELD }
            .flatMap { it.value.lines() }
            .map { it.trim() }
            .firstOrNull { it.startsWith("$pkg=") }
            ?.substringAfter('=')

    /** Link [pkg] to [item], recording its signing certificate. */
    fun withApp(item: VaultItem, pkg: String, signature: String?, now: Long): VaultItem {
        var result = item
        if (pkg !in appIds(item)) {
            result = if (item.fields["appId"].isNullOrBlank()) {
                result.copy(fields = result.fields + ("appId" to pkg))
            } else {
                result.copy(customFields = result.customFields + CustomField(nextUrlLabel(result), VaultItem.ANDROID_APP_SCHEME + pkg))
            }
        }
        if (signature != null && recordedSignature(result, pkg) == null) {
            val existing = result.customFields.firstOrNull { it.label == SIGNATURE_FIELD }
            val line = "$pkg=$signature"
            result = if (existing == null) {
                result.copy(customFields = result.customFields + CustomField(SIGNATURE_FIELD, line))
            } else {
                result.copy(customFields = result.customFields.map { if (it === existing) it.copy(value = it.value.trimEnd() + "\n" + line) else it })
            }
        }
        return result.copy(updatedAt = now)
    }

    /** Link a website to [item]: its main URL when empty, otherwise an extra URL. */
    fun withWebsite(item: VaultItem, domain: String, now: Long): VaultItem {
        val host = AutofillMatcher.normalizeHost(domain) ?: return item
        if (item.allUrls.any { AutofillMatcher.normalizeHost(it) == host }) return item
        val url = "https://$host"
        val updated = if (item.fields["url"].isNullOrBlank()) {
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

    /** SHA-256 of [pkg]'s signing certificate, hex; null when the app isn't installed. */
    fun signatureOf(context: Context, pkg: String): String? = runCatching {
        val info = context.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return null
        signatureOf(info)
    }.getOrNull()

    /** SHA-256 of the current signing certificate in [info], hex (as recorded by [withApp]). */
    fun signatureOf(info: SigningInfo): String? {
        val certs = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        // The current certificate (last in the rotation history) identifies the app.
        val cert = certs?.lastOrNull() ?: return null
        return MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString("") { "%02x".format(it) }
    }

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
}
