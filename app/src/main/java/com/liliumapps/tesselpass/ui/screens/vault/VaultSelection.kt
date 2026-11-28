package com.liliumapps.tesselpass.ui.screens.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.domain.VaultLimits
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import com.liliumapps.tesselpass.ui.screens.item.TagField
import com.liliumapps.tesselpass.ui.theme.ext

/** The top bar while items are selected: done, how many, and select all. Actions are in [SelectionActionBar]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectionTopBar(
    count: Int,
    canSelectAll: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
) {
    val background = MaterialTheme.ext.appBackground
    TopAppBar(
        title = {
            Text(
                pluralStringResource(R.plurals.vault_selected_count, count, count),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.vault_selection_done)) }
        },
        actions = {
            if (canSelectAll) {
                TextButton(onClick = onSelectAll) {
                    Icon(Icons.Filled.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.vault_select_all))
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = background,
            scrolledContainerColor = background,
            titleContentColor = MaterialTheme.ext.textHigh,
            navigationIconContentColor = MaterialTheme.ext.textHigh,
            actionIconContentColor = MaterialTheme.ext.textHigh,
        ),
    )
}

/**
 * What can be done to the selection, each action with its name under its icon. It takes the
 * place of the home bar while selecting.
 */
@Composable
internal fun SelectionActionBar(
    allFavorite: Boolean,
    onFavorite: () -> Unit,
    onMove: () -> Unit,
    onTags: () -> Unit,
    onTrash: () -> Unit,
    trashLabel: Int,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        SelectionAction(
            icon = if (allFavorite) Icons.Filled.StarBorder else Icons.Filled.Star,
            label = stringResource(if (allFavorite) R.string.vault_action_unfavourite else R.string.vault_action_favourite),
            onClick = onFavorite,
        )
        SelectionAction(Icons.AutoMirrored.Filled.DriveFileMove, stringResource(R.string.vault_action_move), onMove)
        SelectionAction(Icons.Filled.Tag, stringResource(R.string.vault_edit_tags), onTags)
        SelectionAction(Icons.Filled.Delete, stringResource(trashLabel), onTrash, tint = MaterialTheme.ext.danger)
    }
}

@Composable
private fun RowScope.SelectionAction(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = MaterialTheme.ext.textHigh) {
    Column(
        Modifier
            .weight(1f)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick, role = Role.Button)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Tags for the selected items: type or pick tags to add to all of them, and tap tags they
 * already carry to take them off all of them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SelectionTagsSheet(
    items: List<VaultItem>,
    knownTags: List<String>,
    readOnlyTagKeys: Set<String>,
    onApply: (add: List<String>, remove: List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var adding by rememberSaveable { mutableStateOf(listOf<String>()) }
    var removing by rememberSaveable { mutableStateOf(listOf<String>()) }
    // Tags on the selection, most used first, with how many of the items carry each.
    val present = items.flatMap { it.tags.distinctBy(VaultLimits::tagKey) }
        .groupBy(VaultLimits::tagKey)
        .values
        .sortedByDescending { it.size }
        .map { it.first() to it.size }

    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(stringResource(R.string.vault_tags_title), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(4.dp))
            Text(pluralStringResource(R.plurals.vault_tags_for, items.size, items.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ext.textMed)
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.vault_tags_add), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.ext.textMed)
            Spacer(Modifier.height(8.dp))
            TagField(
                tags = adding,
                knownTags = knownTags,
                onAdd = { tag ->
                    val t = tag.trim()
                    if (t.isNotEmpty() && adding.none { VaultLimits.tagKey(it) == VaultLimits.tagKey(t) }) adding = adding + t
                    removing = removing.filter { VaultLimits.tagKey(it) != VaultLimits.tagKey(t) }
                },
                onRemove = { tag -> adding = adding - tag },
                readOnlyTagKeys = readOnlyTagKeys,
            )
            if (present.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Text(stringResource(R.string.vault_tags_remove), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.ext.textMed)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    present.forEach { (tag, count) ->
                        val off = removing.any { VaultLimits.tagKey(it) == VaultLimits.tagKey(tag) }
                        FilterChip(
                            selected = off,
                            onClick = {
                                removing = if (off) removing.filter { VaultLimits.tagKey(it) != VaultLimits.tagKey(tag) } else removing + tag
                                if (!off) adding = adding.filter { VaultLimits.tagKey(it) != VaultLimits.tagKey(tag) }
                            },
                            label = {
                                Text(
                                    if (count < items.size) "$tag · $count" else tag,
                                    textDecoration = if (off) TextDecoration.LineThrough else null,
                                )
                            },
                            leadingIcon = {
                                Icon(if (off) Icons.Filled.Close else Icons.Filled.Tag, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            shape = CircleShape,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.ext.dangerSoft,
                                selectedLabelColor = MaterialTheme.ext.danger,
                                selectedLeadingIconColor = MaterialTheme.ext.danger,
                            ),
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { onApply(adding, removing) },
                enabled = adding.isNotEmpty() || removing.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.vault_tags_apply)) }
        }
    }
}
