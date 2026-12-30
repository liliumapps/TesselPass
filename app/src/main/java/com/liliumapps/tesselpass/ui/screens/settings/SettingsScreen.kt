package com.liliumapps.tesselpass.ui.screens.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.ImportExport
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material.icons.outlined.Info
import com.liliumapps.tesselpass.ui.design.ProBadge
import com.liliumapps.tesselpass.ui.design.ProUnlocksDialog
import com.liliumapps.tesselpass.ui.design.openProPlayStore
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import com.liliumapps.tesselpass.autofill.AutofillSettingsActivity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.BuildConfig
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.security.LockedSettingsPolicy
import com.liliumapps.tesselpass.domain.ThemeMode
import com.liliumapps.tesselpass.security.VaultStorage
import com.liliumapps.tesselpass.ui.labelRes
import com.liliumapps.tesselpass.ui.rememberUiToast
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.LiliumMark
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpBadge
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.screens.security.SecurityViewModel
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpSwitchRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.QpValueRow
import com.liliumapps.tesselpass.ui.design.SectionHeader
import com.liliumapps.tesselpass.ui.theme.ext
import java.util.Locale

private const val PLAY_DEVELOPER_ID = "6497481824038903914"
private const val PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=com.liliumapps.tesselpass"

/** Settings, grouped by what you're trying to do; ends with the Lilium Apps credit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onChangeMaster: () -> Unit,
    onFolders: () -> Unit,
    onTrash: () -> Unit,
    onImportExport: () -> Unit,
    onCredits: () -> Unit,
    onCheck: () -> Unit,
    onLockNow: () -> Unit,
    onTemplates: () -> Unit = {},
    onHowItWorks: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
    securityViewModel: SecurityViewModel = hiltViewModel(),
) {
    val report by securityViewModel.report.collectAsStateWithLifecycle()
    val autofillContext = LocalContext.current
    var autofillOn by remember { mutableStateOf(AutofillSettingsActivity.isEnabled(autofillContext)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { autofillOn = AutofillSettingsActivity.isEnabled(autofillContext) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val vault by viewModel.vault.collectAsStateWithLifecycle()
    val vaultCount by viewModel.vaultCount.collectAsStateWithLifecycle()
    val location by viewModel.location.collectAsStateWithLifecycle()
    val lastSyncedAt by viewModel.lastSyncedAt.collectAsStateWithLifecycle()
    val reloading by viewModel.reloading.collectAsStateWithLifecycle()
    val quickUnlockPinActive by viewModel.quickUnlockPinActive.collectAsStateWithLifecycle()
    val trashCount by viewModel.trashCount.collectAsStateWithLifecycle()
    val hasTrash by viewModel.hasTrash.collectAsStateWithLifecycle()
    val appLanguage by viewModel.appLanguage.collectAsStateWithLifecycle()
    val availableLanguages by viewModel.availableLanguages.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val context = LocalContext.current
    val uiToast = rememberUiToast()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var renaming by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var dbSettings by remember { mutableStateOf<com.liliumapps.tesselpass.data.kdbx.DatabaseSettingsSnapshot?>(null) }
    var showQuickUnlock by remember { mutableStateOf(false) }
    var showProUnlocks by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<Picker?>(null) }
    val relinkFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.relinkVault(uri, uiToast)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.moveVault(uri, uiToast)
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { QpTopBar(title = stringResource(R.string.settings_title), onBack = onBack, large = true, scrollBehavior = scroll) },
    ) { padding ->
        PageColumn(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            // ---- This vault ----
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.accentSoft).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_this_vault), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(vault?.name ?: stringResource(R.string.settings_vault_default_name), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.ext.textHigh)
                    Text(
                        when (val l = location) {
                            VaultStorage.Location.AppStorage -> stringResource(R.string.settings_vault_on_this_phone)
                            is VaultStorage.Location.Document -> l.name
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.ext.textMed,
                    )
                }
                TextButton(onClick = onLockNow) {
                    Icon(if (vaultCount > 1) Icons.Filled.SwapHoriz else Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(if (vaultCount > 1) R.string.settings_switch_vault else R.string.action_lock))
                }
            }

            QpGroup(Modifier.padding(top = 12.dp)) {
                item {
                    QpRow(
                        title = stringResource(R.string.settings_password_check),
                        subtitle = when {
                            report.total == 0 -> stringResource(R.string.settings_check_nothing_yet)
                            report.issueCount == 0 -> pluralStringResource(R.plurals.settings_check_all_good, report.total, report.total)
                            else -> pluralStringResource(R.plurals.settings_check_to_look_at, report.issueCount, report.issueCount)
                        },
                        leading = { LeadingIcon(Icons.Filled.Shield, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                        trailing = { if (report.total > 0) QpBadge(report.grade, if (report.issueCount == 0) BadgeTone.Accent else BadgeTone.Warn) },
                        showChevron = true,
                        onClick = onCheck,
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.settings_autofill),
                        subtitle = stringResource(if (autofillOn) R.string.settings_autofill_on else R.string.settings_autofill_off),
                        leading = { LeadingIcon(Icons.Filled.Password, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                        trailing = { if (!autofillOn) QpBadge(stringResource(R.string.action_off), BadgeTone.Warn) },
                        showChevron = true,
                        onClick = { context.startActivity(AutofillSettingsActivity.intent(context)) },
                    )
                }
            }

            val isPro by viewModel.isPro.collectAsStateWithLifecycle()
            val proAppIntent = remember(isPro) { com.liliumapps.tesselpass.data.repository.ProUnlocker.launchIntent(context) }
            ProSettingsGroup(
                isPro = isPro,
                canTogglePro = viewModel.canTogglePro,
                onTogglePro = viewModel::setDebugPro,
                onSeeWhatUnlocks = { showProUnlocks = true },
                onGetPro = { openProPlayStore(context, "settings_pro") },
                onOpenProApp = proAppIntent?.let { intent -> { runCatching { context.startActivity(intent) } } },
            )

            QpGroup(title = stringResource(R.string.settings_group_vault)) {
                item { QpValueRow(stringResource(R.string.settings_vault_name), vault?.name.orEmpty(), leading = { LeadingIcon(Icons.Filled.Edit) }) { renaming = true } }
                item {
                    VaultColorRow(
                        chosen = com.liliumapps.tesselpass.ui.theme.AccentPalette.fromKdbxColor(vault?.color),
                        isPro = isPro,
                        onPick = viewModel::setVaultColor,
                        enabled = vault?.readOnly != true,
                    )
                }
                item {
                    QpValueRow(
                        stringResource(R.string.settings_vault_file),
                        stringResource(if (location is VaultStorage.Location.AppStorage) R.string.settings_vault_file_phone else R.string.settings_vault_file_folder),
                        leading = { LeadingIcon(if (location is VaultStorage.Location.AppStorage) Icons.Filled.Lock else Icons.Filled.Folder) },
                    ) { moving = true }
                }
                if (location is VaultStorage.Location.Document) {
                    item {
                        val syncedLabel = lastSyncedAt?.let {
                            java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(it))
                        }
                        QpRow(
                            title = stringResource(R.string.settings_reload_file),
                            subtitle = if (syncedLabel != null) {
                                stringResource(R.string.settings_reload_file_checked, syncedLabel)
                            } else {
                                stringResource(R.string.settings_reload_file_subtitle)
                            },
                            leading = { LeadingIcon(Icons.Filled.Sync, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                            enabled = !reloading,
                            onClick = { viewModel.reloadVault(uiToast) },
                        )
                    }
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.settings_vault_read_only),
                        subtitle = stringResource(R.string.settings_vault_read_only_subtitle),
                        checked = vault?.readOnly == true,
                        leading = { LeadingIcon(Icons.Filled.Lock) },
                        onCheckedChange = viewModel::setReadOnly,
                    )
                }
                item {
                    val databaseChanges by viewModel.databaseChanges.collectAsStateWithLifecycle()
                    val currentDb = remember(vault, hasTrash, databaseChanges) { viewModel.databaseSettings() }
                    val summary = currentDb?.let {
                        val cipherName = if (it.cipher == com.liliumapps.tesselpass.data.kdbx.DatabaseCipher.CHACHA20) "ChaCha20" else "AES-256"
                        val kdfName = when (it.kdfKind) {
                            com.liliumapps.tesselpass.data.kdbx.DatabaseKdfKind.ARGON2ID -> "Argon2id"
                            com.liliumapps.tesselpass.data.kdbx.DatabaseKdfKind.ARGON2D -> "Argon2d"
                            com.liliumapps.tesselpass.data.kdbx.DatabaseKdfKind.AES_KDF -> "AES-KDF"
                        }
                        "${it.formatVersion} · $cipherName · $kdfName"
                    } ?: stringResource(R.string.db_settings_subtitle)
                    QpRow(
                        title = stringResource(R.string.db_settings_title),
                        subtitle = summary,
                        leading = { LeadingIcon(Icons.Filled.Tune) },
                        showChevron = true,
                        onClick = { dbSettings = viewModel.databaseSettings() },
                    )
                }
                item { QpRow(stringResource(R.string.settings_import_export), subtitle = stringResource(R.string.settings_import_export_subtitle), leading = { LeadingIcon(Icons.Filled.ImportExport) }, showChevron = true, onClick = onImportExport) }
            }

            // ---- Vault security: the parts of the vault's key, and fingerprint unlock ----
            VaultSecurityGroup(viewModel, onChangeMaster = onChangeMaster)

            QpGroup(title = stringResource(R.string.settings_group_organise)) {
                item { QpRow(stringResource(R.string.settings_folders), leading = { LeadingIcon(Icons.Filled.FolderCopy) }, showChevron = true, onClick = onFolders) }
                item { TemplatesRow(isPro = isPro, onClick = onTemplates) }
                // A vault with its recycle bin off (set in KeePassXC) has no trash; deleting is for good.
                if (hasTrash) item {
                    QpValueRow(stringResource(R.string.settings_trash), if (trashCount == 0) stringResource(R.string.settings_trash_empty) else "$trashCount", leading = { LeadingIcon(Icons.Filled.Delete) }, onClick = onTrash)
                }
            }

            // ---- Unlock & privacy ----
            QpGroup(title = stringResource(R.string.settings_group_unlock_privacy)) {
                item {
                    val quickValue = when (settings.quickUnlockMode) {
                        com.liliumapps.tesselpass.domain.QuickUnlockMode.OFF -> stringResource(R.string.action_off)
                        com.liliumapps.tesselpass.domain.QuickUnlockMode.LAST_CHARS -> stringResource(R.string.settings_quick_unlock_last_chars, settings.quickUnlockLength)
                        com.liliumapps.tesselpass.domain.QuickUnlockMode.PIN -> stringResource(
                            if (quickUnlockPinActive) R.string.settings_quick_unlock_pin_active else R.string.settings_quick_unlock_pin,
                        )
                    }
                    QpValueRow(
                        title = stringResource(R.string.settings_quick_unlock),
                        value = quickValue,
                        leading = { LeadingIcon(Icons.Filled.Password) },
                    ) { showQuickUnlock = true }
                }
                item { QpValueRow(stringResource(Picker.AutoLock.title), Picker.AutoLock.label(settings.autoLockSeconds), leading = { LeadingIcon(Icons.Filled.Timer) }) { picker = Picker.AutoLock } }
                item {
                    QpSwitchRow(stringResource(R.string.settings_lock_on_screen_off), settings.lockOnScreenOff, viewModel::setLockOnScreenOff, leading = { LeadingIcon(Icons.Filled.ScreenLockPortrait) })
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.settings_close_on_lock),
                        subtitle = stringResource(R.string.settings_close_on_lock_subtitle),
                        checked = settings.closeOnLock,
                        onCheckedChange = viewModel::setCloseOnLock,
                        leading = { LeadingIcon(Icons.AutoMirrored.Filled.ExitToApp) },
                    )
                }
                item { QpValueRow(stringResource(Picker.Clipboard.title), Picker.Clipboard.label(settings.clipboardClearSeconds), leading = { LeadingIcon(Icons.Filled.ContentPaste) }) { picker = Picker.Clipboard } }
                item { QpValueRow(stringResource(Picker.Erase.title), Picker.Erase.label(settings.eraseAfterFailedAttempts), leading = { LeadingIcon(Icons.Filled.DeleteForever) }) { picker = Picker.Erase } }
                item {
                    QpSwitchRow(
                        stringResource(R.string.settings_block_screenshots),
                        settings.screenshotBlocking,
                        viewModel::setScreenshotBlocking,
                        subtitle = stringResource(R.string.settings_block_screenshots_subtitle),
                        leading = { LeadingIcon(Icons.Filled.Screenshot) },
                    )
                }
            }

            // ---- Appearance ----
            SectionHeader(stringResource(R.string.settings_appearance))
            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = settings.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                        ) { Text(stringResource(mode.labelRes())) }
                    }
                }
                AccentPicker(chosen = settings.chosenAccent, isPro = isPro, onPick = viewModel::setAccent)
            }
            Spacer(Modifier.height(10.dp))
            val dark = MaterialTheme.ext.isDark
            QpGroup {
                item {
                    LanguageRow(selected = appLanguage, available = availableLanguages) { tag ->
                        viewModel.setAppLanguage(tag)
                        // Android 13 and later recreate Tessel Pass's screens by themselves.
                        if (viewModel.languageNeedsRecreate) activity?.recreate()
                    }
                }
                if (dark) {
                    item {
                        QpSwitchRow(
                            stringResource(R.string.settings_pure_black),
                            settings.amoled,
                            viewModel::setAmoled,
                            subtitle = stringResource(R.string.settings_pure_black_subtitle),
                        )
                    }
                }
                item {
                    SideFolderRailRow(
                        enabled = settings.sideFolderRail,
                        isPro = isPro,
                        onToggle = viewModel::setSideFolderRail,
                    )
                }
            }

            QpGroup(title = stringResource(R.string.settings_group_backup)) {
                item { AutomaticBackupsRow() }
                item {
                    QpRow(
                        stringResource(R.string.settings_android_backup),
                        subtitle = stringResource(R.string.settings_android_backup_subtitle),
                        leading = { LeadingIcon(Icons.Filled.Backup) },
                        showChevron = true,
                        onClick = { openBackupSettings(context) },
                    )
                }
            }

            QpGroup(Modifier.padding(top = 18.dp)) {
                item {
                    QpRow(
                        stringResource(R.string.how_it_works),
                        subtitle = stringResource(R.string.how_it_works_subtitle),
                        leading = { LeadingIcon(Icons.AutoMirrored.Outlined.HelpOutline) },
                        showChevron = true,
                        onClick = onHowItWorks,
                    )
                }
            }

            // ---- Made by ----
            SectionHeader(stringResource(R.string.settings_made_by))
            QpGroup {
                item {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        LiliumMark(ink = MaterialTheme.ext.textHigh, gap = MaterialTheme.ext.card, size = 44.dp)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("Lilium Apps", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.ext.textHigh) // l10n-ok: publisher name
                            Text(stringResource(R.string.settings_lilium_tagline), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed)
                        }
                    }
                }
                item { LinkRow(stringResource(R.string.settings_more_apps), stringResource(R.string.settings_more_apps_subtitle), stringResource(R.string.settings_more_apps_action)) { openDeveloperPage(context) } }
                item { LinkRow(stringResource(R.string.settings_website), "liliumapps.com", stringResource(R.string.settings_website_action)) { open(context, utmTagged("https://liliumapps.com", "settings_website")) } }
                item { LinkRow(stringResource(R.string.settings_contact), "liliumappshq@gmail.com", stringResource(R.string.settings_contact_action)) { open(context, "mailto:liliumappshq@gmail.com") } }
                item { ShareAppRow { shareApp(context, it) } }
            }

            QpGroup(Modifier.padding(top = 18.dp)) {
                item {
                    QpRow(
                        stringResource(R.string.settings_remove_vault),
                        subtitle = stringResource(if (location is VaultStorage.Location.AppStorage) R.string.settings_remove_vault_phone_subtitle else R.string.settings_remove_vault_folder_subtitle),
                        titleColor = MaterialTheme.ext.danger,
                        leading = { LeadingIcon(Icons.Filled.DeleteForever, tint = MaterialTheme.ext.danger, background = MaterialTheme.ext.dangerSoft) },
                        onClick = { removing = true },
                    )
                }
            }
            TextButton(onClick = onCredits, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp)) {
                Text(stringResource(R.string.settings_version_credits, BuildConfig.VERSION_NAME), color = MaterialTheme.ext.textLow)
            }
        }
    }

    if (renaming) {
        var name by remember { mutableStateOf(vault?.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.settings_rename_vault)) },
            text = { QpTextField(value = name, onValueChange = { name = it }, label = stringResource(R.string.settings_vault_name)) },
            confirmButton = { TextButton(onClick = { viewModel.renameVault(name); renaming = false }, enabled = name.isNotBlank()) { Text(stringResource(R.string.action_save)) } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (moving) {
        val onPhone = location is VaultStorage.Location.AppStorage
        AlertDialog(
            onDismissRequest = { moving = false },
            title = { Text(stringResource(R.string.settings_move_title)) },
            text = {
                Column {
                    Text(stringResource(if (onPhone) R.string.settings_move_phone_text else R.string.settings_move_folder_text))
                    // Storage apps drop granted links now and then: point the vault at its file again.
                    if (!onPhone) {
                        TextButton(onClick = { moving = false; relinkFile.launch(arrayOf("*/*")) }, modifier = Modifier.padding(top = 8.dp)) {
                            Text(stringResource(R.string.settings_move_relink))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { moving = false; pickFolder.launch(null) }) { Text(stringResource(if (onPhone) R.string.settings_move_choose_folder else R.string.settings_move_another_folder)) }
            },
            dismissButton = {
                Row {
                    if (!onPhone) TextButton(onClick = { moving = false; viewModel.moveVault(null, uiToast) }) { Text(stringResource(R.string.settings_move_onto_phone)) }
                    TextButton(onClick = { moving = false }) { Text(stringResource(R.string.action_cancel)) }
                }
            },
        )
    }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text(vault?.name?.let { stringResource(R.string.settings_remove_vault_title, it) } ?: stringResource(R.string.settings_remove_this_vault_title)) },
            text = {
                Text(
                    stringResource(
                        if (location is VaultStorage.Location.AppStorage) R.string.settings_remove_vault_phone_text else R.string.settings_remove_vault_folder_text,
                    ),
                )
            },
            confirmButton = { TextButton(onClick = { removing = false; viewModel.removeVault() }) { Text(stringResource(R.string.action_remove), color = MaterialTheme.ext.danger) } },
            dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (showProUnlocks) {
        val isPro by viewModel.isPro.collectAsStateWithLifecycle()
        ProUnlocksDialog(isPro = isPro, onDismiss = { showProUnlocks = false })
    }
    if (showQuickUnlock) {
        QuickUnlockSheet(
            mode = settings.quickUnlockMode,
            lastCharsLength = settings.quickUnlockLength,
            pinSessionActive = quickUnlockPinActive,
            onSelectMode = viewModel::setQuickUnlockMode,
            onSelectLength = viewModel::setQuickUnlockLength,
            onActivatePin = { pin -> viewModel.activateQuickUnlockPin(pin, uiToast) },
            onDismiss = { showQuickUnlock = false },
        )
    }
    dbSettings?.let { initial ->
        DatabaseSettingsSheet(
            initial = initial,
            usesYubiKey = vault?.usesYubiKey == true,
            readOnly = vault?.readOnly == true,
            onSave = { updated ->
                dbSettings = null
                viewModel.saveDatabaseSettings(updated, uiToast)
            },
            onDismiss = { dbSettings = null },
        )
    }
    picker?.let { current ->
        ChoiceSheet(
            picker = current,
            selected = when (current) {
                Picker.AutoLock -> settings.autoLockSeconds
                Picker.Clipboard -> settings.clipboardClearSeconds
                Picker.Erase -> settings.eraseAfterFailedAttempts
            },
            onSelect = { value ->
                when (current) {
                    Picker.AutoLock -> viewModel.setAutoLock(value)
                    Picker.Clipboard -> viewModel.setClipboardClear(value)
                    Picker.Erase -> viewModel.setEraseAfterFailedAttempts(value)
                }
                picker = null
            },
            onDismiss = { picker = null },
        )
    }
}

/** A setting chosen from a list: its title, its values, and whether it explains erasing first. */
private enum class Picker(@param:StringRes val title: Int, val options: List<Int>, val explainsErase: Boolean = false) {
    AutoLock(R.string.settings_lock_after, listOf(0, 15, 30, 60, 300, 900)),
    Clipboard(R.string.settings_clear_clipboard_after, listOf(15, 30, 60, 120, 0)),
    Erase(R.string.settings_erase_after_attempts, listOf(0, 5, 10, 20), explainsErase = true),
    ;

    /** How [value] is shown: a duration in seconds, or a number of attempts for [Erase]. */
    @Composable
    fun label(value: Int): String =
        when (this) {
            AutoLock -> if (value <= 0) stringResource(R.string.settings_lock_immediately) else durationLabel(value)
            Clipboard -> if (value <= 0) stringResource(R.string.action_never) else durationLabel(value)
            Erase -> if (value <= 0) stringResource(R.string.action_off) else pluralStringResource(R.plurals.settings_erase_after_count, value, value)
        }
}

@Composable
private fun durationLabel(seconds: Int): String =
    if (seconds < 60) {
        pluralStringResource(R.plurals.settings_duration_seconds, seconds, seconds)
    } else {
        pluralStringResource(R.plurals.settings_duration_minutes, seconds / 60, seconds / 60)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceSheet(picker: Picker, selected: Int, onSelect: (Int) -> Unit, onDismiss: () -> Unit, options: List<Int> = picker.options) {
    QpModalSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(picker.title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
            if (picker.explainsErase) {
                Text(
                    stringResource(R.string.settings_erase_explainer),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.ext.textMed,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            QpGroup {
                options.forEach { value ->
                    item {
                        QpRow(
                            title = picker.label(value),
                            trailing = { if (value == selected) Icon(Icons.Filled.CheckCircle, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.primary) },
                            onClick = { onSelect(value) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkRow(title: String, subtitle: String, action: String, onClick: () -> Unit) {
    QpRow(
        title = title,
        subtitle = subtitle,
        trailing = { Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) },
        onClick = onClick,
    )
}

/** "Share Tessel Pass": the Share icon and label at the end, like the link rows' actions. */
@Composable
private fun ShareAppRow(onShare: (String) -> Unit) {
    val title = stringResource(R.string.settings_share)
    QpRow(
        title = title,
        subtitle = stringResource(R.string.settings_share_subtitle),
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Share, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_share), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        },
        onClick = { onShare(title) },
    )
}

/** Opens the share sheet with a short note and Tessel Pass's Play Store link (the release package, in every build). */
private fun shareApp(context: Context, chooserTitle: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, context.getString(R.string.settings_share_message, utmTagged(PLAY_STORE_URL, "share")))
    }
    runCatching { context.startActivity(Intent.createChooser(send, chooserTitle)) }
}

private fun open(context: Context, uri: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()))
    } catch (_: ActivityNotFoundException) {
    }
}

private fun openDeveloperPage(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, utmTagged("market://dev?id=$PLAY_DEVELOPER_ID", "settings_more_apps").toUri()))
    } catch (_: ActivityNotFoundException) {
        open(context, utmTagged("https://play.google.com/store/apps/dev?id=$PLAY_DEVELOPER_ID", "settings_more_apps"))
    }
}

private fun openBackupSettings(context: Context) {
    val backup = Intent("android.settings.BACKUP_SETTINGS")
    val intent = if (backup.resolveActivity(context.packageManager) != null) backup else Intent(Settings.ACTION_PRIVACY_SETTINGS)
    runCatching { context.startActivity(intent) }
}

/**
 * Settings > Language: the system's language, or one of Tessel Pass's, each
 * written in itself (Deutsch, Español, …) with its name in the current
 * language under it.
 */
@Composable
private fun LanguageRow(
    selected: String?,
    available: List<String>,
    onSelect: (String?) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val current = LocalConfiguration.current.locales[0]
    val systemLabel = stringResource(R.string.settings_language_system)
    QpValueRow(
        stringResource(R.string.settings_language),
        selected?.let { languageName(it, inItself = true) } ?: systemLabel,
        leading = { LeadingIcon(Icons.Filled.Translate) },
    ) { open = true }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.settings_language)) },
        text = {
            LazyColumn {
                item(key = "system") {
                    LanguageOption(title = systemLabel, subtitle = null, selected = selected == null) {
                        open = false
                        if (selected != null) onSelect(null)
                    }
                }
                items(available, key = { it }) { tag ->
                    val name = languageName(tag, inItself = true)
                    LanguageOption(
                        title = name,
                        subtitle = languageName(tag, inItself = false, current = current).takeIf { it != name },
                        selected = selected == tag,
                    ) {
                        open = false
                        if (selected != tag) onSelect(tag)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
private fun ProSettingsGroup(
    isPro: Boolean,
    canTogglePro: Boolean,
    onTogglePro: (Boolean) -> Unit,
    onSeeWhatUnlocks: () -> Unit,
    onGetPro: () -> Unit,
    onOpenProApp: (() -> Unit)? = null,
) {
    QpGroup(title = stringResource(R.string.pro_name)) {
        item {
            val rowAction = if (!isPro) onGetPro else onOpenProApp
            QpRow(
                title = stringResource(R.string.pro_name),
                subtitle = stringResource(if (isPro) R.string.pro_status_pro else R.string.pro_status_free),
                leading = { LeadingIcon(Icons.Filled.WorkspacePremium, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                trailing = { if (isPro) ProBadge() },
                showChevron = rowAction != null,
                onClick = rowAction,
            )
        }
        item {
            QpRow(
                title = stringResource(R.string.pro_see_what_unlocks),
                subtitle = stringResource(R.string.pro_see_what_unlocks_subtitle),
                leading = { LeadingIcon(Icons.Outlined.Info) },
                showChevron = true,
                onClick = onSeeWhatUnlocks,
            )
        }
        if (canTogglePro) {
            item {
                QpSwitchRow(
                    title = stringResource(R.string.pro_debug_switch),
                    subtitle = stringResource(R.string.pro_debug_switch_subtitle),
                    checked = isPro,
                    onCheckedChange = onTogglePro,
                )
            }
        }
    }
}

/**
 * Minimal settings accessible from the opening/unlock screen without unlocking a vault.
 * Contains only app-wide preferences, Pro info, help, contact/about, and credits.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MinimalSettingsScreen(
    onBack: () -> Unit,
    onCredits: () -> Unit,
    onHowItWorks: () -> Unit,
    viewModel: AppSettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var autofillOn by remember { mutableStateOf(AutofillSettingsActivity.isEnabled(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { autofillOn = AutofillSettingsActivity.isEnabled(context) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val restricted by viewModel.restricted.collectAsStateWithLifecycle()
    val isPro by viewModel.isPro.collectAsStateWithLifecycle()
    val appLanguage by viewModel.appLanguage.collectAsStateWithLifecycle()
    val availableLanguages by viewModel.availableLanguages.collectAsStateWithLifecycle()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var showProUnlocks by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<Picker?>(null) }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { QpTopBar(title = stringResource(R.string.settings_title), onBack = onBack, large = true, scrollBehavior = scroll) },
    ) { padding ->
        PageColumn(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            QpGroup(Modifier.padding(top = 4.dp)) {
                item {
                    QpRow(
                        title = stringResource(R.string.settings_autofill),
                        subtitle = stringResource(if (autofillOn) R.string.settings_autofill_on else R.string.settings_autofill_off),
                        leading = { LeadingIcon(Icons.Filled.Password, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                        trailing = { if (!autofillOn) QpBadge(stringResource(R.string.action_off), BadgeTone.Warn) },
                        showChevron = true,
                        onClick = { context.startActivity(AutofillSettingsActivity.intent(context)) },
                    )
                }
            }

            val proAppIntent = remember(isPro) { com.liliumapps.tesselpass.data.repository.ProUnlocker.launchIntent(context) }
            ProSettingsGroup(
                isPro = isPro,
                canTogglePro = viewModel.canTogglePro,
                onTogglePro = viewModel::setDebugPro,
                onSeeWhatUnlocks = { showProUnlocks = true },
                onGetPro = { openProPlayStore(context, "settings_pro") },
                onOpenProApp = proAppIntent?.let { intent -> { runCatching { context.startActivity(intent) } } },
            )

            // ---- Unlock & privacy ----
            QpGroup(
                title = stringResource(R.string.settings_group_unlock_privacy),
                footer = if (restricted) stringResource(R.string.settings_locked_stricter_only) else null,
            ) {
                item { QpValueRow(stringResource(Picker.AutoLock.title), Picker.AutoLock.label(settings.autoLockSeconds), leading = { LeadingIcon(Icons.Filled.Timer) }) { picker = Picker.AutoLock } }
                item {
                    QpSwitchRow(
                        stringResource(R.string.settings_lock_on_screen_off),
                        settings.lockOnScreenOff,
                        viewModel::setLockOnScreenOff,
                        leading = { LeadingIcon(Icons.Filled.ScreenLockPortrait) },
                        enabled = !(restricted && settings.lockOnScreenOff),
                    )
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.settings_close_on_lock),
                        subtitle = stringResource(R.string.settings_close_on_lock_subtitle),
                        checked = settings.closeOnLock,
                        onCheckedChange = viewModel::setCloseOnLock,
                        leading = { LeadingIcon(Icons.AutoMirrored.Filled.ExitToApp) },
                        enabled = !(restricted && settings.closeOnLock),
                    )
                }
                item { QpValueRow(stringResource(Picker.Clipboard.title), Picker.Clipboard.label(settings.clipboardClearSeconds), leading = { LeadingIcon(Icons.Filled.ContentPaste) }) { picker = Picker.Clipboard } }
                item { QpValueRow(stringResource(Picker.Erase.title), Picker.Erase.label(settings.eraseAfterFailedAttempts), leading = { LeadingIcon(Icons.Filled.DeleteForever) }, enabled = !restricted) { picker = Picker.Erase } }
                item {
                    QpSwitchRow(
                        stringResource(R.string.settings_block_screenshots),
                        settings.screenshotBlocking,
                        viewModel::setScreenshotBlocking,
                        subtitle = stringResource(R.string.settings_block_screenshots_subtitle),
                        leading = { LeadingIcon(Icons.Filled.Screenshot) },
                        enabled = !(restricted && settings.screenshotBlocking),
                    )
                }
            }

            // ---- Appearance ----
            SectionHeader(stringResource(R.string.settings_appearance))
            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = settings.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                        ) { Text(stringResource(mode.labelRes())) }
                    }
                }
                AccentPicker(chosen = settings.chosenAccent, isPro = isPro, onPick = viewModel::setAccent)
            }
            Spacer(Modifier.height(10.dp))
            val dark = MaterialTheme.ext.isDark
            QpGroup {
                item {
                    LanguageRow(selected = appLanguage, available = availableLanguages) { tag ->
                        viewModel.setAppLanguage(tag)
                        if (viewModel.languageNeedsRecreate) activity?.recreate()
                    }
                }
                if (dark) {
                    item {
                        QpSwitchRow(
                            stringResource(R.string.settings_pure_black),
                            settings.amoled,
                            viewModel::setAmoled,
                            subtitle = stringResource(R.string.settings_pure_black_subtitle),
                        )
                    }
                }
                item {
                    SideFolderRailRow(
                        enabled = settings.sideFolderRail,
                        isPro = isPro,
                        onToggle = viewModel::setSideFolderRail,
                    )
                }
            }

            QpGroup(title = stringResource(R.string.settings_group_backup)) {
                item {
                    QpRow(
                        stringResource(R.string.settings_android_backup),
                        subtitle = stringResource(R.string.settings_android_backup_subtitle),
                        leading = { LeadingIcon(Icons.Filled.Backup) },
                        showChevron = true,
                        onClick = { openBackupSettings(context) },
                    )
                }
            }

            QpGroup(Modifier.padding(top = 18.dp)) {
                item {
                    QpRow(
                        stringResource(R.string.how_it_works),
                        subtitle = stringResource(R.string.how_it_works_subtitle),
                        leading = { LeadingIcon(Icons.AutoMirrored.Outlined.HelpOutline) },
                        showChevron = true,
                        onClick = onHowItWorks,
                    )
                }
            }

            // ---- Made by ----
            SectionHeader(stringResource(R.string.settings_made_by))
            QpGroup {
                item {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        LiliumMark(ink = MaterialTheme.ext.textHigh, gap = MaterialTheme.ext.card, size = 44.dp)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("Lilium Apps", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.ext.textHigh) // l10n-ok: publisher name
                            Text(stringResource(R.string.settings_lilium_tagline), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed)
                        }
                    }
                }
                item { LinkRow(stringResource(R.string.settings_more_apps), stringResource(R.string.settings_more_apps_subtitle), stringResource(R.string.settings_more_apps_action)) { openDeveloperPage(context) } }
                item { LinkRow(stringResource(R.string.settings_website), "liliumapps.com", stringResource(R.string.settings_website_action)) { open(context, utmTagged("https://liliumapps.com", "settings_website")) } }
                item { LinkRow(stringResource(R.string.settings_contact), "liliumappshq@gmail.com", stringResource(R.string.settings_contact_action)) { open(context, "mailto:liliumappshq@gmail.com") } }
                item { ShareAppRow { shareApp(context, it) } }
            }

            TextButton(onClick = onCredits, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp)) {
                Text(stringResource(R.string.settings_version_credits, BuildConfig.VERSION_NAME), color = MaterialTheme.ext.textLow)
            }
        }
    }

    if (showProUnlocks) {
        ProUnlocksDialog(isPro = isPro, onDismiss = { showProUnlocks = false })
    }
    picker?.let { current ->
        val selected = when (current) {
            Picker.AutoLock -> settings.autoLockSeconds
            Picker.Clipboard -> settings.clipboardClearSeconds
            Picker.Erase -> settings.eraseAfterFailedAttempts
        }
        ChoiceSheet(
            picker = current,
            selected = selected,
            // Once a vault exists, offer only the current value and stricter ones.
            options = if (!restricted) current.options else current.options.filter { value ->
                value == selected || when (current) {
                    Picker.AutoLock -> LockedSettingsPolicy.allowsAutoLock(selected, value)
                    Picker.Clipboard -> LockedSettingsPolicy.allowsClipboardClear(selected, value)
                    Picker.Erase -> false
                }
            },
            onSelect = { value ->
                when (current) {
                    Picker.AutoLock -> viewModel.setAutoLock(value)
                    Picker.Clipboard -> viewModel.setClipboardClear(value)
                    Picker.Erase -> viewModel.setEraseAfterFailedAttempts(value)
                }
                picker = null
            },
            onDismiss = { picker = null },
        )
    }
}

@Composable
private fun LanguageOption(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.ext.textHigh)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textMed) }
        }
    }
}

/** A language's name, in itself ("Deutsch") or in [current] ("German"), with its first letter capitalised. */
private fun languageName(
    tag: String,
    inItself: Boolean,
    current: Locale = Locale.getDefault(),
): String {
    val locale = Locale.forLanguageTag(tag)
    val shownIn = if (inItself) locale else current
    // A region only where it tells two apart (Português (Brasil)); English stays "English".
    val name = if (locale.country.isNotEmpty() && locale.language != "en") locale.getDisplayName(shownIn) else locale.getDisplayLanguage(shownIn)
    return name.replaceFirstChar { if (it.isLowerCase()) it.titlecase(shownIn) else it.toString() }
}
