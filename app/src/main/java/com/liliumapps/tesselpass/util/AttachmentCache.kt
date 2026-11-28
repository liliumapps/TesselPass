package com.liliumapps.tesselpass.util

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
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

    /** Write [content] under its own name in a fresh directory and return a shareable URI. */
    suspend fun share(name: String, content: ByteArray): Uri = withContext(Dispatchers.IO) {
        val dir = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
        val file = File(dir, safeName(name))
        file.writeBytes(content)
        FileProvider.getUriForFile(context, "${context.packageName}.attachments", file)
    }

    fun clear() {
        root.deleteRecursively()
    }

    private fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim().ifEmpty { "attachment" }

    companion object {
        private const val DIRECTORY = "attachments"

        fun mimeType(name: String): String =
            name.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() }
                ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
                ?: "application/octet-stream"
    }
}
