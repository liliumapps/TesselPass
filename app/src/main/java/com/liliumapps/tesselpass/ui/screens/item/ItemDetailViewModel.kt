package com.liliumapps.tesselpass.ui.screens.item

import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.LocalizedException
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import com.liliumapps.tesselpass.ui.userMessage
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.OverLimitException
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.data.repository.text
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.ui.screens.codes.totpConfig
import com.liliumapps.tesselpass.util.QuickCopyNotification
import com.liliumapps.tesselpass.util.SecureClipboard
import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.inject.Inject

private const val MAX_READ_BYTES = 20 * 1024 * 1024 + 1

/** Read at most [limit] bytes (minSdk 26 lacks InputStream.readNBytes). */
private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0
    while (total < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - total))
        if (read < 0) break
        output.write(buffer, 0, read)
        total += read
    }
    return output.toByteArray()
}

data class ItemDetailUiState(
    val item: VaultItem? = null,
    val history: List<Pair<String, Long>> = emptyList(),
    val versions: List<com.liliumapps.tesselpass.data.kdbx.VaultDocument.EntryHistoryVersion> = emptyList(),
    val loading: Boolean = true,
    val deleted: Boolean = false,
    val busy: Boolean = false,
    /** One-shot message for a toast. */
    val message: UiText? = null,
    /** A free limit adding an attachment ran into, shown with the Pro dialog. */
    val limitReached: UiText? = null,
)

@HiltViewModel
class ItemDetailViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: VaultRepository,
    private val settingsRepository: SettingsRepository,
    private val clipboard: SecureClipboard,
    private val quickCopy: QuickCopyNotification,
) : ViewModel() {

    private val _state = MutableStateFlow(ItemDetailUiState())
    val state: StateFlow<ItemDetailUiState> = _state.asStateFlow()

    private var clipboardClearSeconds = 30
    private var locksOnLeaving = false
    private var itemId: String? = null

    init {
        // Keep the item and its password history live as the repository changes (e.g. after edit).
        viewModelScope.launch {
            combine(repository.items, settingsRepository.settings) { items, settings ->
                clipboardClearSeconds = settings.clipboardClearSeconds
                locksOnLeaving = settings.autoLockSeconds <= 0
                items.firstOrNull { it.id == itemId }
            }.collect { item ->
                if (itemId != null) {
                    val history = if (item != null) repository.passwordHistory(item.id) else emptyList()
                    val versions = if (item != null) repository.entryHistory(item.id) else emptyList()
                    _state.value = _state.value.copy(item = item, history = history, versions = versions, loading = false)
                }
            }
        }
    }

    fun load(id: String) {
        itemId = id
        val item = repository.getById(id)
        _state.value = _state.value.copy(item = item, loading = false)
        viewModelScope.launch {
            _state.value = _state.value.copy(
                history = repository.passwordHistory(id),
                versions = repository.entryHistory(id),
            )
        }
    }

    fun copy(text: String, sensitive: Boolean = true) {
        clipboard.copy(text, sensitive = sensitive, clearAfterSeconds = if (sensitive) clipboardClearSeconds else 0)
    }

    fun hasNotificationPermission(): Boolean = quickCopy.hasPermission()

    fun pinQuickCopyNotification(): Boolean {
        val item = _state.value.item ?: return false
        if (locksOnLeaving) {
            // Locking clears the notification, so it would be gone before it could be used.
            _state.value = _state.value.copy(message = uiText(R.string.quick_copy_locks_immediately))
            return false
        }
        val all = repository.items.value
        val now = System.currentTimeMillis()
        val rawUser = item.fields["username"] ?: item.fields["email"]
        val username = rawUser?.takeIf { it.isNotBlank() }?.let {
            com.liliumapps.tesselpass.domain.FieldReferences.resolvePlain(it, item, all, now)
        }
        val password = item.primarySecret?.takeIf { it.isNotBlank() }?.let {
            com.liliumapps.tesselpass.domain.FieldReferences.resolve(it, item, all, now)
        }
        val totp = if (item.hasTotp) item.totpConfig() else null
        val posted = quickCopy.show(
            itemId = item.id,
            title = item.title,
            username = username,
            password = password,
            totpConfig = totp,
            clipboardClearSeconds = clipboardClearSeconds,
        )
        if (posted) {
            _state.value = _state.value.copy(message = uiText(R.string.quick_copy_pinned))
        }
        return posted
    }

    /** Resolve KeePass `{REF:...}` and entry placeholders for display/copy without altering stored values. */
    fun resolveValue(item: VaultItem, raw: String, nowMillis: Long? = null): String =
        com.liliumapps.tesselpass.domain.FieldReferences.resolve(raw, item, repository.items.value, nowMillis)

    /** Whether showing [raw] resolved would show a secret, so it has to be hidden like one. */
    fun revealsSecret(item: VaultItem, raw: String): Boolean =
        com.liliumapps.tesselpass.domain.FieldReferences.revealsSecret(raw, item, repository.items.value)

    fun toggleFavorite(now: Long) {
        val id = itemId ?: return
        viewModelScope.launch {
            runCatching { repository.toggleFavorite(id, now) }
                .onFailure { e -> _state.value = _state.value.copy(message = e.userMessage(uiText(R.string.vault_error_save_failed))) }
        }
    }

    /** The code was copied: a counter-based one moves on to the next. */
    fun codeUsed() {
        val item = _state.value.item?.takeIf { it.isHotp } ?: return
        if (!repository.isReadOnly) advanceHotp(System.currentTimeMillis(), item.id)
    }

    fun advanceHotp(now: Long) {
        itemId?.let { advanceHotp(now, it) }
    }

    private fun advanceHotp(now: Long, id: String) {
        viewModelScope.launch {
            runCatching { repository.advanceHotp(id, now) }
                .onFailure { e -> _state.value = _state.value.copy(message = e.userMessage(uiText(R.string.vault_error_save_failed))) }
        }
    }

    /** Create a duplicate of the current item (including attachments, excluding passkey credential IDs). */
    fun duplicateItem(onCreated: (String) -> Unit) {
        val source = _state.value.item ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val baseTitle = source.title.ifBlank { context.getString(R.string.item_untitled) }
            val copyTitle = context.getString(R.string.item_detail_clone_suffix, baseTitle)
            val cloned = com.liliumapps.tesselpass.domain.QrPayloads.cloneItem(source, copyTitle, now)
            try {
                repository.upsert(cloned)
                for (att in source.attachments) {
                    val bytes = repository.attachmentContent(source.id, att.name) ?: continue
                    repository.addAttachment(cloned.id, att.name, bytes)
                }
                _state.value = _state.value.copy(message = uiText(R.string.item_detail_cloned))
                onCreated(cloned.id)
            } catch (e: OverLimitException) {
                _state.value = _state.value.copy(limitReached = e.text)
            } catch (e: Exception) {
                _state.value = _state.value.copy(message = e.userMessage(uiText(R.string.vault_error_save_failed)))
            }
        }
    }

    fun folderName(id: String?): String? = id?.let { folderId -> repository.folders.value.firstOrNull { it.id == folderId }?.path }

    /** The name of the template the item was made from, while the template exists. */
    /** The kinds of template [id]'s fields, by name, for items made from it. */
    fun templateKinds(id: String?): Map<String, FieldKind> =
        id?.let { templateId -> repository.templates.value.firstOrNull { it.id == templateId } }?.fields?.associate { it.label to it.kind }.orEmpty()

    fun templateName(id: String?): String? = id?.let { templateId -> repository.templates.value.firstOrNull { it.id == templateId }?.name }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }

    // ---- Attachments ----------------------------------------------------------------

    /** Whether the item can take another attachment; if not, says why before a file is picked. */
    fun canAttach(): Boolean {
        val item = itemId?.let(repository::getById) ?: return false
        val block = repository.limits().checkAttachment(item, size = 1) ?: return true
        _state.value = _state.value.copy(limitReached = block.text())
        return false
    }

    fun dismissLimit() {
        _state.value = _state.value.copy(limitReached = null)
    }

    /** Attach a file picked with ACTION_OPEN_DOCUMENT. */
    fun addAttachment(uri: Uri) {
        val id = itemId ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            var limitReached: UiText? = null
            val message = try {
                val name = withContext(Dispatchers.IO) { displayName(uri) } ?: "attachment"
                val content = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        // One byte over the cap is enough for the repository to refuse it.
                        input.readNBytesCompat(MAX_READ_BYTES)
                    } ?: throw LocalizedException(uiText(R.string.item_detail_read_failed), "Couldn't read that file")
                }
                when (val result = repository.addAttachment(id, name, content)) {
                    is VaultRepository.AttachResult.Added -> uiText(R.string.item_detail_attached, result.name)
                    is VaultRepository.AttachResult.TooLarge -> result.text
                    is VaultRepository.AttachResult.OverLimit -> null.also { limitReached = result.text }
                    VaultRepository.AttachResult.ItemGone -> uiText(R.string.item_detail_gone)
                }
            } catch (e: Exception) {
                e.userMessage(uiText(R.string.item_detail_attach_failed))
            }
            _state.value = _state.value.copy(busy = false, message = message, limitReached = limitReached)
        }
    }

    /** Save an attachment to a document created with ACTION_CREATE_DOCUMENT. */
    fun saveAttachment(name: String, target: Uri) {
        val id = itemId ?: return
        viewModelScope.launch {
            val message = try {
                val content = repository.attachmentContent(id, name) ?: throw LocalizedException(uiText(R.string.item_detail_attachment_missing), "Attachment not found")
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(target, "wt")?.use { it.write(content) }
                        ?: throw LocalizedException(uiText(R.string.item_detail_write_failed), "Couldn't write the file")
                }
                uiText(R.string.item_detail_saved, name)
            } catch (e: Exception) {
                e.userMessage(uiText(R.string.item_detail_save_failed))
            }
            _state.value = _state.value.copy(message = message)
        }
    }

    fun removeAttachment(name: String) {
        val id = itemId ?: return
        viewModelScope.launch {
            try {
                repository.removeAttachment(id, name)
                _state.value = _state.value.copy(message = uiText(R.string.item_detail_removed, name))
            } catch (e: Exception) {
                _state.value = _state.value.copy(message = e.userMessage(uiText(R.string.vault_error_save_failed)))
            }
        }
    }

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    /** Remove the item's passkey; the item itself (and its password) stays. */
    fun deletePasskey() {
        val item = _state.value.item ?: return
        viewModelScope.launch {
            try {
                repository.upsert(Passkeys.without(item, System.currentTimeMillis()))
                _state.value = _state.value.copy(message = uiText(R.string.passkeys_deleted))
            } catch (e: Exception) {
                _state.value = _state.value.copy(message = e.userMessage(uiText(R.string.vault_error_save_failed)))
            }
        }
    }

    /**
     * Put an earlier password back. It's an ordinary edit, so the current password goes into
     * the history and the restore can itself be undone.
     */
    fun restorePassword(secret: String) {
        val item = _state.value.item ?: return
        val key = listOf("password", "key", "cvv").firstOrNull { k -> item.type.schema.any { it.key == k } } ?: return
        if (item.fields[key] == secret) return
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            try {
                repository.upsert(item.copy(fields = item.fields + (key to secret), updatedAt = now, passwordUpdatedAt = now))
                _state.value = _state.value.copy(history = repository.passwordHistory(item.id), message = uiText(R.string.item_detail_password_restored))
            } catch (e: OverLimitException) {
                _state.value = _state.value.copy(limitReached = e.text)
            } catch (e: Exception) {
                _state.value = _state.value.copy(message = e.userMessage(uiText(R.string.vault_error_save_failed)))
            }
        }
    }

    /** Forget an old password ([secret]), or the whole history when it's null. */
    fun deleteFromHistory(secret: String?) {
        val id = itemId ?: return
        viewModelScope.launch {
            try {
                repository.deleteFromHistory(id, secret)
                _state.value = _state.value.copy(
                    history = repository.passwordHistory(id),
                    versions = repository.entryHistory(id),
                    message = uiText(if (secret == null) R.string.item_detail_history_cleared else R.string.item_detail_history_deleted),
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(message = e.userMessage(uiText(R.string.vault_error_save_failed)))
            }
        }
    }

    /** Restore an entire historical snapshot onto this item (current version stays in history). */
    fun restoreHistoryVersion(version: com.liliumapps.tesselpass.data.kdbx.VaultDocument.EntryHistoryVersion) {
        val id = itemId ?: return
        viewModelScope.launch {
            try {
                repository.restoreHistoryVersion(id, version, System.currentTimeMillis())
                _state.value = _state.value.copy(
                    history = repository.passwordHistory(id),
                    versions = repository.entryHistory(id),
                    message = uiText(R.string.item_detail_version_restored),
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(message = e.userMessage(uiText(R.string.vault_error_save_failed)))
            }
        }
    }

    /** Delete a single historical snapshot. */
    fun deleteHistoryVersion(version: com.liliumapps.tesselpass.data.kdbx.VaultDocument.EntryHistoryVersion) {
        val id = itemId ?: return
        viewModelScope.launch {
            try {
                repository.deleteHistoryVersion(id, version)
                _state.value = _state.value.copy(
                    history = repository.passwordHistory(id),
                    versions = repository.entryHistory(id),
                    message = uiText(R.string.item_detail_history_deleted),
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(message = e.userMessage(uiText(R.string.vault_error_save_failed)))
            }
        }
    }

    /** False when the vault has no trash (its recycle bin is off): deleting is then for good. */
    val hasTrash: StateFlow<Boolean> = repository.hasTrash

    val readOnly: StateFlow<Boolean> = repository.readOnly
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000), repository.isReadOnly)

    fun moveToTrash(now: Long) {
        val id = itemId ?: return
        viewModelScope.launch {
            try {
                repository.moveToTrash(id, now)
                _state.value = _state.value.copy(deleted = true)
            } catch (e: Exception) {
                _state.value = _state.value.copy(message = e.userMessage(uiText(R.string.vault_error_save_failed)))
            }
        }
    }
}
