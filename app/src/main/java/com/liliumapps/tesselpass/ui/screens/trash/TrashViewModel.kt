package com.liliumapps.tesselpass.ui.screens.trash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.VaultItem
import javax.inject.Inject

@HiltViewModel
class TrashViewModel @Inject constructor(
    private val repository: VaultRepository,
) : ViewModel() {

    val trashItems: StateFlow<List<VaultItem>> = repository.items
        .map { items -> items.filter { it.deleted }.sortedByDescending { it.deletedAt ?: 0L } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun restore(id: String) = viewModelScope.launch { repository.restoreFromTrash(id) }
    fun deleteForever(id: String) = viewModelScope.launch { repository.deleteForever(id) }
    fun emptyTrash() = viewModelScope.launch { repository.emptyTrash() }
}
