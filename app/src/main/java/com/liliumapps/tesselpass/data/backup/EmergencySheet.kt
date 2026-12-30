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

    /** The sheet's fixed words, in the app's language ([language] is its tag, for screen readers and printing). */
    data class Labels(
        val language: String = "en",
        /** With the date already in it. */
        val generated: String? = null,
        /** With the YubiKey slot already in it. */
        val challenge: String? = null,
        val important: String = "Important:",
        val details: String = "Vault details",
        val vaultName: String = "Vault name",
        val vaultFile: String = "Vault file",
        val encryption: String = "Encryption and key derivation",
        val keyFile: String = "Key file",
        val hardwareKey: String = "Hardware key",
        val required: String = "Required",
        val none: String = "None",
        val handwritten: String = "Handwritten recovery information",
        val masterPassword: String = "Master password (write by hand only)",
        val locations: String = "Where the vault and key file backups are",
        val notes: String = "Hardware key and recovery notes",
        val howTo: String = "How to open this vault offline",
        val stepFile: String = "Find your encrypted .kdbx vault file (and the key file or hardware key, if listed above).",
        val stepApp: String = "Open the file in Tessel Pass on Android, or in any app that reads KeePass KDBX 4 files, such as KeePassXC on a computer.",
        val stepPassword: String = "Enter the handwritten master password (and choose the key file or touch the hardware key, if used).",
    )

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
        val labels: Labels = Labels(),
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
        val l = meta.labels
        val title = esc(meta.sheetTitle)
        val warning = esc(meta.warningText)
        val vaultName = esc(meta.vaultName.ifBlank { "Tessel Pass" })
        val location = esc(meta.fileLocation)
        val format = esc(meta.formatSummary)
        val generated = esc(l.generated ?: "Generated: ${meta.generatedDate} · Standard KeePass KDBX format")
        val keyFileRow = when {
            !meta.keyFileName.isNullOrBlank() && !meta.keyFileFingerprint.isNullOrBlank() ->
                "${esc(meta.keyFileName)}<br><code>${esc(meta.keyFileFingerprint)}</code>"
            !meta.keyFileFingerprint.isNullOrBlank() ->
                "${esc(l.required)} · <code>${esc(meta.keyFileFingerprint)}</code>"
            !meta.keyFileName.isNullOrBlank() -> esc(meta.keyFileName)
            else -> esc(l.none)
        }
        val hwKeyRow = esc(meta.yubiKeySlot?.let { l.challenge ?: "Challenge-response (slot $it)" } ?: l.none)

        return """
            <!DOCTYPE html>
            <html lang="${esc(l.language)}">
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
                  <p class="meta-date">$generated</p>
                </header>
                <div class="banner"><strong>${esc(l.important)}</strong> $warning</div>

                <h2>${esc(l.details)}</h2>
                <table>
                  <tr><th>${esc(l.vaultName)}</th><td>$vaultName</td></tr>
                  <tr><th>${esc(l.vaultFile)}</th><td>$location</td></tr>
                  <tr><th>${esc(l.encryption)}</th><td>$format</td></tr>
                  <tr><th>${esc(l.keyFile)}</th><td>$keyFileRow</td></tr>
                  <tr><th>${esc(l.hardwareKey)}</th><td>$hwKeyRow</td></tr>
                </table>

                <h2>${esc(l.handwritten)}</h2>
                <div class="write-box">
                  <div class="write-label">${esc(l.masterPassword)}</div>
                  <div class="write-line"></div>
                  <div class="write-line"></div>
                  <div class="write-label">${esc(l.locations)}</div>
                  <div class="write-line"></div>
                  <div class="write-label">${esc(l.notes)}</div>
                  <div class="write-line"></div>
                  <div class="write-line"></div>
                </div>

                <h2>${esc(l.howTo)}</h2>
                <ol>
                  <li>${esc(l.stepFile)}</li>
                  <li>${esc(l.stepApp)}</li>
                  <li>${esc(l.stepPassword)}</li>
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
