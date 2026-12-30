package com.liliumapps.tesselpass.ui.screens.folders

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.ShowErrors
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.ui.design.EmptyState
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.LimitReachedDialog
import com.liliumapps.tesselpass.ui.design.ReadOnlyMark
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.QpTopBar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import com.liliumapps.tesselpass.ui.theme.FolderDotColors
import com.liliumapps.tesselpass.ui.theme.folderDotColor
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * Folders are KeePass groups; deleting one moves its items up a level. Folders past the free
 * limits are marked read-only: they can be deleted, but not renamed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoldersScreen(onBack: () -> Unit, viewModel: FoldersViewModel = hiltViewModel()) {
    ShowErrors(viewModel.errors)
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val counts by viewModel.folderCounts.collectAsStateWithLifecycle()
    val readOnly by viewModel.readOnlyIds.collectAsStateWithLifecycle()
    val vaultReadOnly by viewModel.vaultReadOnly.collectAsStateWithLifecycle()
    val limitReached by viewModel.limitReached.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Folder?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Folder?>(null) }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            QpTopBar(title = stringResource(R.string.folders_title), onBack = onBack) {
                if (!vaultReadOnly) {
                    IconButton(onClick = { if (viewModel.canCreate()) creating = true }) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.folders_new)) }
                }
            }
        },
    ) { padding ->
        PageColumn(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            if (folders.isEmpty()) {
                EmptyState(Icons.Outlined.FolderOpen, stringResource(R.string.folders_empty_title), stringResource(R.string.folders_empty_text))
            } else {
                QpGroup(footer = if (readOnly.isEmpty()) null else pluralStringResource(R.plurals.limits_folder_read_only, folders.size - readOnly.size, folders.size - readOnly.size)) {
                    folders.forEach { folder ->
                        item {
                            val itemCountText = counts[folder.id]?.let { pluralStringResource(R.plurals.folders_item_count, it, it) } ?: stringResource(R.string.folders_empty)
                            val parentPath = folder.path.substringBeforeLast(" / ", missingDelimiterValue = "").takeIf { folder.isNested }
                            val subtitle = if (parentPath != null) "$parentPath · $itemCountText" else itemCountText
                            val indent = (folder.depth.coerceAtMost(4) * 16).dp
                            Box(Modifier.padding(start = indent)) {
                                QpRow(
                                    title = folder.name,
                                    subtitle = subtitle,
                                    leading = {
                                        val dot = if (folder.colorIndex == 0) MaterialTheme.colorScheme.primary else folderDotColor(folder.colorIndex)
                                        LeadingIcon(Icons.Filled.Folder, tint = dot, background = dot.copy(alpha = 0.16f))
                                    },
                                    trailing = {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            if (folder.id in readOnly) ReadOnlyMark()
                                            if (!vaultReadOnly) {
                                                IconButton(onClick = { deleting = folder }) { Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.folders_delete_named, folder.name), tint = MaterialTheme.ext.textMed) }
                                            }
                                        }
                                    },
                                    onClick = if (vaultReadOnly) null else ({ if (viewModel.canEdit(folder)) editing = folder }),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating || editing != null) {
        var name by remember(editing) { mutableStateOf(editing?.name.orEmpty()) }
        var colorIndex by remember(editing) { mutableIntStateOf(editing?.colorIndex ?: 0) }
        var parentId by remember(editing) { mutableStateOf(editing?.parentId) }
        var searchable by remember(editing) { mutableStateOf(editing?.searchable ?: true) }
        var parentMenu by remember { mutableStateOf(false) }
        val parentChoices = remember(folders, editing) { viewModel.parentChoices(editing) }
        val topLevelLabel = stringResource(R.string.folders_parent_top_level)
        val selectedParentLabel = parentChoices.firstOrNull { it.id == parentId }?.path ?: topLevelLabel
        @OptIn(ExperimentalLayoutApi::class)
        AlertDialog(
            onDismissRequest = { creating = false; editing = null },
            title = { Text(stringResource(if (editing == null) R.string.folders_new else R.string.folders_rename)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    QpTextField(value = name, onValueChange = { name = it }, label = stringResource(R.string.folders_name))
                    if (parentChoices.isNotEmpty()) {
                        Box {
                            QpRow(
                                title = stringResource(R.string.folders_parent),
                                subtitle = selectedParentLabel,
                                trailing = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = MaterialTheme.ext.textMed) },
                                onClick = { parentMenu = true },
                            )
                            DropdownMenu(expanded = parentMenu, onDismissRequest = { parentMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(topLevelLabel) },
                                    onClick = { parentId = null; parentMenu = false },
                                )
                                parentChoices.forEach { candidate ->
                                    DropdownMenuItem(
                                        text = { Text(candidate.path) },
                                        onClick = { parentId = candidate.id; parentMenu = false },
                                    )
                                }
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        FolderDotColors.forEachIndexed { idx, swatch ->
                            val selected = idx == colorIndex
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .then(if (selected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                                    .clickable { colorIndex = idx },
                            )
                        }
                    }
                    com.liliumapps.tesselpass.ui.design.QpSwitchRow(
                        title = stringResource(R.string.folders_searchable),
                        checked = searchable,
                        onCheckedChange = { searchable = it },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.saveFolder(editing, name.trim(), colorIndex, parentId, searchable); creating = false; editing = null }, enabled = name.isNotBlank()) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { creating = false; editing = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    limitReached?.let { LimitReachedDialog(it, onDismiss = viewModel::dismissLimit) }
    deleting?.let { folder ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.folders_delete_title, folder.name)) },
            text = { Text(stringResource(R.string.folders_delete_text)) },
            confirmButton = { TextButton(onClick = { viewModel.deleteFolder(folder.id); deleting = null }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.ext.danger) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
