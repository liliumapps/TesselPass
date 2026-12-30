package com.liliumapps.tesselpass.credentials

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricManager.Authenticators
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePasswordCredentialRequest
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.BiometricPromptData
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.AppLockManager
import com.liliumapps.tesselpass.security.VaultCrypto
import java.time.Instant
import javax.inject.Inject

/**
 * Tessel Pass as an Android 14+ Credential Manager provider for passwords and passkeys. Apps
 * that call Credential Manager (`GetPasswordOption`, `CreatePasswordRequest`, and the public-key
 * equivalents) get Tessel Pass logins and passkeys in the system sheet; everything else keeps
 * using [com.liliumapps.tesselpass.autofill.TesselPassAutofillService].
 *
 * Same trust rules as autofill: a native app only receives logins linked to its package, with a
 * matching signing certificate when one was recorded. A browser asking for a website gets that
 * site's logins only when the browser is on the bundled privileged-browser list ([CallerOrigin]),
 * and only for https pages. Passkeys follow [PasskeyCaller] and [PasskeyAccess].
 *
 * The Signal API and conditional passkey creation are handled by
 * [TesselPassCredentialEventsService].
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class TesselPassCredentialService : CredentialProviderService() {

    @Inject lateinit var repository: VaultRepository
    @Inject lateinit var crypto: VaultCrypto
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var singleTap: SingleTapUnlock
    @Inject lateinit var appLockManager: AppLockManager

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        try {
            val caller = request.callingAppInfo
            val options = request.beginGetCredentialOptions.filter { it is BeginGetPasswordOption || it is BeginGetPublicKeyCredentialOption }
            // Nothing we can answer: no password or passkey asked, our own app, or a website the caller can't vouch for.
            if (options.isEmpty() || caller == null || caller.packageName == packageName) {
                return callback.onResult(BeginGetCredentialResponse())
            }
            val who = CallerOrigin.resolve(this, caller) ?: return callback.onResult(BeginGetCredentialResponse())
            if (runBlocking { settingsRepository.settings.first() }.autofillBlocked.contains(CallerOrigin.blockKey(who))) {
                return callback.onResult(BeginGetCredentialResponse())
            }
            if (!crypto.isUnlocked || !repository.loaded.value) {
                // Locked: one "Unlock Tessel Pass" row; the unlock screen answers with the entries.
                val unlock = AuthenticationAction(getString(R.string.credential_unlock_action), CredentialActivity.unlockIntent(this))
                return callback.onResult(BeginGetCredentialResponse(authenticationActions = listOf(unlock)))
            }
            callback.onResult(response(this, request, repository.items.value))
        } catch (e: Exception) {
            callback.onError(GetCredentialUnknownException(e.message))
        }
    }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        try {
            val caller = request.callingAppInfo
            val passkey = request is BeginCreatePublicKeyCredentialRequest
            if ((request !is BeginCreatePasswordCredentialRequest && !passkey) || caller == null || caller.packageName == packageName) {
                return callback.onResult(BeginCreateCredentialResponse())
            }
            // A passkey Tessel Pass can't create (no ES256, an RP ID that isn't the caller's): no entry.
            if (request is BeginCreatePublicKeyCredentialRequest && !PasskeyEntries.canCreate(this, request)) {
                return callback.onResult(BeginCreateCredentialResponse())
            }
            val who = CallerOrigin.resolve(this, caller) ?: return callback.onResult(BeginCreateCredentialResponse())
            if (runBlocking { settingsRepository.settings.first() }.autofillBlocked.contains(CallerOrigin.blockKey(who))) {
                return callback.onResult(BeginCreateCredentialResponse())
            }
            val count = if (crypto.isUnlocked) repository.items.value.count { !it.deleted && !it.fields["password"].isNullOrEmpty() } else null
            val passkeyCount = if (crypto.isUnlocked) repository.items.value.count { !it.deleted && Passkeys.of(it) != null } else null
            // Locked, with fingerprint unlock on (Android 15+): the system prompt for this entry
            // also unlocks the vault, so saving is one tap. Never offer while a brute-force lockout
            // cooldown is active.
            val unlockCipher = if (!crypto.isUnlocked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                runBlocking {
                    if (appLockManager.remainingLockMs(System.currentTimeMillis()) <= 0L && crypto.fingerprintAvailable()) {
                        crypto.biometricDecryptCipher()
                    } else {
                        null
                    }
                }
            } else {
                null
            }
            val token = unlockCipher?.let(singleTap::park)
            val intent = if (passkey) CredentialActivity.createPasskeyIntent(this, token) else CredentialActivity.createIntent(this, token)
            val entry = CreateEntry.Builder(vaultName(), intent)
                .setDescription(getString(R.string.credential_save_description))
                .setIcon(Icon.createWithResource(this, if (passkey) R.drawable.ic_passkey else R.drawable.ic_autofill_key))
                .apply { count?.let(::setPasswordCredentialCount) }
                .apply { passkeyCount?.let(::setPublicKeyCredentialCount) }
                .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) setBiometricPromptData(biometricPromptData(unlockCipher)) }
                .build()
            callback.onResult(BeginCreateCredentialResponse(createEntries = listOf(entry)))
        } catch (e: Exception) {
            callback.onError(CreateCredentialUnknownException(e.message))
        }
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>,
    ) {
        // Tessel Pass keeps no per-app sign-in state (no auto-select), so there's nothing to clear.
        callback.onResult(null)
    }

    /** The vault's name, shown as the account to save to ("Personal"), or Tessel Pass. */
    private fun vaultName(): String = crypto.activeVault.value?.name?.takeIf { it.isNotBlank() } ?: "Tessel Pass"

    companion object {
        /**
         * The single-tap prompt Android shows before an entry is used (Android 15+). Set
         * explicitly: unset, Android defaults to BIOMETRIC_WEAK for sign-in and DEVICE_WEAK for
         * saving. Strong biometrics match what unlocks the vault. When the device can't show it
         * (no strong biometric, or a PIN is required), [CredentialActivity] receives no result
         * and checks the user itself.
         */
        @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
        fun biometricPromptData(unlockCipher: javax.crypto.Cipher? = null): BiometricPromptData =
            BiometricPromptData(unlockCipher?.let { androidx.biometric.BiometricPrompt.CryptoObject(it) }, Authenticators.BIOMETRIC_STRONG)

        /**
         * The entries for [request]'s app: its linked logins, most recently used first, then the
         * passkeys it may use ([PasskeyEntries]).
         */
        fun response(context: Context, request: BeginGetCredentialRequest, items: List<VaultItem>): BeginGetCredentialResponse {
            val caller = request.callingAppInfo ?: return BeginGetCredentialResponse()
            val who = CallerOrigin.resolve(context, caller) ?: return BeginGetCredentialResponse()
            val logins = CallerOrigin.logins(items, who)
            val entries = mutableListOf<CredentialEntry>()
            request.beginGetCredentialOptions.filterIsInstance<BeginGetPasswordOption>().forEach { option ->
                logins
                    .map { item -> item to com.liliumapps.tesselpass.domain.FieldReferences.resolvePlain(item.fields["username"].orEmpty(), item, items) }
                    .filter { (_, resolvedUser) -> option.allowedUserIds.isEmpty() || resolvedUser in option.allowedUserIds }
                    .take(MAX_ENTRIES)
                    .forEach { (item, resolvedUser) ->
                        entries += PasswordCredentialEntry.Builder(
                            context,
                            resolvedUser.ifEmpty { item.title.ifBlank { context.getString(R.string.type_login) } },
                            CredentialActivity.getIntent(context, item.id),
                            option,
                        )
                            .setDisplayName(item.title.ifBlank { null })
                            .setIcon(Icon.createWithResource(context, R.drawable.ic_autofill_key))
                            .setLastUsedTime(Instant.ofEpochMilli(item.updatedAt))
                            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) setBiometricPromptData(biometricPromptData()) }
                            .build()
                    }
            }
            entries += PasskeyEntries.entries(context, request, items)
            return BeginGetCredentialResponse(credentialEntries = entries)
        }

        private const val MAX_ENTRIES = 10
    }
}
