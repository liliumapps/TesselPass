package com.liliumapps.tesselpass.domain

import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.security.Totp
import java.util.UUID

/** Pure-Kotlin builders for QR code payloads (Wi-Fi & OTP) and safe item cloning. */
object QrPayloads {

    /**
     * Build a standard Wi-Fi QR code string (`WIFI:T:<type>;S:<ssid>;P:<pass>;;`) following the
     * ZXing / Wi-Fi Alliance convention, escaping `\`, `;`, `,`, `"`, and `:`.
     */
    fun wifi(ssid: String, password: String?, security: String?): String {
        val cleanSsid = ssid.trim()
        val secUpper = security.orEmpty().trim().uppercase()
        val hasPassword = !password.isNullOrEmpty()
        val type = when {
            !hasPassword || secUpper == "NONE" || secUpper == "OPEN" || secUpper == "NOPASS" -> "nopass"
            "WEP" in secUpper -> "WEP"
            else -> "WPA"
        }
        return buildString {
            append("WIFI:T:").append(type)
            append(";S:").append(escapeWifi(cleanSsid))
            if (type != "nopass" && hasPassword) {
                append(";P:").append(escapeWifi(password!!))
            }
            append(";;")
        }
    }

    private fun escapeWifi(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            if (ch == '\\' || ch == ';' || ch == ',' || ch == '"' || ch == ':') {
                append('\\')
            }
            append(ch)
        }
    }

    /** Build an `otpauth://totp/...` or `otpauth://hotp/...` URI for [item], or null if it has no OTP. */
    fun otpUri(item: VaultItem): String? {
        val secret = item.totpSecret?.takeIf { it.isNotBlank() } ?: return null
        val issuer = item.title.trim()
        val account = item.fields["username"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: item.fields["email"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
        val config = Totp.Config(
            secretBase32 = secret,
            digits = item.totpDigits,
            periodSeconds = item.totpPeriod,
            algorithm = item.totpAlgorithm,
            issuer = issuer,
            account = account,
            steam = item.totpSteam,
            counter = item.totpCounter,
        )
        return Totp.toUri(config)
    }

    /**
     * Duplicate [source] with a fresh UUID and [newTitle]. Passkey attributes are stripped so
     * cloning a login never creates duplicate WebAuthn credential IDs. So is a counter-based
     * code: two copies would count separately, and the server would stop accepting one of them.
     */
    fun cloneItem(source: VaultItem, newTitle: String, nowMillis: Long): VaultItem {
        val hasPasskey = Passkeys.of(source) != null
        val withoutPasskey = if (hasPasskey) Passkeys.without(source, nowMillis) else source
        val base = if (source.isHotp) withoutPasskey.copy(totpSecret = null, totpCounter = null) else withoutPasskey
        return base.copy(
            id = UUID.randomUUID().toString(),
            title = newTitle,
            createdAt = nowMillis,
            updatedAt = nowMillis,
            passwordUpdatedAt = if (base.primarySecret != null) nowMillis else 0L,
            deleted = false,
            deletedAt = null,
            attachments = emptyList(),
        )
    }
}
