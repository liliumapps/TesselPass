package com.liliumapps.tesselpass.data.backup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.security.VaultStorage
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** A folder picked with ACTION_OPEN_DOCUMENT_TREE, reached through the Storage Access Framework. */
class SafBackupFolder(private val resolver: ContentResolver, private val treeUri: Uri) : BackupFolder {

    private val folder: Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))

    /** Document ids by display name. */
    private fun children(): Map<String, String> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getDocumentId(folder))
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val found = mutableMapOf<String, String>()
        (resolver.query(uri, projection, null, null, null) ?: throw IOException("Can't list the backup folder")).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                found.putIfAbsent(name, id)
            }
        }
        return found
    }

    override fun list(): Set<String> = children().keys

    override fun create(name: String, bytes: ByteArray): String {
        val document = DocumentsContract.createDocument(resolver, folder, VaultStorage.KDBX_MIME, name)
            ?: throw IOException("Can't create a file in the backup folder")
        try {
            (resolver.openOutputStream(document, "w") ?: throw IOException("Can't write the backup")).use { out ->
                out.write(bytes)
                out.flush()
                (out as? FileOutputStream)?.fd?.sync()
            }
            // Read it back: a backup that doesn't match the vault file is worse than none.
            val saved = resolver.openInputStream(document)?.use(Kdbx::readLimited) ?: throw IOException("Can't read the backup back")
            if (!MessageDigest.isEqual(sha256(saved), sha256(bytes))) throw IOException("The backup didn't save correctly")
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, document) }
            throw e
        }
        return displayName(document) ?: name
    }

    override fun delete(name: String): Boolean {
        val id = children()[name] ?: return false
        return DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, id))
    }

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
}
