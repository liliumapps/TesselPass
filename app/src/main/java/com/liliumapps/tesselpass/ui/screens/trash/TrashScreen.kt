package com.liliumapps.tesselpass.ui.screens.trash

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.ShowErrors
import com.liliumapps.tesselpass.ui.label
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.ui.design.EmptyState
import com.liliumapps.tesselpass.ui.design.ItemMark
import com.liliumapps.tesselpass.ui.design.PageColumn
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.screens.item.formatDate
import com.liliumapps.tesselpass.ui.theme.ext

/** The KeePass recycle bin: restore items, or delete them for good. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(onBack: () -> Unit, viewModel: TrashViewModel = hiltViewModel()) {
    ShowErrors(viewModel.errors)
    val items by viewModel.trashItems.collectAsStateWithLifecycle()
    val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
    var confirmEmpty by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<VaultItem?>(null) }
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            QpTopBar(title = stringResource(R.string.settings_trash), onBack = onBack) {
                if (items.isNotEmpty() && !readOnly) TextButton(onClick = { confirmEmpty = true }) { Text(stringResource(R.string.trash_action_empty), color = MaterialTheme.ext.danger) }
            }
        },
    ) { padding ->
        PageColumn(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            if (items.isEmpty()) {
                EmptyState(Icons.Outlined.Delete, stringResource(R.string.trash_empty_title), stringResource(R.string.trash_empty_text))
            } else {
                QpGroup(footer = stringResource(R.string.trash_footer)) {
                    items.forEach { item ->
                        item {
                            QpRow(
                                title = item.title.ifBlank { stringResource(R.string.trash_untitled) },
                                subtitle = item.deletedAt?.let { stringResource(R.string.trash_deleted_on, formatDate(it)) } ?: item.type.label(),
                                leading = { ItemMark(item) },
                                trailing = if (!readOnly) {
                                    {
                                        IconButton(onClick = { viewModel.restore(item.id) }) { Icon(Icons.Filled.RestoreFromTrash, contentDescription = stringResource(R.string.action_restore), tint = MaterialTheme.colorScheme.primary) }
                                        IconButton(onClick = { deleting = item }) { Icon(Icons.Filled.DeleteForever, contentDescription = stringResource(R.string.trash_delete_forever), tint = MaterialTheme.ext.danger) }
                                    }
                                } else null,
                            )
                        }
                    }
                }
            }
        }
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text(stringResource(R.string.trash_empty_confirm_title)) },
            text = { Text(pluralStringResource(R.plurals.trash_empty_confirm_text, items.size, items.size)) },
            confirmButton = { TextButton(onClick = { viewModel.emptyTrash(); confirmEmpty = false }) { Text(stringResource(R.string.trash_action_empty), color = MaterialTheme.ext.danger) } },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.trash_delete_title, item.title.ifBlank { stringResource(R.string.trash_untitled) })) },
            text = { Text(stringResource(R.string.trash_delete_text)) },
            confirmButton = { TextButton(onClick = { viewModel.deleteForever(item.id); deleting = null }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.ext.danger) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
