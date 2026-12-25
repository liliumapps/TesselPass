package com.liliumapps.tesselpass.util

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Short-lived decrypted copies of attachments, so another app can open one. Files live in a
 * private cache directory, are shared only through a read-only FileProvider grant, and are
 * deleted when the vault locks and when the app starts.
 */
@Singleton
class AttachmentCache @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val root get() = File(context.cacheDir, DIRECTORY)
    private val ioLock = Any()
    private val clearEpoch = AtomicLong(0L)
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Write [content] under its own name in a fresh directory and return a shareable URI. */
    suspend fun share(name: String, content: ByteArray, allowed: () -> Boolean = { true }): Uri = withContext(Dispatchers.IO) {
        val startedEpoch = clearEpoch.get()
        val file = synchronized(ioLock) {
            if (!allowed() || clearEpoch.get() != startedEpoch) throw CancellationException("Attachment cache cleared")
            val dir = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
            val target = File(dir, safeName(name))
            target.writeBytes(content)
            target
        }
        FileProvider.getUriForFile(context, "${context.packageName}.attachments", file)
    }

    /**
     * Invalidate any in-flight [share] and delete cached attachment files off the calling thread,
     * so locking the vault never stalls the main thread and never races a concurrent export write.
     */
    fun clear() {
        clearEpoch.incrementAndGet()
        cleanupScope.launch {
            synchronized(ioLock) {
                root.deleteRecursively()
            }
        }
    }

    companion object {
        private const val DIRECTORY = "attachments"
        private const val MAX_NAME_BYTES = 200

        /**
         * A file name for [name] that stays inside its directory: no separators or control
         * characters, not "." or "..", and short enough for the file system (the extension kept).
         */
        fun safeName(name: String): String {
            val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim()
            if (cleaned.isEmpty() || cleaned.all { it == '.' }) return "attachment"
            if (cleaned.toByteArray().size <= MAX_NAME_BYTES) return cleaned
            val extension = cleaned.substringAfterLast('.', "").take(16).let { if (it.isEmpty()) "" else ".$it" }
            var base = cleaned.removeSuffix(extension)
            while (base.isNotEmpty() && (base + extension).toByteArray().size > MAX_NAME_BYTES) base = base.dropLast(1)
            return (base.ifEmpty { "attachment" } + extension)
        }

        fun mimeType(name: String): String =
            name.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() }
                ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
                ?: "application/octet-stream"
    }
}
