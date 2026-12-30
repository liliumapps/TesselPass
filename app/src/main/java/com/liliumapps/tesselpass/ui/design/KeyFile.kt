package com.liliumapps.tesselpass.ui.design

import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * A key file row for a [QpGroup]: shows the chosen file and opens a sheet to create a new key
 * file (when [allowCreate]), use an existing file, or stop using one (when [onClear] is set, as
 * [clearTitle] / [clearSubtitle]). [note] is shown under the choices, e.g. what a change means
 * for copies made before. With [onHelp], the row has the ⓘ button for the key file's help.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyFileRow(
    selectedName: String?,
    allowCreate: Boolean,
    onPickExisting: (Uri) -> Unit,
    onCreateNew: (Uri) -> Unit = {},
    onClear: (() -> Unit)? = null,
    title: String = stringResource(R.string.key_file_title_recommended),
    emptyLabel: String = stringResource(R.string.key_file_none),
    clearTitle: String = stringResource(R.string.key_file_clear),
    clearSubtitle: String = stringResource(R.string.key_file_clear_subtitle),
    note: String? = null,
    onHelp: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    var sheet by remember { mutableStateOf(false) }
    val pickExisting = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPickExisting(uri)
    }
    // A key file made here exists in one place only: say so until the person has backed it up.
    var justCreated by rememberSaveable { mutableStateOf(false) }
    val createNew = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            onCreateNew(uri)
            justCreated = true
        }
    }
    Column {
        QpRow(
            title = title,
            subtitle = selectedName ?: emptyLabel,
            leading = { LeadingIcon(Icons.Filled.Key) },
            trailing = onHelp?.let { help -> { KeyHelpButton(KeyHelp.KEY_FILE, help) } },
            showChevron = enabled,
            enabled = enabled,
            onClick = { if (enabled) sheet = true },
        )
        if (justCreated && selectedName != null) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                InfoNote(stringResource(R.string.key_file_backup_warning, selectedName), tone = BadgeTone.Warn)
                TextButton(onClick = { justCreated = false }, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.key_file_backup_done))
                }
            }
        }
    }
    if (sheet) {
        QpModalSheet(onDismiss = { sheet = false }) {
            Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.key_file_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.key_file_explainer), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed, modifier = Modifier.padding(horizontal = 6.dp))
                Spacer(Modifier.height(16.dp))
                QpGroup {
                    if (allowCreate) {
                        item {
                            QpRow(
                                title = stringResource(R.string.key_file_create),
                                subtitle = stringResource(R.string.key_file_create_subtitle),
                                leading = { LeadingIcon(Icons.Filled.Add, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                                onClick = { sheet = false; createNew.launch(NEW_KEY_FILE_NAME) },
                            )
                        }
                    }
                    item {
                        QpRow(
                            title = stringResource(R.string.key_file_existing),
                            subtitle = stringResource(R.string.key_file_existing_subtitle),
                            leading = { LeadingIcon(Icons.Filled.FolderOpen) },
                            onClick = { sheet = false; pickExisting.launch(arrayOf("*/*")) },
                        )
                    }
                    if (onClear != null && selectedName != null) {
                        item {
                            QpRow(
                                title = clearTitle,
                                subtitle = clearSubtitle,
                                titleColor = MaterialTheme.ext.danger,
                                leading = { LeadingIcon(Icons.Filled.KeyOff, tint = MaterialTheme.ext.danger, background = MaterialTheme.ext.dangerSoft) },
                                onClick = { sheet = false; onClear() },
                            )
                        }
                    }
                }
                if (note != null) {
                    Spacer(Modifier.height(12.dp))
                    InfoNote(note)
                }
            }
        }
    }
}

/**
 * The key file choice, the same wherever it's shown in place (Unlock options, a new vault, opening
 * a database): [title] with the ⓘ ([onHelp]), then "No key file", "Create a new key file" (with
 * [onCreateNew]) and "Use an existing file", the chosen one checked and naming the file
 * ([selectedName]; [createdNew] when it was created here). Right after a key file is created, a
 * note asks to back it up.
 */
@Composable
fun KeyFileChoice(
    selectedName: String?,
    onNone: () -> Unit,
    onPickExisting: (Uri) -> Unit,
    modifier: Modifier = Modifier,
    onCreateNew: ((Uri) -> Unit)? = null,
    createdNew: Boolean = false,
    title: String = stringResource(R.string.key_file_title_recommended),
    /** Under "Use an existing file" while it isn't chosen. */
    existingSubtitle: String = stringResource(R.string.key_file_existing_subtitle),
    onHelp: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val pickExisting = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPickExisting(uri)
    }
    // A key file made here exists in one place only: say so until the person has backed it up.
    var backedUp by rememberSaveable { mutableStateOf(false) }
    val createNew = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            backedUp = false
            onCreateNew?.invoke(uri)
        }
    }
    val created = selectedName != null && createdNew
    val existing = selectedName != null && !createdNew
    Column(modifier) {
        SectionHeader(title, action = onHelp?.let { { KeyHelpButton(KeyHelp.KEY_FILE, it) } })
        QpGroup {
            item {
                QpRow(
                    title = stringResource(R.string.unlock_no_key_file),
                    leading = { LeadingIcon(Icons.Filled.KeyOff) },
                    trailing = { ChoiceCheck(selectedName == null) },
                    enabled = enabled,
                    onClick = onNone,
                )
            }
            if (onCreateNew != null) {
                item {
                    QpRow(
                        title = if (created) selectedName!! else stringResource(R.string.key_file_create),
                        subtitle = stringResource(if (created) R.string.key_file_create else R.string.key_file_create_subtitle),
                        leading = { LeadingIcon(Icons.Filled.Add) },
                        trailing = { ChoiceCheck(created) },
                        enabled = enabled,
                        onClick = { createNew.launch(NEW_KEY_FILE_NAME) },
                    )
                }
            }
            item {
                QpRow(
                    title = if (existing) selectedName!! else stringResource(R.string.key_file_existing),
                    subtitle = if (existing) stringResource(R.string.key_file_existing) else existingSubtitle,
                    leading = { LeadingIcon(Icons.Filled.Key) },
                    trailing = { ChoiceCheck(existing) },
                    enabled = enabled,
                    onClick = { pickExisting.launch(arrayOf("*/*")) },
                )
            }
        }
        if (created && !backedUp) {
            Column(Modifier.padding(top = 12.dp)) {
                InfoNote(stringResource(R.string.key_file_backup_warning, selectedName!!), tone = BadgeTone.Warn)
                TextButton(onClick = { backedUp = true }, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.key_file_backup_done))
                }
            }
        }
    }
}

/** The name a new key file is offered under. */
private const val NEW_KEY_FILE_NAME = "Tessel Pass.keyx"
