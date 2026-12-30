package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.constants.MemoryProtectionFlag
import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.models.BinaryReference
import app.keemobile.kotpass.models.CustomDataValue
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryFields
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.TimeData
import com.liliumapps.tesselpass.domain.Attachment
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.FieldKind
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.KdbxField
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.Base32
import com.liliumapps.tesselpass.security.Totp
import java.time.Instant
import java.util.Base64
import java.util.UUID

/**
 * Converts between KeePass entries/groups and Tessel Pass items/folders.
 *
 * Entries follow KeePassXC conventions so they read naturally on the desktop: the standard
 * Title / UserName / Password / URL / Notes fields, type-specific values as named attributes
 * (protected when secret), custom fields as further attributes, tags as KDBX tags, and TOTP in
 * KeePassXC's `otp` attribute as an otpauth URI. Tessel Pass-only metadata (item type, favorite,
 * folder color) lives in entry and group CustomData, which KeePassXC preserves.
 *
 * Standard fields are protected in the file as the database's MemoryProtection settings say
 * (Password always). Expiry and QualityCheck map to the item; attachments are listed by name
 * and size and changed through [VaultDocument].
 *
 * Writing updates an existing entry in place, so anything Tessel Pass doesn't model (auto-type,
 * icons, colors, history) survives a round trip.
 */
object KdbxMapper {

    const val DATA_TYPE = "TesselPass.Type"
    const val DATA_FAVORITE = "TesselPass.Favorite"
    const val DATA_COLOR = "TesselPass.Color"
    const val DATA_ICON = "TesselPass.Icon"
    const val DATA_SORT = "TesselPass.SortOrder"
    /** On an item: the UUID of the template ([com.liliumapps.tesselpass.domain.ItemTemplate]) it was made from. */
    const val DATA_TEMPLATE = "TesselPass.Template"
    /** Custom fields' kinds other than Text and Hidden: one `name<TAB>KIND` line each. */
    const val DATA_FIELD_KINDS = "TesselPass.FieldKinds"

    /** KeePassXC's TOTP attribute. */
    const val OTP = "otp"

    // Older KeePassXC and KeePass 2 TOTP attributes; read, then rewritten as `otp`.
    private const val LEGACY_TOTP_SEED = "TOTP Seed"
    private const val LEGACY_TOTP_SETTINGS = "TOTP Settings"
    private const val LEGACY_STEAM = "S"
    private const val KEEPASS_OTP_BASE32 = "TimeOtp-Secret-Base32"
    private const val KEEPASS_OTP_HEX = "TimeOtp-Secret-Hex"
    private const val KEEPASS_OTP_BASE64 = "TimeOtp-Secret-Base64"
    private const val KEEPASS_OTP_TEXT = "TimeOtp-Secret"
    private const val KEEPASS_OTP_LENGTH = "TimeOtp-Length"
    private const val KEEPASS_OTP_PERIOD = "TimeOtp-Period"
    private const val KEEPASS_OTP_ALGORITHM = "TimeOtp-Algorithm"
    private const val KEEPASS_HOTP_BASE32 = "HmacOtp-Secret-Base32"
    private const val KEEPASS_HOTP_HEX = "HmacOtp-Secret-Hex"
    private const val KEEPASS_HOTP_BASE64 = "HmacOtp-Secret-Base64"
    private const val KEEPASS_HOTP_TEXT = "HmacOtp-Secret"
    private const val KEEPASS_HOTP_COUNTER = "HmacOtp-Counter"
    private const val KEEPASS_HOTP_LENGTH = "HmacOtp-Length"
    private const val KEEPASS_HOTP_ALGORITHM = "HmacOtp-Algorithm"

    private val keepassTotpAttributes = setOf(
        KEEPASS_OTP_BASE32, KEEPASS_OTP_HEX, KEEPASS_OTP_BASE64, KEEPASS_OTP_TEXT,
        KEEPASS_OTP_LENGTH, KEEPASS_OTP_PERIOD, KEEPASS_OTP_ALGORITHM,
    )
    private val keepassHotpAttributes = setOf(
        KEEPASS_HOTP_BASE32, KEEPASS_HOTP_HEX, KEEPASS_HOTP_BASE64, KEEPASS_HOTP_TEXT,
        KEEPASS_HOTP_COUNTER, KEEPASS_HOTP_LENGTH, KEEPASS_HOTP_ALGORITHM,
    )

    // ---- Entry -> item --------------------------------------------------------------

    /** The standard fields the database asks to protect; Password is always protected. */
    fun protectedFields(flags: Set<MemoryProtectionFlag>): Set<String> =
        flags.map { it.toBasicField().key }.toSet() + KdbxField.PASSWORD

    fun toItem(
        entry: Entry,
        folderId: String?,
        deleted: Boolean,
        attachmentSize: (BinaryReference) -> Long = { 0L },
        customIcon: (UUID) -> ByteArray? = { null },
    ): VaultItem {
        val type = typeOf(entry)
        val attributes = entry.fields
        val schemaAttributes = type.schema.map { it.attribute }.toSet()
        val fields = schemaFields(type, attributes)

        // TOTP attributes are only absorbed when they parse; otherwise they stay visible (and
        // are written back untouched) as custom fields.
        val totp = readTotp(attributes)
        val consumed = schemaAttributes + totp?.second.orEmpty() + KdbxField.TITLE + KdbxField.NOTES
        val kinds = readFieldKinds(entry.customData[DATA_FIELD_KINDS]?.value)
        val customFields = attributes
            .filter { (key, value) ->
                key !in consumed && !(key in KdbxField.standard && value.isEmpty())
            }
            .map { (key, value) ->
                val secret = value is EntryValue.Encrypted
                val kind = kinds[key]?.takeIf { !secret } ?: if (secret) FieldKind.SECRET else FieldKind.TEXT
                CustomField(key, value.content, secret = secret, kind = kind)
            }

        val config = totp?.first
        val times = entry.times
        val created = times?.creationTime?.toEpochMilli() ?: 0L
        return VaultItem(
            id = entry.uuid.toString(),
            type = type,
            title = attributes[KdbxField.TITLE]?.content.orEmpty(),
            folderId = folderId,
            favorite = entry.customData[DATA_FAVORITE]?.value == "true",
            fields = fields,
            customFields = customFields,
            totpSecret = config?.secretBase32,
            totpDigits = config?.digits ?: 6,
            totpPeriod = config?.periodSeconds ?: 30,
            totpAlgorithm = config?.algorithm ?: "SHA1",
            totpSteam = config?.steam == true,
            totpCounter = config?.counter,
            tags = entry.tags,
            notes = attributes[KdbxField.NOTES]?.content.orEmpty(),
            createdAt = created,
            updatedAt = times?.lastModificationTime?.toEpochMilli() ?: created,
            passwordUpdatedAt = passwordChangedAt(entry, type),
            deleted = deleted,
            deletedAt = if (deleted) times?.locationChanged?.toEpochMilli() else null,
            attachments = entry.binaries.map { Attachment(it.name, attachmentSize(it)) },
            expiresAt = times?.takeIf { it.expires }?.expiryTime?.toEpochMilli(),
            excludeFromReports = !entry.qualityCheck,
            icon = KdbxIcons.iconOf(entry, customIcon),
            templateId = entry.customData[DATA_TEMPLATE]?.value,
        )
    }

    /** The kinds in [DATA_FIELD_KINDS], by field name; unknown kinds are skipped. */
    internal fun readFieldKinds(data: String?): Map<String, FieldKind> =
        data.orEmpty().lineSequence().mapNotNull { line ->
            val name = line.substringBeforeLast('\t', "")
            val kind = FieldKind.entries.firstOrNull { it.name == line.substringAfterLast('\t') }
            if (name.isEmpty() || kind == null) null else name to kind
        }.toMap()

    /** [fields]' kinds worth keeping (Text and Hidden need none), or null when there are none. */
    internal fun writeFieldKinds(fields: List<CustomField>): String? =
        fields.filter { !it.secret && it.kind != FieldKind.TEXT && it.kind != FieldKind.SECRET && it.label.isNotBlank() }
            .joinToString("\n") { "${it.label.trim().replace(Regex("[\\t\\n\\r]"), " ")}\t${it.kind.name}" }
            .ifEmpty { null }

    fun typeOf(entry: Entry): ItemType = ItemType.fromName(entry.customData[DATA_TYPE]?.value)

    private fun schemaFields(type: ItemType, attributes: Map<String, EntryValue>): Map<String, String> =
        buildMap {
            for (spec in type.schema) {
                val value = attributes[spec.attribute]?.content
                if (!value.isNullOrEmpty()) put(spec.key, value)
            }
        }

    private fun primarySecret(entry: Entry, type: ItemType): String? {
        val fields = schemaFields(type, entry.fields)
        return fields["password"] ?: fields["key"] ?: fields["cvv"]
    }

    /**
     * When the current primary secret first appeared: the oldest version in the unbroken run
     * of history snapshots that share it, or the entry's creation time if every version does.
     */
    private fun passwordChangedAt(entry: Entry, type: ItemType): Long {
        val current = primarySecret(entry, type)
        var changedAt = entry.times?.lastModificationTime
        for (version in entry.history.asReversed()) {
            if (primarySecret(version, type) != current) {
                return (changedAt ?: entry.times?.creationTime)?.toEpochMilli() ?: 0L
            }
            changedAt = version.times?.lastModificationTime
        }
        return (entry.times?.creationTime ?: changedAt)?.toEpochMilli() ?: 0L
    }

    /** Previous primary secrets, newest first, each with the time it was replaced. */
    /**
     * [entry] without the history versions that hold [secret] as their primary secret, so that
     * old password no longer shows (or is kept) in its history. Null [secret] drops all history.
     */
    fun withoutHistory(entry: Entry, secret: String?): Entry {
        val type = typeOf(entry)
        val kept = if (secret == null) emptyList() else entry.history.filter { primarySecret(it, type) != secret }
        return if (kept.size == entry.history.size) entry else entry.copy(history = kept)
    }

    fun passwordHistory(entry: Entry): List<Pair<String, Long>> {
        val type = typeOf(entry)
        val versions = entry.history + entry
        val result = mutableListOf<Pair<String, Long>>()
        for (i in 0 until versions.size - 1) {
            val secret = primarySecret(versions[i], type)
            val next = primarySecret(versions[i + 1], type)
            if (!secret.isNullOrEmpty() && secret != next) {
                val replacedAt = versions[i + 1].times?.lastModificationTime?.toEpochMilli() ?: 0L
                result += secret to replacedAt
            }
        }
        return result.asReversed()
    }

    // ---- TOTP -----------------------------------------------------------------------

    /** The entry's TOTP config and the attributes it was read from, or null if none parse. */
    private fun readTotp(attributes: Map<String, EntryValue>): Pair<Totp.Config, Set<String>>? {
        attributes[OTP]?.content?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            val config = if (raw.startsWith("otpauth://", ignoreCase = true)) {
                Totp.parseUri(raw)
            } else {
                raw.replace(" ", "").uppercase().takeIf(Totp::isValidSecret)?.let { Totp.Config(it) }
            }
            return config?.let { it to setOf(OTP) }
        }
        attributes[LEGACY_TOTP_SEED]?.content?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            val keys = setOf(LEGACY_TOTP_SEED, LEGACY_TOTP_SETTINGS)
            if (raw.startsWith("otpauth://", ignoreCase = true)) return Totp.parseUri(raw)?.let { it to keys }
            val secret = raw.replace(" ", "").uppercase()
            if (!Totp.isValidSecret(secret)) return null
            // "period;digits"; digits "S" marks a Steam code, which KeePassXC reads at 30 s.
            val settings = attributes[LEGACY_TOTP_SETTINGS]?.content?.split(';').orEmpty()
            val digits = settings.getOrNull(1)?.trim()
            if (digits == LEGACY_STEAM) return Totp.steamConfig(secret) to keys
            if (digits != null && digits.toIntOrNull() == null) return null
            val config = Totp.Config(
                secretBase32 = secret,
                periodSeconds = settings.getOrNull(0)?.trim()?.toIntOrNull() ?: 30,
                digits = digits?.toIntOrNull() ?: 6,
            )
            return config to keys
        }
        val keepassSecret = attributes[KEEPASS_OTP_BASE32]?.content?.replace(" ", "")?.uppercase()
            ?: attributes[KEEPASS_OTP_HEX]?.content?.let(::hexToBase32)
            ?: attributes[KEEPASS_OTP_BASE64]?.content?.let(::base64ToBase32)
            ?: attributes[KEEPASS_OTP_TEXT]?.content?.let { Base32.encode(it.toByteArray(Charsets.UTF_8)) }
        if (keepassSecret != null && Totp.isValidSecret(keepassSecret)) {
            val config = Totp.Config(
                secretBase32 = keepassSecret,
                digits = attributes[KEEPASS_OTP_LENGTH]?.content?.trim()?.toIntOrNull() ?: 6,
                periodSeconds = attributes[KEEPASS_OTP_PERIOD]?.content?.trim()?.toIntOrNull() ?: 30,
                algorithm = Totp.normalizeAlgorithm(attributes[KEEPASS_OTP_ALGORITHM]?.content),
            )
            return config to keepassTotpAttributes.filterTo(mutableSetOf()) { it in attributes }
        }
        val keepassHotpSecret = attributes[KEEPASS_HOTP_BASE32]?.content?.replace(" ", "")?.uppercase()
            ?: attributes[KEEPASS_HOTP_HEX]?.content?.let(::hexToBase32)
            ?: attributes[KEEPASS_HOTP_BASE64]?.content?.let(::base64ToBase32)
            ?: attributes[KEEPASS_HOTP_TEXT]?.content?.let { Base32.encode(it.toByteArray(Charsets.UTF_8)) }
        if (keepassHotpSecret != null && Totp.isValidSecret(keepassHotpSecret)) {
            val config = Totp.Config(
                secretBase32 = keepassHotpSecret,
                digits = attributes[KEEPASS_HOTP_LENGTH]?.content?.trim()?.toIntOrNull() ?: 6,
                algorithm = Totp.normalizeAlgorithm(attributes[KEEPASS_HOTP_ALGORITHM]?.content),
                counter = attributes[KEEPASS_HOTP_COUNTER]?.content?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            )
            return config to keepassHotpAttributes.filterTo(mutableSetOf()) { it in attributes }
        }
        return null
    }

    private fun hexToBase32(hex: String): String? = runCatching {
        val clean = hex.replace(" ", "")
        require(clean.length % 2 == 0)
        Base32.encode(ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
    }.getOrNull()

    private fun base64ToBase32(value: String): String? =
        runCatching { Base32.encode(Base64.getDecoder().decode(value.trim())) }.getOrNull()

    // ---- Item -> entry --------------------------------------------------------------

    /**
     * Apply [item] to [existing] (or a new entry). The previous version moves into the entry's
     * history (trimmed to [history]) when any field or tag changed, as KeePassXC does on every edit.
     */
    fun toEntry(
        existing: Entry?,
        item: VaultItem,
        now: Instant,
        history: KdbxHistory.Limits,
        protectedFields: Set<String> = setOf(KdbxField.PASSWORD),
    ): Entry {
        val fields = buildFields(item, protectedFields)
        val customData = buildMap {
            existing?.customData?.let(::putAll)
            putData(DATA_TYPE, item.type.name, now)
            if (item.favorite) putData(DATA_FAVORITE, "true", now) else remove(DATA_FAVORITE)
            KdbxIcons.putIconData(this, item.icon, now)
            if (item.templateId != null) putData(DATA_TEMPLATE, item.templateId, now) else remove(DATA_TEMPLATE)
            val kinds = writeFieldKinds(item.customFields)
            if (kinds != null) {
                if (existing?.customData?.get(DATA_FIELD_KINDS)?.value != kinds) putData(DATA_FIELD_KINDS, kinds, now)
            } else {
                remove(DATA_FIELD_KINDS)
            }
        }
        if (existing == null) {
            val created = item.createdAt.takeIf { it > 0L }?.let(Instant::ofEpochMilli) ?: now
            return Entry(
                uuid = uuidOf(item.id),
                times = withExpiry(TimeData.create(created).copy(lastModificationTime = now, lastAccessTime = now), item),
                fields = fields,
                tags = item.tags,
                customData = customData,
                qualityCheck = !item.excludeFromReports,
                icon = KdbxIcons.predefined(item.icon),
                customIconUuid = KdbxIcons.customUuid(item.icon),
            )
        }
        val existingExpiry = existing.times?.takeIf { it.expires }?.expiryTime?.toEpochMilli()
        val contentChanged = !sameContent(existing.fields, fields) ||
            existing.tags != item.tags ||
            typeOf(existing) != item.type ||
            existingExpiry?.div(1000) != item.expiresAt?.div(1000) ||
            existing.qualityCheck == item.excludeFromReports ||
            !KdbxIcons.shows(existing, item.icon)
        val metadataChanged = existing.customData[DATA_FAVORITE]?.value != customData[DATA_FAVORITE]?.value ||
            !KdbxIcons.sameChoice(existing, item.icon) ||
            existing.customData[DATA_TEMPLATE]?.value != customData[DATA_TEMPLATE]?.value ||
            existing.customData[DATA_FIELD_KINDS]?.value != customData[DATA_FIELD_KINDS]?.value
        if (!contentChanged && !metadataChanged && existing.customData.containsKey(DATA_TYPE)) {
            return existing
        }
        val updated = existing.copy(
            fields = fields,
            tags = item.tags,
            customData = customData,
            qualityCheck = !item.excludeFromReports,
            icon = KdbxIcons.predefined(item.icon, existing.icon),
            customIconUuid = KdbxIcons.customUuid(item.icon),
            times = withExpiry(
                (existing.times ?: TimeData.create(now)).copy(lastModificationTime = now, lastAccessTime = now),
                item,
            ),
        )
        if (!contentChanged) return updated
        return updated.copy(history = KdbxHistory.trim(updated, existing.history + existing.copy(history = emptyList()), history))
    }

    /**
     * Set CustomData [key] to [value]; an unchanged value keeps its LastModificationTime, so
     * only items that really changed look newer to a merge.
     */
    internal fun MutableMap<String, CustomDataValue>.putData(key: String, value: String, now: Instant) {
        if (this[key]?.value != value) put(key, CustomDataValue(value, now))
    }

    /** Set or clear expiry; a cleared expiry keeps the old time, as KeePassXC does. */
    private fun withExpiry(times: TimeData, item: VaultItem): TimeData =
        if (item.expiresAt != null) {
            times.copy(expires = true, expiryTime = Instant.ofEpochMilli(item.expiresAt))
        } else {
            times.copy(expires = false)
        }

    /** A copy of [entry] as it was, for its history, when attachments change. */
    fun snapshotForHistory(entry: Entry, now: Instant, history: KdbxHistory.Limits, change: (Entry) -> Entry): Entry {
        val changed = change(entry).copy(
            times = (entry.times ?: TimeData.create(now)).copy(lastModificationTime = now, lastAccessTime = now),
        )
        return changed.copy(history = KdbxHistory.trim(changed, entry.history + entry.copy(history = emptyList()), history))
    }

    private fun buildFields(item: VaultItem, protectedFields: Set<String>): EntryFields {
        fun standard(key: String, value: String) =
            if (key in protectedFields) protected(value) else EntryValue.Plain(value)
        val fields = linkedMapOf(
            KdbxField.TITLE to standard(KdbxField.TITLE, item.title),
            KdbxField.USER_NAME to standard(KdbxField.USER_NAME, ""),
            KdbxField.PASSWORD to protected(""),
            KdbxField.URL to standard(KdbxField.URL, ""),
            KdbxField.NOTES to standard(KdbxField.NOTES, item.notes),
        )
        // Keys custom fields may not take: Title/Notes, TOTP when set, and every schema attribute.
        val hasTotp = !item.totpSecret.isNullOrBlank()
        val claimed = mutableSetOf(KdbxField.TITLE, KdbxField.NOTES)
        if (hasTotp) claimed += OTP
        for (spec in item.type.schema) {
            claimed += spec.attribute
            val value = item.fields[spec.key].orEmpty()
            if (value.isNotEmpty() || spec.attribute in KdbxField.standard) {
                val secret = spec.isSecret || spec.attribute in protectedFields
                fields[spec.attribute] = if (secret) protected(value) else EntryValue.Plain(value)
            }
        }
        for (field in item.customFields) {
            val label = field.label.trim().ifEmpty { "Field" }
            val takesEmptyStandard = label in KdbxField.standard && label !in claimed &&
                fields[label]?.isEmpty() != false
            val key = if (takesEmptyStandard || (label !in claimed && label !in fields)) {
                label
            } else {
                uniqueKey(label, fields.keys + claimed)
            }
            claimed += key
            // A field that took a standard name is protected as the database says for that name.
            val secret = field.secret || (takesEmptyStandard && key in protectedFields)
            fields[key] = if (secret) protected(field.value) else EntryValue.Plain(field.value)
        }
        if (hasTotp) item.totpSecret?.let { secret ->
            val config = Totp.Config(
                secretBase32 = secret,
                digits = item.totpDigits,
                periodSeconds = item.totpPeriod,
                algorithm = item.totpAlgorithm,
                issuer = item.title,
                account = item.fields["username"].orEmpty(),
                steam = item.totpSteam,
                counter = item.totpCounter,
            )
            fields[OTP] = protected(Totp.toUri(config))
        }
        return EntryFields(fields)
    }

    private fun uniqueKey(label: String, taken: Set<String>): String {
        var n = 2
        while ("$label ($n)" in taken) n++
        return "$label ($n)"
    }

    private fun protected(value: String) = EntryValue.Encrypted(EncryptedValue.fromString(value))

    private fun sameContent(a: Map<String, EntryValue>, b: Map<String, EntryValue>): Boolean =
        a.size == b.size && a.all { (key, value) ->
            val other = b[key] ?: return@all false
            other.content == value.content && (other is EntryValue.Encrypted) == (value is EntryValue.Encrypted)
        }

    /** [id] as a UUID; a random one when it isn't a UUID or is the zero UUID, which KDBX reserves. */
    fun uuidOf(id: String): UUID =
        runCatching { UUID.fromString(id) }.getOrNull()?.takeIf { it != ZERO_UUID } ?: UUID.randomUUID()

    private val ZERO_UUID = UUID(0L, 0L)

    // ---- Group <-> folder -----------------------------------------------------------

    fun toFolder(
        group: Group,
        parentId: String? = null,
        parentPath: String? = null,
        depth: Int = 0,
        searchable: Boolean = true,
    ): Folder = Folder(
        id = group.uuid.toString(),
        name = group.name,
        colorIndex = group.customData[DATA_COLOR]?.value?.toIntOrNull() ?: 0,
        iconKey = group.customData[DATA_ICON]?.value ?: "folder",
        sortOrder = group.customData[DATA_SORT]?.value?.toIntOrNull() ?: 0,
        parentId = parentId,
        path = if (parentPath.isNullOrBlank()) group.name else "$parentPath / ${group.name}",
        depth = depth,
        searchable = searchable,
    )

    /**
     * [inheritedSearch] and [currentSearch] are what the folder gets from its parents and what it
     * has now, own setting included. Only a real change is written: renaming a folder that is out
     * of search because of its parent must not turn that into a setting of its own.
     */
    fun toGroup(existing: Group?, folder: Folder, now: Instant, inheritedSearch: Boolean = true, currentSearch: Boolean = true): Group {
        val customData = buildMap {
            existing?.customData?.let(::putAll)
            putData(DATA_COLOR, folder.colorIndex.toString(), now)
            putData(DATA_ICON, folder.iconKey, now)
            putData(DATA_SORT, folder.sortOrder.toString(), now)
        }
        val searchOverride = when {
            existing == null -> if (folder.searchable) app.keemobile.kotpass.constants.GroupOverride.Inherit else app.keemobile.kotpass.constants.GroupOverride.Disabled
            folder.searchable == currentSearch -> existing.enableSearching
            folder.searchable == inheritedSearch -> app.keemobile.kotpass.constants.GroupOverride.Inherit
            folder.searchable -> app.keemobile.kotpass.constants.GroupOverride.Enabled
            else -> app.keemobile.kotpass.constants.GroupOverride.Disabled
        }
        if (existing == null) {
            return Group(
                uuid = uuidOf(folder.id),
                name = folder.name,
                times = TimeData.create(now),
                enableSearching = searchOverride,
                customData = customData,
            )
        }
        return existing.copy(
            name = folder.name,
            enableSearching = searchOverride,
            customData = customData,
            times = (existing.times ?: TimeData.create(now)).copy(lastModificationTime = now),
        )
    }
}
