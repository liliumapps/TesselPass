package com.liliumapps.tesselpass.domain

import java.util.UUID

/**
 * A user-defined extra field on any item; stored as a KeePass custom attribute (protected when
 * [secret]). [kind] says how it's shown and typed (a link opens, an email gets the email
 * keyboard); KeePass has no such thing, so it lives in Tessel Pass's entry metadata.
 */
data class CustomField(
    val label: String,
    val value: String,
    val secret: Boolean = false,
    val kind: FieldKind = if (secret) FieldKind.SECRET else FieldKind.TEXT,
) {
    /** The same field as [newKind]: Hidden is the protected one, every other kind is plain. */
    fun withKind(newKind: FieldKind): CustomField = copy(kind = newKind, secret = newKind == FieldKind.SECRET)
}

/** A file attached to an entry (KDBX binary). Content is read on demand, never kept in the list. */
data class Attachment(
    val name: String,
    val size: Long,
)

/**
 * Fully-decrypted representation of a vault item as used throughout the UI and domain layers.
 * At rest every item is a KeePass entry inside the KDBX vault file; the KDBX mapper converts
 * between the two. [id] is the entry UUID.
 *
 * [fields] holds schema field values keyed by [FieldSpec.key]. [totpSecret] (if present)
 * enables an authenticator code on the item.
 */
data class VaultItem(
    val id: String = UUID.randomUUID().toString(),
    val type: ItemType = ItemType.LOGIN,
    val title: String = "",
    val folderId: String? = null,
    val favorite: Boolean = false,
    val fields: Map<String, String> = emptyMap(),
    val customFields: List<CustomField> = emptyList(),
    val totpSecret: String? = null,     // Base32 secret; null = no TOTP
    val totpDigits: Int = 6,
    val totpPeriod: Int = 30,
    val totpAlgorithm: String = "SHA1",
    val totpSteam: Boolean = false,     // Steam Guard code (KeePassXC's encoder=steam)
    /** Non-null when this item holds a counter-based HOTP secret (RFC 4226) instead of TOTP. */
    val totpCounter: Long? = null,
    val tags: List<String> = emptyList(),
    val notes: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val passwordUpdatedAt: Long = 0L,   // when the primary password/secret last changed
    val deleted: Boolean = false,
    val deletedAt: Long? = null,
    val attachments: List<Attachment> = emptyList(),
    /** KDBX expiry time; null means the entry never expires. */
    val expiresAt: Long? = null,
    /** KeePassXC's "exclude from database reports" (KDBX QualityCheck = false). */
    val excludeFromReports: Boolean = false,
    /** The icon chosen for this item (KDBX icon or custom icon); null shows the type's mark. */
    val icon: ItemIcon? = null,
    /** The [ItemTemplate] the item was made from, if any; its fields are [customFields]. */
    val templateId: String? = null,
) {
    /** The primary secret used for strength/health analysis (password-like field). */
    val primarySecret: String?
        get() = fields["password"] ?: fields["key"] ?: fields["cvv"]

    /** The primary URL for launching/autofill matching, if any. */
    val url: String?
        get() = (fields["url"] ?: fields["endpoint"])?.takeIf { it.isNotBlank() }

    val hasTotp: Boolean get() = !totpSecret.isNullOrBlank()
    val isHotp: Boolean get() = hasTotp && totpCounter != null && !totpSteam

    fun isExpired(now: Long): Boolean = expiresAt != null && expiresAt <= now

    /**
     * Every URL saved on the item: the main one plus KeePassXC / Keepass2Android / KeePassDX extra
     * URLs (custom fields named `KP2A_URL`, `KP2A_URL_1`, `URL_1`, …).
     */
    val allUrls: List<String>
        get() = listOfNotNull(url) + customFields
            .filter { EXTRA_URL_FIELD.matches(it.label) && it.value.isNotBlank() }
            .map { it.value.trim() }

    /**
     * The Android app the item belongs to: the app ID field, `AndroidApp` / `AndroidApp_n` custom
     * fields, or an `androidapp://` URL as written by Keepass2Android and KeePassDX.
     */
    val androidAppId: String?
        get() = (fields["appId"]?.takeIf { it.isNotBlank() }
            ?: customFields.firstOrNull { ANDROID_APP_FIELD.matches(it.label) && it.value.isNotBlank() }?.value
            ?: allUrls.firstOrNull { it.startsWith(ANDROID_APP_SCHEME, ignoreCase = true) })
            ?.trim()
            ?.let { raw ->
                if (raw.startsWith(ANDROID_APP_SCHEME, ignoreCase = true)) raw.substring(ANDROID_APP_SCHEME.length).trim('/') else raw
            }
            ?.takeIf { it.isNotBlank() }

    /** Secondary line shown under the title in lists, derived from a sensible field. */
    val subtitle: String
        get() = when (type) {
            ItemType.LOGIN -> fields["username"]
            ItemType.CARD -> fields["number"]?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() }?.let { "•••• ${it.takeLast(4)}" }
            ItemType.IDENTITY -> fields["email"]
            ItemType.WIFI -> fields["ssid"]
            ItemType.CRYPTO -> fields["coin"]
            ItemType.SERVER -> fields["host"]
            ItemType.DATABASE -> fields["host"]
            ItemType.API_KEY -> fields["service"]
            ItemType.BANK -> fields["bank"]
            ItemType.NOTE -> notes.lineSequence().firstOrNull()?.take(40)
        }.orEmpty()

    companion object {
        val EXTRA_URL_FIELD = Regex("(?:KP2A_URL|URL)(_\\d+)?")
        val ANDROID_APP_FIELD = Regex("AndroidApp(_\\d+)?")
        const val ANDROID_APP_SCHEME = "androidapp://"
    }
}

/** A grouping folder for items; stored as a KeePass group. [id] is the group UUID. */
data class Folder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val colorIndex: Int = 0,
    val iconKey: String = "folder",
    val sortOrder: Int = 0,
    /** Parent folder UUID, or null when directly under the KDBX root group. */
    val parentId: String? = null,
    /** Full breadcrumb path (e.g. "Work / Clients"); equals [name] for top-level folders. */
    val path: String = name,
    /** Nesting depth (0 for top-level folders). */
    val depth: Int = 0,
    /** KDBX Group `EnableSearching` effective value; false excludes items in this folder from search. */
    val searchable: Boolean = true,
) {
    val isNested: Boolean get() = depth > 0
}
