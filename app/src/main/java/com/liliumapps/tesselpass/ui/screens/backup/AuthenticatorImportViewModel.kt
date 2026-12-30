package com.liliumapps.tesselpass.ui.screens.backup

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.transfer.authenticator.AegisImport
import com.liliumapps.tesselpass.transfer.authenticator.ExtraOtpImports
import com.liliumapps.tesselpass.transfer.authenticator.GoogleMigration
import com.liliumapps.tesselpass.transfer.authenticator.OtpBackup
import com.liliumapps.tesselpass.transfer.authenticator.OtpFormatException
import com.liliumapps.tesselpass.transfer.authenticator.OtpImport
import com.liliumapps.tesselpass.transfer.authenticator.OtpImportFile
import com.liliumapps.tesselpass.transfer.authenticator.OtpImportPlan
import com.liliumapps.tesselpass.transfer.authenticator.OtpWrongPasswordException
import com.liliumapps.tesselpass.transfer.authenticator.TwoFasImport
import com.liliumapps.tesselpass.ui.LocalizedException
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import com.liliumapps.tesselpass.ui.userMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import javax.inject.Inject

/** The authenticator apps Tessel Pass imports from. */
enum class OtpSource(@param:StringRes val label: Int) {
    GOOGLE(R.string.otp_import_google),
    AEGIS(R.string.otp_import_aegis),
    TWO_FAS(R.string.otp_import_2fas),
    OTHER(R.string.otp_import_other),
    SCREENSHOT(R.string.otp_import_screenshot),
}

data class OtpImportUiState(
    /** The sheet listing the sources. */
    val choosing: Boolean = false,
    /** The camera, reading Google Authenticator transfer codes. */
    val scanning: Boolean = false,
    /** The dialog for a pasted transfer link. */
    val pasting: Boolean = false,
    /** Transfer codes read so far and how many the export has; shown between scans. */
    val scanned: Int = 0,
    val total: Int = 0,
    /** An encrypted export waiting for its password. */
    val askPassword: OtpSource? = null,
    val passwordError: UiText? = null,
    val busy: Boolean = false,
    val preview: OtpImportPreview? = null,
    val done: OtpImportPreview? = null,
    val error: UiText? = null,
) {
    /** Between two Google Authenticator scans, with codes still to go. */
    val betweenScans: Boolean get() = !scanning && total > 0 && scanned in 1 until total && preview == null
}

data class OtpImportPreview(
    val source: OtpSource,
    val plan: OtpImportPlan,
    val attachToExisting: Boolean = true,
    /** How many tokens match an existing login when [attachToExisting] is on. */
    val matchableCount: Int = plan.attachedItems.size,
)

/**
 * Imports one-time code tokens from Google Authenticator, Aegis and 2FAS as Login items. A
 * password for an encrypted export is used once and cleared; it's never stored. Imports are
 * free and not counted against Pro limits (they add neither folders nor tags).
 */
@HiltViewModel
class AuthenticatorImportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: VaultRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(OtpImportUiState())
    val state: StateFlow<OtpImportUiState> = _state.asStateFlow()

    /** Google Authenticator batches read so far, by index; all from [batchId]. */
    private val batches = sortedMapOf<Int, GoogleMigration.Batch>()
    private var batchId: Int? = null
    private var encrypted: OtpBackup.Encrypted? = null
    private var lastPreviewFile: Pair<OtpSource, OtpImportFile>? = null

    fun chooseSource() {
        reset()
        _state.value = OtpImportUiState(choosing = true)
    }

    fun dismiss() {
        reset()
        _state.value = OtpImportUiState()
    }

    fun clearError() { _state.value = _state.value.copy(error = null) }

    private fun reset() {
        batches.clear()
        batchId = null
        encrypted = null
        lastPreviewFile = null
    }

    // ---- Google Authenticator ---------------------------------------------------------

    fun scanGoogle() { _state.value = _state.value.copy(choosing = false, scanning = true, pasting = false) }

    fun pasteGoogle() { _state.value = _state.value.copy(choosing = false, pasting = true) }

    fun stopScanning() {
        _state.value = _state.value.copy(scanning = false)
        if (batches.isEmpty()) dismiss()
    }

    fun stopPasting() {
        _state.value = _state.value.copy(pasting = false)
        if (batches.isEmpty()) dismiss()
    }

    /** Whether a scanned QR code is the next part of the export: a transfer code not yet read. */
    fun acceptsTransferCode(text: String): Boolean {
        val batch = GoogleMigration.parse(text) ?: return false
        return fits(batch)
    }

    private fun fits(batch: GoogleMigration.Batch): Boolean =
        batches.isEmpty() || (batch.batchId == batchId && batch.batchSize == _state.value.total && batch.batchIndex !in batches)

    fun onTransferCode(text: String) {
        val batch = GoogleMigration.parse(text) ?: return
        _state.value = _state.value.copy(scanning = false)
        add(listOf(batch))
    }

    /** One or more transfer links, one per line or separated by spaces. */
    fun onPasted(text: String) {
        val links = text.split(Regex("\\s+")).filter(GoogleMigration::isMigrationLink)
        val parsed = links.map { GoogleMigration.parse(it) }
        if (parsed.isEmpty() || parsed.any { it == null }) {
            _state.value = _state.value.copy(error = uiText(R.string.otp_import_google_bad_link))
            return
        }
        _state.value = _state.value.copy(pasting = false)
        add(parsed.filterNotNull())
    }

    private fun add(new: List<GoogleMigration.Batch>) {
        for (batch in new) {
            if (batches.isEmpty()) batchId = batch.batchId
            if (fits(batch)) {
                batches[batch.batchIndex] = batch
                _state.value = _state.value.copy(total = batch.batchSize, scanned = batches.size)
            }
        }
        if (batches.size >= _state.value.total) reviewScanned()
    }

    fun scanNext() { _state.value = _state.value.copy(scanning = true) }

    /** Go on with the codes read so far, e.g. when one of the export's codes is lost. */
    fun reviewScanned() {
        val parts = batches.values.map { it.file }
        val file = OtpImportFile(parts.flatMap { it.tokens }, parts.sumOf { it.unreadable })
        batches.clear()
        _state.value = _state.value.copy(scanned = 0, total = 0)
        preview(OtpSource.GOOGLE, file)
    }

    /** Decode a single QR screenshot (either a Google Authenticator migration QR or an otpauth:// QR). */
    fun onScreenshotDecoded(text: String?) {
        if (text == null) {
            _state.value = OtpImportUiState(error = uiText(R.string.scan_qr_none_found))
            return
        }
        val migration = GoogleMigration.parse(text)
        if (migration != null) {
            _state.value = OtpImportUiState()
            add(listOf(migration))
            return
        }
        val single = ExtraOtpImports.parseSingleOtpUri(text)
        if (single != null) {
            preview(OtpSource.SCREENSHOT, OtpImportFile(listOf(single)))
            return
        }
        _state.value = OtpImportUiState(error = uiText(R.string.otp_import_screenshot_unsupported))
    }

    // ---- File-based authenticator imports ---------------------------------------------

    fun openFile(source: OtpSource, uri: Uri) {
        viewModelScope.launch {
            _state.value = OtpImportUiState(busy = true)
            try {
                val backup = withContext(Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use(::readLimited)
                        ?: throw LocalizedException(uiText(R.string.backup_could_not_read_file), "Could not read file")
                    try {
                        when (source) {
                            OtpSource.AEGIS -> AegisImport.read(bytes.toString(Charsets.UTF_8))
                            OtpSource.TWO_FAS -> TwoFasImport.read(bytes.toString(Charsets.UTF_8))
                            OtpSource.OTHER -> ExtraOtpImports.readAuto(bytes)
                            OtpSource.GOOGLE, OtpSource.SCREENSHOT -> throw OtpFormatException("Use QR scanner")
                        }
                    } finally {
                        bytes.fill(0)
                    }
                }
                when (backup) {
                    is OtpBackup.Plain -> preview(source, backup.file)
                    is OtpBackup.Encrypted -> {
                        encrypted = backup
                        _state.value = OtpImportUiState(askPassword = source)
                    }
                }
            } catch (e: OtpFormatException) {
                _state.value = OtpImportUiState(error = uiText(R.string.otp_import_not_export, context.getString(source.label)))
            } catch (_: VirtualMachineError) {
                // Out of memory, or nesting deep enough to exhaust the stack: a crafted file.
                _state.value = OtpImportUiState(error = uiText(R.string.otp_import_not_export, context.getString(source.label)))
            } catch (e: Exception) {
                _state.value = OtpImportUiState(error = e.userMessage(uiText(R.string.backup_import_failed)))
            }
        }
    }

    /** Decrypt the waiting export with [password], then clear it. */
    fun submitPassword(password: CharArray) {
        val source = _state.value.askPassword
        val backup = encrypted
        if (source == null || backup == null) {
            password.fill('\u0000')
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, passwordError = null)
            try {
                val file = withContext(Dispatchers.Default) { backup.decrypt(password) }
                encrypted = null
                preview(source, file)
            } catch (e: OtpWrongPasswordException) {
                _state.value = _state.value.copy(busy = false, passwordError = uiText(R.string.otp_import_wrong_password))
            } catch (e: Exception) {
                encrypted = null
                _state.value = OtpImportUiState(error = uiText(R.string.otp_import_not_export, context.getString(source.label)))
            } catch (_: VirtualMachineError) {
                encrypted = null
                _state.value = OtpImportUiState(error = uiText(R.string.otp_import_not_export, context.getString(source.label)))
            } finally {
                password.fill('\u0000')
            }
        }
    }

    // ---- Confirm ----------------------------------------------------------------------

    private fun preview(source: OtpSource, file: OtpImportFile, attachToExisting: Boolean = true) {
        lastPreviewFile = source to file
        val now = System.currentTimeMillis()
        val existing = repository.items.value
        val fallback = context.getString(source.label)
        val withAttach = OtpImport.plan(file, existing, fallback, now, attachToExisting = true)
        val plan = if (attachToExisting) withAttach else OtpImport.plan(file, existing, fallback, now, attachToExisting = false)
        _state.value = OtpImportUiState(
            preview = OtpImportPreview(
                source = source,
                plan = plan,
                attachToExisting = attachToExisting,
                matchableCount = withAttach.attachedItems.size,
            ),
        )
    }

    fun setAttachToExisting(attach: Boolean) {
        val (source, file) = lastPreviewFile ?: return
        preview(source, file, attachToExisting = attach)
    }

    fun confirm() {
        val preview = _state.value.preview ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            try {
                if (preview.plan.totalImported > 0) {
                    repository.addAll(
                        items = preview.plan.items,
                        folders = emptyList(),
                        updatedItems = preview.plan.attachedItems,
                    )
                }
                _state.value = OtpImportUiState(done = preview)
            } catch (e: Exception) {
                _state.value = OtpImportUiState(error = e.userMessage(uiText(R.string.backup_import_failed)))
            }
        }
    }

    override fun onCleared() {
        reset()
    }

    private fun readLimited(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_FILE_BYTES) throw LocalizedException(uiText(R.string.otp_import_too_large), "The export is too large")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private companion object {
        /** Aegis exports carry icons; even large ones stay well under this. */
        const val MAX_FILE_BYTES = 16 * 1024 * 1024
    }
}
