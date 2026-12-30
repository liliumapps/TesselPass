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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.UnlockingScreen
import com.liliumapps.tesselpass.ui.theme.ext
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.BuildConfig
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.autofill.Browsers
import com.liliumapps.tesselpass.autofill.AutofillHandoff
import com.liliumapps.tesselpass.autofill.AutofillViewModel
import com.liliumapps.tesselpass.autofill.TesselPassAutofillService
import com.liliumapps.tesselpass.autofill.SaveScreen
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.security.AppLockManager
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
    @Inject lateinit var appLockManager: AppLockManager
    @Inject lateinit var recentSignIns: RecentSignIns

    internal sealed interface VerifyAction {
        data object GetPassword : VerifyAction
        data class AssertPasskey(val plan: PasskeyFlow.GetPlan, val offer: PasskeyAccess.Offer) : VerifyAction
        data class CreatePasskey(val plan: PasskeyFlow.CreatePlan) : VerifyAction
    }

    internal data class PasswordVerifyPrompt(
        val title: String,
        val subtitle: String,
        val action: VerifyAction,
    )

    internal sealed interface FlowCompletion {
        data class CreatePasskeySuccess(val json: String) : FlowCompletion
        data class CreatePasskeyError(val error: CreateCredentialException) : FlowCompletion
        data class AssertPasskeySuccess(val json: String) : FlowCompletion
        data object AssertPasskeyCancelled : FlowCompletion
    }

    /** Survives rotation so in-flight single-tap unlocks, passkey saves, and confirmation dialogs are never dropped. */
    class SessionViewModel : ViewModel() {
        var initialized = false
        var unlockedHere = false
        var saveToken: String? = null
        var flowStarted = false
        var submitting = false
        var unlockingWithTap by mutableStateOf(false)
        var passkeyCreate by mutableStateOf<PasskeyFlow.CreatePlan?>(null)
        var passkeyLink by mutableStateOf<Pair<PasskeyFlow.GetPlan, PasskeyAccess.Offer>?>(null)
        internal var passwordVerify by mutableStateOf<PasswordVerifyPrompt?>(null)
        private val _completion = MutableStateFlow<FlowCompletion?>(null)
        internal val completion = _completion.asStateFlow()

        internal fun complete(result: FlowCompletion) {
            _completion.value = result
        }
    }

    private val viewModel: AutofillViewModel by viewModels()
    private val session: SessionViewModel by viewModels()

    // Before Android 13, the language chosen in Settings (Android applies it itself on 13 and later).
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.liliumapps.tesselpass.data.AppLanguages.wrap(newBase))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_UNLOCKED_HERE, session.unlockedHere)
        session.saveToken?.let { outState.putString(STATE_SAVE_TOKEN, it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OverlayGuard.hideOverlays(this)
        if (!BuildConfig.DEBUG) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setRecentsScreenshotEnabled(false)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val mode = Mode.entries.getOrNull(intent.getIntExtra(EXTRA_MODE, -1)) ?: return finish()
        if (!session.initialized) {
            session.initialized = true
            session.unlockedHere = savedInstanceState?.getBoolean(STATE_UNLOCKED_HERE)
                ?: (!crypto.isUnlocked || singleTap.wasCredentialUnlockedRecently())
            session.saveToken = savedInstanceState?.getString(STATE_SAVE_TOKEN)
        }
        if (mode == Mode.CREATE && (session.saveToken == null || viewModel.handoff.peek(session.saveToken) == null) && !prepareSave()) {
            return finishCreateCancelled()
        }
        if (mode == Mode.CREATE_PASSKEY && !passkeyRequestValid()) return finishCreateCancelled()
        if (savedInstanceState == null && (mode == Mode.CREATE || mode == Mode.CREATE_PASSKEY)) unlockWithSingleTap()

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val ready by viewModel.ready.collectAsStateWithLifecycle()
            val completion by session.completion.collectAsStateWithLifecycle()
            LaunchedEffect(completion) {
                when (val done = completion) {
                    is FlowCompletion.CreatePasskeySuccess -> {
                        val data = Intent()
                        PendingIntentHandler.setCreateCredentialResponse(data, CreatePublicKeyCredentialResponse(done.json))
                        setResult(Activity.RESULT_OK, data)
                        finish()
                    }
                    is FlowCompletion.CreatePasskeyError -> finishCreateError(done.error)
                    is FlowCompletion.AssertPasskeySuccess -> {
                        val result = Intent()
                        PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(PublicKeyCredential(done.json)))
                        setResult(Activity.RESULT_OK, result)
                        finish()
                    }
                    FlowCompletion.AssertPasskeyCancelled -> cancel(Mode.GET_PASSKEY)
                    null -> Unit
                }
            }
            val dark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            TesselPassTheme(darkTheme = dark, accent = settings.accent, amoled = settings.amoled) {
                BackHandler { cancel(mode) }
                when {
                    !ready && session.unlockingWithTap -> UnlockingScreen(message = stringResource(R.string.autofill_unlock_unlocking), accent = settings.accent)
                    !ready -> UnlockScreen(accent = settings.accent, onAddVault = null, purpose = stringResource(unlockPurpose(mode)))
                    mode == Mode.UNLOCK -> LaunchedEffect(Unit) {
                        if (!session.flowStarted) {
                            session.flowStarted = true
                            answerUnlock()
                        }
                    }
                    mode == Mode.GET -> LaunchedEffect(Unit) {
                        if (!session.flowStarted) {
                            session.flowStarted = true
                            verifyUser(
                                userVerification = "required",
                                action = VerifyAction.GetPassword,
                                onFailed = { cancel(mode) },
                            )
                        }
                    }
                    mode == Mode.GET_PASSKEY -> {
                        LaunchedEffect(Unit) {
                            if (!session.flowStarted) {
                                session.flowStarted = true
                                startPasskeyGet()
                            }
                        }
                        session.passkeyLink?.let { (plan, offer) ->
                            val app = plan.caller.packageName
                            PasskeyConfirmScreen(
                                title = stringResource(R.string.passkey_sign_in),
                                packageName = app,
                                appLabel = appLabel(app),
                                rpId = plan.rpId,
                                username = offer.passkey.username,
                                note = stringResource(R.string.passkeys_link_note, appLabel(app) ?: app, plan.rpId),
                                confirm = stringResource(R.string.passkeys_action_sign_in),
                                onConfirm = {
                                    session.passkeyLink = null
                                    verifyUser(
                                        userVerification = plan.options.userVerification,
                                        action = VerifyAction.AssertPasskey(plan, offer),
                                        onFailed = { cancel(mode) },
                                        subtitle = plan.rpId,
                                    )
                                },
                                onCancel = { cancel(mode) },
                            )
                        }
                    }
                    mode == Mode.CREATE_PASSKEY -> {
                        LaunchedEffect(Unit) {
                            if (!session.flowStarted) {
                                session.flowStarted = true
                                startPasskeyCreate()
                            }
                        }
                        session.passkeyCreate?.let { plan ->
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
                                onConfirm = {
                                    session.passkeyCreate = null
                                    verifyUser(
                                        userVerification = plan.options.userVerification,
                                        action = VerifyAction.CreatePasskey(plan),
                                        onFailed = ::finishCreateCancelled,
                                        subtitle = plan.rpId,
                                        title = getString(R.string.passkey_create),
                                    )
                                },
                                onCancel = ::finishCreateCancelled,
                            )
                        }
                    }
                    else -> SaveScreen(
                        viewModel = viewModel,
                        saveToken = session.saveToken,
                        appLabel = { appLabel(it) },
                        signatureOf = { AppLinks.signatureOf(this, it) },
                        isBrowser = { Browsers.isBrowserPackage(this, it) },
                        onDone = ::finishCreated,
                        onCancel = ::finishCreateCancelled,
                    )
                }

                session.passwordVerify?.let { prompt ->
                    var password by remember { mutableStateOf("") }
                    var wrong by remember { mutableStateOf(false) }
                    var checking by remember { mutableStateOf(false) }
                    fun submit() {
                        if (password.isEmpty() || checking) return
                        checking = true
                        wrong = false
                        val candidate = password.toCharArray()
                        lifecycleScope.launch {
                            val ok = crypto.verifyPassword(candidate)
                            checking = false
                            if (ok) {
                                session.passwordVerify = null
                                completeVerifiedAction(prompt.action, userVerified = true)
                            } else {
                                wrong = true
                            }
                        }
                    }
                    AlertDialog(
                        onDismissRequest = {
                            if (!checking) {
                                session.passwordVerify = null
                                cancelAction(prompt.action)
                            }
                        },
                        title = { Text(prompt.title) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (prompt.subtitle.isNotBlank()) {
                                    Text(prompt.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed)
                                }
                                QpTextField(
                                    value = password,
                                    onValueChange = { password = it; wrong = false },
                                    label = stringResource(R.string.unlock_master_password),
                                    secret = true,
                                    enabled = !checking,
                                    imeAction = ImeAction.Done,
                                    isError = wrong,
                                    supportingText = if (wrong) stringResource(R.string.unlock_error_wrong_password) else null,
                                    onImeAction = ::submit,
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = ::submit, enabled = password.isNotEmpty() && !checking) {
                                Text(stringResource(R.string.action_unlock))
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    session.passwordVerify = null
                                    cancelAction(prompt.action)
                                },
                                enabled = !checking,
                            ) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        },
                    )
                }
            }
        }
    }

    private fun completeVerifiedAction(action: VerifyAction, userVerified: Boolean) {
        when (action) {
            VerifyAction.GetPassword -> answerGet()
            is VerifyAction.AssertPasskey -> answerPasskey(action.plan, action.offer, userVerified)
            is VerifyAction.CreatePasskey -> createPasskey(action.plan, userVerified)
        }
    }

    private fun cancelAction(action: VerifyAction) {
        when (action) {
            VerifyAction.GetPassword -> cancel(Mode.GET)
            is VerifyAction.AssertPasskey -> cancel(Mode.GET_PASSKEY)
            is VerifyAction.CreatePasskey -> finishCreateCancelled()
        }
    }

    override fun onStart() {
        super.onStart()
        lockManager.onActivityStarted()
    }

    override fun onStop() {
        super.onStop()
        lockManager.onActivityStopped(isChangingConfigurations)
    }

    // ---- Unlock: answer the original request with entries ----------------------------------

    private fun answerUnlock() {
        val request = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent) ?: return cancel(Mode.UNLOCK)
        singleTap.markRecentCredentialUnlock()
        val result = Intent()
        PendingIntentHandler.setBeginGetCredentialResponse(result, TesselPassCredentialService.response(this, request, viewModel.items.value))
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    // ---- Get: verify the user, then hand over the password ---------------------------------

    /**
     * Verifies the user and runs [action] with whether actual user verification (UV) occurred.
     *
     * Never asserts `userVerified = true` unless the platform prompt succeeded, the user just
     * unlocked the vault here (or via `Mode.UNLOCK` seconds earlier), the vault's biometric
     * Keystore cipher succeeded, the user confirmed with their master password, or (for
     * passwordless vaults without strong biometrics) device-credential screen lock succeeded.
     */
    private fun verifyUser(
        userVerification: String,
        action: VerifyAction,
        onFailed: () -> Unit,
        subtitle: String? = null,
        title: String? = null,
    ) {
        val platform: BiometricPromptResult? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)?.biometricPromptResult
                ?: PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)?.biometricPromptResult
        } else {
            null
        }
        val promptTitle = title ?: getString(R.string.credential_verify_title)
        val promptSubtitle = subtitle ?: askingFor() ?: getString(R.string.credential_verify_subtitle)
        val uvRequired = userVerification.equals("required", ignoreCase = true)
        val uvDiscouraged = userVerification.equals("discouraged", ignoreCase = true)

        fun fallbackToPasswordOrDeviceCredential() {
            if (uvDiscouraged) {
                completeVerifiedAction(action, userVerified = false)
                return
            }
            if (crypto.keyParts()?.password == true) {
                session.passwordVerify = PasswordVerifyPrompt(
                    title = promptTitle,
                    subtitle = promptSubtitle,
                    action = action,
                )
            } else if (BiometricAuth.canAuthenticateDeviceCredential(this)) {
                BiometricAuth.authenticateDeviceCredential(
                    activity = this,
                    title = promptTitle,
                    subtitle = promptSubtitle,
                    onSuccess = { completeVerifiedAction(action, userVerified = true) },
                    onError = { onFailed() },
                    onCancel = onFailed,
                )
            } else if (!uvRequired) {
                completeVerifiedAction(action, userVerified = false)
            } else {
                onFailed()
            }
        }

        when {
            platform?.isSuccessful == true -> completeVerifiedAction(action, userVerified = true)
            platform != null -> onFailed()
            session.unlockedHere -> completeVerifiedAction(action, userVerified = true)
            uvDiscouraged -> completeVerifiedAction(action, userVerified = false)
            else -> lifecycleScope.launch {
                val cipher = if (BiometricAuth.canAuthenticate(this@CredentialActivity)) {
                    crypto.biometricConfirmCipher()
                } else {
                    null
                }
                if (cipher == null) {
                    fallbackToPasswordOrDeviceCredential()
                } else {
                    BiometricAuth.authenticate(
                        activity = this@CredentialActivity,
                        cipher = cipher,
                        title = promptTitle,
                        subtitle = promptSubtitle,
                        onSuccess = { authCipher ->
                            lifecycleScope.launch {
                                if (crypto.verifyBiometricConfirmation(authCipher)) {
                                    completeVerifiedAction(action, userVerified = true)
                                } else {
                                    onFailed()
                                }
                            }
                        },
                        onError = { onFailed() },
                        onCancel = onFailed,
                        onNegativeButton = { fallbackToPasswordOrDeviceCredential() },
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
        val allItems = viewModel.items.value
        val now = System.currentTimeMillis()
        val username = com.liliumapps.tesselpass.domain.FieldReferences.resolvePlain(item.fields["username"].orEmpty(), item, allItems, now)
        val password = com.liliumapps.tesselpass.domain.FieldReferences.resolve(item.fields["password"].orEmpty(), item, allItems, now)
        when (who) {
            is Caller.Website -> recentSignIns.recordWeb(who.host, username)
            is Caller.App -> recentSignIns.recordApp(who.packageName, who.signature, username)
        }
        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(
            result,
            GetCredentialResponse(PasswordCredential(username, password)),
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
            session.passkeyCreate = plan
        } else {
            verifyUser(
                userVerification = plan.options.userVerification,
                action = VerifyAction.CreatePasskey(plan),
                onFailed = ::finishCreateCancelled,
                subtitle = plan.rpId,
                title = getString(R.string.passkey_create),
            )
        }
    }

    /** Saves and flushes the new passkey to disk before returning the registration response. */
    private fun createPasskey(plan: PasskeyFlow.CreatePlan, userVerified: Boolean) {
        if (session.submitting) return
        session.submitting = true
        session.viewModelScope.launch {
            val result = runCatching {
                val (item, json) = PasskeyFlow.register(plan, System.currentTimeMillis(), userVerified = userVerified)
                repository.upsert(item)
                crypto.flush()
                json
            }
            val json = result.getOrNull()
            session.complete(
                if (json != null) FlowCompletion.CreatePasskeySuccess(json)
                else FlowCompletion.CreatePasskeyError(CreateCredentialUnknownException("Couldn't save the passkey")),
            )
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
            session.passkeyLink = plan to offer
        } else {
            verifyUser(
                userVerification = plan.options.userVerification,
                action = VerifyAction.AssertPasskey(plan, offer),
                onFailed = { cancel(Mode.GET_PASSKEY) },
                subtitle = plan.rpId,
            )
        }
    }

    private fun answerPasskey(plan: PasskeyFlow.GetPlan, offer: PasskeyAccess.Offer, userVerified: Boolean) {
        if (session.submitting) return
        session.submitting = true
        session.viewModelScope.launch {
            val json = runCatching {
                val (linked, json) = PasskeyFlow.assert(plan, offer, System.currentTimeMillis(), userVerified = userVerified)
                if (linked != null && !repository.isReadOnly) {
                    runCatching {
                        repository.upsert(linked)
                        crypto.flush()
                    }
                }
                json
            }.getOrNull()
            session.complete(
                if (json != null) FlowCompletion.AssertPasskeySuccess(json)
                else FlowCompletion.AssertPasskeyCancelled,
            )
        }
    }

    // ---- Create: the usual save screen ------------------------------------------------------

    /**
     * The vault was locked and Android 15 showed its single-tap prompt with Tessel Pass's cipher:
     * that tap authorised unwrapping the vault key, so unlock with it (unless a brute-force lockout
     * is active) and go straight to saving. Otherwise the unlock screen shows as usual.
     */
    private fun unlockWithSingleTap() {
        if (crypto.isUnlocked || Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val succeeded = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)?.biometricPromptResult?.isSuccessful == true
        val cipher = singleTap.take(intent.getStringExtra(EXTRA_UNLOCK_TOKEN)) ?: return
        if (!succeeded) return
        session.unlockingWithTap = true
        session.viewModelScope.launch {
            if (appLockManager.remainingLockMs(System.currentTimeMillis()) > 0L) {
                session.unlockingWithTap = false
                return@launch
            }
            val ok = runCatching { crypto.unlockWithBiometricCipher(cipher) }.getOrNull() is VaultCrypto.UnlockResult.Success
            if (ok) {
                runCatching {
                    repository.loadIntoMemory()
                    appLockManager.recordSuccess()
                    session.unlockedHere = true
                }.onFailure { crypto.lock() }
            }
            session.unlockingWithTap = false
        }
    }

    /** Hands the login to the save screen in memory (never in an Intent), preserving its signing cert. */
    private fun prepareSave(): Boolean {
        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) ?: return false
        val password = request.callingRequest as? CreatePasswordRequest ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && request.biometricPromptResult?.isSuccessful == false) return false
        // A website's password is saved for that site (only when the browser is trusted).
        val who = CallerOrigin.resolve(this, request.callingAppInfo) ?: return false
        session.saveToken = viewModel.handoff.put(
            AutofillHandoff.PendingSave(
                username = password.id,
                password = password.password,
                packageName = request.callingAppInfo.packageName,
                webDomain = (who as? Caller.Website)?.host,
                signature = AppLinks.signatureOf(request.callingAppInfo.signingInfo),
            ),
        )
        return true
    }

    private fun finishCreated() {
        viewModel.handoff.remove(session.saveToken)
        val result = Intent()
        PendingIntentHandler.setCreateCredentialResponse(result, CreatePasswordResponse())
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private fun finishCreateCancelled() {
        viewModel.handoff.remove(session.saveToken)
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
        private const val STATE_UNLOCKED_HERE = "unlocked_here"
        private const val STATE_SAVE_TOKEN = "save_token"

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
