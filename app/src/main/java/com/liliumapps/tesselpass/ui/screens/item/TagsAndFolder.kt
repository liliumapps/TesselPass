package com.liliumapps.tesselpass.ui.screens.item

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.pluralStringResource
import com.liliumapps.tesselpass.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.VaultLimits
import com.liliumapps.tesselpass.ui.design.LeadingIcon
import com.liliumapps.tesselpass.ui.design.QpBadge
import com.liliumapps.tesselpass.ui.design.QpGroup
import com.liliumapps.tesselpass.ui.design.QpRow
import com.liliumapps.tesselpass.ui.design.ReadOnlyMark
import com.liliumapps.tesselpass.ui.design.SearchBox
import com.liliumapps.tesselpass.ui.theme.ext

/** How many earlier tags to offer before anything is typed. */
private const val IDLE_SUGGESTIONS = 8

/**
 * Tags typed straight into the box they collect in. Enter or a comma adds what's typed; tags
 * used elsewhere in the vault are offered as you type (or, before typing, the most used ones).
 * Tags in [readOnlyTagKeys] (past the free limits) are offered with a lock.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagField(
    tags: List<String>,
    knownTags: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    readOnlyTagKeys: Set<String> = emptySet(),
) {
    var draft by rememberSaveable { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val commit = { text: String -> if (text.isNotBlank()) onAdd(text); draft = "" }

    val query = draft.trim()
    val unused = knownTags.filter { known -> tags.none { it.equals(known, ignoreCase = true) } }
    // All the tags offered, then the first few unless "+N" was tapped to see the rest.
    var showAll by rememberSaveable { mutableStateOf(false) }
    val matches = if (query.isEmpty()) {
        unused
    } else {
        val starts = unused.filter { it.startsWith(query, ignoreCase = true) }
        starts + unused.filter { it.contains(query, ignoreCase = true) && it !in starts }
    }
    val suggestions = if (showAll) matches else matches.take(IDLE_SUGGESTIONS)
    val hidden = matches.size - suggestions.size
    val isNew = query.isNotEmpty() && knownTags.none { it.equals(query, ignoreCase = true) } &&
        tags.none { it.equals(query, ignoreCase = true) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .background(MaterialTheme.ext.card, MaterialTheme.shapes.large)
                .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large) else Modifier)
                .clickable(indication = null, interactionSource = null) { focus.requestFocus() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            tags.forEach { tag ->
                InputChip(
                    selected = true,
                    onClick = { onRemove(tag) },
                    label = { Text(tag) },
                    trailingIcon = { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.tags_remove, tag), modifier = Modifier.size(16.dp)) },
                    shape = CircleShape,
                    colors = InputChipDefaults.inputChipColors(selectedContainerColor = MaterialTheme.ext.accentSoft),
                    border = null,
                )
            }
            Box(Modifier.weight(1f).widthIn(min = 96.dp).heightIn(min = 32.dp), contentAlignment = Alignment.CenterStart) {
                if (draft.isEmpty()) {
                    Text(
                        stringResource(if (tags.isEmpty()) R.string.tags_placeholder else R.string.tags_add_another),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.ext.textLow,
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { typed ->
                        // A comma or semicolon ends a tag, as in KeePass.
                        if (typed.any { it == ',' || it == ';' }) commit(typed) else draft = typed
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.ext.textHigh),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { commit(draft) }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .onFocusChanged { focused = it.isFocused },
                )
            }
        }
        if (isNew || suggestions.isNotEmpty() || hidden > 0) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (isNew) {
                    SuggestionChip(
                        onClick = { commit(query) },
                        label = { Text(stringResource(R.string.tags_add_new, query)) },
                        icon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        shape = CircleShape,
                        colors = SuggestionChipDefaults.suggestionChipColors(iconContentColor = MaterialTheme.colorScheme.primary),
                    )
                }
                suggestions.forEach { tag ->
                    SuggestionChip(
                        onClick = { commit(tag) },
                        label = { Text(tag) },
                        icon = {
                            if (VaultLimits.tagKey(tag) in readOnlyTagKeys) {
                                ReadOnlyMark()
                            } else {
                                Icon(Icons.Filled.Tag, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        },
                        shape = CircleShape,
                    )
                }
                if (hidden > 0) {
                    val more = pluralStringResource(R.plurals.tags_show_more, hidden, hidden)
                    SuggestionChip(
                        onClick = { showAll = true },
                        label = { Text("+$hidden") },
                        modifier = Modifier.semantics { contentDescription = more },
                        shape = CircleShape,
                        colors = SuggestionChipDefaults.suggestionChipColors(labelColor = MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}

/**
 * Choose the item's folder, or type a new name to make one. A new folder is only created when
 * the item is saved. Folders in [readOnlyIds] (past the free limits) are marked with a lock.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderPickerSheet(
    folders: List<Folder>,
    newFolder: Folder?,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
    readOnlyIds: Set<String> = emptySet(),
) {
    var query by rememberSaveable { mutableStateOf("") }
    val all = folders + listOfNotNull(newFolder)
    val q = query.trim()
    val shown = if (q.isEmpty()) all else all.filter { it.name.contains(q, ignoreCase = true) || it.path.contains(q, ignoreCase = true) }
    val exact = all.any { it.name.equals(q, ignoreCase = true) || it.path.equals(q, ignoreCase = true) }

    QpModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                // Keyboard or navigation bar, whichever is taller (not both).
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(stringResource(R.string.folder_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 6.dp))
            Spacer(Modifier.height(12.dp))
            SearchBox(
                query = query,
                onQuery = { query = it },
                placeholder = stringResource(if (all.isEmpty()) R.string.folder_new_name else R.string.folder_find_or_create),
                onSearch = { if (q.isNotEmpty() && !exact) { onCreate(q); onDismiss() } },
            )
            Spacer(Modifier.height(12.dp))
            QpGroup {
                if (q.isNotEmpty() && !exact) {
                    item {
                        QpRow(
                            title = stringResource(R.string.folder_create, q),
                            subtitle = stringResource(R.string.folder_create_subtitle),
                            titleColor = MaterialTheme.colorScheme.primary,
                            leading = { LeadingIcon(Icons.Filled.CreateNewFolder, tint = MaterialTheme.colorScheme.primary, background = MaterialTheme.ext.accentSoft) },
                            onClick = { onCreate(q); onDismiss() },
                        )
                    }
                }
                if (q.isEmpty()) {
                    item {
                        QpRow(
                            title = stringResource(R.string.folder_none),
                            leading = { LeadingIcon(Icons.Filled.FolderOff) },
                            trailing = { if (selectedId == null) Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.primary) },
                            onClick = { onSelect(null); onDismiss() },
                        )
                    }
                }
                shown.forEach { folder ->
                    item {
                        val parentPath = folder.path.substringBeforeLast(" / ", missingDelimiterValue = "").takeIf { folder.isNested }
                        val indent = if (q.isEmpty()) (folder.depth.coerceAtMost(4) * 14).dp else 0.dp
                        androidx.compose.foundation.layout.Box(Modifier.padding(start = indent)) {
                            QpRow(
                                title = folder.name,
                                subtitle = parentPath,
                                leading = { LeadingIcon(Icons.Filled.Folder) },
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (folder.id == newFolder?.id) QpBadge(stringResource(R.string.folder_new_badge))
                                        if (folder.id in readOnlyIds) ReadOnlyMark()
                                        if (folder.id == selectedId) Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.primary)
                                    }
                                },
                                onClick = { onSelect(folder.id); onDismiss() },
                            )
                        }
                    }
                }
            }
            if (all.isEmpty() && q.isEmpty()) {
                Text(
                    stringResource(R.string.folder_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.ext.textLow,
                    modifier = Modifier.padding(start = 6.dp, top = 8.dp),
                )
            }
        }
    }
}
