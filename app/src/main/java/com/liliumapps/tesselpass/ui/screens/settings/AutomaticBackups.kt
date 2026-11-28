package com.liliumapps.tesselpass.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import android.net.Uri
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.backup.AutoBackup
import com.liliumapps.tesselpass.data.backup.BackupConfig
import com.liliumapps.tesselpass.data.backup.BackupFailure
import com.liliumapps.tesselpass.data.backup.BackupRules
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.ProBadge
import com.liliumapps.tesselpass.ui.design.ProRequiredDialog
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpValueRow
import com.liliumapps.tesselpass.ui.theme.ext
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class AutomaticBackupsViewModel @Inject constructor(
    private val backups: AutoBackup,
    pro: ProAccess,
) : ViewModel() {
    val isPro: StateFlow<Boolean> = pro.isPro
    val busy: StateFlow<Boolean> = backups.busy
    val config: StateFlow<BackupConfig> = backups.activeConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BackupConfig())

    fun setFolder(uri: Uri) = viewModelScope.launch { runCatching { backups.setFolder(uri) } }
    fun setKeep(count: Int) = viewModelScope.launch { backups.setKeep(count) }
    fun backUpNow() = viewModelScope.launch { backups.backUpNow() }
    fun turnOff() = viewModelScope.launch { backups.turnOff() }
}

/**
 * The Settings row for automatic backups (Tessel Pass Pro). It opens [AutomaticBackupsSheet], or
 * without Pro the Pro dialog; settings made with Pro are kept, but no new backups are made.
 */
@Composable
fun AutomaticBackupsRow(viewModel: AutomaticBackupsViewModel = hiltViewModel()) {
    val isPro by viewModel.isPro.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    QpRow(
        title = stringResource(R.string.pro_feature_backups),
        subtitle = when {
            !config.enabled -> stringResource(R.string.backups_off)
            !isPro -> stringResource(R.string.backups_paused)
            config.lastFailure != null -> stringResource(R.string.backups_last_failed)
            else -> config.lastBackupAt?.let { stringResource(R.string.backups_last, formatDateTime(it)) } ?: stringResource(R.string.backups_none_yet)
        },
        leading = { LeadingIcon(Icons.Filled.Backup) },
        trailing = { ProBadge() },
        showChevron = true,
        onClick = { open = true },
    )
    if (open) {
        if (isPro) AutomaticBackupsSheet(viewModel, onDismiss = { open = false })
        else ProRequiredDialog(ProFeature.AUTOMATIC_BACKUPS, onDismiss = { open = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutomaticBackupsSheet(viewModel: AutomaticBackupsViewModel, onDismiss: () -> Unit) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    var confirmOff by remember { mutableStateOf(false) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.setFolder(uri)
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
            Text(stringResource(R.string.pro_feature_backups), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            Text(stringResource(R.string.backups_explainer), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed, modifier = Modifier.padding(horizontal = 6.dp))
            InfoNote(stringResource(R.string.backups_same_key), icon = Icons.Outlined.Info, tone = BadgeTone.Accent)

            QpGroup {
                item {
                    QpValueRow(
                        stringResource(R.string.backups_folder),
                        config.folderName ?: stringResource(if (config.enabled) R.string.backups_folder_chosen else R.string.backups_folder_choose),
                        leading = { LeadingIcon(Icons.Filled.Folder) },
                    ) { pickFolder.launch(null) }
                }
            }

            Text(stringResource(R.string.backups_keep), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed, modifier = Modifier.padding(horizontal = 6.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                BackupRules.KEEP_CHOICES.forEachIndexed { index, count ->
                    SegmentedButton(
                        selected = config.keep == count,
                        onClick = { viewModel.setKeep(count) },
                        shape = SegmentedButtonDefaults.itemShape(index, BackupRules.KEEP_CHOICES.size),
                    ) { Text("$count") }
                }
            }

            Text(
                config.lastBackupAt?.let { stringResource(R.string.backups_last, formatDateTime(it)) } ?: stringResource(R.string.backups_none_yet),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.ext.textHigh,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            config.lastFailure?.let { failure ->
                InfoNote(
                    stringResource(
                        R.string.backups_failed,
                        config.lastAttemptAt?.let(::formatDateTime).orEmpty(),
                        stringResource(failure.reasonRes()),
                    ),
                    icon = Icons.Filled.ErrorOutline,
                    tone = BadgeTone.Danger,
                )
            }

            PrimaryButton(
                text = stringResource(R.string.backups_now),
                onClick = viewModel::backUpNow,
                enabled = config.enabled,
                loading = busy,
            )
            if (config.enabled) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { confirmOff = true }) { Text(stringResource(R.string.backups_turn_off), color = MaterialTheme.ext.danger) }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }

    if (confirmOff) {
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            title = { Text(stringResource(R.string.backups_turn_off_title)) },
            text = { Text(stringResource(R.string.backups_turn_off_text)) },
            confirmButton = { TextButton(onClick = { confirmOff = false; viewModel.turnOff() }) { Text(stringResource(R.string.backups_turn_off), color = MaterialTheme.ext.danger) } },
            dismissButton = { TextButton(onClick = { confirmOff = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

private fun BackupFailure.reasonRes(): Int = when (this) {
    BackupFailure.FOLDER_UNAVAILABLE -> R.string.backups_failure_folder
    BackupFailure.WRITE_FAILED -> R.string.backups_failure_write
    BackupFailure.VAULT_UNREADABLE -> R.string.backups_failure_vault
}

private fun formatDateTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))
