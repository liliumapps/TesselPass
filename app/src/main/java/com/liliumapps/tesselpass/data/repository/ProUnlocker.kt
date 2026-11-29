package com.liliumapps.tesselpass.data.repository

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.liliumapps.tesselpass.BuildConfig
import java.security.MessageDigest

/**
 * Offline verification of the separate Tessel Pass Pro unlocker app (`com.liliumapps.tesselpass.pro`).
 *
 * Neither app has internet permission. Tessel Pass unlocks Pro when the unlocker package is
 * installed and its APK signing certificate matches either:
 *  - a configured SHA-256 digest in `BuildConfig.PRO_SIGNING_CERT_SHA256` (Play App Signing cert
 *    for `:pro`), or
 *  - this app's own signing certificate (`SIGNATURE_MATCH`, e.g. local debug/dev builds).
 */
object ProUnlocker {
    const val RELEASE_PACKAGE = "com.liliumapps.tesselpass.pro"
    const val DEBUG_PACKAGE = "com.liliumapps.tesselpass.pro.debug"
    const val MAIN_ACTIVITY_CLASS = "com.liliumapps.tesselpass.pro.MainActivity"
    const val PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=$RELEASE_PACKAGE"
    const val MARKET_URI = "market://details?id=$RELEASE_PACKAGE"

    fun isInstalledAndVerified(context: Context): Boolean =
        verifiedPackageName(context) != null

    fun verifiedPackageName(context: Context): String? {
        val candidates = if (BuildConfig.DEV_CHANNEL) {
            listOf(DEBUG_PACKAGE, RELEASE_PACKAGE)
        } else {
            listOf(RELEASE_PACKAGE)
        }
        return candidates.firstOrNull { isPackageVerified(context, it) }
    }

    /**
     * Explicit intent to open the installed Tessel Pass Pro unlocker screen. Targets
     * [MAIN_ACTIVITY_CLASS] directly so it still works if the user hid the Pro launcher icon.
     */
    fun launchIntent(context: Context): Intent? {
        val pkg = verifiedPackageName(context) ?: return null
        val intent = Intent().apply {
            component = ComponentName(pkg, MAIN_ACTIVITY_CLASS)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return intent.takeIf { it.resolveActivity(context.packageManager) != null }
    }

    private fun isPackageVerified(context: Context, packageName: String): Boolean {
        val pm = context.packageManager
        val info = try {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        val signingInfo = info.signingInfo ?: return false
        val signers = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        }.orEmpty()
        if (signers.isEmpty()) return false

        val digests = signers.map { sha256Hex(it.toByteArray()) }.toSet()
        val sameSignature = pm.checkSignatures(context.packageName, packageName) == PackageManager.SIGNATURE_MATCH
        return verifySignerDigests(
            actualSha256Hex = digests,
            allowedSha256Csv = BuildConfig.PRO_SIGNING_CERT_SHA256,
            sameSignature = sameSignature,
        )
    }

    internal fun verifySignerDigests(
        actualSha256Hex: Set<String>,
        allowedSha256Csv: String,
        sameSignature: Boolean,
    ): Boolean {
        if (actualSha256Hex.isEmpty()) return false
        if (sameSignature) return true
        val allowed = parseAllowedDigests(allowedSha256Csv)
        if (allowed.isEmpty()) return false
        val normalizedActual = actualSha256Hex.map(::normalizeDigest).toSet()
        return normalizedActual.any { it in allowed }
    }

    internal fun parseAllowedDigests(csv: String): Set<String> =
        csv.split(',', ';', ' ', '\n')
            .map(::normalizeDigest)
            .filter { it.length == 64 }
            .toSet()

    private fun normalizeDigest(raw: String): String =
        raw.replace(":", "").trim().uppercase()

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            out.append(HEX[(b.toInt() ushr 4) and 0xF])
            out.append(HEX[b.toInt() and 0xF])
        }
        return out.toString()
    }

    private val HEX = "0123456789ABCDEF".toCharArray()
}
