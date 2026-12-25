package com.liliumapps.tesselpass.ui.screens.item

import com.liliumapps.tesselpass.util.systemConfirmsCopy
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.LocalizedException
import com.liliumapps.tesselpass.ui.UiText
import com.liliumapps.tesselpass.ui.uiText
import com.liliumapps.tesselpass.ui.userMessage
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.util.AttachmentCache
import com.liliumapps.tesselpass.util.SecureClipboard
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import javax.inject.Inject

/**
 * Shows an attachment inside Tessel Pass. Images and text are decoded straight from memory.
 * PDFs need a seekable file for Android's renderer, so they get a private temporary copy in
 * the app's cache, deleted when the viewer closes or the vault locks. Nothing goes to shared
 * storage unless the user saves or shares it.
 */
@HiltViewModel
class AttachmentViewerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: VaultRepository,
    private val settingsRepository: SettingsRepository,
    private val cache: AttachmentCache,
    private val clipboard: SecureClipboard,
) : ViewModel() {

    sealed interface Content {
        data object Loading : Content
        data class Image(val bitmap: Bitmap) : Content
        data class Text(val text: String, val truncated: Boolean) : Content
        data class Pdf(val pageCount: Int) : Content
        data class Other(val size: Int) : Content
        data class Failed(val message: UiText) : Content
    }

    private val _content = MutableStateFlow<Content>(Content.Loading)
    val content: StateFlow<Content> = _content.asStateFlow()

    private val _message = MutableStateFlow<UiText?>(null)
    val message: StateFlow<UiText?> = _message.asStateFlow()

    private var itemId = ""
    private var name = ""
    private var pdfFile: File? = null
    private var pdfDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private val pdfLock = Mutex()
    @Volatile private var cleared = false

    fun load(itemId: String, name: String) {
        if (this.itemId == itemId && this.name == name) return
        this.itemId = itemId
        this.name = name
        viewModelScope.launch {
            val bytes = repository.attachmentContent(itemId, name)
            if (bytes == null) {
                _content.value = Content.Failed(uiText(R.string.attachment_gone))
                return@launch
            }
            _content.value = withContext(Dispatchers.Default) {
                runCatching { decode(bytes) }.getOrElse { Content.Failed(uiText(R.string.attachment_display_failed)) }
            }
        }
    }

    private suspend fun decode(bytes: ByteArray): Content = when (AttachmentKind.of(name)) {
        AttachmentKind.IMAGE -> decodeImage(bytes)?.let(Content::Image) ?: Content.Other(bytes.size)
        AttachmentKind.TEXT -> decodeText(bytes)
        AttachmentKind.PDF -> openPdf(bytes)
        AttachmentKind.OTHER -> Content.Other(bytes.size)
    }

    private fun decodeImage(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > MAX_IMAGE_SIDE || bounds.outHeight / sample > MAX_IMAGE_SIDE) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun decodeText(bytes: ByteArray): Content {
        val shown = if (bytes.size > MAX_TEXT_BYTES) bytes.copyOf(MAX_TEXT_BYTES) else bytes
        val text = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(shown))
                .toString()
        }.getOrElse { String(shown, Charsets.ISO_8859_1) }
        // Binary data with a text-like name isn't worth showing.
        if (text.count { it.isISOControl() && it !in "\n\r\t" } > text.length / 20) return Content.Other(bytes.size)
        return Content.Text(text, truncated = bytes.size > MAX_TEXT_BYTES)
    }

    private suspend fun openPdf(bytes: ByteArray): Content = pdfLock.withLock {
        if (cleared) return@withLock Content.Loading
        var file: File? = null
        var descriptor: ParcelFileDescriptor? = null
        try {
            file = File(context.cacheDir, "attachments/viewer-${System.nanoTime()}.pdf").apply {
                parentFile?.mkdirs()
                writeBytes(bytes)
            }
            descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(descriptor)
            pdfFile = file
            pdfDescriptor = descriptor
            pdfRenderer = renderer
            Content.Pdf(renderer.pageCount)
        } catch (t: Throwable) {
            runCatching { descriptor?.close() }
            file?.delete()
            throw t
        }
    }

    /** Render PDF page [index] at [width] pixels wide. */
    suspend fun renderPage(index: Int, width: Int): Bitmap? = withContext(Dispatchers.Default) {
        pdfLock.withLock {
            if (cleared) return@withLock null
            val renderer = pdfRenderer ?: return@withLock null
            if (index !in 0 until renderer.pageCount) return@withLock null
            try {
                renderer.openPage(index).use { page ->
                    if (page.width <= 0 || page.height <= 0) return@withLock null
                    val w = width.coerceIn(320, 2400)
                    val h = (w.toLong() * page.height / page.width).coerceIn(1L, MAX_PDF_PAGE_HEIGHT).toInt()
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmap ->
                        bitmap.eraseColor(android.graphics.Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    fun copyText(text: String) {
        viewModelScope.launch {
            val seconds = settingsRepository.settings.first().clipboardClearSeconds
            clipboard.copy(text, sensitive = true, clearAfterSeconds = seconds)
            if (!systemConfirmsCopy) _message.value = uiText(R.string.action_copied)
        }
    }

    fun save(target: Uri) {
        viewModelScope.launch {
            _message.value = try {
                val bytes = repository.attachmentContent(itemId, name) ?: throw LocalizedException(uiText(R.string.item_detail_attachment_missing), "Attachment not found")
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(target, "wt")?.use { it.write(bytes) } ?: throw LocalizedException(uiText(R.string.item_detail_write_failed), "Couldn't write the file")
                }
                uiText(R.string.item_detail_saved, name)
            } catch (e: Exception) {
                e.userMessage(uiText(R.string.attachment_save_failed))
            }
        }
    }

    /** Hand a decrypted copy to another app, as a share or as "open with". */
    fun handOff(share: Boolean, launch: (Intent) -> Unit) {
        viewModelScope.launch {
            val bytes = repository.attachmentContent(itemId, name) ?: return@launch
            // A write failure (such as a full disk) leaves the attachment unshared, not a crash.
            val uri = runCatching { cache.share(name, bytes, allowed = { repository.loaded.value }) }.getOrNull() ?: return@launch
            val type = AttachmentCache.mimeType(name)
            val intent = if (share) {
                Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
            } else {
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
            }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            launch(Intent.createChooser(intent, context.getString(if (share) R.string.attachment_share_with else R.string.item_detail_open_with, name)))
        }
    }

    fun clearMessage() { _message.value = null }

    override fun onCleared() {
        cleared = true
        _content.value = Content.Loading
        cleanupScope.launch {
            pdfLock.withLock {
                runCatching { pdfRenderer?.close() }
                pdfRenderer = null
                runCatching { pdfDescriptor?.close() }
                pdfDescriptor = null
                pdfFile?.delete()
                pdfFile = null
            }
        }
    }

    private companion object {
        const val MAX_IMAGE_SIDE = 2048
        const val MAX_TEXT_BYTES = 512 * 1024
        const val MAX_PDF_PAGE_HEIGHT = 4800L
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
