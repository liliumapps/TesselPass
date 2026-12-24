package com.liliumapps.tesselpass.credentials

import android.content.Context
import androidx.credentials.provider.CallingAppInfo
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.autofill.AutofillMatcher
import com.liliumapps.tesselpass.domain.VaultItem
import java.net.IDN
import java.net.URI

/**
 * Who is asking for a passkey, and with which WebAuthn origin.
 *
 * Tessel Pass has no network, so Digital Asset Links can't be checked:
 * - a [Browser] is believed only through [CallerOrigin.trustedOrigin] (the bundled
 *   privileged-browser list) and only for https pages; the RP ID must be the page's host or a
 *   registrable suffix of it;
 * - an [App] gets the origin Android defines for it, `android:apk-key-hash:<SHA-256 of its
 *   signing certificate>`, never one it claims. Its RP ID can't be verified, so creating a
 *   passkey asks the person to confirm the app and the site (trust on first use), and the passkey
 *   is then linked to that app's package and certificate.
 */
sealed interface PasskeyCaller {
    val origin: String
    val packageName: String

    data class Browser(override val origin: String, val host: String, override val packageName: String) : PasskeyCaller

    data class App(override val packageName: String, val signature: String) : PasskeyCaller {
        override val origin: String get() = "android:apk-key-hash:" + WebAuthn.b64(hexBytes(signature))

        /** [item] is linked to this app with this certificate. */
        fun isLinked(item: VaultItem): Boolean =
            packageName in AppLinks.appIds(item) && AppLinks.recordedSignature(item, packageName).equals(signature, ignoreCase = true)

        /** [item] is linked to some app (so only those apps may use its passkey). */
        fun linkedElsewhere(item: VaultItem): Boolean = AppLinks.appIds(item).isNotEmpty() && !isLinked(item)
    }

    companion object {
        /** Null when the caller can't be trusted for passkeys at all. */
        fun resolve(context: Context, info: CallingAppInfo): PasskeyCaller? {
            if (info.isOriginPopulated()) {
                val origin = CallerOrigin.trustedOrigin(context, info) ?: return null
                return browser(origin, info.packageName)
            }
            val signature = AppLinks.signatureOf(info.signingInfo) ?: return null
            return App(info.packageName, signature)
        }

        /** A browser's origin, when it's an https origin with a host name (including `localhost`). */
        fun browser(origin: String, browserPackage: String): Browser? {
            val clean = origin.trim().trimEnd('/')
            val uri = runCatching { URI(clean) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            val rawHost = uri.host ?: run {
                val authority = uri.rawAuthority?.takeUnless { it.isBlank() || '@' in it || '[' in it } ?: return null
                if (':' in authority) {
                    val port = authority.substringAfter(':').toIntOrNull()
                    if (port == null || port !in 1..65535) return null
                    authority.substringBefore(':')
                } else {
                    authority
                }
            }
            val host = domain(rawHost, allowLocalhost = true) ?: return null
            return Browser(clean, host, browserPackage)
        }

        /**
         * The RP ID to use for [requested] (null: the origin's host), or null when [caller] may
         * not use it. For browsers, WebAuthn's rule: the host itself (including `localhost`), or a
         * suffix of it that is still a registrable domain (`example.com` for `login.example.com`,
         * never `com` or `github.io`). Unicode IDN RP IDs are normalized via IDNA. For apps, any
         * valid registrable domain name (not `localhost`); the person confirms it.
         */
        fun rpId(caller: PasskeyCaller, requested: String?): String? = when (caller) {
            is Browser -> {
                val rpId = if (requested == null) {
                    caller.host
                } else {
                    domain(requested, allowLocalhost = true) ?: return null
                }
                when {
                    rpId == caller.host -> rpId
                    rpId != "localhost" && caller.host.endsWith(".$rpId") && AutofillMatcher.registrableDomain(rpId) != null -> rpId
                    else -> null
                }
            }
            is App -> requested?.let { domain(it, allowLocalhost = false) }?.takeIf { AutofillMatcher.registrableDomain(it) != null }
        }

        /** A lowercase ASCII DNS name with at least two labels (or `localhost` when allowed), or null. */
        fun domain(value: String, allowLocalhost: Boolean = false): String? {
            val trimmed = value.trim()
            if (trimmed.isEmpty() || trimmed.endsWith('.')) return null
            val host = runCatching { IDN.toASCII(trimmed, IDN.USE_STD3_ASCII_RULES).lowercase() }.getOrNull() ?: return null
            if (host.isEmpty() || host.endsWith('.')) return null
            if (allowLocalhost && host == "localhost") return host
            if ('.' !in host) return null
            if (host.all { it.isDigit() || it == '.' } || ':' in host) return null
            return host
        }

        private fun hexBytes(hex: String): ByteArray = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}

/**
 * Which stored passkeys [caller] may use for [rpId], and whether using one first needs the
 * person's confirmation. Browsers (verified origin) get every passkey for the RP. An app gets
 * the passkeys linked to it, and passkeys not linked to any app (made on the web or in KeePassXC)
 * after confirming once; passkeys linked to other apps are never offered to it.
 */
object PasskeyAccess {

    data class Offer(val item: VaultItem, val passkey: Passkey, val needsConfirmation: Boolean)

    fun offers(
        items: List<VaultItem>,
        caller: PasskeyCaller,
        rpId: String,
        allowCredentials: List<ByteArray>,
        hasAllowCredentials: Boolean = allowCredentials.isNotEmpty(),
    ): List<Offer> =
        Passkeys.allowed(Passkeys.forRp(items, rpId), allowCredentials, hasAllowCredentials).mapNotNull { (item, passkey) ->
            when (caller) {
                is PasskeyCaller.Browser -> Offer(item, passkey, needsConfirmation = false)
                is PasskeyCaller.App -> when {
                    caller.isLinked(item) -> Offer(item, passkey, needsConfirmation = false)
                    caller.linkedElsewhere(item) -> null
                    else -> Offer(item, passkey, needsConfirmation = true)
                }
            }
        }
}
