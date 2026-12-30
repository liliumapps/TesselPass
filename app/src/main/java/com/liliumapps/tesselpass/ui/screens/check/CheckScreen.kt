package com.liliumapps.tesselpass.ui.screens.check

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.ShortText
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.liliumapps.tesselpass.domain.DuplicateGroup
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.ui.design.LimitReachedDialog
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.screens.item.formatDate
import com.liliumapps.tesselpass.ui.rememberUiToast
import com.liliumapps.tesselpass.ui.uiText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.ShowErrors
import com.liliumapps.tesselpass.domain.IssueKind
import com.liliumapps.tesselpass.domain.SecurityIssue
import com.liliumapps.tesselpass.domain.SecurityReport
import com.liliumapps.tesselpass.ui.design.InfoNote
import com.liliumapps.tesselpass.ui.labelRes
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.screens.security.SecurityViewModel
import com.liliumapps.tesselpass.ui.theme.ext

/** The security report as a to-do list: each line opens the item to fix. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckScreen(
    onItem: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: SecurityViewModel = hiltViewModel(),
) {
    ShowErrors(viewModel.errors)
    val report by viewModel.report.collectAsStateWithLifecycle()
    val hasTrash by viewModel.hasTrash.collectAsStateWithLifecycle()
    val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
    val limitReached by viewModel.limitReached.collectAsStateWithLifecycle()
    // The duplicate group open in the merge sheet, by key.
    var merging by rememberSaveable { mutableStateOf<String?>(null) }
    val toast = rememberUiToast()
    LaunchedEffect(Unit) { viewModel.refresh(System.currentTimeMillis()) }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val ext = MaterialTheme.ext

    data class Section(val title: String, val issues: List<SecurityIssue>, val icon: ImageVector, val tint: Color, val bg: Color)
    val sections = listOf(
        Section(stringResource(R.string.check_reused), report.reused, Icons.Filled.ContentCopy, ext.danger, ext.dangerSoft),
        Section(stringResource(R.string.check_weak), report.weak, Icons.Filled.WarningAmber, ext.danger, ext.dangerSoft),
        Section(stringResource(R.string.issue_short), report.short, Icons.AutoMirrored.Filled.ShortText, ext.warn, ext.warnSoft),
        Section(stringResource(R.string.issue_expired), report.expired, Icons.Filled.EventBusy, ext.warn, ext.warnSoft),
        Section(stringResource(R.string.check_expiring_soon), report.expiringSoon, Icons.Filled.Event, ext.warn, ext.warnSoft),
        Section(stringResource(R.string.check_old), report.old, Icons.Filled.History, ext.textMed, MaterialTheme.colorScheme.surfaceContainer),
    ).filter { it.issues.isNotEmpty() }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = ext.appBackground,
        topBar = {
            QpTopBar(title = stringResource(R.string.settings_password_check), onBack = onBack, large = true, scrollBehavior = scroll)
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            item { ScoreCard(report) }
            if (report.total > 0 && sections.isEmpty() && report.duplicates.isEmpty()) {
                item {
                    Spacer(Modifier.size(12.dp))
                    InfoNote(stringResource(R.string.check_all_strong), icon = Icons.Filled.VerifiedUser)
                }
            }
            sections.forEach { section ->
                item(key = section.title) {
                    QpGroup(title = "${section.title} · ${section.issues.size}") {
                        section.issues.forEach { issue ->
                            item {
                                QpRow(
                                    title = issue.title.ifBlank { stringResource(R.string.check_untitled) },
                                    subtitle = issueDetail(issue),
                                    leading = { LeadingIcon(section.icon, tint = section.tint, background = section.bg) },
                                    showChevron = true,
                                    onClick = { onItem(issue.itemId) },
                                )
                            }
                        }
                    }
                }
            }
            if (report.duplicates.isNotEmpty()) {
                item(key = "duplicates") {
                    QpGroup(title = "${stringResource(R.string.check_duplicates)} · ${report.duplicates.size}") {
                        report.duplicates.forEach { group ->
                            item {
                                val first = group.items.first()
                                val username = viewModel.item(first.itemId)?.subtitle.orEmpty()
                                QpRow(
                                    title = first.title.ifBlank { stringResource(R.string.check_untitled) },
                                    subtitle = listOf(username, pluralStringResource(R.plurals.check_detail_duplicate, group.items.size, group.items.size))
                                        .filter { it.isNotBlank() }.joinToString(" · "),
                                    leading = { LeadingIcon(Icons.Filled.FileCopy, tint = ext.textMed, background = MaterialTheme.colorScheme.surfaceContainer) },
                                    showChevron = true,
                                    onClick = { merging = group.key },
                                )
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.check_excluded_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.textLow,
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                )
            }
        }
    }
    merging?.let { key ->
        val group = report.duplicates.firstOrNull { it.key == key }
        if (group == null) {
            LaunchedEffect(key) { merging = null }
        } else {
            MergeSheet(
                group = group,
                item = viewModel::item,
                hasTrash = hasTrash,
                readOnly = readOnly,
                onOpen = { merging = null; onItem(it) },
                onMerge = { keepId ->
                    viewModel.merge(keepId, group.items.map { it.itemId }) {
                        merging = null
                        toast(uiText(R.string.check_merged))
                    }
                },
                onDismiss = { merging = null },
            )
        }
    }
    limitReached?.let { LimitReachedDialog(it, onDismiss = viewModel::dismissLimit) }
}

/**
 * One set of duplicates: open each entry, or choose the one to keep and merge the rest into it.
 * The others go to the trash with their attachments and history.
 */
@Composable
private fun MergeSheet(
    group: DuplicateGroup,
    item: (String) -> VaultItem?,
    hasTrash: Boolean,
    readOnly: Boolean,
    onOpen: (String) -> Unit,
    onMerge: (keepId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var keep by rememberSaveable(group.key) { mutableStateOf(group.items.first().itemId) }
    val effectiveKeep = group.items.firstOrNull { it.itemId == keep }?.itemId ?: group.items.first().itemId
    var confirming by remember { mutableStateOf(false) }
    QpModalSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.check_merge_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.check_merge_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.ext.textMed,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            Spacer(Modifier.height(12.dp))
            QpGroup {
                group.items.forEach { issue ->
                    val entry = item(issue.itemId)
                    item {
                        QpRow(
                            title = issue.title.ifBlank { stringResource(R.string.check_untitled) },
                            subtitle = listOfNotNull(
                                entry?.subtitle?.takeIf { it.isNotBlank() },
                                entry?.let { stringResource(R.string.check_merge_changed, formatDate(it.updatedAt)) },
                                entry?.attachments?.size?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.check_merge_attachments, it, it) },
                            ).joinToString(" · "),
                            leading = { RadioButton(selected = effectiveKeep == issue.itemId, onClick = { keep = issue.itemId }) },
                            trailing = {
                                IconButton(onClick = { onOpen(issue.itemId) }) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.check_merge_open), tint = MaterialTheme.ext.textMed)
                                }
                            },
                            onClick = { keep = issue.itemId },
                        )
                    }
                }
            }
            if (!readOnly) {
                Spacer(Modifier.height(16.dp))
                Button(onClick = { confirming = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.check_merge_keep_selected))
                }
            }
        }
    }
    if (confirming) {
        val others = group.items.size - 1
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.check_merge_confirm_title)) },
            text = {
                Text(
                    if (hasTrash) pluralStringResource(R.plurals.check_merge_confirm_trash, others, others)
                    else pluralStringResource(R.plurals.check_merge_confirm_delete, others, others),
                )
            },
            confirmButton = {
                TextButton(onClick = { confirming = false; onMerge(effectiveKeep) }) {
                    Text(stringResource(R.string.check_merge), color = if (hasTrash) MaterialTheme.colorScheme.primary else MaterialTheme.ext.danger)
                }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun ScoreCard(report: SecurityReport) {
    val color = when {
        report.score >= 90 -> MaterialTheme.colorScheme.primary
        report.score >= 60 -> MaterialTheme.ext.warn
        else -> MaterialTheme.ext.danger
    }
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(88.dp)) {
                val stroke = 9.dp.toPx()
                drawArc(track, 0f, 360f, false, style = Stroke(stroke))
                drawArc(color, -90f, 360f * report.score / 100f, false, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${report.score}", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.ext.textHigh)
                Text(stringResource(R.string.check_grade, report.grade), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.ext.textMed)
            }
        }
        Spacer(Modifier.width(18.dp))
        Column {
            Text(
                when {
                    report.total == 0 -> stringResource(R.string.check_nothing_yet)
                    report.issueCount == 0 -> stringResource(R.string.check_all_clear)
                    report.score >= 75 -> stringResource(R.string.check_mostly_healthy)
                    else -> stringResource(R.string.check_needs_attention)
                },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.ext.textHigh,
            )
            Text(
                if (report.total == 0) {
                    stringResource(R.string.check_empty_text)
                } else {
                    pluralStringResource(R.plurals.check_summary, report.issueCount, report.issueCount, report.total)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.ext.textMed,
            )
        }
    }
}

/** The line under an issue: how weak, how many share it, how short, or how old. */
@Composable
private fun issueDetail(issue: SecurityIssue): String =
    when (issue.kind) {
        IssueKind.WEAK -> issue.level?.labelRes()?.let { stringResource(it) }.orEmpty()
        IssueKind.REUSED -> pluralStringResource(R.plurals.check_detail_reused, issue.count, issue.count)
        IssueKind.SHORT -> pluralStringResource(R.plurals.check_detail_short, issue.count, issue.count)
        IssueKind.OLD -> pluralStringResource(R.plurals.check_detail_old, issue.count, issue.count)
        IssueKind.EXPIRED -> stringResource(IssueKind.EXPIRED.labelRes())
        IssueKind.EXPIRING_SOON -> pluralStringResource(R.plurals.check_detail_expiring, issue.count, issue.count)
        IssueKind.DUPLICATE -> pluralStringResource(R.plurals.check_detail_duplicate, issue.count, issue.count)
    }
