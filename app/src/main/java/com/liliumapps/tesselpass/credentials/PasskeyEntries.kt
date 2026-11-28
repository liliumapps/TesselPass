package com.liliumapps.tesselpass.credentials

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CredentialEntry
import androidx.credentials.provider.PublicKeyCredentialEntry
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.VaultItem
import java.time.Instant

/** The passkey rows Tessel Pass puts in Credential Manager's sheets. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
object PasskeyEntries {

    /** Whether to offer "create a passkey" at all: a caller we trust, its own RP ID, and ES256. */
    fun canCreate(context: Context, request: BeginCreatePublicKeyCredentialRequest): Boolean {
        val info = request.callingAppInfo ?: return false
        val caller = PasskeyCaller.resolve(context, info) ?: return false
        val options = runCatching { WebAuthn.parseCreate(request.requestJson) }.getOrNull() ?: return false
        return options.allowsEs256 && PasskeyCaller.rpId(caller, options.rpId) != null
    }

    /** One entry per passkey [request]'s caller may use, most recently changed first. */
    fun entries(context: Context, request: BeginGetCredentialRequest, items: List<VaultItem>): List<CredentialEntry> {
        val info = request.callingAppInfo ?: return emptyList()
        val caller = PasskeyCaller.resolve(context, info) ?: return emptyList()
        return request.beginGetCredentialOptions.filterIsInstance<BeginGetPublicKeyCredentialOption>().flatMap { option ->
            val plan = PasskeyFlow.planGet(caller, option.requestJson, option.clientDataHash, items) ?: return@flatMap emptyList()
            plan.offers.take(MAX_ENTRIES).map { offer ->
                val item = offer.item
                PublicKeyCredentialEntry.Builder(
                    context,
                    offer.passkey.username.ifBlank { item.fields["username"].orEmpty() }.ifBlank { plan.rpId },
                    CredentialActivity.getPasskeyIntent(context, item.id),
                    option,
                )
                    .setDisplayName(item.title.ifBlank { null })
                    .setIcon(Icon.createWithResource(context, R.drawable.ic_passkey))
                    .setLastUsedTime(Instant.ofEpochMilli(item.updatedAt))
                    .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) setBiometricPromptData(TesselPassCredentialService.biometricPromptData()) }
                    .build()
            }
        }
    }

    private const val MAX_ENTRIES = 10
}
