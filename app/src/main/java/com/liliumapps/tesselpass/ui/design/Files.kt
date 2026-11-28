package com.liliumapps.tesselpass.ui.design

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.liliumapps.tesselpass.R

/** "Documents/KeePass" from a tree URI like ".../tree/primary%3ADocuments%2FKeePass". */
@Composable
fun folderLabel(tree: Uri): String {
    val internal = stringResource(R.string.files_internal_storage)
    val fallback = stringResource(R.string.files_chosen_folder)
    return runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifEmpty { internal } }
        .getOrDefault(fallback)
}

/** The display name of a picked document. */
fun fileLabel(context: Context, uri: Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: context.getString(R.string.files_selected_file)

/** "412 KB", "1.2 MB", in the phone's language. */
fun formatSize(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)
