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
import com.liliumapps.tesselpass.security.PersonCheck
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.security.yubikey.YubiKeySession
import com.liliumapps.tesselpass.transfer.CredentialTransfer
import com.liliumapps.tesselpass.transfer.CxfCodec
import com.liliumapps.tesselpass.transfer.importers.CsvColumnMap
import com.liliumapps.tesselpass.transfer.importers.CsvImport
import com.liliumapps.tesselpass.transfer.importers.DedupMode
import com.liliumapps.tesselpass.transfer.importers.DedupPlan
import com.liliumapps.tesselpass.transfer.importers.FileImportState
import com.liliumapps.tesselpass.transfer.importers.ImportDedup
import com.liliumapps.tesselpass.transfer.importers.ImportFormatException
import com.liliumapps.tesselpass.transfer.importers.ImportWrongPasswordException
import com.liliumapps.tesselpass.transfer.importers.ParsedVaultImport
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport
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
    /** Encrypted password-manager export file waiting for its password. */
    val filePassword: FilePasswordPrompt? = null,
    /** Unknown CSV file waiting for column mapping. */
    val csvMapping: FileImportState.NeedsCsvMapping? = null,
    /** Parsed file import ready to preview with deduplication options. */
    val filePreview: FileImportPreview? = null,
    /** Shown after importing an unencrypted export file, reminding the user to delete it. */
    val plaintextCleanupReminder: CleanupReminder? = null,
)

/** [incomplete] when some of the file wasn't imported, so it shouldn't be deleted unchecked. */
data class CleanupReminder(val fileName: String, val incomplete: Boolean)

/** [passed] once the person confirmed it's them with one of [checks]; [failed] is the one they just got wrong. */
data class PlainExportCheck(
    val checks: List<PersonCheck>,
    val failed: PersonCheck? = null,
    val busy: Boolean = false,
    val passed: Boolean = false,
)

data class TransferPreview(val source: String, val items: List<VaultItem>, val folders: List<Folder>, val alreadyHere: Int, val skipped: Int)

data class FilePasswordPrompt(val sourceLabel: String, val error: UiText? = null)

data class FileImportPreview(
    val sourceLabel: String,
    val fileName: String,
    val wasEncrypted: Boolean,
    val mode: DedupMode,
    val plan: DedupPlan,
)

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

    /** True when the active vault is in read-only mode (blocks imports). */
    val readOnly: StateFlow<Boolean> = repository.readOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), repository.isReadOnly)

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

    private var pendingEncryptedFile: FileImportState.NeedsPassword? = null
    private var pendingParsedImport: ParsedVaultImport? = null
    private var pendingImportFileName: String = ""
    private var pendingImportWasEncrypted: Boolean = false

    /** Read any supported offline password manager export file (CSV, Bitwarden JSON, 1Password .1pux, Proton Pass, KeePass XML, CXF). */
    fun importFile(uri: Uri, fileName: String) {
        viewModelScope.launch {
            clearPendingFileImport()
            _state.value = ImportExportUiState(busy = true)
            try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        readLimited(stream, PasswordFileImport.MAX_FILE_BYTES)
                    } ?: throw LocalizedException(uiText(R.string.backup_could_not_read_file), "Could not read file")
                }
                pendingImportFileName = fileName
                val readState = try {
                    withContext(Dispatchers.Default) {
                        PasswordFileImport.read(bytes, fileName, System.currentTimeMillis())
                    }
                } finally {
                    bytes.fill(0)
                }
                when (readState) {
                    is FileImportState.Ready -> showFilePreview(readState.parsed, wasEncrypted = false)
                    is FileImportState.NeedsPassword -> {
                        pendingEncryptedFile = readState
                        _state.value = ImportExportUiState(filePassword = FilePasswordPrompt(readState.sourceLabel))
                    }
                    is FileImportState.NeedsCsvMapping -> {
                        _state.value = ImportExportUiState(csvMapping = readState)
                    }
                }
            } catch (_: ImportFormatException) {
                _state.value = ImportExportUiState(error = uiText(R.string.backup_file_unsupported))
            } catch (_: VirtualMachineError) {
                _state.value = ImportExportUiState(error = uiText(R.string.backup_import_failed))
            } catch (e: Exception) {
                _state.value = ImportExportUiState(error = e.userMessage(uiText(R.string.backup_import_failed)))
            }
        }
    }

    fun submitFilePassword(password: CharArray) {
        val pending = pendingEncryptedFile ?: run { password.fill('\u0000'); return }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, filePassword = FilePasswordPrompt(pending.sourceLabel))
            try {
                val parsed = withContext(Dispatchers.Default) { pending.decrypt(password) }
                pendingEncryptedFile = null
                showFilePreview(parsed, wasEncrypted = true)
            } catch (_: ImportWrongPasswordException) {
                _state.value = ImportExportUiState(
                    filePassword = FilePasswordPrompt(pending.sourceLabel, error = uiText(R.string.otp_import_wrong_password)),
                )
            } catch (_: ImportFormatException) {
                pendingEncryptedFile = null
                _state.value = ImportExportUiState(error = uiText(R.string.backup_file_unsupported))
            } catch (_: VirtualMachineError) {
                pendingEncryptedFile = null
                _state.value = ImportExportUiState(error = uiText(R.string.backup_import_failed))
            } catch (e: Exception) {
                pendingEncryptedFile = null
                _state.value = ImportExportUiState(error = e.userMessage(uiText(R.string.backup_import_failed)))
            } finally {
                password.fill('\u0000')
            }
        }
    }

    fun applyCsvMapping(mapping: CsvColumnMap) {
        val csv = _state.value.csvMapping ?: return
        viewModelScope.launch {
            _state.value = ImportExportUiState(busy = true)
            try {
                val parsed = withContext(Dispatchers.Default) {
                    CsvImport.parseWithMapping(csv.rawCsv, mapping, csv.sourceLabel, System.currentTimeMillis())
                }
                showFilePreview(parsed, wasEncrypted = false)
            } catch (_: VirtualMachineError) {
                _state.value = ImportExportUiState(error = uiText(R.string.backup_import_failed))
            } catch (e: Exception) {
                _state.value = ImportExportUiState(error = e.userMessage(uiText(R.string.backup_import_failed)))
            }
        }
    }

    private suspend fun showFilePreview(parsed: ParsedVaultImport, wasEncrypted: Boolean, mode: DedupMode = DedupMode.MERGE) {
        pendingParsedImport = parsed
        pendingImportWasEncrypted = wasEncrypted
        val plan = withContext(Dispatchers.Default) {
            ImportDedup.plan(parsed, repository.items.value, repository.folders.value, mode, System.currentTimeMillis())
        }
        _state.value = ImportExportUiState(
            filePreview = FileImportPreview(
                sourceLabel = parsed.sourceLabel,
                fileName = pendingImportFileName,
                wasEncrypted = wasEncrypted,
                mode = mode,
                plan = plan,
            ),
        )
    }

    fun setFileImportDedupMode(mode: DedupMode) {
        val parsed = pendingParsedImport ?: return
        viewModelScope.launch { showFilePreview(parsed, pendingImportWasEncrypted, mode) }
    }

    fun confirmFileImport() {
        val preview = _state.value.filePreview ?: return
        val plan = preview.plan
        viewModelScope.launch {
            _state.value = ImportExportUiState(busy = true)
            try {
                repository.addAll(
                    items = plan.toAdd,
                    folders = plan.foldersToAdd,
                    updatedItems = plan.toUpdate,
                    attachments = plan.attachments,
                )
                val total = plan.toAdd.size + plan.toUpdate.size
                clearPendingFileImport()
                _state.value = ImportExportUiState(
                    message = uiPlural(R.plurals.backup_imported_from, total, total, preview.sourceLabel),
                    plaintextCleanupReminder = if (!preview.wasEncrypted && preview.fileName.isNotBlank()) CleanupReminder(preview.fileName, plan.leavesSomethingOut) else null,
                )
            } catch (e: Exception) {
                _state.value = ImportExportUiState(error = e.userMessage(uiText(R.string.backup_import_failed)))
            }
        }
    }

    fun cancelFileImport() {
        clearPendingFileImport()
        _state.value = ImportExportUiState()
    }

    fun dismissCleanupReminder() {
        _state.value = _state.value.copy(plaintextCleanupReminder = null)
    }

    private fun clearPendingFileImport() {
        pendingEncryptedFile = null
        pendingParsedImport = null
        pendingImportFileName = ""
        pendingImportWasEncrypted = false
    }

    private suspend fun previewCxfJson(json: String, source: String) {
        val result = withContext(Dispatchers.Default) { CxfCodec.import(json, System.currentTimeMillis()) }
        val have = repository.items.value.map { it.id }.toSet()
        val fresh = result.items.filter { it.id !in have }
        val usedFolders = result.folders.filter { f -> fresh.any { it.folderId == f.id } }
        _state.value = ImportExportUiState(transfer = TransferPreview(source, fresh, usedFolders, result.items.size - fresh.size, result.skipped))
    }

    private val _plainExport = MutableStateFlow<PlainExportCheck?>(null)

    /** An unencrypted export waiting for the person to show it's them; null when none is. */
    val plainExport: StateFlow<PlainExportCheck?> = _plainExport.asStateFlow()

    /**
     * Ask for the unencrypted export. Someone holding an unlocked phone must not be able to copy
     * the whole vault out, so nothing is written before one of the vault's checks passed. A
     * vault that opens with a YubiKey alone has none to ask for.
     */
    fun startPlainExport(deviceBiometricAvailable: Boolean) {
        val parts = crypto.keyParts() ?: return
        viewModelScope.launch {
            val fingerprint = deviceBiometricAvailable && crypto.biometricConfirmCipher() != null
            _plainExport.value = PlainExportCheck(parts.personChecks(fingerprint))
        }
    }

    fun cancelPlainExport() { _plainExport.value = null }

    suspend fun biometricConfirmCipher(): javax.crypto.Cipher? = crypto.biometricConfirmCipher()

    fun confirmPlainExportWithPassword(password: String) = checkPerson(PersonCheck.PASSWORD) { crypto.verifyPassword(password.toCharArray()) }

    fun confirmPlainExportWithKeyFile(uri: Uri) = checkPerson(PersonCheck.KEY_FILE) { crypto.verifyKeyFile(uri) }

    fun confirmPlainExportWithFingerprint(cipher: javax.crypto.Cipher) = checkPerson(PersonCheck.FINGERPRINT) { crypto.verifyBiometricConfirmation(cipher) }

    /** Go on without a check, when the vault has none ([PlainExportCheck.checks] is empty). */
    fun confirmPlainExport() {
        _plainExport.value = _plainExport.value?.takeIf { it.checks.isEmpty() }?.copy(passed = true) ?: _plainExport.value
    }

    private fun checkPerson(check: PersonCheck, verify: suspend () -> Boolean) {
        val asked = _plainExport.value?.takeIf { check in it.checks && !it.busy && !it.passed } ?: return
        _plainExport.value = asked.copy(busy = true, failed = null)
        viewModelScope.launch {
            val passed = try {
                verify()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                false
            }
            // Cancelled meanwhile: stay cancelled.
            if (_plainExport.value != null) _plainExport.value = asked.copy(passed = passed, failed = check.takeIf { !passed })
        }
    }

    /** Write the unlocked vault as an unencrypted FIDO CXF 1.0 JSON file, once [plainExport] passed. */
    fun exportCxfFile(uri: Uri) {
        val allowed = _plainExport.value?.passed == true
        _plainExport.value = null
        if (!allowed) return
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
            if (total > maxBytes) throw LocalizedException(uiText(R.string.backup_file_too_large), "File too large")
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

    /** Export a self-contained offline printable HTML Emergency Recovery Sheet (no secrets). */
    fun exportEmergencySheet(uri: Uri) {
        viewModelScope.launch {
            _state.value = ImportExportUiState(busy = true)
            try {
                val profile = crypto.activeVault.value
                val db = repository.databaseSettings()
                val cipherName = if (db?.cipher == com.liliumapps.tesselpass.data.kdbx.DatabaseCipher.CHACHA20) "ChaCha20" else "AES-256"
                val kdfName = when (db?.kdfKind) {
                    com.liliumapps.tesselpass.data.kdbx.DatabaseKdfKind.ARGON2D -> "Argon2d"
                    com.liliumapps.tesselpass.data.kdbx.DatabaseKdfKind.AES_KDF -> "AES-KDF"
                    else -> "Argon2id"
                }
                val formatSummary = "${db?.formatVersion ?: "KDBX 4.x"} · $cipherName · $kdfName"
                val location = if (profile == null || profile.inAppStorage) {
                    context.getString(R.string.settings_vault_on_this_phone)
                } else {
                    profile.documentName ?: context.getString(R.string.settings_vault_file_folder)
                }
                withContext(Dispatchers.IO) {
                    val keyFileName = profile?.keyFileUri?.let { raw ->
                        runCatching { com.liliumapps.tesselpass.ui.design.fileLabel(context, Uri.parse(raw)) }.getOrNull()
                    }
                    val html = com.liliumapps.tesselpass.data.backup.EmergencySheet.renderHtml(
                        com.liliumapps.tesselpass.data.backup.EmergencySheet.Metadata(
                            sheetTitle = context.getString(R.string.emergency_sheet_title),
                            warningText = context.getString(R.string.emergency_sheet_warning),
                            vaultName = profile?.name ?: "Tessel Pass",
                            fileLocation = location,
                            formatSummary = formatSummary,
                            keyFileName = keyFileName,
                            keyFileFingerprint = crypto.keyFileFingerprint(),
                            yubiKeySlot = profile?.yubiKeySlot,
                            labels = com.liliumapps.tesselpass.data.backup.EmergencySheet.Labels(
                                language = context.resources.configuration.locales[0].toLanguageTag(),
                                generated = context.getString(R.string.emergency_sheet_generated, java.time.LocalDate.now().toString()),
                                challenge = profile?.yubiKeySlot?.let { context.getString(R.string.emergency_sheet_challenge, it) },
                                important = context.getString(R.string.emergency_sheet_important),
                                details = context.getString(R.string.emergency_sheet_details),
                                vaultName = context.getString(R.string.emergency_sheet_vault_name),
                                vaultFile = context.getString(R.string.emergency_sheet_vault_file),
                                encryption = context.getString(R.string.emergency_sheet_encryption),
                                keyFile = context.getString(R.string.emergency_sheet_key_file),
                                hardwareKey = context.getString(R.string.emergency_sheet_hardware_key),
                                required = context.getString(R.string.emergency_sheet_required),
                                none = context.getString(R.string.emergency_sheet_none),
                                handwritten = context.getString(R.string.emergency_sheet_handwritten),
                                masterPassword = context.getString(R.string.emergency_sheet_master_password),
                                locations = context.getString(R.string.emergency_sheet_locations),
                                notes = context.getString(R.string.emergency_sheet_notes),
                                howTo = context.getString(R.string.emergency_sheet_how_to),
                                stepFile = context.getString(R.string.emergency_sheet_step_file),
                                stepApp = context.getString(R.string.emergency_sheet_step_app),
                                stepPassword = context.getString(R.string.emergency_sheet_step_password),
                            ),
                        ),
                    )
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(html.toByteArray(Charsets.UTF_8))
                    } ?: throw LocalizedException(uiText(R.string.backup_could_not_open_file), "Could not open file")
                }
                _state.value = ImportExportUiState(message = uiText(R.string.emergency_sheet_saved))
            } catch (e: Exception) {
                _state.value = ImportExportUiState(error = e.userMessage(uiText(R.string.emergency_sheet_failed)))
            }
        }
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
