package com.liliumapps.tesselpass.transfer

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.credentials.providerevents.IntentHandler
import androidx.credentials.providerevents.exception.ImportCredentialsCancellationException
import androidx.credentials.providerevents.exception.ImportCredentialsException
import androidx.credentials.providerevents.exception.ImportCredentialsUnknownCallerException
import androidx.credentials.providerevents.transfer.ImportCredentialsResponse
import androidx.credentials.providerevents.transfer.ProviderImportCredentialsRequest
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.liliumapps.tesselpass.BuildConfig
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.autofill.AutofillSheet
import com.liliumapps.tesselpass.autofill.AutofillViewModel
import com.liliumapps.tesselpass.autofill.SheetUnlock
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.security.LockManager
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.theme.TesselPassTheme
import com.liliumapps.tesselpass.ui.theme.ext
import com.liliumapps.tesselpass.util.OverlayGuard
import javax.inject.Inject

/**
 * Another password manager is importing from Tessel Pass (Android's credential transfer). Opened
 * by Android's selector over the importing app. Nothing is sent unless the request carries the
 * secret Tessel Pass registered, comes from the selector, and the user unlocks and confirms.
 *
 * Errors go back with RESULT_OK: the importer only reads the error from the result on OK.
 */
@AndroidEntryPoint
class CredentialExportActivity : FragmentActivity() {

    @Inject lateinit var transfer: CredentialTransfer
    @Inject lateinit var repository: VaultRepository
    @Inject lateinit var crypto: VaultCrypto
    @Inject lateinit var lockManager: LockManager

    private val viewModel: AutofillViewModel by viewModels()

    // Before Android 13, the language chosen in Settings (Android applies it itself on 13 and later).
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.liliumapps.tesselpass.data.AppLanguages.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OverlayGuard.hideOverlays(this)
        if (!BuildConfig.DEBUG) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val request = runCatching { IntentHandler.retrieveProviderImportCredentialsRequest(intent) }.getOrNull()
            ?: return run { setResult(Activity.RESULT_CANCELED); finish() }
        if (!isTrustedSelector(callingPackage)) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        lifecycleScope.launch {
            if (!transfer.isOurExport(request.credId)) return@launch fail(ImportCredentialsUnknownCallerException("Unknown export entry"))
            show(request)
        }
    }

    private fun show(request: ProviderImportCredentialsRequest) {
        val importer = request.callingAppInfo.packageName
        val importerName = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(importer, 0)).toString() }.getOrDefault(importer)
        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val ready by viewModel.ready.collectAsStateWithLifecycle()
            val items by viewModel.items.collectAsStateWithLifecycle()
            val dark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            TesselPassTheme(darkTheme = dark, accent = settings.accent, amoled = settings.amoled) {
                BackHandler { fail(ImportCredentialsCancellationException()) }
                AutofillSheet(tall = false, onDismiss = { fail(ImportCredentialsCancellationException()) }) {
                    if (!ready) {
                        SheetUnlock(activity = this, accent = settings.accent, purpose = stringResource(R.string.transfer_unlock_purpose, importerName), onCancel = { fail(ImportCredentialsCancellationException()) })
                    } else {
                        val wanted = remember(request) { request.request.credentialTypes.intersect(transfer.types) }
                        // How many items have something of the asked types (computed off the main thread).
                        val count by produceState(initialValue = 0, items, wanted) {
                            value = if (wanted.isEmpty()) 0 else withContext(Dispatchers.Default) {
                                CxfCodec.countExportable(items, wanted)
                            }
                        }
                        var sending by remember { mutableStateOf(false) }
                        Column(
                            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(stringResource(R.string.transfer_send_title, importerName), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.ext.textHigh)
                            if (importerName != importer) {
                                Text(importer, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textMed)
                            }
                            InfoNote(
                                crypto.activeVault.value?.name
                                    ?.let { vault -> pluralStringResource(R.plurals.transfer_send_summary, count, importerName, count, vault, describe(wanted)) }
                                    ?: pluralStringResource(R.plurals.transfer_send_summary_your_vault, count, importerName, count, describe(wanted)),
                                icon = Icons.Filled.SwapHoriz,
                            )
                            InfoNote(stringResource(R.string.transfer_send_trust), icon = Icons.Filled.Lock)
                            PrimaryButton(
                                text = stringResource(R.string.transfer_send),
                                enabled = wanted.isNotEmpty() && count > 0,
                                loading = sending,
                                onClick = {
                                    sending = true
                                    send(request)
                                },
                            )
                            TextButton(onClick = { fail(ImportCredentialsCancellationException()) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_cancel)) }
                        }
                    }
                }
            }
        }
    }

    private fun send(request: ProviderImportCredentialsRequest) {
        lifecycleScope.launch {
            if (!crypto.isUnlocked || !repository.loaded.value) {
                fail(ImportCredentialsCancellationException("Vault is locked"))
                return@launch
            }
            val wanted = request.request.credentialTypes.intersect(transfer.types)
            if (wanted.isEmpty()) {
                fail(ImportCredentialsCancellationException("No supported credential types requested"))
                return@launch
            }
            val plan = withContext(Dispatchers.Default) {
                CxfCodec.export(
                    items = repository.items.value,
                    folders = repository.folders.value,
                    vaultId = crypto.activeVault.value?.id.orEmpty(),
                    vaultName = crypto.activeVault.value?.name ?: "Tessel Pass",
                    requestedTypes = wanted,
                    nowSeconds = System.currentTimeMillis() / 1000,
                )
            }
            if (plan.itemCount == 0) {
                fail(ImportCredentialsCancellationException("No matching credentials to export"))
                return@launch
            }
            runCatching {
                val result = Intent()
                withContext(Dispatchers.IO) {
                    IntentHandler.setImportCredentialsResponse(this@CredentialExportActivity, request.uri, result, ImportCredentialsResponse(plan.json))
                }
                setResult(Activity.RESULT_OK, result)
                finish()
            }.onFailure { fail(ImportCredentialsCancellationException(it.message)) }
        }
    }

    private fun isTrustedSelector(pkg: String?): Boolean {
        if (pkg != CredentialTransfer.SELECTOR_PACKAGE) return false
        val flags = runCatching { packageManager.getApplicationInfo(pkg, 0).flags }.getOrNull() ?: return false
        return (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
    }

    private fun fail(error: ImportCredentialsException) {
        val result = Intent()
        IntentHandler.setImportCredentialsException(result, error)
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    override fun onStart() {
        super.onStart()
        lockManager.onActivityStarted()
    }

    override fun onStop() {
        super.onStop()
        lockManager.onActivityStopped(isChangingConfigurations)
    }

    private fun describe(types: Set<String>): String = types.mapNotNull {
        when (it) {
            CxfCodec.BASIC_AUTH -> getString(R.string.transfer_kind_passwords)
            CxfCodec.TOTP -> getString(R.string.transfer_kind_otp)
            CxfCodec.NOTE -> getString(R.string.transfer_kind_notes)
            CxfCodec.WIFI -> getString(R.string.transfer_kind_wifi)
            CxfCodec.CREDIT_CARD -> getString(R.string.transfer_kind_cards)
            CxfCodec.SSH_KEY -> getString(R.string.transfer_kind_ssh_keys)
            CxfCodec.PASSKEY -> getString(R.string.transfer_kind_passkeys)
            CxfCodec.CUSTOM_FIELDS -> getString(R.string.transfer_kind_other_fields)
            else -> null
        }
    }.joinToString(getString(R.string.transfer_kind_separator)).ifEmpty { getString(R.string.transfer_kind_nothing) }
}
