package com.liliumapps.tesselpass.ui.screens.backup

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.transfer.CredentialTransfer
import com.liliumapps.tesselpass.transfer.CxfCodec
import androidx.credentials.providerevents.exception.ImportCredentialsCancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.LocalizedException
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiPlural
import com.liliumapps.tesselpass.ui.uiText
import com.liliumapps.tesselpass.ui.userMessage
import javax.inject.Inject

data class ImportExportUiState(
    val busy: Boolean = false,
    val message: UiText? = null,
    val error: UiText? = null,
    /** Items another password manager sent, waiting for the user to confirm the import. */
    val transfer: TransferPreview? = null,
)

data class TransferPreview(val source: String, val items: List<VaultItem>, val folders: List<Folder>, val alreadyHere: Int, val skipped: Int)

@HiltViewModel
class ImportExportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: VaultRepository,
    private val transfer: CredentialTransfer,
    private val settingsRepository: SettingsRepository,
    private val crypto: VaultCrypto,
) : ViewModel() {

    /** Whether other password managers may import from Tessel Pass. */
    val exportEnabled: StateFlow<Boolean> = settingsRepository.settings.map { it.transferExportEnabled }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun setExportEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setTransferExportEnabled(enabled)
            if (enabled) transfer.refreshExport(crypto.activeVault.value?.name ?: "Tessel Pass") else transfer.clearExport()
        }
    }

    /** Ask Android to let the user pick a password manager, then preview what it sent. */
    fun importFromApp(activityContext: Context) {
        viewModelScope.launch {
            _state.value = ImportExportUiState(busy = true)
            try {
                val (json, source) = transfer.importFrom(activityContext)
                previewCxfJson(json, source)
            } catch (e: ImportCredentialsCancellationException) {
                _state.value = ImportExportUiState()
            } catch (_: VirtualMachineError) {
                // Out of memory, or nesting deep enough to exhaust the stack: what it sent can't be read.
                _state.value = ImportExportUiState(error = uiText(R.string.backup_import_failed))
            } catch (e: Exception) {
                _state.value = ImportExportUiState(error = uiText(R.string.backup_import_failed_reason, e.userMessage(uiText(R.string.backup_other_app_no_answer))))
            }
        }
    }

    /** Read an offline FIDO CXF 1.0 JSON file and preview items before adding them. */
    fun importCxfFile(uri: Uri, fallbackName: String) {
        viewModelScope.launch {
            _state.value = ImportExportUiState(busy = true)
            try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        readLimited(stream, CxfCodec.MAX_IMPORT_BYTES)
                    } ?: throw LocalizedException(uiText(R.string.backup_could_not_read_file), "Could not read file")
                }
                val json = bytes.toString(Charsets.UTF_8)
                if (!CxfCodec.isCxfDocument(json)) {
                    _state.value = ImportExportUiState(error = uiText(R.string.backup_cxf_invalid))
                    return@launch
                }
                val source = CxfCodec.exporterDisplayName(json) ?: fallbackName
                previewCxfJson(json, source)
            } catch (_: VirtualMachineError) {
                _state.value = ImportExportUiState(error = uiText(R.string.backup_import_failed))
            } catch (e: Exception) {
                _state.value = ImportExportUiState(error = e.userMessage(uiText(R.string.backup_import_failed)))
            }
        }
    }

    private suspend fun previewCxfJson(json: String, source: String) {
        val result = withContext(Dispatchers.Default) { CxfCodec.import(json, System.currentTimeMillis()) }
        val have = repository.items.value.map { it.id }.toSet()
        val fresh = result.items.filter { it.id !in have }
        val usedFolders = result.folders.filter { f -> fresh.any { it.folderId == f.id } }
        _state.value = ImportExportUiState(transfer = TransferPreview(source, fresh, usedFolders, result.items.size - fresh.size, result.skipped))
    }

    /** Write the unlocked vault as an unencrypted FIDO CXF 1.0 JSON file (for offline migration). */
    fun exportCxfFile(uri: Uri) {
        viewModelScope.launch {
            _state.value = ImportExportUiState(busy = true)
            try {
                val plan = withContext(Dispatchers.Default) {
                    CxfCodec.export(
                        items = repository.items.value,
                        folders = repository.folders.value,
                        vaultId = crypto.activeVault.value?.id.orEmpty(),
                        vaultName = crypto.activeVault.value?.name ?: "Tessel Pass",
                        requestedTypes = CxfCodec.SUPPORTED_TYPES,
                        nowSeconds = System.currentTimeMillis() / 1000,
                    )
                }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(plan.json.toByteArray(Charsets.UTF_8)) }
                        ?: throw LocalizedException(uiText(R.string.backup_could_not_open_file), "Could not open file")
                }
                _state.value = ImportExportUiState(message = uiPlural(R.plurals.backup_exported, plan.itemCount))
            } catch (e: Exception) {
                _state.value = ImportExportUiState(error = e.userMessage(uiText(R.string.backup_export_failed)))
            }
        }
    }

    private fun readLimited(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw LocalizedException(uiText(R.string.backup_cxf_too_large), "File too large")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun confirmTransfer() {
        val preview = _state.value.transfer ?: return
        viewModelScope.launch {
            _state.value = ImportExportUiState(busy = true)
            try {
                repository.addAll(preview.items, preview.folders)
                val n = preview.items.size
                _state.value = ImportExportUiState(message = uiPlural(R.plurals.backup_imported_from, n, n, preview.source))
            } catch (e: Exception) {
                _state.value = ImportExportUiState(error = e.userMessage(uiText(R.string.backup_import_failed)))
            }
        }
    }

    fun cancelTransfer() { _state.value = ImportExportUiState() }

    private val _state = MutableStateFlow(ImportExportUiState())
    val state: StateFlow<ImportExportUiState> = _state.asStateFlow()

    fun clearMessage() { _state.value = _state.value.copy(message = null, error = null) }

    /** Whether the open vault needs a key file (offered as an export option). */
    val vaultUsesKeyFile: Boolean get() = repository.usesKeyFile()

    /** Held across Activity recreation while the SAF CreateDocument picker is open; zeroed on finish/clear. */
    private var pendingExportPassword: CharArray? = null
    private var pendingExportKeepKeyFile: Boolean = false

    fun prepareExport(password: String, keepKeyFile: Boolean) {
        pendingExportPassword?.fill('\u0000')
        pendingExportPassword = password.toCharArray()
        pendingExportKeepKeyFile = keepKeyFile
    }

    fun completePreparedExport(uri: Uri?) {
        val password = pendingExportPassword
        val keepKeyFile = pendingExportKeepKeyFile
        pendingExportPassword = null
        pendingExportKeepKeyFile = false
        if (uri == null || password == null) {
            password?.fill('\u0000')
            return
        }
        exportChars(uri, password, keepKeyFile)
    }

    fun export(uri: Uri, password: String, keepKeyFile: Boolean = false) {
        exportChars(uri, password.toCharArray(), keepKeyFile)
    }

    private fun exportChars(uri: Uri, password: CharArray, keepKeyFile: Boolean) {
        viewModelScope.launch {
            _state.value = ImportExportUiState(busy = true)
            try {
                val bytes = repository.exportKdbx(password, keepKeyFile)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw LocalizedException(uiText(R.string.backup_could_not_open_file), "Could not open file")
                }
                val count = repository.items.value.count { !it.deleted }
                _state.value = ImportExportUiState(message = uiPlural(R.plurals.backup_exported, count))
            } catch (e: Exception) {
                _state.value = ImportExportUiState(error = e.userMessage(uiText(R.string.backup_export_failed)))
            } finally {
                password.fill('\u0000')
            }
        }
    }

    /** The YubiKey of a database being merged in, when it needs one (see [import]). */
    val yubiKey = YubiKeySession()

    private val _keyWanted = MutableStateFlow(false)

    /** A merge runs with a YubiKey: the screen listens for the key and shows its prompt. */
    val keyWanted: StateFlow<Boolean> = _keyWanted.asStateFlow()

    private var importJob: kotlinx.coroutines.Job? = null

    fun cancelImport() {
        importJob?.cancel()
        importJob = null
        _keyWanted.value = false
        yubiKey.reset()
        _state.value = ImportExportUiState()
    }

    override fun onCleared() {
        pendingExportPassword?.fill('\u0000')
        pendingExportPassword = null
        yubiKey.reset()
    }

    /** Merge the KeePass database at [uri], opened with [password], [keyFile] and the YubiKey in [yubiKeySlot]. */
    fun import(uri: Uri, password: String, keyFile: Uri? = null, yubiKeySlot: Int? = null) {
        importJob?.cancel()
        importJob = viewModelScope.launch {
            _state.value = ImportExportUiState(busy = true)
            _keyWanted.value = yubiKeySlot != null
            try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use(Kdbx::readLimited)
                        ?: throw LocalizedException(uiText(R.string.backup_could_not_read_file), "Could not read file")
                }
                val keyFileBytes = keyFile?.let { key ->
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(key)?.use(Kdbx::readLimited)
                            ?: throw LocalizedException(uiText(R.string.backup_could_not_read_key_file), "Could not read the key file")
                    }
                }
                when (val result = repository.importKdbx(bytes, password.toCharArray(), keyFileBytes, yubiKeySlot?.let(yubiKey::responder))) {
                    is VaultRepository.ImportResult.Success ->
                        _state.value = ImportExportUiState(message = importSummary(result))
                    VaultRepository.ImportResult.WrongPassword ->
                        _state.value = ImportExportUiState(error = uiText(R.string.backup_wrong_password))
                    is VaultRepository.ImportResult.Error ->
                        _state.value = ImportExportUiState(error = result.text)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ImportExportUiState(error = e.userMessage(uiText(R.string.backup_import_failed)))
            } finally {
                _keyWanted.value = false
                yubiKey.reset()
            }
        }
    }

    private fun importSummary(result: VaultRepository.ImportResult.Success): UiText {
        val parts = buildList {
            if (result.added > 0) add(uiPlural(R.plurals.backup_merge_added, result.added))
            if (result.updated > 0) add(uiPlural(R.plurals.backup_merge_updated, result.updated))
            if (result.removed > 0) add(uiPlural(R.plurals.backup_merge_removed, result.removed))
        }
        return when (parts.size) {
            0 -> uiText(R.string.backup_up_to_date)
            1 -> uiText(R.string.backup_merge_summary_1, *parts.toTypedArray())
            2 -> uiText(R.string.backup_merge_summary_2, *parts.toTypedArray())
            else -> uiText(R.string.backup_merge_summary_3, *parts.toTypedArray())
        }
    }
}
