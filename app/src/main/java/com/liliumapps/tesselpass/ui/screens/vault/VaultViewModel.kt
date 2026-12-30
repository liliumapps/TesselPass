package com.liliumapps.tesselpass.ui.screens.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.OverLimitException
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.SecurityAnalyzer
import com.liliumapps.tesselpass.domain.SortOrder
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.domain.VaultSearch
import com.liliumapps.tesselpass.domain.VaultView
import com.liliumapps.tesselpass.ui.ActionErrors
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.util.SecureClipboard
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import javax.inject.Inject

/** A narrowing of the list on top of the folder tab: favourites, one type, or one tag. */
sealed interface VaultFilter {
    data object All : VaultFilter
    data object Favorites : VaultFilter
    data class Type(val type: ItemType) : VaultFilter
    data class Tag(val tag: String) : VaultFilter
    /** Expired, or expiring within [SecurityAnalyzer.EXPIRING_SOON_DAYS]. */
    data object Expiring : VaultFilter
}

/** The folder tabs above the list. */
sealed interface FolderTab {
    data object All : FolderTab
    data class In(val folderId: String) : FolderTab
    data object None : FolderTab
}

data class VaultListUiState(
    val query: String = "",
    val tab: FolderTab = FolderTab.All,
    val filter: VaultFilter = VaultFilter.All,
    val items: List<VaultItem> = emptyList(),
    /** Matches across every tab (search and filter applied, sorted), for the swipeable pages. */
    val allItems: List<VaultItem> = emptyList(),
    val folders: List<Folder> = emptyList(),
    /** Items per tab, counting only matches while searching. */
    val tabCounts: Map<FolderTab, Int> = emptyMap(),
    /** Tags in the vault, most used first. */
    val tags: List<String> = emptyList(),
    val sortOrder: SortOrder = SortOrder.TITLE_ASC,
    val view: VaultView = VaultView.LIST,
    val favoriteCount: Int = 0,
    val totalCount: Int = 0,
    val typeCounts: Map<ItemType, Int> = emptyMap(),
    /** Items expired or expiring soon, for the filter. */
    val expiringCount: Int = 0,
) {
    /** The tabs to show: All, each folder, then items outside any folder. */
    val tabs: List<FolderTab>
        get() = buildList {
            add(FolderTab.All)
            folders.forEach { add(FolderTab.In(it.id)) }
            if (folders.isNotEmpty() && (tabCounts[FolderTab.None] ?: 0) > 0) add(FolderTab.None)
        }

    /** What [tab]'s page lists. */
    fun itemsIn(tab: FolderTab): List<VaultItem> {
        if (tab == this.tab) return items
        val ids = folders.map { it.id }.toSet()
        return when (tab) {
            FolderTab.All -> allItems
            is FolderTab.In -> allItems.filter { it.folderId == tab.folderId }
            FolderTab.None -> allItems.filter { it.folderId == null || it.folderId !in ids }
        }
    }

    fun tabLabel(tab: FolderTab): UiText = when (tab) {
        FolderTab.All -> uiText(R.string.vault_tab_all)
        FolderTab.None -> uiText(R.string.vault_no_folder)
        is FolderTab.In -> {
            val folder = folders.firstOrNull { it.id == tab.folderId }
            val duplicateName = folder != null && folders.count { it.name.equals(folder.name, ignoreCase = true) } > 1
            val text = if (duplicateName) folder?.path else folder?.name
            text?.let(UiText::Raw) ?: uiText(R.string.vault_folder_default)
        }
    }
}

@HiltViewModel
class VaultViewModel @Inject constructor(
    private val repository: VaultRepository,
    private val settingsRepository: SettingsRepository,
    private val clipboard: SecureClipboard,
    crypto: VaultCrypto,
) : ViewModel() {

    /** The vault this session uses, for the title; null when none is selected. */
    val vaultName: StateFlow<String?> = crypto.activeVault
        .map { it?.name }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _query = MutableStateFlow("")
    private val _tab = MutableStateFlow<FolderTab>(FolderTab.All)
    private val _filter = MutableStateFlow<VaultFilter>(VaultFilter.All)

    private var clipboardClearSeconds = 30

    private val selection = combine(_query, _tab, _filter) { query, tab, filter -> Triple(query, tab, filter) }

    val uiState: StateFlow<VaultListUiState> =
        combine(repository.items, repository.folders, selection, settingsRepository.settings) { items, folders, (query, tab, filter), settings ->
            clipboardClearSeconds = settings.clipboardClearSeconds
            val active = items.filter { !it.deleted }
            val now = System.currentTimeMillis()
            // A tab whose folder was deleted falls back to All.
            val currentTab = if (tab is FolderTab.In && folders.none { it.id == tab.folderId }) FolderTab.All else tab
            val foldersById = folders.associateBy { it.id }
            val unsearchableFolderIds = folders.filter { !it.searchable }.mapTo(mutableSetOf()) { it.id }
            val parsedQuery = VaultSearch.parse(query)
            val narrowed = active.filter { item ->
                if (!parsedQuery.isBlank && !parsedQuery.targetsFolder && item.folderId in unsearchableFolderIds) return@filter false
                matchesFilter(item, filter, now) && VaultSearch.matches(item, parsedQuery, foldersById, now)
            }.sortedWith(sortComparator(settings.sortOrder))
            val folderIds = folders.map { it.id }.toSet()
            val counts = buildMap {
                put(FolderTab.All, narrowed.size)
                folders.forEach { f -> put(FolderTab.In(f.id), narrowed.count { it.folderId == f.id }) }
                put(FolderTab.None, narrowed.count { it.folderId == null || it.folderId !in folderIds })
            }
            VaultListUiState(
                query = query,
                tab = currentTab,
                filter = filter,
                items = narrowed.filter { inTab(it, currentTab, folderIds) },
                allItems = narrowed,
                folders = folders,
                tabCounts = counts,
                tags = active.flatMap { it.tags }.groupingBy { it }.eachCount()
                    .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
                    .map { it.key },
                sortOrder = settings.sortOrder,
                view = settings.vaultView,
                favoriteCount = active.count { it.favorite },
                totalCount = active.size,
                typeCounts = active.groupingBy { it.type }.eachCount(),
                expiringCount = active.count { isExpiring(it, now) },
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultListUiState())

    private fun inTab(item: VaultItem, tab: FolderTab, folderIds: Set<String>): Boolean = when (tab) {
        FolderTab.All -> true
        is FolderTab.In -> item.folderId == tab.folderId
        FolderTab.None -> item.folderId == null || item.folderId !in folderIds
    }

    private fun isExpiring(item: VaultItem, now: Long) = item.isExpired(now) || SecurityAnalyzer.expiresSoon(item, now)

    private fun matchesFilter(item: VaultItem, filter: VaultFilter, now: Long): Boolean = when (filter) {
        VaultFilter.All -> true
        VaultFilter.Favorites -> item.favorite
        is VaultFilter.Type -> item.type == filter.type
        is VaultFilter.Tag -> filter.tag in item.tags
        VaultFilter.Expiring -> isExpiring(item, now)
    }

    private fun sortComparator(order: SortOrder): Comparator<VaultItem> = when (order) {
        SortOrder.TITLE_ASC -> compareBy { it.title.lowercase() }
        SortOrder.TITLE_DESC -> compareByDescending { it.title.lowercase() }
        SortOrder.RECENT -> compareByDescending { it.updatedAt }
        SortOrder.CREATED -> compareByDescending { it.createdAt }
        SortOrder.TYPE -> compareBy({ it.type.ordinal }, { it.title.lowercase() })
    }

    fun setQuery(q: String) {
        // Starting a search looks across every folder; the tabs then show where the matches are.
        if (_query.value.isBlank() && q.isNotBlank()) _tab.value = FolderTab.All
        _query.value = q
    }
    fun setTab(tab: FolderTab) { _tab.value = tab }
    fun setFilter(f: VaultFilter) { _filter.value = f }
    fun setSortOrder(order: SortOrder) { viewModelScope.launch { settingsRepository.setSortOrder(order) } }
    fun setView(view: VaultView) { viewModelScope.launch { settingsRepository.setVaultView(view) } }

    private val _limitReached = MutableStateFlow<UiText?>(null)

    /** A free limit creating a folder ran into, shown with the Pro dialog. */
    val limitReached: StateFlow<UiText?> = _limitReached.asStateFlow()

    fun dismissLimit() { _limitReached.value = null }

    /** Make a folder from the "+" tab and switch to it. */
    fun createFolder(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val existing = uiState.value.folders.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
        if (existing != null) { _tab.value = FolderTab.In(existing.id); return }
        val folder = Folder(name = trimmed, sortOrder = uiState.value.folders.size)
        viewModelScope.launch {
            try {
                repository.upsertFolder(folder)
                _tab.value = FolderTab.In(folder.id)
            } catch (e: OverLimitException) {
                _limitReached.value = e.text
            } catch (e: Exception) {
                errors.report(e)
            }
        }
    }

    fun copy(text: String, sensitive: Boolean = true) {
        clipboard.copy(text, sensitive = sensitive, clearAfterSeconds = if (sensitive) clipboardClearSeconds else 0)
    }

    fun copyForItem(item: VaultItem, text: String, sensitive: Boolean = true) {
        val resolved = com.liliumapps.tesselpass.domain.FieldReferences.resolve(
            text,
            item,
            repository.items.value,
            System.currentTimeMillis(),
        )
        // A plain field can lead to a password through a reference: copy it like one.
        val secret = com.liliumapps.tesselpass.domain.FieldReferences.revealsSecret(text, item, repository.items.value)
        copy(resolved, sensitive || secret)
    }

    fun toggleFavorite(id: String, now: Long) {
        if (repository.isReadOnly) return
        viewModelScope.launch { errors.guard { repository.toggleFavorite(id, now) } }
    }

    /** False when the vault has no trash (its recycle bin is off): deleting is then for good. */
    val hasTrash: StateFlow<Boolean> = repository.hasTrash

    /** Failed changes, for the screen to show. */
    val errors = ActionErrors()

    val readOnly: StateFlow<Boolean> = repository.readOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), repository.isReadOnly)

    val isExternalFile: StateFlow<Boolean> = repository.isExternalFile
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun reloadFromFile(onResult: (UiText) -> Unit) {
        viewModelScope.launch {
            val msg = when (val res = repository.reloadFromFile()) {
                VaultCrypto.ReloadResult.UpToDate -> uiText(R.string.backup_up_to_date)
                is VaultCrypto.ReloadResult.Merged -> {
                    if (res.added + res.updated + res.removed == 0) uiText(R.string.backup_up_to_date)
                    else uiText(R.string.settings_reload_merged, res.added, res.updated, res.removed)
                }
                VaultCrypto.ReloadResult.NeedsYubiKey -> uiText(R.string.vault_error_merge_needs_yubikey)
                is VaultCrypto.ReloadResult.Error -> res.text
            }
            onResult(msg)
        }
    }

    fun itemTitle(id: String): String? = repository.getById(id)?.title

    fun moveToTrash(id: String, now: Long) {
        if (repository.isReadOnly) return
        viewModelScope.launch { errors.guard { repository.moveToTrash(id, now) } }
    }

    // ---- Several items at once (selection mode) --------------------------------------

    /** Runs [block], showing the Pro dialog if it ran into a free limit; [onDone] only on success. */
    private fun many(onDone: () -> Unit = {}, block: suspend () -> Unit) {
        if (repository.isReadOnly) return
        viewModelScope.launch {
            try {
                block()
                onDone()
            } catch (e: OverLimitException) {
                _limitReached.value = e.text
            } catch (e: Exception) {
                errors.report(e)
            }
        }
    }

    fun setFavorite(ids: Set<String>, favorite: Boolean, onDone: () -> Unit) =
        many(onDone) { repository.setFavorite(ids, favorite, System.currentTimeMillis()) }

    fun moveToFolder(ids: Set<String>, folderId: String?, onDone: () -> Unit) =
        many(onDone) { repository.moveToFolder(ids, folderId, System.currentTimeMillis()) }

    /** Make folder [name] (or use the one already called that) and move [ids] into it. */
    fun moveToNewFolder(ids: Set<String>, name: String, onDone: () -> Unit) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        many(onDone) {
            val folder = uiState.value.folders.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
                ?: Folder(name = trimmed, sortOrder = uiState.value.folders.size).also { repository.upsertFolder(it) }
            repository.moveToFolder(ids, folder.id, System.currentTimeMillis())
        }
    }

    fun changeTags(ids: Set<String>, add: List<String>, remove: List<String>, onDone: () -> Unit) =
        many(onDone) { repository.changeTags(ids, add, remove, System.currentTimeMillis()) }

    fun moveToTrash(ids: Set<String>, onDone: () -> Unit) =
        many(onDone) { repository.moveToTrash(ids, System.currentTimeMillis()) }

    /** Folders and tags past the free limits, marked with a lock in the pickers. */
    fun readOnlyFolderIds(): Set<String> = repository.limits().readOnlyFolderIds

    fun readOnlyTagKeys(): Set<String> = repository.limits().readOnlyTagKeys

    fun items(ids: Set<String>): List<VaultItem> = ids.mapNotNull(repository::getById)

    fun updateFolder(folder: Folder, name: String, colorIndex: Int) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        many({}) { repository.upsertFolder(folder.copy(name = trimmed, colorIndex = colorIndex)) }
    }
}
