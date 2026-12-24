package com.liliumapps.tesselpass.credentials

import com.liliumapps.tesselpass.domain.VaultItem

/**
 * Credential Manager passkey requests turned into vault changes and WebAuthn responses. The
 * service uses it to decide what to offer, [CredentialActivity] and
 * [TesselPassCredentialEventsService] to answer; all re-check the caller and the RP ID each time.
 */
object PasskeyFlow {

    /** A creation Tessel Pass will do, before the person confirms it. */
    data class CreatePlan(
        val caller: PasskeyCaller,
        val options: WebAuthn.CreateOptions,
        val rpId: String,
        val clientDataHash: ByteArray?,
        /** The existing item the passkey goes on; null for a new Login item. */
        val target: VaultItem?,
    )

    /** Throws [WebAuthn.Refused] when the request can't be honoured. */
    fun planCreate(caller: PasskeyCaller, requestJson: String, clientDataHash: ByteArray?, items: List<VaultItem>): CreatePlan {
        val options = WebAuthn.parseCreate(requestJson)
        val rpId = PasskeyCaller.rpId(caller, options.rpId)
            ?: throw WebAuthn.Refused(WebAuthn.Reason.SECURITY, "The RP ID doesn't belong to the caller")
        WebAuthn.checkCreate(options) { Passkeys.isExcluded(items, rpId, it) }
        return CreatePlan(
            caller = caller,
            options = options,
            rpId = rpId,
            clientDataHash = trustedHash(caller, clientDataHash),
            target = Passkeys.target(items, rpId, options.userId, options.userName, caller),
        )
    }

    /** Creates the passkey: the item to save, and the registration response JSON. */
    fun register(plan: CreatePlan, now: Long, userVerified: Boolean = true): Pair<VaultItem, String> {
        val caller = plan.caller
        val registration = WebAuthn.register(
            options = plan.options,
            rpId = plan.rpId,
            origin = caller.origin,
            packageName = (caller as? PasskeyCaller.App)?.packageName,
            clientDataHash = plan.clientDataHash,
            userVerified = userVerified,
        )
        val passkey = Passkey(
            rpId = plan.rpId,
            username = plan.options.userName,
            credentialId = WebAuthn.b64(registration.credentialId),
            userHandle = plan.options.userId,
            privateKeyPem = registration.privateKeyPem,
        )
        // KeePassXC uses the page's origin as the new entry's URL; for an app, the RP's site.
        val url = if (caller is PasskeyCaller.Browser) caller.origin else "https://${plan.rpId}"
        val base = plan.target ?: Passkeys.newItem(plan.options.rpName, plan.rpId, plan.options.userName, url, now)
        var item = Passkeys.withPasskey(base, passkey, now)
        if (caller is PasskeyCaller.App) item = Passkeys.bindToApp(item, caller, now)
        return item to registration.responseJson
    }

    /** A sign-in request Tessel Pass can answer, with the passkeys it may offer. */
    data class GetPlan(
        val caller: PasskeyCaller,
        val options: WebAuthn.GetOptions,
        val rpId: String,
        val clientDataHash: ByteArray?,
        val offers: List<PasskeyAccess.Offer>,
    )

    /** Null when the request is malformed or the RP ID isn't the caller's. */
    fun planGet(caller: PasskeyCaller, requestJson: String, clientDataHash: ByteArray?, items: List<VaultItem>): GetPlan? {
        val options = runCatching { WebAuthn.parseGet(requestJson) }.getOrNull() ?: return null
        val rpId = PasskeyCaller.rpId(caller, options.rpId) ?: return null
        return GetPlan(
            caller = caller,
            options = options,
            rpId = rpId,
            clientDataHash = trustedHash(caller, clientDataHash),
            offers = PasskeyAccess.offers(items, caller, rpId, options.allowCredentials, options.hasAllowCredentials),
        )
    }

    /**
     * Signs in with [offer]: the authentication response JSON, and the item to save when the
     * person just allowed an app to use this passkey (it's linked to the app from now on).
     */
    fun assert(plan: GetPlan, offer: PasskeyAccess.Offer, now: Long, userVerified: Boolean = true): Pair<VaultItem?, String> {
        val passkey = offer.passkey
        val caller = plan.caller
        val json = WebAuthn.assert(
            options = plan.options,
            rpId = plan.rpId,
            origin = caller.origin,
            packageName = (caller as? PasskeyCaller.App)?.packageName,
            clientDataHash = plan.clientDataHash,
            credentialId = passkey.credentialIdBytes ?: throw WebAuthn.Refused(WebAuthn.Reason.INVALID, "Unreadable credential ID"),
            userHandle = WebAuthn.b64decode(passkey.userHandle) ?: ByteArray(0),
            privateKeyPem = passkey.privateKeyPem,
            backupEligible = passkey.backupEligible,
            backupState = passkey.backupState,
            userVerified = userVerified,
        )
        val linked = if (offer.needsConfirmation && caller is PasskeyCaller.App) Passkeys.bindToApp(offer.item, caller, now) else null
        return linked to json
    }

    /**
     * A privileged browser hashes its own client data (and then fills in `clientDataJSON`).
     * From anyone else a supplied hash is ignored: signing it would let an app vouch for client
     * data, and so an origin, of its choosing.
     */
    private fun trustedHash(caller: PasskeyCaller, clientDataHash: ByteArray?): ByteArray? =
        clientDataHash?.takeIf { caller is PasskeyCaller.Browser && it.size == 32 }
}
