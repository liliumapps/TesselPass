package com.liliumapps.tesselpass.ui.screens.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.transfer.importers.CsvColumnMap
import com.liliumapps.tesselpass.ui.asString
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Dialogs and sheets for offline file imports (CSV, Bitwarden JSON, 1Password .1pux, Proton Pass,
 * KeePass XML, CXF): encrypted-file password prompt, custom CSV column mapper, preview
 * ([ImportPreviewSheet]) and result ([ImportResultDialog]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileImportDialogs(
    state: ImportExportUiState,
    viewModel: ImportExportViewModel,
) {
    state.filePassword?.let { prompt ->
        var password by remember { mutableStateOf("") }
        val submit = {
            if (password.isNotEmpty() && !state.busy) {
                val chars = password.toCharArray()
                password = ""
                viewModel.submitFilePassword(chars)
            }
        }
        QpModalSheet(onDismiss = viewModel::cancelFileImport) {
            Column(
                Modifier
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.otp_import_password_title, prompt.sourceLabel),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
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
                    isError = prompt.error != null,
                    supportingText = prompt.error?.asString(),
                    onImeAction = submit,
                )
                PrimaryButton(
                    text = stringResource(R.string.otp_import_unlock),
                    enabled = password.isNotEmpty(),
                    loading = state.busy,
                    onClick = submit,
                )
            }
        }
    }

    state.csvMapping?.let { csv ->
        CsvMappingSheet(
            headers = csv.headers,
            sampleRow = csv.sampleRows.firstOrNull().orEmpty(),
            initial = csv.guessed,
            onApply = viewModel::applyCsvMapping,
            onDismiss = viewModel::cancelFileImport,
        )
    }

    state.filePreview?.let { preview ->
        ImportPreviewSheet(
            preview = preview,
            busy = state.busy,
            onMode = viewModel::setFileImportDedupMode,
            onImport = viewModel::confirmFileImport,
            onDismiss = viewModel::cancelFileImport,
        )
    }

    state.importResult?.let { ImportResultDialog(it, onDismiss = viewModel::dismissImportResult) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CsvMappingSheet(
    headers: List<String>,
    sampleRow: List<String>,
    initial: CsvColumnMap,
    onApply: (CsvColumnMap) -> Unit,
    onDismiss: () -> Unit,
) {
    var map by remember(initial) { mutableStateOf(initial) }
    val noneLabel = stringResource(R.string.backup_csv_column_none)

    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.backup_csv_map_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            InfoNote(stringResource(R.string.backup_csv_map_text), tone = BadgeTone.Accent)
            QpGroup {
                item { CsvColumnPickerRow(stringResource(R.string.backup_csv_field_title), map.title, headers, sampleRow, noneLabel) { map = map.copy(title = it) } }
                item { CsvColumnPickerRow(stringResource(R.string.field_login_username), map.username, headers, sampleRow, noneLabel) { map = map.copy(username = it) } }
                item { CsvColumnPickerRow(stringResource(R.string.field_login_password), map.password, headers, sampleRow, noneLabel) { map = map.copy(password = it) } }
                item { CsvColumnPickerRow(stringResource(R.string.field_login_url), map.url, headers, sampleRow, noneLabel) { map = map.copy(url = it) } }
                item { CsvColumnPickerRow(stringResource(R.string.item_detail_one_time_code), map.totp, headers, sampleRow, noneLabel) { map = map.copy(totp = it) } }
                item { CsvColumnPickerRow(stringResource(R.string.item_notes), map.notes, headers, sampleRow, noneLabel) { map = map.copy(notes = it) } }
                item { CsvColumnPickerRow(stringResource(R.string.folder_title), map.folder, headers, sampleRow, noneLabel) { map = map.copy(folder = it) } }
                item { CsvColumnPickerRow(stringResource(R.string.item_tags), map.tags, headers, sampleRow, noneLabel) { map = map.copy(tags = it) } }
            }
            PrimaryButton(
                text = stringResource(R.string.backup_csv_map_continue),
                enabled = map.hasMinimumFields,
                onClick = { onApply(map) },
            )
        }
    }
}

@Composable
private fun CsvColumnPickerRow(
    fieldLabel: String,
    selectedIndex: Int,
    headers: List<String>,
    sampleRow: List<String>,
    noneLabel: String,
    onPick: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedHeader = headers.getOrNull(selectedIndex) ?: noneLabel
    val sample = sampleRow.getOrNull(selectedIndex)?.takeIf { selectedIndex >= 0 && it.isNotBlank() }?.take(36)
    Box {
        QpRow(
            title = fieldLabel,
            subtitle = if (sample != null) "$selectedHeader · $sample" else selectedHeader,
            trailing = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = MaterialTheme.ext.textMed) },
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(noneLabel) },
                onClick = { expanded = false; onPick(-1) },
            )
            headers.forEachIndexed { idx, header ->
                val hint = sampleRow.getOrNull(idx)?.takeIf { it.isNotBlank() }?.take(24)
                DropdownMenuItem(
                    text = {
                        Text(
                            if (hint != null) "$header ($hint)" else header,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = { expanded = false; onPick(idx) },
                )
            }
        }
    }
}
