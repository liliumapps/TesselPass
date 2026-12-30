package com.liliumapps.tesselpass.ui.screens.item

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.design.SecretValue
import com.liliumapps.tesselpass.ui.design.SectionHeader
import com.liliumapps.tesselpass.ui.design.sensitiveData
import com.liliumapps.tesselpass.ui.fieldLabel
import com.liliumapps.tesselpass.ui.theme.SecretStyle
import com.liliumapps.tesselpass.ui.theme.ext
import java.text.DateFormat
import java.util.Date

/**
 * Inspects a full historical KDBX entry snapshot (title, fields, custom fields, notes, tags)
 * with secret masking and non-destructive Restore / Delete actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EntryHistorySheet(
    version: VaultDocument.EntryHistoryVersion,
    onCopy: (label: String, value: String, sensitive: Boolean) -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    readOnly: Boolean = false,
) {
    val snap = version.snapshot
    var revealed by remember(version.index) { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val formattedDate = remember(version.modifiedAt) {
        if (version.modifiedAt == 0L) "" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(version.modifiedAt))
    }

    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(snap.title.ifBlank { stringResource(R.string.item_untitled) }, style = MaterialTheme.typography.headlineSmall)
                    if (formattedDate.isNotEmpty()) {
                        Text(formattedDate, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textMed)
                    }
                }
                IconButton(onClick = { revealed = !revealed }) {
                    Icon(
                        if (revealed) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = stringResource(if (revealed) R.string.item_detail_hide_all else R.string.item_detail_show_all),
                    )
                }
            }

            val schemaEntries = snap.type.schema.mapNotNull { spec ->
                snap.fields[spec.key]?.takeIf { it.isNotBlank() }?.let { spec to it }
            }
            if (schemaEntries.isNotEmpty()) {
                QpGroup {
                    schemaEntries.forEach { (spec, value) ->
                        item {
                            SnapshotFieldRow(
                                label = snap.type.fieldLabel(spec),
                                value = value,
                                secret = spec.isSecret,
                                mono = spec.monospace || spec.isSecret,
                                revealed = revealed,
                                onCopy = { onCopy(spec.label, value, spec.isSecret) },
                            )
                        }
                    }
                }
            }

            val custom = snap.customFields.filter { it.value.isNotBlank() && !Passkeys.isPasskeyField(it.label) }
            if (custom.isNotEmpty()) {
                QpGroup(title = stringResource(R.string.item_detail_more_fields)) {
                    custom.forEach { field ->
                        item {
                            SnapshotFieldRow(
                                label = field.label,
                                value = field.value,
                                secret = field.secret,
                                mono = field.secret,
                                revealed = revealed,
                                onCopy = { onCopy(field.label, field.value, field.secret) },
                            )
                        }
                    }
                }
            }

            if (snap.notes.isNotBlank()) {
                SectionHeader(stringResource(R.string.item_notes))
                Text(
                    snap.notes,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.ext.textHigh,
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card).padding(14.dp).sensitiveData(),
                )
            }

            if (!readOnly) {
                Spacer(Modifier.height(4.dp))
                PrimaryButton(
                    text = stringResource(R.string.item_detail_restore_version),
                    icon = Icons.Filled.Restore,
                    onClick = { confirmRestore = true },
                )
                TextButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.ext.danger)
                    Text("  " + stringResource(R.string.item_detail_delete_version), color = MaterialTheme.ext.danger)
                }
            }
        }
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text(stringResource(R.string.item_detail_restore_version_title)) },
            text = { Text(stringResource(R.string.item_detail_restore_version_text, formattedDate)) },
            confirmButton = {
                TextButton(onClick = { confirmRestore = false; onRestore() }) { Text(stringResource(R.string.item_detail_restore)) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.item_detail_delete_version)) },
            text = { Text(stringResource(R.string.item_detail_delete_version_text, formattedDate)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.ext.danger)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun SnapshotFieldRow(
    label: String,
    value: String,
    secret: Boolean,
    mono: Boolean,
    revealed: Boolean,
    onCopy: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.ext.textLow)
            if (secret) {
                SecretValue(value, revealed)
            } else {
                Text(
                    value,
                    style = if (mono) SecretStyle.copy(color = MaterialTheme.ext.textHigh) else MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.ext.textHigh,
                )
            }
        }
        IconButton(onClick = onCopy) {
            Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.item_detail_copy_field, label), tint = MaterialTheme.ext.textMed)
        }
    }
}
