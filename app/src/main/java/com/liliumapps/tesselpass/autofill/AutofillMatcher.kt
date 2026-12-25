package com.liliumapps.tesselpass.autofill

import java.net.IDN
import java.net.URI

/**
 * Matches credentials to an Autofill caller without offering the entire vault to arbitrary apps.
 *
 * In a trusted browser ([Browsers]), a login matches when the page is on the saved site: the same
 * host, or another host of the same registrable domain (`login.example.com` for a saved
 * `example.com`). Native apps must match a package ID linked to the login. Web domains from other
 * apps' WebViews are not trusted, because a hostile app controls its own WebView and could claim
 * another site's origin.
 */
object AutofillMatcher {

    /** How well a login fits; higher is better, null is no match. */
    enum class Strength { DOMAIN, HOST, APP }

    fun strength(
        savedUrl: String?,
        savedAppId: String?,
        targetPackage: String,
        webDomains: Set<String>,
        trustedWebClient: Boolean,
        pageScheme: String? = null,
    ): Strength? {
        if (trustedWebClient && webDomains.isNotEmpty()) {
            // Never downgrade an https (or scheme-less) credential onto a non-https page (e.g. http://).
            if (pageScheme != null && !pageScheme.equals("https", ignoreCase = true)) {
                val raw = savedUrl?.trim().orEmpty()
                if (!raw.startsWith("$pageScheme://", ignoreCase = true)) return null
            }
            val savedHost = normalizeHost(savedUrl) ?: return null
            val pageHosts = webDomains.mapNotNull(::normalizeHost)
            if (pageHosts.any { it == savedHost }) return Strength.HOST
            if (isIpAddress(savedHost)) return null
            // A saved host that is itself a public suffix (`github.io`) only matches exactly.
            val savedDomain = registrableDomain(savedHost) ?: return null
            return if (pageHosts.any { !isIpAddress(it) && registrableDomain(it) == savedDomain }) Strength.DOMAIN else null
        }
        val app = savedAppId?.trim()?.takeIf(::isValidPackageId) ?: return null
        return if (app == targetPackage) Strength.APP else null
    }

    fun matches(
        savedUrl: String?,
        savedAppId: String?,
        targetPackage: String,
        webDomains: Set<String>,
        trustedWebClient: Boolean,
        pageScheme: String? = null,
    ): Boolean = strength(savedUrl, savedAppId, targetPackage, webDomains, trustedWebClient, pageScheme) != null

    /** The best [strength] over each saved URL (the main URL and KeePassXC's `KP2A_URL` extras). */
    fun bestStrength(
        savedUrls: List<String>,
        savedAppId: String?,
        targetPackage: String,
        webDomains: Set<String>,
        trustedWebClient: Boolean,
        pageScheme: String? = null,
    ): Strength? =
        (savedUrls.ifEmpty { listOf<String?>(null) })
            .mapNotNull { url -> strength(url, savedAppId, targetPackage, webDomains, trustedWebClient, pageScheme) }
            .maxOrNull()

    fun matchesAny(
        savedUrls: List<String>,
        savedAppId: String?,
        targetPackage: String,
        webDomains: Set<String>,
        trustedWebClient: Boolean,
        pageScheme: String? = null,
    ): Boolean = bestStrength(savedUrls, savedAppId, targetPackage, webDomains, trustedWebClient, pageScheme) != null

    fun normalizeHost(raw: String?): String? {
        val value = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if (value.startsWith("androidapp://", ignoreCase = true)) return null
        val withScheme = when {
            "://" in value -> value
            value.startsWith("[") -> "https://$value"
            // Bare IPv6 literal like "::1" or "2001:db8::1"
            value.count { it == ':' } >= 2 -> "https://[$value]"
            else -> "https://$value"
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val host = uri.host ?: run {
            val auth = uri.rawAuthority?.takeIf { it.isNotEmpty() && '@' !in it && '[' !in it && !it.any(Char::isWhitespace) }
                ?: return null
            val colon = auth.lastIndexOf(':')
            if (colon >= 0) {
                val port = auth.substring(colon + 1)
                if (port.isEmpty() || !port.all(Char::isDigit)) return null
                auth.substring(0, colon)
            } else {
                auth
            }
        }.takeIf(String::isNotEmpty) ?: return null
        // IPv6 literals are returned bracketed by URI.host; IDN.toASCII rejects brackets/colons.
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.lowercase().takeIf { it.length > 2 }
        }
        return runCatching {
            IDN.toASCII(host.trimEnd('.'), IDN.USE_STD3_ASCII_RULES).lowercase()
        }.getOrNull()?.takeIf(String::isNotEmpty)
    }

    /**
     * The part of a host a site owns, from the bundled Public Suffix List ([PublicSuffixes]):
     * `example.co.uk` for `login.example.co.uk`, `alice.github.io` for `alice.github.io`. Fails
     * closed (returns null) if the host is a public suffix or the list is unavailable, so
     * sibling sites under a public suffix never match each other.
     */
    fun registrableDomain(host: String): String? =
        PublicSuffixes.current()?.registrableDomain(host)

    private fun isIpAddress(host: String): Boolean =
        host.all { it.isDigit() || it == '.' } || host.contains(':')

    fun isValidPackageId(value: String): Boolean {
        val parts = value.split('.')
        return parts.size >= 2 && parts.all { part ->
            part.isNotEmpty() &&
                (part.first().isLetter() || part.first() == '_') &&
                part.all { it.isLetterOrDigit() || it == '_' }
        }
    }
}
