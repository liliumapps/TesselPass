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
    ): Strength? {
        if (trustedWebClient && webDomains.isNotEmpty()) {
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
    ): Boolean = strength(savedUrl, savedAppId, targetPackage, webDomains, trustedWebClient) != null

    /** The best [strength] over each saved URL (the main URL and KeePassXC's `KP2A_URL` extras). */
    fun bestStrength(
        savedUrls: List<String>,
        savedAppId: String?,
        targetPackage: String,
        webDomains: Set<String>,
        trustedWebClient: Boolean,
    ): Strength? =
        (savedUrls.ifEmpty { listOf<String?>(null) })
            .mapNotNull { url -> strength(url, savedAppId, targetPackage, webDomains, trustedWebClient) }
            .maxOrNull()

    fun matchesAny(
        savedUrls: List<String>,
        savedAppId: String?,
        targetPackage: String,
        webDomains: Set<String>,
        trustedWebClient: Boolean,
    ): Boolean = bestStrength(savedUrls, savedAppId, targetPackage, webDomains, trustedWebClient) != null

    fun normalizeHost(raw: String?): String? {
        val value = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if (value.startsWith("androidapp://", ignoreCase = true)) return null
        val withScheme = if ("://" in value) value else "https://$value"
        val host = runCatching { URI(withScheme).host }.getOrNull() ?: return null
        return runCatching {
            IDN.toASCII(host.trimEnd('.'), IDN.USE_STD3_ASCII_RULES).lowercase()
        }.getOrNull()?.takeIf(String::isNotEmpty)
    }

    /**
     * The part of a host a site owns, from the bundled Public Suffix List ([PublicSuffixes]):
     * `example.co.uk` for `login.example.co.uk`, `alice.github.io` for `alice.github.io`. Null
     * when the host is itself a public suffix. Before the list is loaded (unit tests that don't
     * install it), falls back to [fallbackRegistrableDomain].
     */
    fun registrableDomain(host: String): String? {
        val list = PublicSuffixes.current() ?: return fallbackRegistrableDomain(host)
        return list.registrableDomain(host)
    }

    /** The last two labels, or three under common two-part suffixes (`example.co.uk`). */
    fun fallbackRegistrableDomain(host: String): String {
        val labels = host.split('.')
        if (labels.size <= 2) return host
        val lastTwo = labels.takeLast(2).joinToString(".")
        return if (lastTwo in TWO_PART_SUFFIXES && labels.size >= 3) labels.takeLast(3).joinToString(".") else lastTwo
    }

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

    private val TWO_PART_SUFFIXES = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "ltd.uk", "plc.uk", "net.uk",
        "com.au", "net.au", "org.au", "edu.au", "gov.au",
        "co.in", "net.in", "org.in", "gov.in", "ac.in", "edu.in", "firm.in", "gen.in", "ind.in",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "com.br", "net.br", "org.br", "gov.br",
        "com.cn", "net.cn", "org.cn", "gov.cn",
        "co.nz", "net.nz", "org.nz",
        "co.za", "org.za", "gov.za",
        "com.mx", "com.ar", "com.co", "com.pe", "com.ve", "com.ec",
        "com.sg", "com.my", "com.ph", "com.vn", "com.hk", "com.tw", "com.tr", "com.sa", "com.eg", "com.pk", "com.bd", "com.ng",
        "co.kr", "or.kr", "co.id", "co.il", "co.th", "ac.th",
    )
}
