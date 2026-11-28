package com.liliumapps.tesselpass.credentials

import android.content.Context
import androidx.credentials.provider.CallingAppInfo
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.autofill.AutofillMatcher
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import java.net.URI

/** Who a Credential Manager request is for. */
sealed interface Caller {
    /** A native app, matched by its package and signing certificate. */
    data class App(val packageName: String, val signature: String?) : Caller

    /** A website, as reported by a browser whose identity was verified. */
    data class Website(val host: String, val browserPackage: String) : Caller
}

/**
 * Works out who a request is for. A request with an origin comes from a browser acting for a
 * website; it's only believed when the browser's package and signing certificates are on the
 * bundled privileged-browser list (`res/raw/privileged_browsers.json`, Google Password Manager's
 * published list, release builds only). That check is local: Tessel Pass has no network.
 */
object CallerOrigin {

    @Volatile private var allowlist: String? = null

    private fun allowlist(context: Context): String =
        allowlist ?: context.resources.openRawResource(R.raw.privileged_browsers).bufferedReader().use { it.readText() }.also { allowlist = it }

    /** Null when the request claims a website the caller can't vouch for: refuse it. */
    fun resolve(context: Context, info: CallingAppInfo): Caller? {
        if (!info.isOriginPopulated()) return Caller.App(info.packageName, AppLinks.signatureOf(info.signingInfo))
        val origin = trustedOrigin(context, info) ?: return null
        val uri = runCatching { URI(origin) }.getOrNull() ?: return null
        // Passwords only go to secure pages.
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val host = AutofillMatcher.normalizeHost(origin) ?: return null
        return Caller.Website(host, info.packageName)
    }

    /** The origin [info] reports, only when the caller is a browser on the bundled list. */
    fun trustedOrigin(context: Context, info: CallingAppInfo): String? = try {
        info.getOrigin(allowlist(context))
    } catch (_: IllegalStateException) {
        null // An origin from an app that isn't a trusted browser.
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Logins for [caller], best match first. */
    fun logins(items: List<VaultItem>, caller: Caller): List<VaultItem> = when (caller) {
        is Caller.App -> AppLinks.loginsForApp(items, caller.packageName, caller.signature).sortedByDescending { it.updatedAt }
        is Caller.Website -> items.asSequence()
            .filter { !it.deleted && it.type != ItemType.CARD && it.type != ItemType.NOTE && !it.fields["password"].isNullOrEmpty() }
            .mapNotNull { item ->
                AutofillMatcher.bestStrength(item.allUrls, null, caller.browserPackage, setOf(caller.host), trustedWebClient = true)?.let { item to it }
            }
            .sortedWith(compareByDescending<Pair<VaultItem, AutofillMatcher.Strength>> { it.second }.thenByDescending { it.first.updatedAt })
            .map { it.first }
            .toList()
    }

    /** What the blocklist is keyed on: the website, or the app. */
    fun blockKey(caller: Caller): String = when (caller) {
        is Caller.App -> caller.packageName
        is Caller.Website -> caller.host
    }
}
