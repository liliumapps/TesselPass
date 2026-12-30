package com.liliumapps.tesselpass.ui.screens.backup

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import com.liliumapps.tesselpass.ui.design.QpSwitchRow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.security.PasswordPolicy
import com.liliumapps.tesselpass.security.PasswordStrength
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.security.BiometricAuth
import com.liliumapps.tesselpass.security.PersonCheck
import com.liliumapps.tesselpass.ui.screens.settings.PersonCheckFields
import androidx.fragment.app.FragmentActivity
import com.liliumapps.tesselpass.ui.rememberUiToast
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.KeyFileRow
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.StrengthLine
import com.liliumapps.tesselpass.ui.design.fileLabel
import com.liliumapps.tesselpass.ui.design.YubiKeyListener
import com.liliumapps.tesselpass.ui.design.YubiKeyPrompt
import com.liliumapps.tesselpass.ui.design.YubiKeySlotChoice
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import androidx.compose.material.icons.filled.Usb
import com.liliumapps.tesselpass.ui.theme.ext

/** Export the vault as a .kdbx, or merge one in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportExportScreen(onBack: () -> Unit, viewModel: ImportExportViewModel = hiltViewModel()) {
    val otpImport: AuthenticatorImportViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val exportEnabled by viewModel.exportEnabled.collectAsStateWithLifecycle()
    val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val toast = rememberUiToast()
    var exporting by rememberSaveable { mutableStateOf(false) }
    val plainExport by viewModel.plainExport.collectAsStateWithLifecycle()
    var showGuide by rememberSaveable { mutableStateOf(false) }
    var importing by rememberSaveable { mutableStateOf<Uri?>(null) }
    LaunchedEffect(state.message, state.error) {
        (state.message ?: state.error)?.let { toast(it); viewModel.clearMessage() }
    }
    val pickImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) importing = it }
    val pickFileImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFile(uri, fileLabel(context, uri))
    }
    val createExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        exporting = false
        viewModel.completePreparedExport(uri)
    }
    val createCxfExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.exportCxfFile(uri) else viewModel.cancelPlainExport()
    }
    LaunchedEffect(plainExport?.passed) {
        if (plainExport?.passed == true) createCxfExport.launch("Tessel Pass-cxf-${System.currentTimeMillis() / 1000}.json")
    }
    val createEmergencySheet = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null) viewModel.exportEmergencySheet(uri)
    }
    val keyWanted by viewModel.keyWanted.collectAsStateWithLifecycle()
    val keyState by viewModel.yubiKey.state.collectAsStateWithLifecycle()
    YubiKeyListener(viewModel.yubiKey, enabled = keyWanted)

    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = { QpTopBar(title = stringResource(R.string.settings_import_export), onBack = onBack) }) { padding ->
        PageColumn(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            if (keyWanted) {
                val waiting = keyState is YubiKeySession.State.Waiting || keyState is YubiKeySession.State.Touch
                YubiKeyPrompt(keyState, active = waiting, onCancel = viewModel::cancelImport)
            }
            InfoNote(stringResource(R.string.backup_note))
            QpGroup(title = stringResource(R.string.action_export)) {
                item {
                    QpRow(
                        title = stringResource(R.string.backup_export_kdbx),
                        subtitle = stringResource(R.string.backup_export_kdbx_subtitle),
                        leading = { LeadingIcon(Icons.Filled.FileDownload, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                        enabled = !state.busy,
                        showChevron = true,
                        onClick = { exporting = true },
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.backup_export_cxf),
                        subtitle = stringResource(R.string.backup_export_cxf_subtitle),
                        leading = { LeadingIcon(Icons.Filled.FileDownload) },
                        enabled = !state.busy,
                        showChevron = true,
                        onClick = { viewModel.startPlainExport((context as? FragmentActivity)?.let(BiometricAuth::canAuthenticate) == true) },
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.emergency_sheet_row),
                        subtitle = stringResource(R.string.emergency_sheet_subtitle),
                        leading = { LeadingIcon(Icons.Filled.Description) },
                        enabled = !state.busy,
                        showChevron = true,
                        onClick = { createEmergencySheet.launch("Tessel Pass-emergency-sheet.html") },
                    )
                }
                item {
                    QpSwitchRow(
                        title = stringResource(R.string.backup_allow_transfer),
                        subtitle = stringResource(R.string.backup_allow_transfer_subtitle),
                        checked = exportEnabled,
                        onCheckedChange = viewModel::setExportEnabled,
                    )
                }
            }
            if (readOnly) {
                InfoNote(
                    stringResource(R.string.vault_read_only_banner),
                    tone = com.liliumapps.tesselpass.ui.design.BadgeTone.Warn,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            QpGroup(title = stringResource(R.string.action_import), footer = stringResource(R.string.backup_import_footer_keys)) {
                item {
                    QpRow(
                        title = stringResource(R.string.backup_from_app),
                        subtitle = stringResource(R.string.backup_from_app_subtitle),
                        leading = { LeadingIcon(Icons.Filled.SwapHoriz, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                        enabled = !state.busy && !readOnly,
                        showChevron = true,
                        onClick = { viewModel.importFromApp(context) },
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.backup_import_file),
                        subtitle = stringResource(R.string.backup_import_file_subtitle),
                        leading = { LeadingIcon(Icons.Filled.FileUpload, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                        enabled = !state.busy && !readOnly,
                        showChevron = true,
                        onClick = { pickFileImport.launch(arrayOf("*/*")) },
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.otp_import_row),
                        subtitle = stringResource(R.string.otp_import_row_subtitle),
                        leading = { LeadingIcon(Icons.Filled.QrCodeScanner) },
                        enabled = !state.busy && !readOnly,
                        showChevron = true,
                        onClick = otpImport::chooseSource,
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.backup_merge_kdbx),
                        subtitle = stringResource(R.string.backup_merge_kdbx_subtitle),
                        leading = { LeadingIcon(Icons.Filled.FileUpload) },
                        enabled = !state.busy && !readOnly,
                        showChevron = true,
                        onClick = { pickImport.launch(arrayOf("*/*")) },
                    )
                }
                item {
                    QpRow(
                        title = stringResource(R.string.onboarding_guides_title),
                        subtitle = stringResource(R.string.onboarding_guides_subtitle),
                        leading = { LeadingIcon(Icons.AutoMirrored.Outlined.HelpOutline) },
                        showChevron = true,
                        onClick = { showGuide = true },
                    )
                }
            }
        }
    }

    if (exporting) ExportSheet(
        viewModel = viewModel,
        onChooseWhere = { password, keepKeyFile ->
            viewModel.prepareExport(password, keepKeyFile && viewModel.vaultUsesKeyFile)
            createExport.launch("Tessel Pass-${System.currentTimeMillis() / 1000}.kdbx")
        },
        onDone = { exporting = false },
    )
    plainExport?.takeIf { !it.passed }?.let { PlainExportDialog(it, viewModel) }
    importing?.let { uri -> ImportSheet(uri, viewModel, onDone = { importing = null }) }
    if (showGuide) com.liliumapps.tesselpass.ui.screens.vault.MigrationGuideSheet(onDismiss = { showGuide = false })
    FileImportDialogs(state, viewModel)
    AuthenticatorImport(otpImport)
    state.transfer?.let { preview ->
        AlertDialog(
            onDismissRequest = viewModel::cancelTransfer,
            title = { Text(stringResource(R.string.backup_transfer_title, preview.source)) },
            text = {
                val items = preview.items.size
                val folders = preview.folders.size
                Text(
                    listOfNotNull(
                        when {
                            items == 0 -> stringResource(R.string.backup_transfer_nothing_new)
                            folders == 0 -> pluralStringResource(R.plurals.backup_transfer_added, items, items)
                            else -> stringResource(
                                R.string.backup_transfer_added_in_folders,
                                pluralStringResource(R.plurals.backup_transfer_item_count, items, items),
                                pluralStringResource(R.plurals.backup_transfer_folder_count, folders, folders),
                            )
                        },
                        if (preview.alreadyHere > 0) pluralStringResource(R.plurals.backup_transfer_already_here, preview.alreadyHere, preview.alreadyHere) else null,
                        if (preview.skipped > 0) pluralStringResource(R.plurals.backup_transfer_skipped, preview.skipped, preview.skipped) else null,
                    ).joinToString(" "),
                )
            },
            confirmButton = { TextButton(onClick = viewModel::confirmTransfer, enabled = preview.items.isNotEmpty()) { Text(stringResource(R.string.action_import)) } },
            dismissButton = { TextButton(onClick = viewModel::cancelTransfer) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** Says what an unencrypted export means, and asks the person to confirm it's them. */
@Composable
private fun PlainExportDialog(check: PlainExportCheck, viewModel: ImportExportViewModel) {
    var password by remember { mutableStateOf("") }
    val usesPassword = PersonCheck.PASSWORD in check.checks
    fun confirm() {
        if (check.busy) return
        if (check.checks.isEmpty()) viewModel.confirmPlainExport() else if (password.isNotEmpty()) viewModel.confirmPlainExportWithPassword(password)
    }
    AlertDialog(
        onDismissRequest = viewModel::cancelPlainExport,
        title = { Text(stringResource(R.string.backup_export_cxf_warning_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.backup_export_cxf_warning_text))
                if (check.checks.isNotEmpty()) {
                    PersonCheckFields(
                        checks = check.checks,
                        failed = check.failed,
                        busy = check.busy,
                        reason = stringResource(R.string.backup_export_cxf),
                        password = password,
                        onPasswordChange = { password = it },
                        onPassword = ::confirm,
                        onKeyFile = viewModel::confirmPlainExportWithKeyFile,
                        fingerprintCipher = viewModel::biometricConfirmCipher,
                        onFingerprint = viewModel::confirmPlainExportWithFingerprint,
                    )
                }
            }
        },
        confirmButton = {
            if (usesPassword || check.checks.isEmpty()) {
                TextButton(onClick = ::confirm, enabled = !check.busy && (!usesPassword || password.isNotEmpty())) {
                    Text(stringResource(R.string.backup_export_cxf_continue))
                }
            }
        },
        dismissButton = { TextButton(onClick = viewModel::cancelPlainExport) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(
    viewModel: ImportExportViewModel,
    onChooseWhere: (password: String, keepKeyFile: Boolean) -> Unit,
    onDone: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var keepKeyFile by rememberSaveable { mutableStateOf(true) }
    QpModalSheet(onDismiss = onDone) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.backup_export_password), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            Text(
                stringResource(R.string.backup_export_password_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.ext.textMed,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            QpTextField(value = password, onValueChange = { password = it }, label = stringResource(R.string.backup_password), secret = true, imeAction = ImeAction.Done)
            if (password.isNotEmpty()) {
                StrengthLine(
                    PasswordStrength.evaluate(password),
                    Modifier.padding(horizontal = 4.dp),
                    detail = if (password.length < PasswordPolicy.MIN_LENGTH) {
                        pluralStringResource(R.plurals.setup_strength_min_length, PasswordPolicy.MIN_LENGTH, PasswordPolicy.MIN_LENGTH)
                    } else {
                        null
                    },
                )
            }
            if (PasswordPolicy.isAcceptable(password) && !PasswordPolicy.isStrong(password)) {
                InfoNote(stringResource(R.string.setup_password_weak_storage_warning), tone = com.liliumapps.tesselpass.ui.design.BadgeTone.Warn)
            }
            if (viewModel.vaultUsesKeyFile) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = keepKeyFile, onCheckedChange = { keepKeyFile = it })
                    Text(stringResource(R.string.backup_require_key_file), style = MaterialTheme.typography.bodyMedium)
                }
            }
            PrimaryButton(
                text = stringResource(R.string.backup_choose_where),
                enabled = PasswordPolicy.isAcceptable(password),
                onClick = { onChooseWhere(password, keepKeyFile) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportSheet(uri: Uri, viewModel: ImportExportViewModel, onDone: () -> Unit) {
    val context = LocalContext.current
    var password by remember { mutableStateOf("") }
    var keyFile by remember { mutableStateOf<Uri?>(null) }
    var yubiKeySlot by remember { mutableStateOf<Int?>(null) }
    var choosingSlot by remember { mutableStateOf(false) }
    QpModalSheet(onDismiss = onDone) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.backup_merge_title, fileLabel(context, uri)), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            QpTextField(value = password, onValueChange = { password = it }, label = stringResource(R.string.backup_its_password), secret = true, imeAction = ImeAction.Done)
            QpGroup {
                item {
                    KeyFileRow(
                        selectedName = keyFile?.let { fileLabel(context, it) },
                        allowCreate = false,
                        onPickExisting = { keyFile = it },
                        onClear = { keyFile = null },
                        emptyLabel = stringResource(R.string.backup_key_file_optional),
                    )
                }
                // Reading a database that needs a YubiKey is free, like opening one.
                item {
                    QpRow(
                        title = stringResource(R.string.backup_import_yubikey),
                        subtitle = yubiKeySlot?.let { stringResource(R.string.yubikey_slot, it) } ?: stringResource(R.string.yubikey_not_used),
                        leading = { LeadingIcon(Icons.Filled.Usb) },
                        trailing = { TextButton(onClick = { choosingSlot = !choosingSlot }) { Text(stringResource(if (yubiKeySlot == null) R.string.unlock_yubikey_use else R.string.action_change)) } },
                    )
                }
            }
            if (choosingSlot) {
                YubiKeySlotChoice(slot = yubiKeySlot ?: 2, onSlot = { yubiKeySlot = it })
                TextButton(onClick = { yubiKeySlot = null; choosingSlot = false }) { Text(stringResource(R.string.unlock_yubikey_dont_use)) }
            }
            PrimaryButton(
                text = stringResource(R.string.backup_merge_button),
                enabled = password.isNotEmpty() || keyFile != null || yubiKeySlot != null,
                onClick = { viewModel.import(uri, password, keyFile, yubiKeySlot); onDone() },
            )
        }
    }
}
