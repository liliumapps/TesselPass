package com.liliumapps.tesselpass.ui.screens.item

/** How Tessel Pass can show an attachment: decoded in-app, or only saved/shared. */
enum class AttachmentKind {
    IMAGE,
    PDF,
    TEXT,
    OTHER;

    companion object {
        private val images = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif")
        private val texts = setOf(
            "txt", "md", "markdown", "csv", "tsv", "json", "log", "xml", "yaml", "yml", "toml", "ini", "conf", "cfg",
            "env", "properties", "pem", "key", "pub", "crt", "cer", "csr", "asc", "sig", "sh", "html", "htm", "rtf",
        )

        fun of(name: String): AttachmentKind {
            val ext = name.substringAfterLast('.', "").lowercase()
            return when {
                ext in images -> IMAGE
                ext == "pdf" -> PDF
                ext in texts || '.' !in name -> TEXT
                else -> OTHER
            }
        }
    }
}
