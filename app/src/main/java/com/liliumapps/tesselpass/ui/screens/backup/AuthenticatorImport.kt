package com.liliumapps.tesselpass.ui.screens.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.scan.QrDecoder
import com.liliumapps.tesselpass.ui.scan.loadPickedBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.transfer.authenticator.OtpImportPlan
import com.liliumapps.tesselpass.ui.asString
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.rememberUiToast
import com.liliumapps.tesselpass.ui.scan.QrScanDialog
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Everything the "From an authenticator app" import shows, over the Import & export screen:
 * the source sheet, the transfer-code scanner, the password prompt, the confirm step and the
 * summary.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthenticatorImport(viewModel: AuthenticatorImportViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toast = rememberUiToast()
    LaunchedEffect(state.error) { state.error?.let { toast(it); viewModel.clearError() } }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picking by rememberSaveable { mutableStateOf<OtpSource?>(null) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val source = picking
        picking = null
        if (uri != null && source != null) viewModel.openFile(source, uri) else viewModel.dismiss()
    }
    val pickScreenshot = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            viewModel.dismiss()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val decoded = withContext(Dispatchers.Default) {
                runCatching { loadPickedBitmap(context, uri).let { bmp -> QrDecoder.decode(bmp).also { bmp.recycle() } } }.getOrNull()
            }
            viewModel.onScreenshotDecoded(decoded)
        }
    }
    val openFile = { source: OtpSource ->
        picking = source
        pickFile.launch(arrayOf("*/*"))
    }

    if (state.choosing) {
        QpModalSheet(onDismiss = viewModel::dismiss) {
            Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.otp_import_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
                QpGroup(footer = stringResource(R.string.otp_import_footer)) {
                    item {
                        QpRow(
                            title = stringResource(R.string.otp_import_google),
                            subtitle = stringResource(R.string.otp_import_google_subtitle),
                            leading = { LeadingIcon(Icons.Filled.QrCodeScanner, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                            showChevron = true,
                            onClick = viewModel::scanGoogle,
                        )
                    }
                    item {
                        QpRow(
                            title = stringResource(R.string.otp_import_google_paste),
                            leading = { LeadingIcon(Icons.Filled.ContentPaste) },
                            showChevron = true,
                            onClick = viewModel::pasteGoogle,
                        )
                    }
                    item {
                        QpRow(
                            title = stringResource(R.string.otp_import_aegis),
                            subtitle = stringResource(R.string.otp_import_aegis_subtitle),
                            leading = { LeadingIcon(Icons.Filled.FileUpload) },
                            showChevron = true,
                            onClick = { openFile(OtpSource.AEGIS) },
                        )
                    }
                    item {
                        QpRow(
                            title = stringResource(R.string.otp_import_screenshot),
                            subtitle = stringResource(R.string.otp_import_screenshot_subtitle),
                            leading = { LeadingIcon(Icons.Filled.Image) },
                            showChevron = true,
                            onClick = { pickScreenshot.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        )
                    }
                    item {
                        QpRow(
                            title = stringResource(R.string.otp_import_2fas),
                            subtitle = stringResource(R.string.otp_import_2fas_subtitle),
                            leading = { LeadingIcon(Icons.Filled.FileUpload) },
                            showChevron = true,
                            onClick = { openFile(OtpSource.TWO_FAS) },
                        )
                    }
                    item {
                        QpRow(
                            title = stringResource(R.string.otp_import_other),
                            subtitle = stringResource(R.string.otp_import_other_subtitle),
                            leading = { LeadingIcon(Icons.Filled.FileUpload) },
                            showChevron = true,
                            onClick = { openFile(OtpSource.OTHER) },
                        )
                    }
                }
            }
        }
    }

    if (state.scanning) {
        QrScanDialog(
            accept = viewModel::acceptsTransferCode,
            rejectMessage = stringResource(R.string.otp_import_google_reject),
            onResult = viewModel::onTransferCode,
            onDismiss = viewModel::stopScanning,
            title = stringResource(R.string.otp_import_google_scan_title),
            hint = if (state.total > 1) {
                stringResource(R.string.otp_import_google_scan_next, state.scanned + 1, state.total)
            } else {
                stringResource(R.string.otp_import_google_scan_hint)
            },
        )
    }

    if (state.pasting) PasteLinkDialog(onImport = viewModel::onPasted, onDismiss = viewModel::stopPasting)

    if (state.betweenScans) {
        AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.otp_import_google)) },
            text = { Text(stringResource(R.string.otp_import_google_progress, state.scanned, state.total)) },
            confirmButton = { TextButton(onClick = viewModel::scanNext) { Text(stringResource(R.string.otp_import_google_scan_next_button)) } },
            dismissButton = {
                TextButton(onClick = viewModel::reviewScanned) { Text(stringResource(R.string.otp_import_google_use_these)) }
            },
        )
    }

    state.askPassword?.let { source ->
        PasswordSheet(
            source = source,
            busy = state.busy,
            error = state.passwordError?.asString(),
            onSubmit = viewModel::submitPassword,
            onDismiss = viewModel::dismiss,
        )
    }

    state.preview?.let { preview ->
        val plan = preview.plan
        AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.backup_transfer_title, stringResource(preview.source.label))) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        listOf(
                            pluralStringResource(R.plurals.otp_import_found, plan.found, plan.found),
                            if (plan.totalImported == 0) {
                                stringResource(R.string.otp_import_nothing_new)
                            } else {
                                listOfNotNull(
                                    if (plan.attachedItems.isNotEmpty()) pluralStringResource(R.plurals.otp_import_will_attach, plan.attachedItems.size, plan.attachedItems.size) else null,
                                    if (plan.items.isNotEmpty()) pluralStringResource(R.plurals.otp_import_will_add, plan.items.size, plan.items.size) else null,
                                ).joinToString(" ")
                            },
                            skippedText(plan),
                        ).filter { it.isNotEmpty() }.joinToString(" "),
                    )
                    if (preview.matchableCount > 0) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.setAttachToExisting(!preview.attachToExisting) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = preview.attachToExisting,
                                onCheckedChange = viewModel::setAttachToExisting,
                            )
                            Text(
                                stringResource(R.string.otp_import_attach_toggle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.ext.textHigh,
                            )
                        }
                    }
                    // Name the logins that get a code: the match is by name, so let the person check it.
                    if (plan.attachedItems.isNotEmpty()) {
                        Text(
                            plan.attachedItems.joinToString("\n") { login ->
                                listOf(login.title, login.fields["username"].orEmpty()).filter { it.isNotBlank() }.joinToString(" · ", prefix = "• ")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.ext.textMed,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirm, enabled = plan.totalImported > 0 && !state.busy) { Text(stringResource(R.string.action_import)) }
            },
            dismissButton = { TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    state.done?.let { done ->
        val plan = done.plan
        AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.otp_import_done_title)) },
            text = {
                Text(
                    listOf(
                        pluralStringResource(R.plurals.otp_import_added, plan.totalImported, plan.totalImported, stringResource(done.source.label)),
                        if (plan.skipped > 0) pluralStringResource(R.plurals.otp_import_skipped_total, plan.skipped, plan.skipped) else "",
                    ).filter { it.isNotEmpty() }.joinToString(" "),
                )
            },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.action_close)) } },
        )
    }
}

/** Why tokens were left out, one sentence per reason; empty when none were. */
@Composable
private fun skippedText(plan: OtpImportPlan): String =
    listOfNotNull(
        if (plan.duplicates > 0) pluralStringResource(R.plurals.otp_import_skipped_duplicates, plan.duplicates, plan.duplicates) else null,
        if (plan.counterBased > 0) pluralStringResource(R.plurals.otp_import_skipped_hotp, plan.counterBased, plan.counterBased) else null,
        if (plan.unsupported > 0) pluralStringResource(R.plurals.otp_import_skipped_unsupported, plan.unsupported, plan.unsupported) else null,
        if (plan.unreadable > 0) pluralStringResource(R.plurals.backup_transfer_skipped, plan.unreadable, plan.unreadable) else null,
    ).joinToString(" ")

@Composable
private fun PasteLinkDialog(onImport: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.otp_import_google_paste)) },
        text = {
            QpTextField(
                value = text,
                onValueChange = { text = it },
                label = stringResource(R.string.otp_import_google_link),
                placeholder = stringResource(R.string.otp_import_google_link_example),
                secret = true,
                singleLine = false,
                minLines = 3,
                imeAction = ImeAction.Done,
            )
        },
        confirmButton = {
            TextButton(onClick = { onImport(text); text = "" }, enabled = text.isNotBlank()) { Text(stringResource(R.string.action_import)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Asks for an encrypted export's password; the field is emptied as soon as it's handed over. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PasswordSheet(source: OtpSource, busy: Boolean, error: String?, onSubmit: (CharArray) -> Unit, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    val submit = {
        if (password.isNotEmpty() && !busy) {
            onSubmit(password.toCharArray())
            password = ""
        }
    }
    QpModalSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.otp_import_password_title, stringResource(source.label)), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            Text(
                stringResource(R.string.otp_import_password_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.ext.textMed,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            QpTextField(
                value = password,
                onValueChange = { password = it },
                label = stringResource(R.string.backup_its_password),
                secret = true,
                imeAction = ImeAction.Done,
                isError = error != null,
                supportingText = error,
                onImeAction = submit,
            )
            PrimaryButton(
                text = stringResource(R.string.otp_import_unlock),
                enabled = password.isNotEmpty(),
                loading = busy,
                onClick = submit,
            )
        }
    }
}
