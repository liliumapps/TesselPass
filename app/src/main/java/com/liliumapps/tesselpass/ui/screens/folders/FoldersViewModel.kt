package com.liliumapps.tesselpass.ui.screens.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.OverLimitException
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.data.repository.text
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.LimitBlock
import com.liliumapps.tesselpass.ui.ActionErrors
import com.liliumapps.tesselpass.ui.UiText
import javax.inject.Inject

@HiltViewModel
class FoldersViewModel @Inject constructor(
    private val repository: VaultRepository,
) : ViewModel() {

    val folders: StateFlow<List<Folder>> = repository.folders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val folderCounts: StateFlow<Map<String, Int>> = repository.items
        .map { items -> items.filter { !it.deleted && it.folderId != null }.groupingBy { it.folderId!! }.eachCount() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** Folders past the free limits: they can be opened and deleted, but not renamed. */
    val readOnlyIds: StateFlow<Set<String>> = repository.vaultLimits
        .map { it.readOnlyFolderIds }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    private val _limitReached = MutableStateFlow<UiText?>(null)

    /** A free limit the last action ran into, shown with the Pro dialog. */
    val limitReached: StateFlow<UiText?> = _limitReached.asStateFlow()

    fun dismissLimit() { _limitReached.value = null }

    /** Whether a new folder can be made; if not, says why. */
    fun canCreate(): Boolean = allowed(repository.limits().checkNewFolder())

    /** Whether [folder] can be renamed; if not, says why. */
    fun canEdit(folder: Folder): Boolean = allowed(repository.limits().checkFolderChange(folder.id))

    private fun allowed(block: LimitBlock?): Boolean {
        if (block != null) _limitReached.value = block.text()
        return block == null
    }

    /** Failed changes, for the screen to show. */
    val errors = ActionErrors()

    val vaultReadOnly: StateFlow<Boolean> = repository.readOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), repository.isReadOnly)

    fun saveFolder(
        existing: Folder?,
        name: String,
        colorIndex: Int = existing?.colorIndex ?: 0,
        parentId: String? = existing?.parentId,
        searchable: Boolean = existing?.searchable ?: true,
    ) {
        if (repository.isReadOnly) return
        viewModelScope.launch {
            val folder = existing?.copy(name = name, colorIndex = colorIndex, parentId = parentId, searchable = searchable)
                ?: Folder(name = name, colorIndex = colorIndex, sortOrder = folders.value.size, parentId = parentId, searchable = searchable)
            try {
                repository.upsertFolder(folder)
            } catch (e: OverLimitException) {
                _limitReached.value = e.text
            } catch (e: Exception) {
                errors.report(e)
            }
        }
    }

    /** Folders that can legally become [editing]'s parent (excludes self, descendants, and read-only). */
    fun parentChoices(editing: Folder?): List<Folder> {
        val all = folders.value
        if (editing == null) return all
        val blocked = mutableSetOf(editing.id)
        var added = true
        while (added) {
            added = false
            for (f in all) {
                if (f.parentId in blocked && blocked.add(f.id)) added = true
            }
        }
        return all.filter { it.id !in blocked }
    }

    fun deleteFolder(id: String) {
        if (repository.isReadOnly) return
        viewModelScope.launch { errors.guard { repository.deleteFolder(id) } }
    }
}
