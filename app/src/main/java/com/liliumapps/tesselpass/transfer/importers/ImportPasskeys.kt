package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.credentials.WebAuthn
import java.nio.ByteBuffer
import java.util.UUID

/** Turns other password managers' passkey encodings into the ones [com.liliumapps.tesselpass.credentials.Passkeys] stores. */
internal object ImportPasskeys {

    private val GUID = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    private const val BITWARDEN_BASE64_PREFIX = "b64."

    /**
     * A Bitwarden credential ID as base64url. Bitwarden writes the 16 raw bytes as a GUID, and
     * IDs of any other length as `b64.` plus base64url. Null when it is neither.
     */
    fun bitwardenCredentialId(raw: String): String? {
        val id = raw.trim()
        return when {
            id.startsWith(BITWARDEN_BASE64_PREFIX) -> base64Url(id.removePrefix(BITWARDEN_BASE64_PREFIX))
            GUID.matches(id) -> {
                val guid = UUID.fromString(id)
                WebAuthn.b64(ByteBuffer.allocate(16).putLong(guid.mostSignificantBits).putLong(guid.leastSignificantBits).array())
            }
            else -> base64Url(id)
        }
    }

    /** Base64 in either alphabet, padded or not, as unpadded base64url; null when it isn't base64. */
    fun base64Url(raw: String): String? = WebAuthn.b64decode(raw)?.let(WebAuthn::b64)
}
