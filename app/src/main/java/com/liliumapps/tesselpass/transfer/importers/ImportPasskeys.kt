package com.liliumapps.tesselpass.transfer.importers

import com.liliumapps.tesselpass.credentials.Passkey
import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.credentials.WebAuthn
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import java.nio.ByteBuffer
import java.util.Base64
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

    /**
     * [item] with the first of [passkeys], and an item of its own for each further one: an entry
     * holds a single passkey, as in KeePassXC.
     */
    fun attach(item: VaultItem, passkeys: List<Passkey>, now: Long): List<VaultItem> {
        val first = passkeys.firstOrNull() ?: return listOf(item)
        return listOf(Passkeys.withPasskey(item, first, now)) + passkeys.drop(1).map { itemFor(it, item, now) }
    }

    /** An item just for [passkey], named and filed like [source], the login it came with. */
    fun itemFor(passkey: Passkey, source: VaultItem, now: Long): VaultItem = Passkeys.withPasskey(
        VaultItem(
            type = ItemType.LOGIN,
            title = source.title,
            folderId = source.folderId,
            fields = buildMap {
                if (passkey.username.isNotEmpty()) put("username", passkey.username)
                put("url", source.url ?: "https://${passkey.rpId}")
            },
            tags = source.tags,
            createdAt = source.createdAt,
            updatedAt = source.updatedAt,
            passwordUpdatedAt = source.passwordUpdatedAt,
        ),
        passkey,
        now,
    )

    /** A PKCS#8 private key as PEM. */
    fun pem(der: ByteArray): String =
        "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) + "\n-----END PRIVATE KEY-----"

    /** Base64 in either alphabet, padded or not, as unpadded base64url; null when it isn't base64. */
    fun base64Url(raw: String): String? = WebAuthn.b64decode(raw)?.let(WebAuthn::b64)
}
