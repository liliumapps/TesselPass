package com.liliumapps.tesselpass.autofill

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * Browsers whose reported web domain is trusted for matching saved websites. Any other app's
 * WebView could claim any domain, so other apps only match by a linked app ID.
 *
 * Keep in step with the compatibility packages in `res/xml/autofill_service.xml`.
 */
object Browsers {
    /** A browser on the trusted list, or the phone's default browser. */
    fun isTrusted(context: Context, pkg: String): Boolean {
        if (pkg in trusted) return true
        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        return context.packageManager.resolveActivity(browserIntent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == pkg
    }

    val trusted: Set<String> = setOf(
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary",
        "com.google.android.apps.chrome", "org.chromium.chrome",
        "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.fenix.nightly",
        "org.mozilla.focus", "org.mozilla.klar", "org.mozilla.fennec_fdroid", "io.github.forkmaintainers.iceraven",
        "org.ironfoxoss.ironfox", "org.torproject.torbrowser",
        "com.brave.browser", "com.brave.browser_beta", "com.brave.browser_nightly",
        "com.microsoft.emmx", "com.microsoft.emmx.beta", "com.microsoft.emmx.dev", "com.microsoft.emmx.canary",
        "com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser.beta",
        "com.opera.browser", "com.opera.browser.beta", "com.opera.mini.native", "com.opera.gx",
        "com.vivaldi.browser", "com.vivaldi.browser.snapshot",
        "com.duckduckgo.mobile.android", "com.ecosia.android", "com.kiwibrowser.browser",
        "com.yandex.browser", "com.naver.whale", "com.qwant.liberty",
        "org.bromite.bromite", "org.cromite.cromite", "app.vanadium.browser", "org.ungoogled.chromium.stable",
        "com.stoutner.privacybrowser.standard", "mark.via.gp", "com.mmbox.xbrowser",
        "com.google.android.captiveportallogin",
    )
}
