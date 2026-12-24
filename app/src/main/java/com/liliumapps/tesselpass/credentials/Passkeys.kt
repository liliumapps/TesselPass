package com.liliumapps.tesselpass.credentials

import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.autofill.AutofillMatcher
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem

/** A passkey stored on an item. IDs and the user handle are base64url, as KeePassXC keeps them. */
data class Passkey(
    val rpId: String,
    val username: String,
    val credentialId: String,
    val userHandle: String,
    val privateKeyPem: String,
    val backupEligible: Boolean = true,
    val backupState: Boolean = backupEligible,
    /** Set by WebAuthn Signal API when the RP reports the passkey as unknown/unaccepted. */
    val hidden: Boolean = false,
) {
    val credentialIdBytes: ByteArray? get() = WebAuthn.b64decode(credentialId)
}

/**
 * Passkeys in the vault, stored exactly as KeePassXC stores them (src/browser/BrowserService.cpp
 * `addPasskeyToEntry`, src/core/EntryAttributes.cpp), so a passkey created here signs in from
 * KeePassXC on a computer and the reverse:
 *
 * - `KPEX_PASSKEY_USERNAME`, `KPEX_PASSKEY_RELYING_PARTY` (the RP ID), `KPEX_PASSKEY_FLAG_BE`
 *   and `KPEX_PASSKEY_FLAG_BS` (`"1"`) in plain text;
 * - `KPEX_PASSKEY_CREDENTIAL_ID` and `KPEX_PASSKEY_USER_HANDLE` (base64url without padding) and
 *   `KPEX_PASSKEY_PRIVATE_KEY_PEM` (PKCS#8 PEM) protected;
 * - the tag `Passkey`; a new entry gets the site's origin as its URL.
 *
 * One passkey per entry, as in KeePassXC. `KPEX_PASSKEY_GENERATED_USER_ID` and
 * `KPXC_PASSKEY_USERNAME` (written by StrongBox and old KeePassXC versions) are read too.
 */
object Passkeys {

    const val USERNAME = "KPEX_PASSKEY_USERNAME"
    const val CREDENTIAL_ID = "KPEX_PASSKEY_CREDENTIAL_ID"
    const val PRIVATE_KEY_PEM = "KPEX_PASSKEY_PRIVATE_KEY_PEM"
    const val RELYING_PARTY = "KPEX_PASSKEY_RELYING_PARTY"
    const val USER_HANDLE = "KPEX_PASSKEY_USER_HANDLE"
    const val FLAG_BE = "KPEX_PASSKEY_FLAG_BE"
    const val FLAG_BS = "KPEX_PASSKEY_FLAG_BS"
    const val FLAG_HIDDEN = "KPEX_PASSKEY_HIDDEN"
    private const val GENERATED_USER_ID = "KPEX_PASSKEY_GENERATED_USER_ID"
    private const val LEGACY_USERNAME = "KPXC_PASSKEY_USERNAME"

    /** The tag KeePassXC puts on entries with a passkey. */
    const val TAG = "Passkey"

    /** A KeePassXC passkey attribute: hidden from the item's other fields, shown as the passkey. */
    fun isPasskeyField(label: String): Boolean = label.startsWith("KPEX_PASSKEY") || label == LEGACY_USERNAME

    /** The passkey on [item], or null when it has none (or an incomplete one). */
    fun of(item: VaultItem): Passkey? {
        val fields = item.customFields.associate { it.label to it.value }
        val rpId = fields[RELYING_PARTY]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val credentialId = fields[GENERATED_USER_ID]?.trim()?.takeIf { it.isNotEmpty() }
            ?: fields[CREDENTIAL_ID]?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val key = fields[PRIVATE_KEY_PEM]?.takeIf { it.isNotBlank() } ?: return null
        val be = fields[FLAG_BE]?.let(::flag) ?: true
        val bs = be && (fields[FLAG_BS]?.let(::flag) ?: true)
        return Passkey(
            rpId = rpId.lowercase(),
            username = fields[USERNAME] ?: fields[LEGACY_USERNAME] ?: item.fields["username"].orEmpty(),
            credentialId = credentialId,
            userHandle = fields[USER_HANDLE]?.trim().orEmpty(),
            privateKeyPem = key,
            backupEligible = be,
            backupState = bs,
            hidden = fields[FLAG_HIDDEN]?.let(::flag) ?: false,
        )
    }

    private fun flag(value: String) = value == "1" || value.equals("true", ignoreCase = true)

    /** [item] with [passkey] in place of any passkey it had, tagged `Passkey`. */
    fun withPasskey(item: VaultItem, passkey: Passkey, now: Long): VaultItem {
        val effectiveBs = passkey.backupEligible && passkey.backupState
        val attributes = buildList {
            add(CustomField(USERNAME, passkey.username))
            add(CustomField(CREDENTIAL_ID, passkey.credentialId, secret = true))
            add(CustomField(PRIVATE_KEY_PEM, passkey.privateKeyPem, secret = true))
            add(CustomField(RELYING_PARTY, passkey.rpId))
            add(CustomField(USER_HANDLE, passkey.userHandle, secret = true))
            add(CustomField(FLAG_BE, if (passkey.backupEligible) "1" else "0"))
            add(CustomField(FLAG_BS, if (effectiveBs) "1" else "0"))
            if (passkey.hidden) add(CustomField(FLAG_HIDDEN, "1"))
        }
        return item.copy(
            customFields = item.customFields.filterNot { isPasskeyField(it.label) } + attributes,
            tags = if (item.tags.any { it.equals(TAG, ignoreCase = true) }) item.tags else item.tags + TAG,
            updatedAt = now,
        )
    }

    /** Hide or unhide the passkey on [item] (WebAuthn Signal API). */
    fun setHidden(item: VaultItem, hidden: Boolean, now: Long): VaultItem {
        val passkey = of(item) ?: return item
        if (passkey.hidden == hidden) return item
        return withPasskey(item, passkey.copy(hidden = hidden), now)
    }

    /** Update the passkey username on [item] (WebAuthn Signal API `currentUserDetails`). */
    fun renameUsername(item: VaultItem, username: String, now: Long): VaultItem {
        val passkey = of(item) ?: return item
        if (passkey.username == username) return item
        return withPasskey(item, passkey.copy(username = username), now)
    }

    /** [item] without its passkey (KeePassXC's "remove passkey"); the KDBX history keeps the old version. */
    fun without(item: VaultItem, now: Long): VaultItem = item.copy(
        customFields = item.customFields.filterNot { isPasskeyField(it.label) },
        tags = item.tags.filterNot { it.equals(TAG, ignoreCase = true) },
        updatedAt = now,
    )

    /** Every live item with a passkey for [rpId] (excluding hidden passkeys unless [includeHidden]). */
    fun forRp(items: List<VaultItem>, rpId: String, includeHidden: Boolean = false): List<Pair<VaultItem, Passkey>> =
        items.asSequence()
            .filter { !it.deleted }
            .mapNotNull { item -> of(item)?.takeIf { it.rpId == rpId.lowercase() && (includeHidden || !it.hidden) }?.let { item to it } }
            .sortedByDescending { it.first.updatedAt }
            .toList()

    /**
     * Keep the passkeys `allowCredentials` names; all of them only when no `allowCredentials` list
     * was given ([hasAllowCredentials] == false). A non-empty list with no valid IDs matches none.
     */
    fun allowed(
        passkeys: List<Pair<VaultItem, Passkey>>,
        allowCredentials: List<ByteArray>,
        hasAllowCredentials: Boolean = allowCredentials.isNotEmpty(),
    ): List<Pair<VaultItem, Passkey>> =
        if (!hasAllowCredentials) {
            passkeys
        } else if (allowCredentials.isEmpty()) {
            emptyList()
        } else {
            passkeys.filter { (_, passkey) -> passkey.credentialIdBytes?.let { id -> allowCredentials.any { it.contentEquals(id) } } == true }
        }

    /** A credential ID from `excludeCredentials` is already stored (and active) for [rpId]. */
    fun isExcluded(items: List<VaultItem>, rpId: String, credentialId: ByteArray): Boolean =
        forRp(items, rpId).any { (_, passkey) -> passkey.credentialIdBytes?.contentEquals(credentialId) == true }

    /**
     * Where a new passkey goes: the item that already holds this account's passkey (same RP and
     * user handle: it's replaced), else a login for the site with this non-blank username and no
     * passkey yet, else null for a new Login item.
     *
     * Security: an unverified native [PasskeyCaller.App] may ONLY reuse items already linked to
     * that exact app (`caller.isLinked(item)`), never an unlinked website login or another app's
     * item — otherwise binding the app would grant it access to the website's password and TOTP.
     */
    fun target(items: List<VaultItem>, rpId: String, userHandle: String, username: String, caller: PasskeyCaller): VaultItem? {
        forRp(items, rpId, includeHidden = true)
            .firstOrNull { (item, passkey) ->
                sameHandle(passkey.userHandle, userHandle) &&
                    (caller !is PasskeyCaller.App || caller.isLinked(item))
            }
            ?.let { return it.first }
        val cleanUsername = username.trim()
        if (cleanUsername.isEmpty()) return null
        return items.asSequence()
            .filter { !it.deleted && it.type == ItemType.LOGIN && of(it) == null }
            .filter { it.fields["username"].orEmpty().trim().equals(cleanUsername, ignoreCase = true) }
            .filter { item ->
                when (caller) {
                    is PasskeyCaller.Browser -> belongsToSite(item, rpId)
                    is PasskeyCaller.App -> caller.isLinked(item)
                }
            }
            .maxByOrNull { it.updatedAt }
    }

    private fun sameHandle(a: String, b: String): Boolean {
        val x = WebAuthn.b64decode(a) ?: return false
        return WebAuthn.b64decode(b)?.contentEquals(x) == true
    }

    /** One of [item]'s websites is [rpId] or a subdomain of it. */
    private fun belongsToSite(item: VaultItem, rpId: String): Boolean = item.allUrls.any { url ->
        val host = AutofillMatcher.normalizeHost(url) ?: return@any false
        host == rpId || host.endsWith(".$rpId")
    }

    /** A new Login item for a passkey, as KeePassXC creates one: the origin as URL, tagged `Passkey`. */
    fun newItem(rpName: String, rpId: String, username: String, url: String, now: Long): VaultItem = VaultItem(
        type = ItemType.LOGIN,
        title = rpName.trim().ifEmpty { rpId },
        fields = buildMap {
            if (username.isNotBlank()) put("username", username)
            put("url", url)
        },
        createdAt = now,
        updatedAt = now,
    )

    /** [item] linked to the app that created or first used its passkey (package and certificate). */
    fun bindToApp(item: VaultItem, caller: PasskeyCaller.App, now: Long): VaultItem =
        AppLinks.withApp(item, caller.packageName, caller.signature, now)
}
