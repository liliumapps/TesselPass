package com.liliumapps.tesselpass.credentials

import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.os.OutcomeReceiverCompat
import androidx.credentials.CreateCredentialResponse
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.SignalAllAcceptedCredentialIdsRequest
import androidx.credentials.SignalCurrentUserDetailsRequest
import androidx.credentials.SignalUnknownCredentialRequest
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.CreateCredentialUnsupportedException
import androidx.credentials.provider.ProviderCreateCredentialRequest
import androidx.credentials.providerevents.service.CredentialProviderEventsService
import androidx.credentials.providerevents.signal.ProviderSignalCredentialStateCallback
import androidx.credentials.providerevents.signal.ProviderSignalCredentialStateRequest
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.security.VaultCrypto
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Receives Credential Manager background events (Android 14+ / 15+):
 *  - Signal API (`onSignalCredentialStateRequest`): hides deleted passkeys, unhides accepted ones,
 *    and renames updated usernames while the vault is unlocked.
 *  - Conditional create (`onCreateCredentialRequest`): silently upgrades a recently used password
 *    login to a passkey while the vault is unlocked, without showing UI, and posts a quiet local
 *    notification when permitted.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class TesselPassCredentialEventsService : CredentialProviderEventsService() {

    @Inject lateinit var repository: VaultRepository
    @Inject lateinit var crypto: VaultCrypto
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var recentSignIns: RecentSignIns

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onSignalCredentialStateRequest(
        request: ProviderSignalCredentialStateRequest,
        callback: ProviderSignalCredentialStateCallback,
    ) {
        scope.launch {
            if (!crypto.isUnlocked || !repository.loaded.value) return@launch
            val callerInfo = request.callingAppInfo
            if (callerInfo.packageName == packageName) return@launch
            val caller = PasskeyCaller.resolve(this@TesselPassCredentialEventsService, callerInfo) ?: return@launch
            val items = repository.items.value
            val now = System.currentTimeMillis()
            val signal = request.callingRequest
            val updates = when (signal) {
                is SignalUnknownCredentialRequest ->
                    PasskeySignals.applyUnknownCredential(items, caller, signal.requestJson, now)
                is SignalAllAcceptedCredentialIdsRequest ->
                    PasskeySignals.applyAllAcceptedCredentialIds(items, caller, signal.requestJson, now)
                is SignalCurrentUserDetailsRequest ->
                    PasskeySignals.applyCurrentUserDetails(items, caller, signal.requestJson, now)
                else -> return@launch
            }
            val saved = runCatching {
                for (item in updates) {
                    repository.upsert(item)
                }
                if (updates.isNotEmpty()) crypto.flush()
            }.isSuccess
            if (saved) callback.onSignalConsumed()
        }
    }

    override fun onCreateCredentialRequest(
        request: ProviderCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiverCompat<CreateCredentialResponse, CreateCredentialException>,
    ) {
        val publicKey = request.callingRequest as? CreatePublicKeyCredentialRequest
        if (publicKey == null || !publicKey.isConditional) {
            callback.onError(CreateCredentialUnsupportedException("Only conditional passkey creation is supported here"))
            return
        }
        val job = scope.launch {
            if (cancellationSignal.isCanceled) return@launch
            if (!crypto.isUnlocked || !repository.loaded.value) {
                callback.onError(CreateCredentialNoCreateOptionException("Vault is locked"))
                return@launch
            }
            val callerInfo = request.callingAppInfo
            if (callerInfo.packageName == packageName) {
                callback.onError(CreateCredentialNoCreateOptionException("Self-call ignored"))
                return@launch
            }
            val caller = PasskeyCaller.resolve(this@TesselPassCredentialEventsService, callerInfo)
            val who = CallerOrigin.resolve(this@TesselPassCredentialEventsService, callerInfo)
            if (caller == null || who == null) {
                callback.onError(CreateCredentialNoCreateOptionException("Untrusted caller"))
                return@launch
            }
            val blocked = runCatching { settingsRepository.settings.first().autofillBlocked }.getOrDefault(emptySet())
            if (CallerOrigin.blockKey(who) in blocked) {
                callback.onError(CreateCredentialNoCreateOptionException("Blocked caller"))
                return@launch
            }
            val plan = runCatching {
                PasskeyFlow.planCreate(caller, publicKey.requestJson, publicKey.clientDataHash, repository.items.value)
            }.getOrNull()
            if (plan == null) {
                callback.onError(CreateCredentialNoCreateOptionException("Request cannot be fulfilled"))
                return@launch
            }
            // Silent conditional create has no interactive user verification: refuse if UV is required.
            if (plan.options.userVerification.equals("required", ignoreCase = true)) {
                callback.onError(CreateCredentialNoCreateOptionException("User verification required"))
                return@launch
            }
            // Only silently upgrade an existing login without a passkey that was just used to sign in.
            val target = plan.target
            if (target == null || Passkeys.of(target) != null || !recentSignIns.wasUsedRecently(caller, plan.rpId, plan.options.userName)) {
                callback.onError(CreateCredentialNoCreateOptionException("No recent matching sign-in"))
                return@launch
            }
            if (cancellationSignal.isCanceled) return@launch
            val savedJson = runCatching {
                val (item, json) = PasskeyFlow.register(plan, System.currentTimeMillis(), userVerified = false)
                repository.upsert(item)
                crypto.flush()
                notifyCreated(item.title.ifBlank { plan.rpId })
                json
            }
            val json = savedJson.getOrNull()
            if (json == null) {
                callback.onError(CreateCredentialUnknownException("Couldn't save passkey"))
                return@launch
            }
            callback.onResult(CreatePublicKeyCredentialResponse(json))
        }
        cancellationSignal.setOnCancelListener { job.cancel() }
    }

    private fun notifyCreated(title: String) {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (!nm.areNotificationsEnabled()) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.passkey_save_to),
                NotificationManager.IMPORTANCE_LOW,
            )
            nm.createNotificationChannel(channel)
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_passkey)
                .setContentTitle(getString(R.string.passkey_save_to))
                .setContentText(getString(R.string.passkeys_saved_to, title))
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    private companion object {
        const val CHANNEL_ID = "passkeys"
        const val NOTIFICATION_ID = 4_201
    }
}
