package com.liliumapps.tesselpass.domain

import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.credentials.Passkeys

/** Combining entries that are the same account saved more than once (see [SecurityAnalyzer.duplicates]). */
object Duplicates {

    /**
     * [keep] with what it lacks taken from [others], in their order: empty fields, a one-time
     * code, custom fields it has no field of that name for, tags, notes it doesn't already hold,
     * linked apps (with their signing certificates), a passkey if [keep] lacks one, and an icon.
     * Its own values always win; attachments stay with the others.
     */
    fun merge(keep: VaultItem, others: List<VaultItem>): VaultItem = others.fold(keep) { acc, other ->
        val fields = acc.fields.toMutableMap()
        other.fields.forEach { (key, value) ->
            if (key != "appId" && fields[key].isNullOrBlank() && value.isNotBlank()) fields[key] = value
        }
        val labels = acc.customFields.map { it.label }.toSet()
        val notes = when {
            other.notes.isBlank() || acc.notes.contains(other.notes.trim()) -> acc.notes
            acc.notes.isBlank() -> other.notes
            else -> acc.notes.trimEnd() + "\n\n" + other.notes.trim()
        }
        val takeTotp = !acc.hasTotp && other.hasTotp
        var merged = acc.copy(
            fields = fields,
            customFields = acc.customFields + other.customFields.filter {
                it.label !in labels && !AppLinks.isAppLinkField(it.label) && !Passkeys.isPasskeyField(it.label)
            },
            tags = (acc.tags + other.tags).distinctBy(VaultLimits::tagKey),
            notes = notes,
            favorite = acc.favorite || other.favorite,
            icon = acc.icon ?: other.icon,
            expiresAt = acc.expiresAt ?: other.expiresAt,
            totpSecret = if (takeTotp) other.totpSecret else acc.totpSecret,
            totpDigits = if (takeTotp) other.totpDigits else acc.totpDigits,
            totpPeriod = if (takeTotp) other.totpPeriod else acc.totpPeriod,
            totpAlgorithm = if (takeTotp) other.totpAlgorithm else acc.totpAlgorithm,
            totpSteam = if (takeTotp) other.totpSteam else acc.totpSteam,
            totpCounter = if (takeTotp) other.totpCounter else acc.totpCounter,
        )
        // Merge linked apps together with their pinned signing certificates.
        val existingApps = AppLinks.appIds(merged).toSet()
        for (pkg in AppLinks.appIds(other)) {
            val sig = AppLinks.recordedSignature(other, pkg)
            if (pkg !in existingApps || (AppLinks.recordedSignature(merged, pkg) == null && sig != null)) {
                merged = AppLinks.withApp(merged, pkg, sig, acc.updatedAt)
            }
        }
        // Only adopt other's passkey as a whole when kept entry has none; never mix passkey attributes.
        if (Passkeys.of(merged) == null) {
            Passkeys.of(other)?.let { passkey ->
                merged = Passkeys.withPasskey(merged, passkey, acc.updatedAt)
            }
        }
        merged
    }
}
