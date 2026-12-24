package com.liliumapps.tesselpass.credentials

import com.liliumapps.tesselpass.domain.VaultItem
import org.json.JSONObject

/**
 * Pure WebAuthn Level 3 Signal API state transitions for passkeys stored in Tessel Pass
 * (`SignalUnknownCredentialRequest`, `SignalAllAcceptedCredentialIdsRequest`,
 * `SignalCurrentUserDetailsRequest`).
 *
 * Every signal verifies that the caller owns the claimed `rpId` ([PasskeyCaller.rpId]) and, for
 * native app callers, restricts mutations strictly to items already linked to that exact app
 * (matching package name and signing certificate).
 */
object PasskeySignals {

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    private fun canMutate(caller: PasskeyCaller, item: VaultItem): Boolean = when (caller) {
        is PasskeyCaller.Browser -> true
        is PasskeyCaller.App -> caller.isLinked(item)
    }

    /**
     * `SignalUnknownCredential`: the relying party no longer recognizes [credentialId] for [rpId].
     * Hide the matching passkey so it is no longer offered for sign-in (preserving the login item
     * and allowing a later accepted-IDs signal to unhide it if needed).
     */
    fun applyUnknownCredential(
        items: List<VaultItem>,
        caller: PasskeyCaller,
        requestJson: String,
        now: Long,
    ): List<VaultItem> {
        val root = runCatching { JSONObject(requestJson) }.getOrNull() ?: return emptyList()
        val rpId = PasskeyCaller.rpId(caller, root.optStringOrNull("rpId")) ?: return emptyList()
        val targetId = WebAuthn.b64decode(root.optStringOrNull("credentialId")) ?: return emptyList()
        return Passkeys.forRp(items, rpId, includeHidden = true).mapNotNull { (item, passkey) ->
            if (!canMutate(caller, item)) return@mapNotNull null
            if (passkey.hidden) return@mapNotNull null
            val idBytes = passkey.credentialIdBytes ?: return@mapNotNull null
            if (!idBytes.contentEquals(targetId)) return@mapNotNull null
            Passkeys.setHidden(item, hidden = true, now = now)
        }
    }

    /**
     * `SignalAllAcceptedCredentialIds`: the relying party reports the exact set of credential IDs
     * currently valid for `(rpId, userId)`. Passkeys for that account not in the set are hidden;
     * previously hidden passkeys present in the set are unhidden.
     */
    fun applyAllAcceptedCredentialIds(
        items: List<VaultItem>,
        caller: PasskeyCaller,
        requestJson: String,
        now: Long,
    ): List<VaultItem> {
        val root = runCatching { JSONObject(requestJson) }.getOrNull() ?: return emptyList()
        val rpId = PasskeyCaller.rpId(caller, root.optStringOrNull("rpId")) ?: return emptyList()
        val userIdBytes = WebAuthn.b64decode(root.optStringOrNull("userId")) ?: return emptyList()
        val array = root.optJSONArray("allAcceptedCredentialIds") ?: return emptyList()
        val accepted = buildList {
            for (i in 0 until array.length()) {
                if (array.isNull(i)) continue
                WebAuthn.b64decode(array.optString(i))?.let(::add)
            }
        }
        return Passkeys.forRp(items, rpId, includeHidden = true).mapNotNull { (item, passkey) ->
            if (!canMutate(caller, item)) return@mapNotNull null
            val handleBytes = WebAuthn.b64decode(passkey.userHandle) ?: return@mapNotNull null
            if (!handleBytes.contentEquals(userIdBytes)) return@mapNotNull null
            val idBytes = passkey.credentialIdBytes ?: return@mapNotNull null
            val shouldBeHidden = accepted.none { it.contentEquals(idBytes) }
            if (passkey.hidden == shouldBeHidden) null else Passkeys.setHidden(item, hidden = shouldBeHidden, now = now)
        }
    }

    /**
     * `SignalCurrentUserDetails`: the relying party reports the account's current username
     * (`name`) for `(rpId, userId)`. Updates `KPEX_PASSKEY_USERNAME` on matching passkeys.
     */
    fun applyCurrentUserDetails(
        items: List<VaultItem>,
        caller: PasskeyCaller,
        requestJson: String,
        now: Long,
    ): List<VaultItem> {
        val root = runCatching { JSONObject(requestJson) }.getOrNull() ?: return emptyList()
        val rpId = PasskeyCaller.rpId(caller, root.optStringOrNull("rpId")) ?: return emptyList()
        val userIdBytes = WebAuthn.b64decode(root.optStringOrNull("userId")) ?: return emptyList()
        val newName = root.optStringOrNull("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        return Passkeys.forRp(items, rpId, includeHidden = true).mapNotNull { (item, passkey) ->
            if (!canMutate(caller, item)) return@mapNotNull null
            val handleBytes = WebAuthn.b64decode(passkey.userHandle) ?: return@mapNotNull null
            if (!handleBytes.contentEquals(userIdBytes)) return@mapNotNull null
            if (passkey.username == newName) null else Passkeys.renameUsername(item, newName, now)
        }
    }
}
