package com.liliumapps.tesselpass.ui.screens.vault

import com.liliumapps.tesselpass.util.systemConfirmsCopy
import androidx.compose.animation.AnimatedVisibility
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.liliumapps.tesselpass.ui.screens.item.FolderPickerSheet
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import com.liliumapps.tesselpass.ui.design.QpModalSheet
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.SecurityAnalyzer
import com.liliumapps.tesselpass.domain.SortOrder
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.domain.VaultView
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.ShowErrors
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.asString
import com.liliumapps.tesselpass.ui.label
import com.liliumapps.tesselpass.ui.labelRes
import com.liliumapps.tesselpass.ui.rememberUiToast
import com.liliumapps.tesselpass.ui.uiPlural
import com.liliumapps.tesselpass.ui.uiText
import com.liliumapps.tesselpass.ui.design.BadgeTone
import com.liliumapps.tesselpass.ui.design.EmptyState
import com.liliumapps.tesselpass.ui.design.LimitReachedDialog
import com.liliumapps.tesselpass.ui.design.Monogram
import com.liliumapps.tesselpass.ui.design.ItemMark
import com.liliumapps.tesselpass.ui.design.QpBadge
import com.liliumapps.tesselpass.ui.design.QpTextField
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.SearchBox
import com.liliumapps.tesselpass.ui.design.SectionHeader
import com.liliumapps.tesselpass.ui.design.icon
import com.liliumapps.tesselpass.ui.design.sensitiveData
import com.liliumapps.tesselpass.ui.screens.home.HomeBarClearance
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.ui.design.paperDotGrid
import com.liliumapps.tesselpass.ui.theme.ext

/**
 * The vault list: search (with a filter button), folder tabs, then items. Swipe sideways on the
 * list to move between folders. New and Lock live in the home bar below.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(
    onItem: (String) -> Unit,
    onAdd: (ItemType?, String?) -> Unit,
    onSettings: () -> Unit,
    showNewItem: Boolean,
    onNewItemClosed: () -> Unit,
    viewModel: VaultViewModel = hiltViewModel(),
    onAddFromTemplate: (templateId: String, folder: String?) -> Unit = { _, _ -> },
    onManageTemplates: () -> Unit = {},
    onImportExport: () -> Unit = {},
    /** Whether items are being selected, so the home bar can make way for the actions. */
    onSelectingChange: (Boolean) -> Unit = {},
    /** Pro: show the full-height left-side notebook folder rail instead of top horizontal tabs. */
    sideFolderRail: Boolean = false,
    /** Set by the Search launcher shortcut: focus the search box once, then [onSearchFocused]. */
    focusSearch: Boolean = false,
    onSearchFocused: () -> Unit = {},
) {
    ShowErrors(viewModel.errors)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val vaultName by viewModel.vaultName.collectAsStateWithLifecycle()
    val toast = rememberUiToast()
    val focus = LocalFocusManager.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var sortMenu by remember { mutableStateOf(false) }
    var filterSheet by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var editingFolder by remember { mutableStateOf<com.liliumapps.tesselpass.domain.Folder?>(null) }
    val hasTrash by viewModel.hasTrash.collectAsStateWithLifecycle()
    val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
    val isExternalFile by viewModel.isExternalFile.collectAsStateWithLifecycle()
    // Without a trash, deleting from the list is for good, so it's confirmed first.
    var deletingForGood by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(focusSearch) {
        if (focusSearch) {
            runCatching { searchFocusRequester.requestFocus() }
            onSearchFocused()
        }
    }
    // Selection mode: the ids picked for a bulk action. Empty means not selecting.
    var picked by rememberSaveable { mutableStateOf(setOf<String>()) }
    // Items that went to the trash or vanished in a merge drop out of the selection.
    val selectedItems = viewModel.items(picked).filter { !it.deleted }
    val selected = selectedItems.map { it.id }.toSet()
    val selecting = selected.isNotEmpty()
    var moveSheet by remember { mutableStateOf(false) }
    var tagsSheet by remember { mutableStateOf(false) }
    var trashingSelected by remember { mutableStateOf(false) }
    val clearSelection = { picked = emptySet() }
    val toggle = { id: String -> picked = if (id in selected) selected - id else selected + id }
    BackHandler(enabled = selecting) { clearSelection() }
    // The home bar steps aside for the selection's action bar.
    LaunchedEffect(selecting) { onSelectingChange(selecting) }
    DisposableEffect(Unit) { onDispose { onSelectingChange(false) } }
    // Folder ids (and "none") folded shut in the folders view.
    var collapsed by rememberSaveable { mutableStateOf(setOf<String>()) }
    // One page per folder tab: the list follows the finger, and the tabs follow the pages.
    val tabs = state.tabs
    val pager = rememberPagerState(initialPage = tabs.indexOf(state.tab).coerceAtLeast(0)) { tabs.size }
    LaunchedEffect(pager, tabs) {
        // Only real page changes: when the folder list changes, the other effect re-aims the pager.
        snapshotFlow { pager.settledPage }.drop(1).collect { page -> tabs.getOrNull(page)?.let(viewModel::setTab) }
    }
    LaunchedEffect(state.tab, tabs) {
        val target = tabs.indexOf(state.tab)
        if (target >= 0 && target != pager.currentPage && !pager.isScrollInProgress) {
            // Instant jump when using side folder tabs or jumping multiple folders (avoids composing every page in between).
            if (sideFolderRail || kotlin.math.abs(target - pager.currentPage) > 1) {
                pager.scrollToPage(target)
            } else {
                pager.animateScrollToPage(target)
            }
        }
    }

    Row(Modifier.fillMaxSize()) {
    if (sideFolderRail && !selecting) {
        SideFolderRail(
            state = state,
            selectedPage = pager.currentPage,
            favoritesActive = state.filter == VaultFilter.Favorites,
            onSelectTab = viewModel::setTab,
            onToggleFavorites = {
                if (state.filter == VaultFilter.Favorites) {
                    viewModel.setFilter(VaultFilter.All)
                } else {
                    viewModel.setTab(FolderTab.All)
                    viewModel.setFilter(VaultFilter.Favorites)
                }
            },
            onLongPressFolder = { if (!readOnly) editingFolder = it },
        )
    }
    Scaffold(
        modifier = Modifier.weight(1f).nestedScroll(scroll.nestedScrollConnection),
        bottomBar = {
            if (selecting) {
                SelectionActionBar(
                    allFavorite = selectedItems.all { it.favorite },
                    onFavorite = {
                        val favorite = !selectedItems.all { it.favorite }
                        viewModel.setFavorite(selected, favorite) {
                            toast(uiText(if (favorite) R.string.vault_selection_favourited else R.string.vault_selection_unfavourited))
                        }
                    },
                    onMove = { moveSheet = true },
                    onTags = { tagsSheet = true },
                    onTrash = { trashingSelected = true },
                    trashLabel = if (hasTrash) R.string.vault_action_trash else R.string.action_delete,
                )
            }
        },
        containerColor = Color.Transparent,
        topBar = {
            if (selecting) {
                val pageItems = state.itemsIn(tabs.getOrElse(pager.currentPage) { FolderTab.All })
                SelectionTopBar(
                    count = selected.size,
                    canSelectAll = pageItems.any { it.id !in selected },
                    onClose = clearSelection,
                    onSelectAll = { picked = selected + pageItems.map { it.id } },
                )
                return@Scaffold
            }
            QpTopBar(title = vaultName ?: stringResource(R.string.unlock_vault_default), large = true, scrollBehavior = scroll, titleColor = MaterialTheme.colorScheme.primary,
                // Bigger than other screens' titles, so the shrink into the toolbar has room to read.
                titleStart = 20.dp,
                largeTitleStyle = MaterialTheme.typography.headlineLarge.copy(fontSize = 36.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold),
            ) {
                if (state.folders.isNotEmpty()) {
                    IconButton(onClick = { viewModel.setView(if (state.view == VaultView.LIST) VaultView.FOLDERS else VaultView.LIST) }) {
                        if (state.view == VaultView.LIST) {
                            Icon(Icons.Filled.FolderCopy, contentDescription = stringResource(R.string.vault_group_by_folder))
                        } else {
                            Icon(Icons.AutoMirrored.Filled.ViewList, contentDescription = stringResource(R.string.vault_show_as_list))
                        }
                    }
                }
                Box {
                    IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.vault_sort)) }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        SortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = { Text(stringResource(order.labelRes())) },
                                onClick = { viewModel.setSortOrder(order); sortMenu = false },
                                trailingIcon = if (order == state.sortOrder) ({ Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) }) else null,
                            )
                        }
                    }
                }
                if (isExternalFile) {
                    IconButton(onClick = { viewModel.reloadFromFile(toast) }) {
                        Icon(Icons.Filled.Sync, contentDescription = stringResource(R.string.settings_reload_file))
                    }
                }
                IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.vault_settings)) }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SearchField(
                query = state.query,
                onQuery = viewModel::setQuery,
                placeholder = pluralStringResource(R.plurals.vault_search_placeholder, state.totalCount, state.totalCount),
                filterActive = state.filter != VaultFilter.All,
                onFilter = { filterSheet = true },
                onFocus = { searching = it },
                focusRequester = searchFocusRequester,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            if (state.folders.isNotEmpty() && !sideFolderRail) {
                FolderTabs(state, selected = pager.currentPage, onTab = viewModel::setTab, onNewFolder = if (readOnly) null else ({ newFolder = true }))
            }
            AnimatedVisibility(visible = searching) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(com.liliumapps.tesselpass.domain.VaultSearch.QUICK_OPERATORS, key = { "op:$it" }) { op ->
                        val active = !op.endsWith(":") && state.query.lowercase().split(Regex("\\s+")).contains(op)
                        FilterChip(
                            selected = active,
                            onClick = {
                                val next = if (active) {
                                    state.query.split(Regex("\\s+")).filterNot { it.equals(op, ignoreCase = true) }.joinToString(" ")
                                } else {
                                    val prefix = state.query.trimEnd()
                                    if (prefix.isEmpty()) op else "$prefix $op"
                                }
                                viewModel.setQuery(next)
                            },
                            label = { Text(op) },
                            shape = CircleShape,
                        )
                    }
                    items(state.tags, key = { it }) { tag ->
                        val on = state.filter == VaultFilter.Tag(tag)
                        FilterChip(
                            selected = on,
                            onClick = { viewModel.setFilter(if (on) VaultFilter.All else VaultFilter.Tag(tag)) },
                            label = { Text(tag) },
                            leadingIcon = { Icon(Icons.Filled.Tag, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            shape = CircleShape,
                        )
                    }
                }
            }
            // A filter from the sheet or the tag row stays visible, so it's never on unseen.
            if (state.filter != VaultFilter.All && !(searching && state.filter is VaultFilter.Tag)) {
                ActiveFilter(state.filter, onClear = { viewModel.setFilter(VaultFilter.All) })
            }
            if (readOnly) {
                com.liliumapps.tesselpass.ui.design.InfoNote(
                    stringResource(R.string.vault_read_only_banner),
                    tone = BadgeTone.Warn,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = !searching && tabs.size > 1,
                beyondViewportPageCount = 1,
                key = { page -> tabs.getOrNull(page)?.let(state::tabLabel).toString() + page },
            ) { page ->
                val tab = tabs.getOrElse(page) { FolderTab.All }
                PageList(
                    state = state,
                    tab = tab,
                    items = state.itemsIn(tab),
                    collapsed = collapsed,
                    onToggle = { key -> collapsed = if (key in collapsed) collapsed - key else collapsed + key },
                    onItem = { id -> if (selecting) toggle(id) else onItem(id) },
                    selected = selected,
                    onSelect = toggle,
                    onCopy = { item, copied, value, sensitive -> viewModel.copyForItem(item, value, sensitive); if (!systemConfirmsCopy) toast(uiText(copied)) },
                    onFavorite = { viewModel.toggleFavorite(it, System.currentTimeMillis()) },
                    onImportExport = onImportExport,
                    readOnly = readOnly,
                    trashLabel = if (hasTrash) R.string.vault_move_to_trash else R.string.action_delete,
                    onTrash = {
                        if (hasTrash) {
                            viewModel.moveToTrash(it, System.currentTimeMillis())
                            toast(uiText(R.string.vault_moved_to_trash))
                        } else {
                            deletingForGood = it
                        }
                    },
                )
            }
        }
    }
    } // end Row(sideFolderRail + Scaffold)

    editingFolder?.let { folder ->
        var name by remember(folder) { mutableStateOf(folder.name) }
        var colorIndex by remember(folder) { mutableIntStateOf(folder.colorIndex) }
        @OptIn(ExperimentalLayoutApi::class)
        AlertDialog(
            onDismissRequest = { editingFolder = null },
            title = { Text(stringResource(R.string.folders_rename)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    QpTextField(value = name, onValueChange = { name = it }, label = stringResource(R.string.folders_name))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        com.liliumapps.tesselpass.ui.theme.FolderDotColors.forEachIndexed { idx, swatch ->
                            val selectedSwatch = idx == colorIndex
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .then(if (selectedSwatch) Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                                    .clickable { colorIndex = idx },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.updateFolder(folder, name.trim(), colorIndex); editingFolder = null }, enabled = name.isNotBlank()) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = { TextButton(onClick = { editingFolder = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    if (moveSheet) {
        val folders = selectedItems.map { it.folderId }.distinct()
        FolderPickerSheet(
            folders = state.folders,
            newFolder = null,
            // A check mark only when every selected item is already in the same place.
            selectedId = if (folders.size == 1) folders.first() else MIXED_FOLDERS,
            onSelect = { folderId ->
                val count = selected.size
                viewModel.moveToFolder(selected, folderId) { clearSelection(); toast(uiPlural(R.plurals.vault_selection_moved, count)) }
            },
            onCreate = { name ->
                val count = selected.size
                viewModel.moveToNewFolder(selected, name) { clearSelection(); toast(uiPlural(R.plurals.vault_selection_moved, count)) }
            },
            onDismiss = { moveSheet = false },
            readOnlyIds = viewModel.readOnlyFolderIds(),
        )
    }
    if (tagsSheet) {
        SelectionTagsSheet(
            items = selectedItems,
            knownTags = state.tags,
            readOnlyTagKeys = viewModel.readOnlyTagKeys(),
            onApply = { add, remove ->
                tagsSheet = false
                viewModel.changeTags(selected, add, remove) { toast(uiText(R.string.vault_selection_tags_changed)) }
            },
            onDismiss = { tagsSheet = false },
        )
    }
    if (trashingSelected) {
        val count = selected.size
        AlertDialog(
            onDismissRequest = { trashingSelected = false },
            title = {
                Text(
                    if (hasTrash) pluralStringResource(R.plurals.vault_selection_trash_title, count, count)
                    else pluralStringResource(R.plurals.vault_selection_delete_title, count, count),
                )
            },
            text = { Text(stringResource(if (hasTrash) R.string.vault_selection_trash_text else R.string.trash_none_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    trashingSelected = false
                    viewModel.moveToTrash(selected) {
                        clearSelection()
                        toast(if (hasTrash) uiPlural(R.plurals.vault_selection_trashed, count) else uiText(R.string.vault_deleted_for_good))
                    }
                }) { Text(stringResource(if (hasTrash) R.string.vault_move_to_trash else R.string.action_delete), color = MaterialTheme.ext.danger) }
            },
            dismissButton = { TextButton(onClick = { trashingSelected = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (showNewItem) {
        val presetFolder = (state.tab as? FolderTab.In)?.folderId?.takeIf { it !in viewModel.readOnlyFolderIds() }
        NewItemSheet(
            onType = { type ->
                onNewItemClosed()
                onAdd(type, presetFolder)
            },
            onDismiss = onNewItemClosed,
            onTemplate = { template ->
                onNewItemClosed()
                onAddFromTemplate(template.id, presetFolder)
            },
            onManageTemplates = {
                onNewItemClosed()
                onManageTemplates()
            },
        )
    }
    if (filterSheet) {
        FilterSheet(state, onFilter = { viewModel.setFilter(it); filterSheet = false }, onDismiss = { filterSheet = false })
    }
    if (newFolder) {
        NewFolderDialog(onCreate = { viewModel.createFolder(it); newFolder = false; focus.clearFocus() }, onDismiss = { newFolder = false })
    }
    deletingForGood?.let { id ->
        AlertDialog(
            onDismissRequest = { deletingForGood = null },
            title = { Text(stringResource(R.string.trash_delete_title, viewModel.itemTitle(id)?.ifBlank { null } ?: stringResource(R.string.vault_untitled))) },
            text = { Text(stringResource(R.string.trash_none_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    deletingForGood = null
                    viewModel.moveToTrash(id, System.currentTimeMillis())
                    toast(uiText(R.string.vault_deleted_for_good))
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.ext.danger) }
            },
            dismissButton = { TextButton(onClick = { deletingForGood = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    val limitReached by viewModel.limitReached.collectAsStateWithLifecycle()
    limitReached?.let { LimitReachedDialog(it, onDismiss = viewModel::dismissLimit) }
}

/** One tab's items: grouped into sections, or an empty state. */
@Composable
private fun PageList(
    state: VaultListUiState,
    tab: FolderTab,
    items: List<VaultItem>,
    collapsed: Set<String>,
    onToggle: (String) -> Unit,
    onItem: (String) -> Unit,
    selected: Set<String>,
    onSelect: (String) -> Unit,
    onCopy: (item: VaultItem, copiedRes: Int, value: String, sensitive: Boolean) -> Unit,
    onFavorite: (String) -> Unit,
    onImportExport: () -> Unit = {},
    readOnly: Boolean = false,
    trashLabel: Int,
    onTrash: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val plain = state.query.isBlank() && state.filter == VaultFilter.All && tab == FolderTab.All
    val sections = remember(state, items, plain) {
        if (items.isEmpty()) emptyList()
        else if (plain && state.view == VaultView.FOLDERS) folderSections(state, items)
        else listSections(state, items, showFavorites = plain)
    }
    // Map each section index to its header's LazyColumn item index (accounting for collapsed groups).
    val sectionOffsets = remember(sections, collapsed) {
        buildList {
            var pos = 0
            sections.forEach { s ->
                add(pos)
                pos += if (s.key in collapsed) 1 else 2
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = HomeBarClearance),
        ) {
            if (items.isEmpty()) {
                item(key = "empty") {
                    when {
                        state.totalCount == 0 -> EmptyVaultChecklist(onImportExport = onImportExport)
                        state.query.isBlank() && state.filter == VaultFilter.All && tab != FolderTab.All -> EmptyState(
                            icon = Icons.Filled.Folder,
                            title = stringResource(R.string.vault_folder_empty_title),
                            body = stringResource(R.string.vault_folder_empty_body),
                        )
                        else -> EmptyState(icon = Icons.Filled.Search, title = stringResource(R.string.vault_no_matches_title), body = stringResource(R.string.vault_no_matches_body))
                    }
                }
                return@LazyColumn
            }
            sections.forEach { section ->
                val folded = section.key in collapsed
                item(key = "h-${section.key}") {
                    if (section.collapsible) {
                        FolderHeader(section.title.asString(), section.items.size, folded, noFolder = section.key == NO_FOLDER_KEY) { onToggle(section.key) }
                    } else {
                        SectionHeader(section.title.asString())
                    }
                }
                if (!folded) {
                    item(key = "g-${section.key}") {
                        Column(Modifier.clip(MaterialTheme.shapes.large).background(MaterialTheme.ext.card)) {
                            section.items.forEachIndexed { index, vaultItem ->
                                if (index > 0) HorizontalDivider(Modifier.padding(start = 70.dp), color = MaterialTheme.ext.hairline)
                                VaultRow(
                                    item = vaultItem,
                                    onClick = { onItem(vaultItem.id) },
                                    selecting = selected.isNotEmpty(),
                                    isSelected = vaultItem.id in selected,
                                    onSelect = { onSelect(vaultItem.id) },
                                    onCopy = onCopy,
                                    onFavorite = { onFavorite(vaultItem.id) },
                                    readOnly = readOnly,
                                    trashLabel = trashLabel,
                                    onTrash = { onTrash(vaultItem.id) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Soft top fade below SearchField so scrolled items dissolve smoothly instead of hard-clipping.
        val pageBg = MaterialTheme.ext.appBackground
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(14.dp)
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to pageBg,
                        1f to pageBg.copy(alpha = 0f),
                    ),
                ),
        )

        if (sections.size > 1) {
            val activeSectionFromScroll by remember(sections, sectionOffsets) {
                derivedStateOf {
                    sectionOffsets.indexOfLast { it <= listState.firstVisibleItemIndex }.coerceAtLeast(0)
                }
            }
            GuidedSectionScrollbar(
                sections = sections,
                sectionOffsets = sectionOffsets,
                activeSectionFromScroll = activeSectionFromScroll,
                onJump = { targetIndex -> scope.launch { listState.scrollToItem(targetIndex) } },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(top = 8.dp, bottom = HomeBarClearance),
            )
        }
    }
}

/**
 * Slim right-edge guided scrollbar: scrub or tap to jump cleanly between section runs, with a
 * floating section label pill beside the thumb while scrubbing.
 */
@Composable
private fun GuidedSectionScrollbar(
    sections: List<Section>,
    sectionOffsets: List<Int>,
    activeSectionFromScroll: Int,
    onJump: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var railHeight by remember { mutableIntStateOf(1) }
    var scrubbingIndex by remember { mutableStateOf<Int?>(null) }
    val activeSectionIndex = scrubbingIndex ?: activeSectionFromScroll

    fun jumpForY(y: Float) {
        val fraction = (y / railHeight.coerceAtLeast(1)).coerceIn(0f, 1f)
        val idx = (fraction * (sections.size - 1)).toInt().coerceIn(0, sections.lastIndex)
        if (idx != scrubbingIndex) {
            scrubbingIndex = idx
            onJump(sectionOffsets[idx])
        }
    }

    Row(
        modifier = modifier.fillMaxHeight(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        scrubbingIndex?.let { idx ->
            sections.getOrNull(idx)?.let { sec ->
                Box(
                    Modifier
                        .padding(end = 6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        sec.title.asString(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .width(14.dp)
                .fillMaxHeight()
                .onSizeChanged { railHeight = it.height }
                .pointerInput(sections, sectionOffsets) {
                    detectTapGestures { offset ->
                        jumpForY(offset.y)
                        scrubbingIndex = null
                    }
                }
                .pointerInput(sections, sectionOffsets) {
                    detectVerticalDragGestures(
                        onDragStart = { offset -> jumpForY(offset.y) },
                        onDragEnd = { scrubbingIndex = null },
                        onDragCancel = { scrubbingIndex = null },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            jumpForY(change.position.y)
                        },
                    )
                }
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            sections.indices.forEach { idx ->
                val active = idx == activeSectionIndex
                Box(
                    Modifier
                        .width(if (active) 4.dp else 2.5.dp)
                        .height(if (active) 16.dp else 6.dp)
                        .clip(CircleShape)
                        .background(
                            if (active) MaterialTheme.colorScheme.primary
                            else MaterialTheme.ext.textLow.copy(alpha = 0.45f),
                        ),
                )
            }
        }
    }
}

private data class Section(val key: String, val title: UiText, val items: List<VaultItem>, val collapsible: Boolean = false)

private const val SECTION_RUN_SIZE = 10

/**
 * Favourites first (on the plain All tab), then letter-run sections of ~10 items when sorted A–Z /
 * Z–A (or a single A–Z section when fewer than 10 items), or one block for other sorts.
 */
private fun listSections(state: VaultListUiState, items: List<VaultItem>, showFavorites: Boolean): List<Section> = buildList {
    val favorites = if (showFavorites) items.filter { it.favorite } else emptyList()
    if (favorites.isNotEmpty()) add(Section("fav", uiText(R.string.vault_favourites), favorites))
    val rest = if (showFavorites) items.filterNot { it.favorite } else items
    if (rest.isEmpty()) return@buildList
    if (state.sortOrder == SortOrder.TITLE_ASC || state.sortOrder == SortOrder.TITLE_DESC) {
        if (rest.size < SECTION_RUN_SIZE) {
            add(Section("run-0", uiText(state.sortOrder.labelRes()), rest))
        } else {
            val byLetter = rest.groupBy {
                it.title.trim().firstOrNull()?.uppercaseChar()?.takeIf(Char::isLetter)?.toString() ?: "#"
            }.entries.toList()
            val runs = mutableListOf<Pair<String, List<VaultItem>>>()
            var startLetter: String? = null
            var endLetter = ""
            var bucket = mutableListOf<VaultItem>()
            var remaining = rest.size
            for ((letter, group) in byLetter) {
                if (startLetter == null) startLetter = letter
                endLetter = letter
                bucket.addAll(group)
                remaining -= group.size
                if (bucket.size >= SECTION_RUN_SIZE && remaining >= 4) {
                    val label = if (startLetter == endLetter) startLetter else "$startLetter–$endLetter"
                    runs.add(label to bucket)
                    startLetter = null
                    bucket = mutableListOf()
                }
            }
            if (bucket.isNotEmpty() && startLetter != null) {
                val label = if (startLetter == endLetter) startLetter else "$startLetter–$endLetter"
                runs.add(label to bucket)
            }
            runs.forEachIndexed { idx, (label, group) ->
                add(Section("run-$idx-$label", UiText.Raw(label), group))
            }
        }
    } else {
        add(Section("rest", uiText(if (favorites.isNotEmpty()) R.string.vault_everything_else else state.sortOrder.labelRes()), rest))
    }
}

/** One foldable block per folder, in folder order, then the items outside any folder. */
private fun folderSections(state: VaultListUiState, items: List<VaultItem>): List<Section> = buildList {
    val ids = state.folders.map { it.id }.toSet()
    state.folders.forEach { folder ->
        val group = items.filter { it.folderId == folder.id }
        if (group.isNotEmpty()) add(Section("f-${folder.id}", UiText.Raw(folder.path), group, collapsible = true))
    }
    val loose = items.filter { it.folderId == null || it.folderId !in ids }
    if (loose.isNotEmpty()) add(Section(NO_FOLDER_KEY, uiText(R.string.vault_no_folder), loose, collapsible = true))
}

private const val NO_FOLDER_KEY = "f-none"

/** Passed as the folder picker's current folder when the selection spans several, so none is ticked. */
private const val MIXED_FOLDERS = "mixed"

@Composable
private fun FolderHeader(title: String, count: Int, folded: Boolean, noFolder: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 6.dp)
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = if (folded) stringResource(R.string.vault_folder_show, title) else stringResource(R.string.vault_folder_hide, title), onClick = onToggle)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (noFolder) Icons.Outlined.FolderOff else Icons.Filled.Folder, contentDescription = null, tint = MaterialTheme.ext.textMed, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.ext.textHigh)
        Spacer(Modifier.width(8.dp))
        Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.ext.textLow)
        Spacer(Modifier.weight(1f))
        Icon(if (folded) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.ext.textLow)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderTabs(state: VaultListUiState, selected: Int, onTab: (FolderTab) -> Unit, onNewFolder: (() -> Unit)?) {
    val tabs = state.tabs
    val page = MaterialTheme.ext.appBackground
    // The "+" floats over the strip's right end; tabs scroll underneath it behind a short fade.
    Box(Modifier.fillMaxWidth()) {
        PrimaryScrollableTabRow(
            selectedTabIndex = selected,
            modifier = Modifier.fillMaxWidth(),
            edgePadding = 8.dp,
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.ext.textHigh,
            indicator = {
                TabRowDefaults.PrimaryIndicator(
                    Modifier.tabIndicatorOffset(selected, matchContentSize = true),
                    width = androidx.compose.ui.unit.Dp.Unspecified,
                    color = MaterialTheme.colorScheme.primary,
                )
            },
            divider = { HorizontalDivider(color = MaterialTheme.ext.hairline) },
        ) {
            tabs.forEachIndexed { index, tab ->
                val on = index == selected
                Tab(
                    selected = on,
                    onClick = { onTab(tab) },
                    selectedContentColor = MaterialTheme.colorScheme.primary,
                    unselectedContentColor = MaterialTheme.ext.textMed,
                ) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(state.tabLabel(tab).asString(), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "${state.tabCounts[tab] ?: 0}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.ext.textLow,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (on) MaterialTheme.ext.accentSoft else MaterialTheme.colorScheme.surfaceContainer)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            // Room so the last tab can scroll out from under the "+".
            if (onNewFolder != null) {
                Tab(selected = false, onClick = {}, enabled = false) { Spacer(Modifier.width(40.dp).height(44.dp)) }
            }
        }
        if (onNewFolder != null) {
            Row(Modifier.align(Alignment.CenterEnd).padding(bottom = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(28.dp)
                        .height(44.dp)
                        .background(Brush.horizontalGradient(listOf(page.copy(alpha = 0f), page))),
                )
                Box(Modifier.height(44.dp).background(page).padding(end = 8.dp), contentAlignment = Alignment.Center) {
                    IconButton(onClick = onNewFolder, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.vault_new_folder), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveFilter(filter: VaultFilter, onClear: () -> Unit) {
    val label = when (filter) {
        VaultFilter.All -> return
        VaultFilter.Favorites -> stringResource(R.string.vault_filter_favourites_only)
        is VaultFilter.Type -> stringResource(R.string.vault_filter_type_only, filter.type.label())
        is VaultFilter.Tag -> stringResource(R.string.vault_filter_tagged, filter.tag)
        VaultFilter.Expiring -> stringResource(R.string.vault_filter_expiring_only)
    }
    Row(Modifier.padding(start = 16.dp, top = 6.dp)) {
        InputChip(
            selected = true,
            onClick = onClear,
            label = { Text(label) },
            trailingIcon = { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.vault_clear_filter), modifier = Modifier.size(16.dp)) },
            shape = CircleShape,
            colors = InputChipDefaults.inputChipColors(selectedContainerColor = MaterialTheme.ext.accentSoft),
            border = null,
        )
    }
}

/** Favourites, item types and tags, chosen from the search field's filter button. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(state: VaultListUiState, onFilter: (VaultFilter) -> Unit, onDismiss: () -> Unit) {
    QpModalSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.vault_filter_title), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            @Composable
            fun chip(filter: VaultFilter, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
                val on = state.filter == filter
                FilterChip(
                    selected = on,
                    onClick = { onFilter(if (on && filter != VaultFilter.All) VaultFilter.All else filter) },
                    label = { Text(label) },
                    leadingIcon = icon?.let { { Icon(it, contentDescription = null, modifier = Modifier.size(16.dp)) } },
                    shape = CircleShape,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chip(VaultFilter.All, stringResource(R.string.vault_filter_everything))
                if (state.favoriteCount > 0) chip(VaultFilter.Favorites, "${stringResource(R.string.vault_favourites)} · ${state.favoriteCount}", Icons.Filled.Star)
                if (state.expiringCount > 0) chip(VaultFilter.Expiring, "${stringResource(R.string.vault_filter_expiring)} · ${state.expiringCount}", Icons.Filled.EventBusy)
            }
            val types = ItemType.entries.filter { (state.typeCounts[it] ?: 0) > 0 }
            if (types.isNotEmpty()) {
                SectionHeader(stringResource(R.string.vault_filter_type))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    types.forEach { chip(VaultFilter.Type(it), "${it.label()} · ${state.typeCounts[it]}", it.icon()) }
                }
            }
            if (state.tags.isNotEmpty()) {
                SectionHeader(stringResource(R.string.vault_filter_tag))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.tags.forEach { chip(VaultFilter.Tag(it), it, Icons.Filled.Tag) }
                }
            }
        }
    }
}

@Composable
private fun NewFolderDialog(onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.vault_new_folder)) },
        text = { QpTextField(value = name, onValueChange = { name = it }, label = stringResource(R.string.vault_folder_name), onImeAction = { if (name.isNotBlank()) onCreate(name) }) },
        confirmButton = { TextButton(onClick = { onCreate(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.action_create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun SearchField(
    query: String,
    onQuery: (String) -> Unit,
    placeholder: String,
    filterActive: Boolean,
    onFilter: () -> Unit,
    onFocus: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
) {
    SearchBox(
        query = query,
        onQuery = onQuery,
        placeholder = placeholder,
        onFocus = onFocus,
        focusRequester = focusRequester,
        modifier = modifier.padding(top = 4.dp, bottom = 6.dp),
    ) {
        Box {
            IconButton(onClick = onFilter, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Filled.Tune,
                    contentDescription = if (filterActive) stringResource(R.string.vault_filter_on) else stringResource(R.string.vault_filter),
                    tint = if (filterActive) MaterialTheme.colorScheme.primary else MaterialTheme.ext.textMed,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (filterActive) {
                Box(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp).size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            }
        }
    }
}

/** A vault row; long-press for quick copy, favourite and trash. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultRow(
    item: VaultItem,
    onClick: () -> Unit,
    /** In selection mode a tap (or hold) selects instead of opening or showing the menu. */
    selecting: Boolean,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onCopy: (item: VaultItem, copiedRes: Int, value: String, sensitive: Boolean) -> Unit,
    onFavorite: () -> Unit,
    readOnly: Boolean = false,
    /** "Move to trash", or "Delete" in a vault without one. */
    trashLabel: Int,
    onTrash: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val now = remember { System.currentTimeMillis() }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .background(if (isSelected) MaterialTheme.ext.accentSoft else Color.Transparent)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = { if (selecting) onSelect() else menu = true },
                    onLongClickLabel = stringResource(if (selecting) R.string.vault_select else R.string.vault_more_actions),
                )
                .semantics { if (selecting) selected = isSelected }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isSelected) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.action_selected), tint = MaterialTheme.colorScheme.onPrimary)
                }
            } else {
                ItemMark(item)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.title.ifBlank { stringResource(R.string.vault_untitled) },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.ext.textHigh,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.favorite) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Filled.Star, contentDescription = stringResource(R.string.vault_favourite), tint = MaterialTheme.ext.warn, modifier = Modifier.size(14.dp))
                    }
                }
                if (item.subtitle.isNotBlank()) {
                    Text(
                        item.subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.ext.textMed,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (item.type == ItemType.NOTE) Modifier.sensitiveData() else Modifier,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.isExpired(now)) {
                    QpBadge(stringResource(R.string.issue_expired), BadgeTone.Danger)
                } else if (SecurityAnalyzer.expiresSoon(item, now)) {
                    QpBadge(stringResource(R.string.issue_expiring_soon), BadgeTone.Warn)
                }
                if (item.attachments.isNotEmpty()) {
                    Icon(Icons.Filled.AttachFile, contentDescription = stringResource(R.string.vault_has_attachments), tint = MaterialTheme.ext.textLow, modifier = Modifier.size(16.dp))
                }
                if (item.hasTotp) {
                    Icon(Icons.Filled.Timer, contentDescription = stringResource(R.string.vault_has_totp), tint = MaterialTheme.ext.textLow, modifier = Modifier.size(16.dp))
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (!readOnly) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.vault_select)) },
                    leadingIcon = { Icon(Icons.Filled.CheckCircleOutline, contentDescription = null) },
                    onClick = { menu = false; onSelect() },
                )
            }
            item.fields["username"]?.takeIf { it.isNotBlank() }?.let { username ->
                DropdownMenuItem(text = { Text(stringResource(R.string.vault_copy_username)) }, onClick = { menu = false; onCopy(item, R.string.vault_username_copied, username, false) })
            }
            item.primarySecret?.takeIf { it.isNotBlank() }?.let { secret ->
                DropdownMenuItem(text = { Text(stringResource(R.string.vault_copy_password)) }, onClick = { menu = false; onCopy(item, R.string.vault_password_copied, secret, true) })
            }
            if (!readOnly) {
                DropdownMenuItem(text = { Text(if (item.favorite) stringResource(R.string.vault_remove_favourite) else stringResource(R.string.vault_add_favourite)) }, onClick = { menu = false; onFavorite() })
                DropdownMenuItem(text = { Text(stringResource(trashLabel), color = MaterialTheme.ext.danger) }, onClick = { menu = false; onTrash() })
            }
        }
    }
}
