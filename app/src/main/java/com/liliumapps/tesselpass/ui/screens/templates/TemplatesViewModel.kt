package com.liliumapps.tesselpass.ui.screens.templates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.ItemTemplate
import com.liliumapps.tesselpass.domain.ProFeature
import com.liliumapps.tesselpass.ui.ActionErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Item templates (Tessel Pass Pro): listed in Settings and offered by "New item". */
@HiltViewModel
class TemplatesViewModel @Inject constructor(
    private val repository: VaultRepository,
    private val proAccess: ProAccess,
) : ViewModel() {

    val templates: StateFlow<List<ItemTemplate>> = repository.templates

    val isPro: StateFlow<Boolean> = proAccess.isPro

    /** Failed changes, for the screen to show. */
    val errors = ActionErrors()

    val readOnly: StateFlow<Boolean> = repository.readOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), repository.isReadOnly)

    /** How many items were made from each template, by template ID. */
    val usage: StateFlow<Map<String, Int>> = repository.items
        .map { items -> items.filter { !it.deleted && it.templateId != null }.groupingBy { it.templateId!! }.eachCount() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    fun canEdit(): Boolean = !repository.isReadOnly && proAccess.has(ProFeature.ITEM_TEMPLATES)

    fun save(template: ItemTemplate) {
        if (!canEdit() || template.name.isBlank()) return
        viewModelScope.launch { errors.guard { repository.upsertTemplate(template) } }
    }

    /** Deleting is always allowed: it's the person's own data. Items made from it stay as they are. */
    fun delete(id: String) {
        if (repository.isReadOnly) return
        viewModelScope.launch { errors.guard { repository.deleteTemplate(id) } }
    }
}
