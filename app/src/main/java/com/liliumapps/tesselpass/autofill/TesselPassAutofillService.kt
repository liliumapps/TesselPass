package com.liliumapps.tesselpass.autofill

import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import androidx.core.net.toUri
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.runBlocking
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.PasswordGenerator
import com.liliumapps.tesselpass.security.VaultCrypto
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * Tessel Pass as Android's autofill service.
 *
 * - Unlocked: offers the logins (or cards) that fit the app or website, a strong password for
 *   sign-up forms, and "Fill with Tessel Pass" to pick any other login.
 * - Locked: offers only "Fill with Tessel Pass", the same guided flow (unlock, pick, fill).
 * - Saving: asks Android to offer "Save to Tessel Pass" for login forms, and opens a confirm
 *   screen when the user accepts.
 *
 * Values only leave the in-memory vault for the dataset the user picks; nothing is written to
 * disk here, and Tessel Pass never fills itself.
 */
@AndroidEntryPoint
class TesselPassAutofillService : AutofillService() {

    @Inject lateinit var repository: VaultRepository
    @Inject lateinit var crypto: VaultCrypto
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var handoff: AutofillHandoff

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess(null)
        // "Autofill" chosen from a field's menu: always offer something, even on a field we
        // don't recognise.
        val manual = request.flags and FillRequest.FLAG_MANUAL_REQUEST != 0
        // Fill bottom sheet: Android 13-15 flag the requests that support it; from Android 16
        // every request does.
        @Suppress("DEPRECATION")
        val fillDialog = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && request.flags and FillRequest.FLAG_SUPPORTS_FILL_DIALOG != 0)
        val parsed = AutofillParser.parse(structure)
        val form = if (manual) parsed.forManualRequest() else parsed
        if (form.packageName.isBlank() || form.packageName == packageName || form.fields.isEmpty()) return callback.onSuccess(null)
        val settings = runBlocking { settingsRepository.settings.first() }
        if (!manual && !form.hasLogin && !(form.hasCard && settings.autofillCards)) return callback.onSuccess(null)
        if (cancellationSignal.isCanceled) return

        val target = FillTarget(form, trustedBrowser = Browsers.isTrusted(this, form.packageName))
        if (!manual && (form.packageName in settings.autofillBlocked || target.trustedDomain in settings.autofillBlocked)) return callback.onSuccess(null)
        // A web page inside another app: only when allowed (it's matched by the app either way).
        if (!manual && form.inWebView && !target.trustedBrowser && !settings.autofillWebViews) return callback.onSuccess(null)
        val responses = AutofillResponses(this)
        val inlineRequest = if (settings.autofillInline) request.inlineSuggestionsRequest else null
        val inline = AutofillResponses.Inline(inlineRequest)
        val saveInfo = if (settings.autofillOfferSave && !repository.isReadOnly) responses.saveInfo(form) else null

        // One entry, locked or not: "Fill with Tessel Pass" opens the guided flow (unlock if
        // needed, then pick, suggestions first) and fills what's picked.
        val unlockedAndLoaded = crypto.isUnlocked && repository.loaded.value
        val fillWith = { subtitle: String ->
            responses.authDataset(
                form,
                AutofillActivity.pendingIntent(this, AutofillActivity.Mode.PICK, inlineRequest),
                title = getString(R.string.autofill_pick_title),
                subtitle = subtitle,
                icon = if (unlockedAndLoaded) R.drawable.ic_autofill_search else R.drawable.ic_autofill_lock,
                inline = inline,
            )
        }
        if (!unlockedAndLoaded) {
            val builder = FillResponse.Builder().addDataset(fillWith(getString(R.string.autofill_entry_unlock)))
            saveInfo?.let(builder::setSaveInfo)
            callback.onSuccess(builder.build())
            return
        }

        val builder = FillResponse.Builder()
        val header = responses.header(target, appLabel(form.packageName))
        builder.setHeader(header)
        var count = 0
        // Logins with a one-time code fill through a quick screen that also copies the code.
        val viaScreen = { picked: VaultItem -> AutofillActivity.pendingIntent(this, AutofillActivity.Mode.FILL_ITEM, inlineRequest, itemId = picked.id) }
        responses.candidates(repository.items.value, target, settings.autofillCards) { AppLinks.signatureOf(this, form.packageName) }.take(MAX_MATCHES).forEach { item ->
            if (cancellationSignal.isCanceled) return
            responses.dataset(item, form, inline, settings.autofillOtp, System.currentTimeMillis(), settings.autofillCopyOtp, viaScreen, allItems = repository.items.value)?.let { builder.addDataset(it); count++ }
        }
        if (form.first(FieldKind.NEW_PASSWORD) != null) {
            responses.generatedPasswordDataset(form, PasswordGenerator.generate(PasswordGenerator.Options(length = 20)), inline)?.let { builder.addDataset(it); count++ }
        }
        builder.addDataset(fillWith(if (count == 0) getString(R.string.autofill_entry_no_match, target.label) else getString(R.string.autofill_entry_pick_another)))
        saveInfo?.let(builder::setSaveInfo)
        if (fillDialog && count > 0) responses.enableFillDialog(builder, form, header)
        callback.onSuccess(builder.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        // Asked before the vault became read-only: there's nowhere to save it.
        if (repository.isReadOnly) return callback.onSuccess()
        // The last context has what was typed (possibly inside a now-invisible container when
        // FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE fires); earlier ones may hold a username from step 1
        // or the visible webDomain before the container hid.
        val forms = request.fillContexts.map { AutofillParser.parse(it.structure, includeInvisible = true) }
        val last = forms.lastOrNull() ?: return callback.onSuccess()
        val password = last.valueOf(FieldKind.NEW_PASSWORD, FieldKind.PASSWORD)
        if (password.isNullOrEmpty() || last.packageName.isBlank() || last.packageName == packageName) return callback.onSuccess()
        val username = forms.asReversed().firstNotNullOfOrNull { it.valueOf(FieldKind.USERNAME) }.orEmpty()
        val domainForm = forms.asReversed().firstOrNull { it.webDomain != null }
        val trusted = Browsers.isTrusted(this, last.packageName)
        val isBrowser = trusted || Browsers.isBrowserPackage(this, last.packageName)
        val rawDomain = domainForm?.webDomain
        val rawScheme = domainForm?.webScheme
        val secureScheme = rawScheme == null || rawScheme.equals("https", ignoreCase = true)
        val webDomain = if (trusted && secureScheme) rawDomain else null
        // Never fall back to saving a browser's cleartext HTTP or unknown-domain page as a native
        // app login for the browser itself (which would offer that password on every site).
        if (isBrowser && webDomain == null) return callback.onSuccess()
        val token = handoff.put(
            AutofillHandoff.PendingSave(
                username = username,
                password = password,
                packageName = last.packageName,
                webDomain = webDomain,
            ),
        )
        val intent = AutofillActivity.pendingIntent(this, AutofillActivity.Mode.SAVE, saveToken = token)
        callback.onSuccess(intent.intentSender)
    }

    private fun appLabel(pkg: String): String? = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    companion object {
        private const val MAX_MATCHES = 6

        /** Builds a mutable PendingIntent, as the framework adds the screen's structure to it. */
        fun mutableActivityIntent(context: android.content.Context, requestCode: Int, intent: Intent): PendingIntent =
            PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_CANCEL_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0,
            )
    }
}
