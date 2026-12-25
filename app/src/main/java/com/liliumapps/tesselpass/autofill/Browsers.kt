package com.liliumapps.tesselpass.autofill

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import com.liliumapps.tesselpass.R
import org.json.JSONObject

/**
 * Browsers whose reported web domain is trusted for matching saved websites. Any other app's
 * WebView could claim any domain, so other apps only match by a linked app ID.
 *
 * Package names alone are never trusted: known browsers are pinned to their official release
 * signing certificates from `res/raw/privileged_browsers.json` (the same Google Password Manager
 * list used by Credential Manager). An unlisted browser is trusted only if the user explicitly set
 * it as Android's default browser (and it is not impersonating a pinned package or a system portal).
 */
object Browsers {

    @Volatile private var pinnedCerts: Map<String, Set<String>>? = null

    /** Packages in `privileged_browsers.json` that are credential helpers, not web browsers. */
    private val NON_BROWSER_PACKAGES = setOf(
        "com.google.android.gms",
        "com.fido.fido2client",
        "com.oplus.credential",
        "com.citrix.Receiver",
    )

    /** System packages that must never receive saved website credentials. */
    private val DISALLOWED_PACKAGES = setOf(
        "android",
        "com.google.android.captiveportallogin",
        "com.android.captiveportallogin",
    )

    /**
     * Whether [pkg] is a verified browser whose reported web domain may be trusted for autofill.
     */
    fun isTrusted(context: Context, pkg: String): Boolean {
        if (pkg.isBlank() || pkg in DISALLOWED_PACKAGES || pkg in NON_BROWSER_PACKAGES) return false
        val pinned = pinnedCertificates(context)
        val expectedCerts = pinned[pkg]
        if (expectedCerts != null) {
            val actualCerts = AppLinks.allSignaturesOf(context, pkg)
            return actualCerts.any { it in expectedCerts }
        }
        // Unlisted browsers (e.g. F-Droid forks) are trusted only when explicitly chosen as the
        // device's default browser by the user, preventing sideloaded package-squatting attacks.
        val browserIntent = Intent(Intent.ACTION_VIEW, "https://".toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val defaultPkg = runCatching {
            context.packageManager.resolveActivity(browserIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
        }.getOrNull()
        return defaultPkg == pkg && defaultPkg !in DISALLOWED_PACKAGES && defaultPkg !in NON_BROWSER_PACKAGES
    }

    /**
     * True if [pkg] is a known or trusted web browser whose package ID must never be pinned as a
     * native app link on a saved login (preventing website logins from matching every site).
     */
    fun isBrowserPackage(context: Context, pkg: String): Boolean {
        if (pkg.isBlank() || pkg in NON_BROWSER_PACKAGES) return false
        return pkg in pinnedCertificates(context) || isTrusted(context, pkg)
    }

    internal fun parsePinnedCertificates(json: String): Map<String, Set<String>> {
        val result = linkedMapOf<String, MutableSet<String>>()
        val apps = runCatching { JSONObject(json).optJSONArray("apps") }.getOrNull() ?: return emptyMap()
        for (i in 0 until apps.length()) {
            val info = apps.optJSONObject(i)?.optJSONObject("info") ?: continue
            val pkg = if (info.isNull("package_name")) "" else info.optString("package_name").trim()
            if (pkg.isEmpty() || pkg in NON_BROWSER_PACKAGES || pkg in DISALLOWED_PACKAGES) continue
            val sigs = info.optJSONArray("signatures") ?: continue
            val digests = mutableSetOf<String>()
            for (j in 0 until sigs.length()) {
                val entry = sigs.optJSONObject(j) ?: continue
                val build = if (entry.isNull("build")) "" else entry.optString("build")
                if (build != "release") continue
                val fp = if (entry.isNull("cert_fingerprint_sha256")) "" else entry.optString("cert_fingerprint_sha256")
                val normalized = fp.replace(":", "").trim().lowercase()
                if (normalized.length == 64 && normalized.all { it in '0'..'9' || it in 'a'..'f' }) {
                    digests += normalized
                }
            }
            if (digests.isNotEmpty()) result.getOrPut(pkg) { mutableSetOf() }.addAll(digests)
        }
        return result
    }

    private fun pinnedCertificates(context: Context): Map<String, Set<String>> {
        pinnedCerts?.let { return it }
        return synchronized(this) {
            pinnedCerts ?: runCatching {
                context.resources.openRawResource(R.raw.privileged_browsers).bufferedReader().use { parsePinnedCertificates(it.readText()) }
            }.getOrDefault(emptyMap()).also { pinnedCerts = it }
        }
    }
}
