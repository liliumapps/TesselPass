package com.liliumapps.tesselpass.autofill

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.AppSettings
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.VaultCrypto
import javax.inject.Inject

/** Vault access for [AutofillActivity]: what's unlocked, linking a pick, saving a login. */
@HiltViewModel
class AutofillViewModel @Inject constructor(
    private val repository: VaultRepository,
    private val settingsRepository: SettingsRepository,
    private val crypto: VaultCrypto,
    val handoff: AutofillHandoff,
) : ViewModel() {

    /** The vault is unlocked and read into memory, so items can be offered. */
    val ready: StateFlow<Boolean> = combine(crypto.unlocked, repository.loaded) { unlocked, loaded -> unlocked && loaded }
        .stateIn(viewModelScope, SharingStarted.Eagerly, crypto.isUnlocked && repository.loaded.value)

    val items: StateFlow<List<VaultItem>> = repository.items
    val isReadOnly: Boolean get() = repository.isReadOnly
    /** Null until DataStore emits the user's real preferences, avoiding frame-1 default races. */
    val loadedSettings: StateFlow<AppSettings?> = settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val settings: StateFlow<AppSettings> = settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /** Remember that [item] belongs to the target's website or app (with its certificate). */
    fun link(item: VaultItem, target: FillTarget, signature: String?, isBrowser: Boolean = false, done: () -> Unit) {
        val now = System.currentTimeMillis()
        val domain = target.trustedDomain
        val updated = when {
            domain != null -> AppLinks.withWebsite(item, domain, now)
            target.trustedBrowser || isBrowser -> item
            else -> AppLinks.withApp(item, target.form.packageName, signature, now)
        }
        viewModelScope.launch {
            if (updated != item) {
                runCatching {
                    repository.upsert(updated)
                    crypto.flush()
                }
            }
            done()
        }
    }

    /** A counter-based code of item [id] was handed out: move on to the next one, then [done]. */
    fun codeUsed(id: String, done: () -> Unit) {
        viewModelScope.launch {
            runCatching {
                repository.codeUsed(id, System.currentTimeMillis())
                crypto.flush()
            }
            done()
        }
    }

    /** Save a login from the save prompt: a new item, or a new password for [existing]. */
    fun save(
        pending: AutofillHandoff.PendingSave,
        saveToken: String?,
        title: String,
        username: String,
        password: String,
        existing: VaultItem?,
        signature: String?,
        isBrowser: Boolean = false,
        done: () -> Unit,
        onError: () -> Unit = done,
    ) {
        val now = System.currentTimeMillis()
        val base = existing?.copy(
            fields = existing.fields + ("username" to username) + ("password" to password),
            updatedAt = now,
        ) ?: VaultItem(
            type = ItemType.LOGIN,
            title = title.trim().ifEmpty { pending.webDomain ?: pending.packageName },
            fields = mapOf("username" to username, "password" to password),
            createdAt = now,
            updatedAt = now,
        )
        val linked = when {
            pending.webDomain != null -> AppLinks.withWebsite(base, pending.webDomain, now)
            isBrowser -> base
            else -> AppLinks.withApp(base, pending.packageName, signature, now)
        }
        viewModelScope.launch {
            val saved = runCatching {
                repository.upsert(linked)
                crypto.flush()
            }.isSuccess
            handoff.remove(saveToken)
            if (saved) done() else onError()
        }
    }

    fun block(target: String, done: () -> Unit) {
        viewModelScope.launch {
            settingsRepository.blockAutofill(target)
            done()
        }
    }
}
