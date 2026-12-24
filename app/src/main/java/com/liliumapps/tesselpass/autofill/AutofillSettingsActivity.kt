package com.liliumapps.tesselpass.autofill

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.view.autofill.AutofillManager
import com.liliumapps.tesselpass.BuildConfig
import com.liliumapps.tesselpass.security.LockManager
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.domain.AppSettings
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpSwitchRow
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.theme.TesselPassTheme
import com.liliumapps.tesselpass.ui.theme.ext
import com.liliumapps.tesselpass.util.OverlayGuard
import javax.inject.Inject

@HiltViewModel
class AutofillSettingsViewModel @Inject constructor(private val repository: SettingsRepository) : ViewModel() {
    val settings: StateFlow<AppSettings> = repository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    fun setOfferSave(v: Boolean) = viewModelScope.launch { repository.setAutofillOfferSave(v) }
    fun setInline(v: Boolean) = viewModelScope.launch { repository.setAutofillInline(v) }
    fun setOtp(v: Boolean) = viewModelScope.launch { repository.setAutofillOtp(v) }
    fun setCopyOtp(v: Boolean) = viewModelScope.launch { repository.setAutofillCopyOtp(v) }
    fun setWebViews(v: Boolean) = viewModelScope.launch { repository.setAutofillWebViews(v) }
    fun setCards(v: Boolean) = viewModelScope.launch { repository.setAutofillCards(v) }
    fun unblock(target: String) = viewModelScope.launch { repository.unblockAutofill(target) }
}

/**
 * Autofill settings: whether Tessel Pass is the device's autofill service, what it offers, and the
 * apps and sites it stays out of. Android's own autofill settings link here. Nothing here is
 * secret, so it opens without unlocking.
 */
@AndroidEntryPoint
class AutofillSettingsActivity : FragmentActivity() {

    @Inject lateinit var lockManager: LockManager

    private val viewModel: AutofillSettingsViewModel by viewModels()

    // Before Android 13, the language chosen in Settings (Android applies it itself on 13 and later).
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.liliumapps.tesselpass.data.AppLanguages.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OverlayGuard.hideOverlays(this)
        if (!BuildConfig.DEBUG) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val dark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            TesselPassTheme(darkTheme = dark, accent = settings.accent, amoled = settings.amoled) {
                AutofillSettingsScreen(settings, viewModel, onBack = ::finish)
            }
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

    companion object {
        fun intent(context: Context) = Intent(context, AutofillSettingsActivity::class.java)

        fun isEnabled(context: Context): Boolean =
            context.getSystemService(AutofillManager::class.java)?.hasEnabledAutofillServices() == true

        /** Android's picker for the autofill service, with Tessel Pass suggested. */
        fun enableIntent(context: Context): Intent =
            Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${context.packageName}"))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutofillSettingsScreen(settings: AppSettings, viewModel: AutofillSettingsViewModel, onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var enabled by remember { mutableStateOf(AutofillSettingsActivity.isEnabled(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { enabled = AutofillSettingsActivity.isEnabled(context) }

    Scaffold(
        containerColor = MaterialTheme.ext.appBackground,
        topBar = { QpTopBar(title = stringResource(R.string.autofill_settings_title), onBack = onBack) },
    ) { padding ->
        PageColumn(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            if (enabled) {
                InfoNote(stringResource(R.string.autofill_settings_enabled), icon = Icons.Filled.CheckCircle, tone = BadgeTone.Accent)
            } else {
                InfoNote(stringResource(R.string.autofill_settings_disabled), icon = Icons.Filled.Info, tone = BadgeTone.Warn)
                Spacer(Modifier.height(12.dp))
                PrimaryButton(text = stringResource(R.string.autofill_settings_enable), onClick = {
                    runCatching { context.startActivity(AutofillSettingsActivity.enableIntent(context)) }
                })
            }

            QpGroup(title = stringResource(R.string.autofill_settings_offer), modifier = Modifier.padding(top = 8.dp)) {
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.autofill_settings_offer_save),
                        subtitle = stringResource(R.string.autofill_settings_offer_save_summary),
                        checked = settings.autofillOfferSave,
                        onCheckedChange = { viewModel.setOfferSave(it) },
                    )
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.autofill_settings_inline),
                        subtitle = stringResource(R.string.autofill_settings_inline_summary),
                        checked = settings.autofillInline,
                        onCheckedChange = { viewModel.setInline(it) },
                    )
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.autofill_settings_otp),
                        subtitle = stringResource(R.string.autofill_settings_otp_summary),
                        checked = settings.autofillOtp,
                        onCheckedChange = { viewModel.setOtp(it) },
                    )
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.autofill_settings_copy_otp),
                        subtitle = stringResource(R.string.autofill_settings_copy_otp_summary),
                        checked = settings.autofillCopyOtp,
                        onCheckedChange = { viewModel.setCopyOtp(it) },
                    )
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.autofill_settings_webviews),
                        subtitle = stringResource(R.string.autofill_settings_webviews_summary),
                        checked = settings.autofillWebViews,
                        onCheckedChange = { viewModel.setWebViews(it) },
                    )
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.autofill_settings_cards),
                        subtitle = stringResource(R.string.autofill_settings_cards_summary),
                        checked = settings.autofillCards,
                        onCheckedChange = { viewModel.setCards(it) },
                    )
                }
            }

            QpGroup(title = stringResource(R.string.autofill_settings_blocked), footer = stringResource(R.string.autofill_settings_blocked_footer)) {
                if (settings.autofillBlocked.isEmpty()) {
                    item { QpRow(title = stringResource(R.string.autofill_settings_nothing_blocked), leading = { LeadingIcon(Icons.Filled.Block) }) }
                }
                settings.autofillBlocked.sorted().forEach { target ->
                    item {
                        QpRow(
                            title = target,
                            leading = { LeadingIcon(Icons.Filled.Block) },
                            trailing = {
                                IconButton(onClick = { viewModel.unblock(target) }) {
                                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.autofill_settings_unblock, target), tint = MaterialTheme.ext.textMed)
                                }
                            },
                        )
                    }
                }
            }

            QpGroup(title = stringResource(R.string.autofill_settings_matching)) {
                item {
                    QpRow(
                        title = stringResource(R.string.autofill_settings_matching_websites),
                        subtitle = stringResource(R.string.autofill_settings_matching_websites_summary),
                        leading = { LeadingIcon(Icons.Filled.Key) },
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.autofill_settings_matching_apps),
                        subtitle = stringResource(R.string.autofill_settings_matching_apps_summary),
                        leading = { LeadingIcon(Icons.Filled.Key) },
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
