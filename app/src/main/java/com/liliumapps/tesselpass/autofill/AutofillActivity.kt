package com.liliumapps.tesselpass.autofill

import android.app.Activity
import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.view.View
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.view.inputmethod.InlineSuggestionsRequest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dagger.hilt.android.AndroidEntryPoint
import com.liliumapps.tesselpass.BuildConfig
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.security.LockManager
import com.liliumapps.tesselpass.security.PasswordGenerator
import com.liliumapps.tesselpass.security.Totp
import com.liliumapps.tesselpass.util.SecureClipboard
import android.widget.Toast
import com.liliumapps.tesselpass.ui.theme.TesselPassTheme
import com.liliumapps.tesselpass.util.OverlayGuard
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

/**
 * Where autofill comes into Tessel Pass: unlock and fill, pick any item (and optionally link it to
 * the app or site), or confirm saving a login. Opened by the Autofill Framework from
 * [TesselPassAutofillService]; it returns its answer and closes, leaving the user where they were.
 */
@AndroidEntryPoint
class AutofillActivity : FragmentActivity() {

    /**
     * [FILL_ITEM]: fill one item the user picked from the suggestions and copy its one-time code
     * for the next screen (logins whose code isn't asked on this screen).
     */
    /** [UNLOCK_FILL] is kept only so older pending intents keep their ordinals; it behaves as [PICK]. */
    enum class Mode { UNLOCK_FILL, PICK, SAVE, FILL_ITEM }

    @Inject lateinit var lockManager: LockManager
    @Inject lateinit var clipboard: SecureClipboard
    @Inject lateinit var recentSignIns: com.liliumapps.tesselpass.credentials.RecentSignIns

    private val viewModel: AutofillViewModel by viewModels()

    // Before Android 13, the language chosen in Settings (Android applies it itself on 13 and later).
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.liliumapps.tesselpass.data.AppLanguages.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OverlayGuard.hideOverlays(this)
        // These screens show vault contents: keep them out of screenshots and recents.
        if (!BuildConfig.DEBUG) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        // Other autofill services must not read or save what's typed here.
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val mode = Mode.entries.getOrNull(intent.getIntExtra(EXTRA_MODE, -1)) ?: return finish()
        val saveToken = intent.getStringExtra(EXTRA_SAVE_TOKEN)
        val structure = assistStructure()
        val form = structure?.let(AutofillParser::parse)?.let { if (mode == Mode.PICK) it.forManualRequest() else it }
        if (mode != Mode.SAVE && (form == null || form.fields.isEmpty())) return finish()

        setContent {
            val loadedSettings by viewModel.loadedSettings.collectAsStateWithLifecycle()
            val settings = loadedSettings ?: com.liliumapps.tesselpass.domain.AppSettings()
            val ready by viewModel.ready.collectAsStateWithLifecycle()
            val items by viewModel.items.collectAsStateWithLifecycle()
            val dark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            TesselPassTheme(darkTheme = dark, accent = settings.accent, amoled = settings.amoled) {
                BackHandler { cancel(saveToken) }
                val trustedBrowser = remember(form?.packageName) { form != null && Browsers.isTrusted(this, form.packageName) }
                val isBrowserPkg = remember(form?.packageName) { form != null && Browsers.isBrowserPackage(this, form.packageName) }
                val purpose = form?.let { f ->
                    val target = f.webDomain?.takeIf { trustedBrowser } ?: appLabel(f.packageName)
                    if (target != null) getString(R.string.autofill_purpose_fill, target) else getString(R.string.autofill_purpose_fill_this_app)
                } ?: getString(R.string.autofill_purpose_save)
                // A quick fill (code copy) needs no screen once unlocked; wait until real settings load.
                if (ready && mode == Mode.FILL_ITEM) {
                    val realSettings = loadedSettings ?: return@TesselPassTheme
                    val target = FillTarget(form!!, trustedBrowser = trustedBrowser)
                    val matches = AutofillResponses(this).candidates(items, target, realSettings.autofillCards) { AppLinks.signatureOf(this, form.packageName) }
                    // Only an item that still fits this app or site (it was offered for it).
                    val item = matches.firstOrNull { it.id == intent.getStringExtra(EXTRA_ITEM_ID) }
                    LaunchedEffect(item?.id) {
                        if (item == null) cancel(saveToken) else finishWithItem(mode, item, form, realSettings.autofillOtp, copyCodeAfterSeconds = realSettings.clipboardClearSeconds.takeIf { form.first(FieldKind.OTP) == null })
                    }
                    return@TesselPassTheme
                }
                // One sheet over the app: unlock in it if needed, then pick (or confirm a save).
                AutofillSheet(tall = ready, onDismiss = { cancel(saveToken) }) {
                    when {
                        !ready -> SheetUnlock(activity = this, accent = settings.accent, purpose = purpose, onCancel = { cancel(saveToken) })
                        mode == Mode.SAVE -> SaveScreen(
                            viewModel = viewModel,
                            saveToken = saveToken,
                            appLabel = { appLabel(it) },
                            signatureOf = { AppLinks.signatureOf(this, it) },
                            isBrowser = { Browsers.isBrowserPackage(this, it) },
                            onDone = { finishWith(null) },
                            onCancel = { cancel(saveToken) },
                        )
                        else -> {
                            val target = FillTarget(form!!, trustedBrowser = trustedBrowser)
                            val matches = AutofillResponses(this).candidates(items, target, settings.autofillCards) { AppLinks.signatureOf(this, form.packageName) }
                            PickScreen(
                                viewModel = viewModel,
                                target = target,
                                appLabel = appLabel(form.packageName),
                                suggested = matches,
                                canRemember = target.trustedDomain != null || !isBrowserPkg,
                                onPick = { item, remember ->
                                    val fill = { finishWithItem(mode, item, form, settings.autofillOtp) }
                                    if (remember) viewModel.link(item, target, AppLinks.signatureOf(this, form.packageName), isBrowser = isBrowserPkg, done = fill) else fill()
                                },
                                onBlock = {
                                    viewModel.block(target.trustedDomain ?: form.packageName) { cancel(saveToken) }
                                },
                                onCancel = { cancel(saveToken) },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lockManager.onActivityStarted()
    }

    override fun onStop() {
        super.onStop()
        // Back in the other app: the vault locks after the usual timeout (config changes never lock).
        lockManager.onActivityStopped(isChangingConfigurations)
    }

    /**
     * Return the picked item: a dataset for a dataset's search or a [Mode.FILL_ITEM] pick, a
     * response for the locked entry. With [copyCodeAfterSeconds], also copy the item's one-time
     * code (marked sensitive, cleared after that many seconds; 0 keeps it).
     */
    private fun finishWithItem(mode: Mode, item: com.liliumapps.tesselpass.domain.VaultItem, form: ParsedForm, fillOtp: Boolean, copyCodeAfterSeconds: Int? = null) {
        val responses = AutofillResponses(this)
        val now = System.currentTimeMillis()
        val allItems = viewModel.items.value
        val dataset = responses.dataset(item, form, AutofillResponses.Inline(inlineRequest()), fillOtp, now, allItems = allItems) ?: return cancel()
        val username = com.liliumapps.tesselpass.domain.FieldReferences.resolvePlain(item.fields["username"].orEmpty(), item, allItems, now)
        val password = com.liliumapps.tesselpass.domain.FieldReferences.resolve(item.fields["password"].orEmpty(), item, allItems, now)
        if (username.isNotBlank() && password.isNotEmpty()) {
            val trustedDomain = form.webDomain?.takeIf { Browsers.isTrusted(this, form.packageName) }
            if (trustedDomain != null) {
                recentSignIns.recordWeb(trustedDomain, username)
            } else if (form.packageName.isNotBlank()) {
                recentSignIns.recordApp(form.packageName, AppLinks.signatureOf(this, form.packageName), username)
            }
        }
        val codeFilled = fillOtp && item.hasTotp && item.type != ItemType.CARD && form.first(FieldKind.OTP) != null
        if (copyCodeAfterSeconds != null && item.hasTotp) {
            runCatching { Totp.generate(responses.totpConfig(item), now) }
                .getOrNull()
                ?.let { code ->
                    clipboard.copy(code, label = getString(R.string.autofill_clip_label_otp), sensitive = true, clearAfterSeconds = copyCodeAfterSeconds)
                    Toast.makeText(this, getString(R.string.autofill_otp_copied), Toast.LENGTH_SHORT).show()
                }
        }
        val result: android.os.Parcelable = if (mode == Mode.PICK || mode == Mode.FILL_ITEM) {
            dataset
        } else {
            FillResponse.Builder().addDataset(dataset).apply { if (!viewModel.isReadOnly) responses.saveInfo(form)?.let(::setSaveInfo) }.build()
        }
        // A counter-based code works once: save the next counter before handing this one over.
        if (item.isHotp && (codeFilled || copyCodeAfterSeconds != null)) {
            viewModel.codeUsed(item.id) { finishWith(result) }
        } else {
            finishWith(result)
        }
    }

    private fun finishWith(result: android.os.Parcelable?) {
        if (result != null) {
            setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, result))
        } else {
            setResult(Activity.RESULT_OK)
        }
        finish()
    }

    private fun cancel(saveToken: String? = null) {
        viewModel.handoff.remove(saveToken)
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    private fun assistStructure(): AssistStructure? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(AutofillManager.EXTRA_ASSIST_STRUCTURE, AssistStructure::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(AutofillManager.EXTRA_ASSIST_STRUCTURE)
        }

    private fun inlineRequest(): InlineSuggestionsRequest? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_INLINE_REQUEST, InlineSuggestionsRequest::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_INLINE_REQUEST)
        }

    private fun appLabel(pkg: String): String? = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    companion object {
        private const val EXTRA_MODE = "com.liliumapps.tesselpass.autofill.MODE"
        private const val EXTRA_INLINE_REQUEST = "com.liliumapps.tesselpass.autofill.INLINE_REQUEST"
        private const val EXTRA_ITEM_ID = "com.liliumapps.tesselpass.autofill.ITEM_ID"
        private const val EXTRA_SAVE_TOKEN = "com.liliumapps.tesselpass.autofill.SAVE_TOKEN"
        private val requestCodes = AtomicInteger(7_000)

        /**
         * A fresh, mutable PendingIntent (the framework adds the screen's structure to it).
         * [inlineRequest] is the keyboard's suggestion request, so what this screen returns can be
         * shown as keyboard chips.
         */
        fun pendingIntent(
            context: Context,
            mode: Mode,
            inlineRequest: InlineSuggestionsRequest? = null,
            itemId: String? = null,
            saveToken: String? = null,
        ): PendingIntent =
            TesselPassAutofillService.mutableActivityIntent(
                context,
                requestCodes.incrementAndGet(),
                Intent(context, AutofillActivity::class.java)
                    .putExtra(EXTRA_MODE, mode.ordinal)
                    .apply { if (itemId != null) putExtra(EXTRA_ITEM_ID, itemId) }
                    .apply { if (saveToken != null) putExtra(EXTRA_SAVE_TOKEN, saveToken) }
                    .apply { if (inlineRequest != null) putExtra(EXTRA_INLINE_REQUEST, inlineRequest) },
            )
    }
}
