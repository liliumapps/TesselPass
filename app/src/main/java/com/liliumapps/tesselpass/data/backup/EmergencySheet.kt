package com.liliumapps.tesselpass.data.backup

import java.security.MessageDigest
import java.time.LocalDate

/**
 * Generates a self-contained, offline, print-ready HTML Emergency Recovery Sheet for a KDBX vault.
 *
 * Security invariants:
 * - Zero external URLs, scripts, fonts, or images (strictly offline).
 * - NEVER writes the master password, raw key-file contents, or any vault entries.
 * - All dynamic metadata is strictly HTML-escaped.
 */
object EmergencySheet {

    data class Metadata(
        val sheetTitle: String = "Tessel Pass Emergency Recovery Sheet",
        val warningText: String = "Print this sheet, write your master password by hand, and store it in a safe place.",
        val vaultName: String,
        val fileLocation: String,
        val formatSummary: String,
        val keyFileName: String? = null,
        val keyFileFingerprint: String? = null,
        val yubiKeySlot: Int? = null,
        val generatedDate: String = LocalDate.now().toString(),
    )

    /**
     * Compute a non-reversible verification fingerprint for a key file's 32-byte KeePass key so
     * the owner can confirm a backed-up key file matches without leaking key material.
     */
    fun keyFileFingerprint(keyFileKey: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").apply {
            update("tesselpass:keyfile-fingerprint:".toByteArray(Charsets.UTF_8))
            update(keyFileKey)
        }.digest()
        return digest.take(16).chunked(2).joinToString("-") { pair ->
            "%02X%02X".format(pair[0], pair[1])
        }
    }

    /** Render the self-contained printable HTML sheet as UTF-8 text. */
    fun renderHtml(meta: Metadata): String {
        val title = esc(meta.sheetTitle)
        val warning = esc(meta.warningText)
        val vaultName = esc(meta.vaultName.ifBlank { "Tessel Pass" })
        val location = esc(meta.fileLocation)
        val format = esc(meta.formatSummary)
        val date = esc(meta.generatedDate)
        val keyFileRow = when {
            !meta.keyFileName.isNullOrBlank() && !meta.keyFileFingerprint.isNullOrBlank() ->
                "${esc(meta.keyFileName)}<br><code>${esc(meta.keyFileFingerprint)}</code>"
            !meta.keyFileFingerprint.isNullOrBlank() ->
                "Required · <code>${esc(meta.keyFileFingerprint)}</code>"
            !meta.keyFileName.isNullOrBlank() -> esc(meta.keyFileName)
            else -> "None"
        }
        val hwKeyRow = meta.yubiKeySlot?.let { "Challenge-response (Slot $it)" } ?: "None"

        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>$title — $vaultName</title>
            <style>
              :root { color-scheme: light; }
              * { box-sizing: border-box; }
              body {
                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif;
                color: #111827;
                background: #ffffff;
                margin: 0;
                padding: 28px;
                line-height: 1.45;
              }
              .sheet {
                max-width: 720px;
                margin: 0 auto;
                border: 2px solid #111827;
                border-radius: 12px;
                padding: 28px 32px;
              }
              header {
                border-bottom: 2px solid #111827;
                padding-bottom: 14px;
                margin-bottom: 18px;
              }
              h1 { font-size: 22px; margin: 0 0 6px 0; }
              .meta-date { font-size: 13px; color: #4b5563; margin: 0; }
              .banner {
                background: #fef3c7;
                border: 1px solid #d97706;
                border-radius: 8px;
                padding: 12px 14px;
                font-size: 13.5px;
                margin-bottom: 20px;
              }
              h2 {
                font-size: 14px;
                text-transform: uppercase;
                letter-spacing: 0.06em;
                color: #374151;
                margin: 22px 0 10px 0;
              }
              table { width: 100%; border-collapse: collapse; font-size: 14px; }
              th, td { text-align: left; padding: 8px 10px; border-bottom: 1px solid #d1d5db; vertical-align: top; }
              th { width: 34%; color: #4b5563; font-weight: 600; }
              code { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12.5px; }
              .write-box {
                border: 1.5px dashed #6b7280;
                border-radius: 8px;
                padding: 14px 16px;
                margin-top: 8px;
              }
              .write-label { font-size: 12px; font-weight: 600; color: #374151; margin-top: 12px; }
              .write-label:first-child { margin-top: 0; }
              .write-line {
                border-bottom: 1.5px solid #9ca3af;
                height: 30px;
                margin-bottom: 6px;
              }
              ol { padding-left: 20px; font-size: 13.5px; margin: 8px 0 0 0; }
              li { margin-bottom: 6px; }
              @media print {
                body { padding: 0; }
                .sheet { border: 1.5px solid #000; max-width: none; }
              }
            </style>
            </head>
            <body>
              <div class="sheet">
                <header>
                  <h1>$title</h1>
                  <p class="meta-date">Generated: $date · Standard KeePass KDBX format</p>
                </header>
                <div class="banner"><strong>Important:</strong> $warning</div>

                <h2>Vault Details</h2>
                <table>
                  <tr><th>Vault name</th><td>$vaultName</td></tr>
                  <tr><th>Vault file</th><td>$location</td></tr>
                  <tr><th>Encryption &amp; KDF</th><td>$format</td></tr>
                  <tr><th>Key file</th><td>$keyFileRow</td></tr>
                  <tr><th>Hardware key</th><td>$hwKeyRow</td></tr>
                </table>

                <h2>Handwritten Recovery Information</h2>
                <div class="write-box">
                  <div class="write-label">Master Password (write by hand only)</div>
                  <div class="write-line"></div>
                  <div class="write-line"></div>
                  <div class="write-label">Vault &amp; Key File Backup Locations</div>
                  <div class="write-line"></div>
                  <div class="write-label">Hardware Key / Recovery Notes</div>
                  <div class="write-line"></div>
                  <div class="write-line"></div>
                </div>

                <h2>How to Open This Vault Offline</h2>
                <ol>
                  <li>Locate your encrypted <code>.kdbx</code> vault file (and key file / hardware key if listed above).</li>
                  <li>Open the file in <strong>Tessel Pass</strong> on Android, or in any standard KeePass KDBX 4-compatible app (such as <strong>KeePassXC</strong> on desktop).</li>
                  <li>Enter the handwritten master password (and select the key file or tap the hardware key if used).</li>
                </ol>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    private fun esc(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }
}
