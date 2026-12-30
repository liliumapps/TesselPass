package com.liliumapps.tesselpass.ui.screens.backup

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.transfer.importers.DedupMode
import com.liliumapps.tesselpass.transfer.importers.DedupPlan
import com.liliumapps.tesselpass.transfer.importers.ImportEntry
import com.liliumapps.tesselpass.transfer.importers.ImportStatus
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.design.ItemMark
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpBadge
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.design.SectionHeader
import com.liliumapps.tesselpass.ui.label
import com.liliumapps.tesselpass.ui.theme.ext

/** Entries listed before "Show all". */
private const val FIRST_ENTRIES = 6

/**
 * What an import will do, before it does it: how many entries are new, updated, already here or
 * left out (tap a count to list just those), what the file holds, how to treat entries the vault
 * already has, and the entries themselves. Names only; nothing secret is shown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImportPreviewSheet(
    preview: FileImportPreview,
    busy: Boolean,
    onMode: (DedupMode) -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val plan = preview.plan
    var only by remember { mutableStateOf<ImportStatus?>(null) }
    var showAll by remember { mutableStateOf(false) }
    // Another mode can leave no entry with the chosen status.
    val filter = only?.takeIf { plan.count(it) > 0 }
    val matching = remember(plan, filter) { plan.entries.filter { filter == null || it.status == filter } }
    val shown = if (showAll) matching else matching.take(FIRST_ENTRIES)

    QpModalSheet(onDismiss = onDismiss) {
        LazyColumn(
            Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.backup_transfer_title, preview.sourceLabel),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                if (preview.fileName.isNotBlank() && preview.fileName != preview.sourceLabel) {
                    Text(
                        preview.fileName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.ext.textMed,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ImportStatus.entries.forEach { status ->
                        val count = plan.count(status)
                        // New, updated and already here are always counted; left out only when there is some.
                        if (count > 0 || status != ImportStatus.DIFFERS) {
                            CountTile(count, stringResource(status.label), selected = filter == status, onClick = { only = if (filter == status) null else status }, Modifier.weight(1f))
                        }
                    }
                }
            }
            item { PlanNotes(plan, Modifier.padding(top = 10.dp)) }
            if (plan.duplicateCount > 0) {
                item {
                    SectionHeader(stringResource(R.string.backup_import_dedup_title))
                    QpGroup {
                        item { ModeRow(preview.mode == DedupMode.MERGE, R.string.backup_import_dedup_merge, !busy) { onMode(DedupMode.MERGE) } }
                        item { ModeRow(preview.mode == DedupMode.SKIP, R.string.backup_import_dedup_skip, !busy) { onMode(DedupMode.SKIP) } }
                        item { ModeRow(preview.mode == DedupMode.KEEP_BOTH, R.string.backup_import_dedup_keep_both, !busy) { onMode(DedupMode.KEEP_BOTH) } }
                    }
                }
            }
            item { FileContents(plan) }
            if (matching.isNotEmpty()) {
                item { SectionHeader(filter?.let { stringResource(it.label) } ?: stringResource(R.string.import_preview_entries)) }
                items(shown) { EntryRow(it) }
                if (shown.size < matching.size) {
                    item {
                        TextButton(onClick = { showAll = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.import_preview_show_all, matching.size))
                        }
                    }
                }
            }
        }
        PrimaryButton(
            text = stringResource(R.string.action_import),
            enabled = plan.toAdd.isNotEmpty() || plan.toUpdate.isNotEmpty(),
            loading = busy,
            onClick = onImport,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).navigationBarsPadding(),
        )
    }
}

/** What was imported, what wasn't, and (for an unencrypted file) what to do with the file now. */
@Composable
internal fun ImportResultDialog(result: ImportResult, onDismiss: () -> Unit) {
    val plan = result.plan
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.otp_import_done_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(result.sourceLabel, color = MaterialTheme.ext.textMed)
                Column {
                    CountRow(stringResource(R.string.import_status_new), plan.toAdd.size)
                    CountRow(stringResource(R.string.import_status_updated), plan.toUpdate.size)
                    CountRow(stringResource(R.string.import_status_unchanged), plan.count(ImportStatus.UNCHANGED))
                    CountRow(stringResource(R.string.item_detail_attachments), plan.attachments.size)
                    CountRow(stringResource(R.string.folders_title), plan.foldersToAdd.size)
                }
                PlanNotes(plan)
                if (result.plaintextFile != null) {
                    Text(stringResource(R.string.backup_cleanup_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(if (plan.leavesSomethingOut) R.string.backup_cleanup_text_incomplete else R.string.backup_cleanup_text, result.plaintextFile))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

@get:StringRes
private val ImportStatus.label: Int
    get() = when (this) {
        ImportStatus.NEW -> R.string.import_status_new
        ImportStatus.UPDATED -> R.string.import_status_updated
        ImportStatus.UNCHANGED -> R.string.import_status_unchanged
        ImportStatus.DIFFERS -> R.string.import_status_differs
    }

private val ImportStatus.tone: BadgeTone
    get() = when (this) {
        ImportStatus.NEW, ImportStatus.UPDATED -> BadgeTone.Accent
        ImportStatus.UNCHANGED -> BadgeTone.Neutral
        ImportStatus.DIFFERS -> BadgeTone.Warn
    }

/** What the person should know about the plan: how differing values are kept, and all that is left out. */
@Composable
private fun PlanNotes(plan: DedupPlan, modifier: Modifier = Modifier) {
    val leftOut = listOfNotNull(
        if (plan.skippedDifferent > 0) stringResource(R.string.backup_import_skip_differs, plan.skippedDifferent) else null,
        if (plan.lostAttachments > 0) stringResource(R.string.backup_import_attachments_missing, plan.lostAttachments) else null,
        if (plan.unreadablePasskeys > 0) stringResource(R.string.backup_import_passkeys_unreadable, plan.unreadablePasskeys) else null,
        if (plan.skippedInvalid > 0) "${stringResource(R.string.import_preview_unreadable)}: ${plan.skippedInvalid}" else null,
    )
    if (leftOut.isEmpty() && plan.mergedCount == 0) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (leftOut.isNotEmpty()) InfoNote(leftOut.joinToString("\n"), tone = BadgeTone.Warn)
        if (plan.mergedCount > 0) InfoNote(stringResource(R.string.backup_import_merge_note))
    }
}

@Composable
private fun FileContents(plan: DedupPlan) {
    val stats = plan.stats
    val rows = stats.types.map { (type, count) -> type.label() to count } + listOf(
        stringResource(R.string.import_preview_passwords) to stats.passwords,
        stringResource(R.string.import_preview_codes) to stats.codes,
        stringResource(R.string.import_preview_passkeys) to stats.passkeys,
        stringResource(R.string.item_detail_attachments) to stats.attachments,
        stringResource(R.string.folders_title) to stats.folders,
    )
    SectionHeader(stringResource(R.string.import_preview_in_file))
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card).padding(horizontal = 16.dp, vertical = 8.dp)) {
        rows.forEach { (label, count) -> CountRow(label, count) }
    }
}

/** One count; nothing for a zero. */
@Composable
private fun CountRow(label: String, count: Int) {
    if (count == 0) return
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed, modifier = Modifier.weight(1f))
        Text(count.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textHigh)
    }
}

@Composable
private fun CountTile(count: Int, label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .clip(MaterialTheme.shapes.large)
            .background(if (selected) MaterialTheme.ext.accentSoft else MaterialTheme.ext.card)
            .clickable(enabled = count > 0, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(count.toString(), style = MaterialTheme.typography.titleLarge, color = if (count > 0) MaterialTheme.ext.textHigh else MaterialTheme.ext.textLow)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.ext.textMed, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun ModeRow(selected: Boolean, @StringRes label: Int, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textHigh)
    }
}

@Composable
private fun EntryRow(entry: ImportEntry) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ItemMark(entry.title, entry.type, icon = null, size = 34.dp)
        Column(Modifier.weight(1f)) {
            Text(
                entry.title.ifBlank { stringResource(R.string.item_untitled) },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.ext.textHigh,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(entry.type.label(), entry.detail).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.ext.textMed,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        QpBadge(stringResource(entry.status.label), tone = entry.status.tone)
    }
}
