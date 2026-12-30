package com.liliumapps.tesselpass.ui.screens.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.OverLimitException
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.ui.ActionErrors
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.SecurityAnalyzer
import com.liliumapps.tesselpass.domain.SecurityReport
import javax.inject.Inject

@HiltViewModel
class SecurityViewModel @Inject constructor(
    private val repository: VaultRepository,
) : ViewModel() {

    // Re-analyze whenever items change. `now` is refreshed on each recomputation trigger.
    private val nowTrigger = MutableStateFlow(System.currentTimeMillis())

    val report: StateFlow<SecurityReport> =
        combine(repository.items, nowTrigger) { items, now ->
            SecurityAnalyzer.analyze(items, now)
        }
            .flowOn(Dispatchers.Default)
            .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            SecurityReport(100, 0, emptyList(), emptyList(), emptyList(), emptyList()),
        )

    fun refresh(now: Long) { nowTrigger.value = now }

    fun item(id: String): VaultItem? = repository.getById(id)

    /** False when the vault has no trash (its recycle bin is off): merged copies are then deleted for good. */
    val hasTrash: StateFlow<Boolean> = repository.hasTrash

    /** Failed changes, for the screen to show. */
    val errors = ActionErrors()

    val readOnly: StateFlow<Boolean> = repository.readOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), repository.isReadOnly)

    private val _limitReached = MutableStateFlow<UiText?>(null)

    /** A free limit a merge ran into (the kept entry would gain a tag past it). */
    val limitReached: StateFlow<UiText?> = _limitReached.asStateFlow()

    fun dismissLimit() { _limitReached.value = null }

    /** Keep [keepId], fill in what it lacks from [group]'s other entries, and trash those. */
    fun merge(keepId: String, group: List<String>, onDone: () -> Unit) {
        if (repository.isReadOnly) return
        viewModelScope.launch {
            try {
                if (repository.mergeInto(keepId, group - keepId, System.currentTimeMillis())) onDone()
            } catch (e: OverLimitException) {
                _limitReached.value = e.text
            } catch (e: Exception) {
                errors.report(e)
            }
        }
    }
}
