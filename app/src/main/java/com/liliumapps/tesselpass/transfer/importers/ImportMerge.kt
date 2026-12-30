package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Duplicates
import com.liliumapps.tesselpass.domain.QrPayloads
import com.liliumapps.tesselpass.domain.SecurityAnalyzer
import com.liliumapps.tesselpass.domain.VaultItem

/** Adds an imported entry to the one it matches without losing anything from either. */
internal object ImportMerge {

    private const val IMPORTED = "imported"

    /**
     * [existing] with what it lacks from [incoming] (see [Duplicates.merge]). Its own values stay;
     * where [incoming] has a different one, that is kept as an extra field such as "Password
     * (imported)", hidden if it's a secret. Returns [existing] itself when there is nothing to
     * add, so importing the same file twice changes nothing. A different passkey is the caller's
     * to place, since an entry holds only one.
     */
    fun merge(existing: VaultItem, incoming: VaultItem): VaultItem {
        val merged = Duplicates.merge(existing, listOf(incoming)).copy(favorite = existing.favorite, updatedAt = existing.updatedAt)
        val extra = conflicts(merged, incoming)
        val result = if (extra.isEmpty()) merged else merged.copy(customFields = merged.customFields + extra)
        return if (result == existing) existing else result
    }

    private fun conflicts(kept: VaultItem, incoming: VaultItem): List<CustomField> {
        val added = mutableListOf<CustomField>()
        fun add(label: String, value: String, secret: Boolean) {
            val fields = kept.customFields + added
            if (fields.any { it.value == value }) return
            val name = generateSequence(1) { it + 1 }
                .map { n -> if (n == 1) "$label ($IMPORTED)" else "$label ($IMPORTED $n)" }
                .first { name -> fields.none { it.label.equals(name, ignoreCase = true) } }
            added += CustomField(name, value, secret = secret)
        }
        fun addUrl(url: String) {
            if (kept.allUrls.any { it == url || SecurityAnalyzer.hostOf(it) == SecurityAnalyzer.hostOf(url) }) return
            if (added.any { it.value == url }) return
            val fields = kept.customFields + added
            val name = generateSequence(1) { it + 1 }.map { "KP2A_URL_$it" }.first { name -> fields.none { it.label.equals(name, ignoreCase = true) } }
            added += CustomField(name, url)
        }

        for ((key, value) in incoming.fields) {
            val current = kept.fields[key].orEmpty()
            val same = if (key == "username") current.trim().equals(value.trim(), ignoreCase = true) else current == value
            if (value.isBlank() || same || key == "appId") continue
            val spec = incoming.type.schema.firstOrNull { it.key == key }
            if (key == "url") addUrl(value) else add(spec?.label ?: key, value, secret = spec?.isSecret ?: true)
        }
        for (field in incoming.customFields) {
            if (field.value.isBlank() || AppLinks.isAppLinkField(field.label) || Passkeys.isPasskeyField(field.label)) continue
            when {
                VaultItem.EXTRA_URL_FIELD.matches(field.label) -> addUrl(field.value.trim())
                kept.customFields.none { it.label == field.label && it.value == field.value } -> add(field.label, field.value, field.secret)
            }
        }
        if (incoming.hasTotp && !incoming.totpSecret.equals(kept.totpSecret, ignoreCase = true)) {
            QrPayloads.otpUri(incoming)?.let { add("TOTP", it, secret = true) }
        }
        return added
    }
}
