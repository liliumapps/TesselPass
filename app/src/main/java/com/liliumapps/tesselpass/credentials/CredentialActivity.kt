package com.liliumapps.tesselpass.credentials

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import com.liliumapps.tesselpass.ui.design.UnlockingScreen
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import androidx.core.view.WindowCompat
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CreatePasswordResponse
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PasswordCredential
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.domerrors.DataError
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.exceptions.domerrors.NotSupportedError
import androidx.credentials.exceptions.domerrors.SecurityError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.provider.BiometricPromptResult
import androidx.credentials.provider.PendingIntentHandler
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.BuildConfig
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.autofill.AutofillHandoff
import com.liliumapps.tesselpass.autofill.AutofillViewModel
import com.liliumapps.tesselpass.autofill.TesselPassAutofillService
import com.liliumapps.tesselpass.autofill.SaveScreen
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.security.BiometricAuth
import com.liliumapps.tesselpass.security.LockManager
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.ui.screens.auth.UnlockScreen
import com.liliumapps.tesselpass.ui.theme.TesselPassTheme
import com.liliumapps.tesselpass.util.OverlayGuard
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

/**
 * Credential Manager's screens into Tessel Pass (Android 14+), opened from the system sheet:
 *
 * - [Mode.UNLOCK]: "Unlock Tessel Pass" while locked; answers with the app's password entries.
 * - [Mode.GET]: the user picked a password entry; checks it's really them, then returns it.
 * - [Mode.CREATE]: "Save to Tessel Pass"; the usual save screen, then confirms to the app.
 * - [Mode.GET_PASSKEY]: the user picked a passkey; checks it's them (and, the first time an app
 *   uses a passkey not linked to it, that they trust the app), then signs in.
 * - [Mode.CREATE_PASSKEY]: creates a passkey ([PasskeyFlow]); an app's request is confirmed first.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class CredentialActivity : FragmentActivity() {

    enum class Mode { UNLOCK, GET, CREATE, GET_PASSKEY, CREATE_PASSKEY }

    @Inject lateinit var lockManager: LockManager
    @Inject lateinit var crypto: VaultCrypto
    @Inject lateinit var repository: com.liliumapps.tesselpass.data.repository.VaultRepository
    @Inject lateinit var singleTap: SingleTapUnlock

    /** Unlocking with the cipher the single-tap prompt authorised. */
    private var unlockingWithTap by mutableStateOf(false)

    private val viewModel: AutofillViewModel by viewModels()

    /** The vault was locked when this screen opened, so the user just unlocked it here. */
    private var unlockedHere = false

    /** A passkey creation waiting for the person's confirmation (app callers). */
    private var passkeyCreate by mutableStateOf<PasskeyFlow.CreatePlan?>(null)

    /** A passkey sign-in waiting for the person to allow the app (first use by an app). */
    private var passkeyLink by mutableStateOf<Pair<PasskeyFlow.GetPlan, PasskeyAccess.Offer>?>(null)

    // Before Android 13, the language chosen in Settings (Android applies it itself on 13 and later).
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.liliumapps.tesselpass.data.AppLanguages.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OverlayGuard.hideOverlays(this)
        if (!BuildConfig.DEBUG) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setRecentsScreenshotEnabled(false)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val mode = Mode.entries.getOrNull(intent.getIntExtra(EXTRA_MODE, -1)) ?: return finish()
        unlockedHere = !crypto.isUnlocked
        if (mode == Mode.CREATE && !prepareSave()) return finishCreateCancelled()
        if (mode == Mode.CREATE_PASSKEY && !passkeyRequestValid()) return finishCreateCancelled()
        if (mode == Mode.CREATE || mode == Mode.CREATE_PASSKEY) unlockWithSingleTap()

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val ready by viewModel.ready.collectAsStateWithLifecycle()
            val dark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            TesselPassTheme(darkTheme = dark, accent = settings.accent, amoled = settings.amoled) {
                BackHandler { cancel(mode) }
                when {
                    !ready && unlockingWithTap -> UnlockingScreen(message = stringResource(R.string.autofill_unlock_unlocking), accent = settings.accent)
                    !ready -> UnlockScreen(accent = settings.accent, onAddVault = null, purpose = stringResource(unlockPurpose(mode)))
                    mode == Mode.UNLOCK -> LaunchedEffect(Unit) { answerUnlock() }
                    mode == Mode.GET -> LaunchedEffect(Unit) { verifyUser(onVerified = ::answerGet, onFailed = { cancel(mode) }) }
                    mode == Mode.GET_PASSKEY -> {
                        LaunchedEffect(Unit) { startPasskeyGet() }
                        passkeyLink?.let { (plan, offer) ->
                            val app = plan.caller.packageName
                            PasskeyConfirmScreen(
                                title = stringResource(R.string.passkey_sign_in),
                                packageName = app,
                                appLabel = appLabel(app),
                                rpId = plan.rpId,
                                username = offer.passkey.username,
                                note = stringResource(R.string.passkeys_link_note, appLabel(app) ?: app, plan.rpId),
                                confirm = stringResource(R.string.passkeys_action_sign_in),
                                onConfirm = { passkeyLink = null; verifyUser(onVerified = { answerPasskey(plan, offer) }, onFailed = { cancel(mode) }, subtitle = plan.rpId) },
                                onCancel = { cancel(mode) },
                            )
                        }
                    }
                    mode == Mode.CREATE_PASSKEY -> {
                        LaunchedEffect(Unit) { startPasskeyCreate() }
                        passkeyCreate?.let { plan ->
                            val app = plan.caller.packageName
                            PasskeyConfirmScreen(
                                title = stringResource(R.string.passkey_create),
                                packageName = app,
                                appLabel = appLabel(app),
                                rpId = plan.rpId,
                                username = plan.options.userName,
                                note = stringResource(R.string.passkeys_create_app_note, appLabel(app) ?: app, plan.rpId),
                                savedTo = plan.target?.title,
                                confirm = stringResource(R.string.action_create),
                                onConfirm = { passkeyCreate = null; verifyUser(onVerified = { createPasskey(plan) }, onFailed = ::finishCreateCancelled, subtitle = plan.rpId, title = getString(R.string.passkey_create)) },
                                onCancel = ::finishCreateCancelled,
                            )
                        }
                    }
                    else -> SaveScreen(
                        viewModel = viewModel,
                        appLabel = { appLabel(it) },
                        signatureOf = { AppLinks.signatureOf(this, it) },
                        onDone = ::finishCreated,
                        onCancel = ::finishCreateCancelled,
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lockManager.onForeground()
    }

    override fun onStop() {
        super.onStop()
        lockManager.onBackground()
    }

    // ---- Unlock: answer the original request with entries ----------------------------------

    private fun answerUnlock() {
        val request = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent) ?: return cancel(Mode.UNLOCK)
        val result = Intent()
        PendingIntentHandler.setBeginGetCredentialResponse(result, TesselPassCredentialService.response(this, request, viewModel.items.value))
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    // ---- Get: verify the user, then hand over the password ---------------------------------

    /**
     * Android 15+ may already have shown its single-tap biometric prompt for the entry
     * ([BiometricPromptResult]). Otherwise (Android 14, no strong biometric, or a device that
     * requires its PIN) Tessel Pass checks the user itself: unlocking here counts; else the vault's
     * own biometric key must be used again, when biometric unlock is on.
     */
    private fun verifyUser(onVerified: () -> Unit, onFailed: () -> Unit, subtitle: String? = null, title: String? = null) {
        val platform: BiometricPromptResult? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)?.biometricPromptResult
                ?: PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)?.biometricPromptResult
        } else {
            null
        }
        when {
            platform?.isSuccessful == true -> onVerified()
            platform != null -> onFailed()
            unlockedHere -> onVerified()
            else -> lifecycleScope.launch {
                val cipher = if (crypto.fingerprintAvailable() && BiometricAuth.canAuthenticate(this@CredentialActivity)) crypto.biometricDecryptCipher() else null
                if (cipher == null) {
                    // No biometric unlock set up: the unlocked vault (master password) is the check.
                    onVerified()
                } else {
                    BiometricAuth.authenticate(
                        activity = this@CredentialActivity,
                        cipher = cipher,
                        title = title ?: getString(R.string.credential_verify_title),
                        subtitle = subtitle ?: askingFor() ?: getString(R.string.credential_verify_subtitle),
                        onSuccess = { onVerified() },
                        onError = { onFailed() },
                        onCancel = onFailed,
                    )
                }
            }
        }
    }

    private fun answerGet() {
        val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: return cancel(Mode.GET)
        // Re-check who's asking: only a login for this app (and its certificate), or for the
        // website a trusted browser vouches for, is returned.
        val who = CallerOrigin.resolve(this, request.callingAppInfo) ?: return cancel(Mode.GET)
        val item = CallerOrigin.logins(viewModel.items.value, who)
            .firstOrNull { it.id == intent.getStringExtra(EXTRA_ITEM_ID) }
            ?: return cancel(Mode.GET)
        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(
            result,
            GetCredentialResponse(PasswordCredential(item.fields["username"].orEmpty(), item.fields["password"].orEmpty())),
        )
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    /** The website (from a trusted browser) or app the password is for, for the prompt. */
    private fun askingFor(): String? {
        val info = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)?.callingAppInfo ?: return null
        return when (val who = CallerOrigin.resolve(this, info)) {
            is Caller.Website -> who.host
            else -> appLabel(info.packageName)
        }
    }

    // ---- Passkeys ----------------------------------------------------------------------------

    private fun unlockPurpose(mode: Mode): Int = when (mode) {
        Mode.CREATE_PASSKEY -> R.string.passkeys_unlock_purpose_create
        Mode.GET_PASSKEY -> R.string.passkeys_unlock_purpose_sign_in
        else -> R.string.credential_unlock_purpose_save
    }

    /** A passkey creation request, not refused by the platform's own prompt. */
    private fun passkeyRequestValid(): Boolean {
        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) ?: return false
        if (request.callingRequest !is CreatePublicKeyCredentialRequest) return false
        return !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && request.biometricPromptResult?.isSuccessful == false)
    }

    /** Checks the request against the unlocked vault; an app's request waits for confirmation. */
    private fun startPasskeyCreate() {
        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) ?: return finishCreateCancelled()
        val publicKey = request.callingRequest as? CreatePublicKeyCredentialRequest ?: return finishCreateCancelled()
        val caller = PasskeyCaller.resolve(this, request.callingAppInfo) ?: return finishCreateError(CreatePublicKeyCredentialDomException(SecurityError(), "Untrusted caller"))
        val plan = try {
            PasskeyFlow.planCreate(caller, publicKey.requestJson, publicKey.clientDataHash, viewModel.items.value)
        } catch (e: WebAuthn.Refused) {
            return finishCreateError(refusal(e))
        } catch (e: Exception) {
            return finishCreateError(CreatePublicKeyCredentialDomException(DataError(), e.message))
        }
        // Trust on first use: the person confirms an app and the site it claims. A verified
        // browser's site needs no confirmation beyond picking Tessel Pass and the user check.
        if (caller is PasskeyCaller.App) {
            passkeyCreate = plan
        } else {
            verifyUser(onVerified = { createPasskey(plan) }, onFailed = ::finishCreateCancelled, subtitle = plan.rpId, title = getString(R.string.passkey_create))
        }
    }

    /** Saves the new passkey to the vault, then hands the registration to the caller. */
    private fun createPasskey(plan: PasskeyFlow.CreatePlan) {
        lifecycleScope.launch {
            val result = runCatching {
                val (item, json) = PasskeyFlow.register(plan, System.currentTimeMillis())
                repository.upsert(item)
                json
            }
            val json = result.getOrNull() ?: return@launch finishCreateError(CreateCredentialUnknownException("Couldn't save the passkey"))
            val data = Intent()
            PendingIntentHandler.setCreateCredentialResponse(data, CreatePublicKeyCredentialResponse(json))
            setResult(Activity.RESULT_OK, data)
            finish()
        }
    }

    private fun refusal(e: WebAuthn.Refused): CreateCredentialException = when (e.reason) {
        WebAuthn.Reason.NOT_SUPPORTED -> CreatePublicKeyCredentialDomException(NotSupportedError(), e.message)
        WebAuthn.Reason.EXCLUDED -> CreatePublicKeyCredentialDomException(InvalidStateError(), e.message)
        WebAuthn.Reason.SECURITY -> CreatePublicKeyCredentialDomException(SecurityError(), e.message)
        WebAuthn.Reason.INVALID -> CreatePublicKeyCredentialDomException(DataError(), e.message)
    }

    private fun finishCreateError(error: CreateCredentialException) {
        val result = Intent()
        PendingIntentHandler.setCreateCredentialException(result, error)
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    /** Re-checks the caller and the picked passkey, then verifies the user (after confirming an app's first use). */
    private fun startPasskeyGet() {
        val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: return cancel(Mode.GET_PASSKEY)
        val option = request.credentialOptions.filterIsInstance<GetPublicKeyCredentialOption>().firstOrNull() ?: return cancel(Mode.GET_PASSKEY)
        val caller = PasskeyCaller.resolve(this, request.callingAppInfo) ?: return cancel(Mode.GET_PASSKEY)
        val plan = PasskeyFlow.planGet(caller, option.requestJson, option.clientDataHash, viewModel.items.value) ?: return cancel(Mode.GET_PASSKEY)
        val offer = plan.offers.firstOrNull { it.item.id == intent.getStringExtra(EXTRA_ITEM_ID) } ?: return cancel(Mode.GET_PASSKEY)
        if (offer.needsConfirmation) {
            passkeyLink = plan to offer
        } else {
            verifyUser(onVerified = { answerPasskey(plan, offer) }, onFailed = { cancel(Mode.GET_PASSKEY) }, subtitle = plan.rpId)
        }
    }

    private fun answerPasskey(plan: PasskeyFlow.GetPlan, offer: PasskeyAccess.Offer) {
        lifecycleScope.launch {
            val json = runCatching {
                val (linked, json) = PasskeyFlow.assert(plan, offer, System.currentTimeMillis())
                linked?.let { repository.upsert(it) }
                json
            }.getOrNull() ?: return@launch cancel(Mode.GET_PASSKEY)
            val result = Intent()
            PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(PublicKeyCredential(json)))
            setResult(Activity.RESULT_OK, result)
            finish()
        }
    }

    private fun callingPackageOrEmpty(): String =
        PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)?.callingAppInfo?.packageName.orEmpty()

    // ---- Create: the usual save screen ------------------------------------------------------

    /**
     * The vault was locked and Android 15 showed its single-tap prompt with Tessel Pass's cipher:
     * that tap authorised unwrapping the vault key, so unlock with it and go straight to saving.
     * Otherwise the unlock screen shows as usual.
     */
    private fun unlockWithSingleTap() {
        if (crypto.isUnlocked || Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val succeeded = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)?.biometricPromptResult?.isSuccessful == true
        val cipher = singleTap.take(intent.getStringExtra(EXTRA_UNLOCK_TOKEN)) ?: return
        if (!succeeded) return
        unlockingWithTap = true
        lifecycleScope.launch {
            val ok = runCatching { crypto.unlockWithBiometricCipher(cipher) }.getOrNull() is VaultCrypto.UnlockResult.Success
            if (ok) runCatching { repository.loadIntoMemory() }.onFailure { crypto.lock() }
            unlockingWithTap = false
        }
    }

    /** Hands the login to the save screen in memory (never in an Intent). */
    private fun prepareSave(): Boolean {
        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) ?: return false
        val password = request.callingRequest as? CreatePasswordRequest ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && request.biometricPromptResult?.isSuccessful == false) return false
        // A website's password is saved for that site (only when the browser is trusted).
        val who = CallerOrigin.resolve(this, request.callingAppInfo) ?: return false
        viewModel.handoff.put(
            AutofillHandoff.PendingSave(
                username = password.id,
                password = password.password,
                packageName = request.callingAppInfo.packageName,
                webDomain = (who as? Caller.Website)?.host,
            ),
        )
        return true
    }

    private fun finishCreated() {
        val result = Intent()
        PendingIntentHandler.setCreateCredentialResponse(result, CreatePasswordResponse())
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private fun finishCreateCancelled() {
        viewModel.handoff.clear()
        val result = Intent()
        PendingIntentHandler.setCreateCredentialException(result, CreateCredentialCancellationException())
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private fun cancel(mode: Mode) {
        when (mode) {
            Mode.CREATE, Mode.CREATE_PASSKEY -> return finishCreateCancelled()
            Mode.GET, Mode.GET_PASSKEY -> {
                val result = Intent()
                PendingIntentHandler.setGetCredentialException(result, GetCredentialCancellationException())
                setResult(Activity.RESULT_OK, result)
            }
            Mode.UNLOCK -> setResult(Activity.RESULT_CANCELED)
        }
        finish()
    }

    private fun appLabel(pkg: String): String? = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    companion object {
        private const val EXTRA_MODE = "com.liliumapps.tesselpass.credentials.MODE"
        private const val EXTRA_ITEM_ID = "com.liliumapps.tesselpass.credentials.ITEM_ID"
        private const val EXTRA_UNLOCK_TOKEN = "com.liliumapps.tesselpass.credentials.UNLOCK_TOKEN"

        /** Unique per entry: the system may keep several, and the user can go back and pick again. */
        private val requestCodes = AtomicInteger(8_000)

        fun unlockIntent(context: Context): PendingIntent = intent(context, Mode.UNLOCK)
        fun getIntent(context: Context, itemId: String): PendingIntent = intent(context, Mode.GET) { putExtra(EXTRA_ITEM_ID, itemId) }
        fun getPasskeyIntent(context: Context, itemId: String): PendingIntent = intent(context, Mode.GET_PASSKEY) { putExtra(EXTRA_ITEM_ID, itemId) }
        /** [unlockToken] names the cipher [SingleTapUnlock] parked for a locked vault. */
        fun createIntent(context: Context, unlockToken: String? = null): PendingIntent =
            intent(context, Mode.CREATE) { unlockToken?.let { putExtra(EXTRA_UNLOCK_TOKEN, it) } }
        fun createPasskeyIntent(context: Context, unlockToken: String? = null): PendingIntent =
            intent(context, Mode.CREATE_PASSKEY) { unlockToken?.let { putExtra(EXTRA_UNLOCK_TOKEN, it) } }

        /** Mutable (the system adds the request to it) and never one-shot. */
        private fun intent(context: Context, mode: Mode, extras: Intent.() -> Unit = {}): PendingIntent =
            TesselPassAutofillService.mutableActivityIntent(
                context,
                requestCodes.incrementAndGet(),
                Intent(context, CredentialActivity::class.java).putExtra(EXTRA_MODE, mode.ordinal).apply(extras),
            )
    }
}
