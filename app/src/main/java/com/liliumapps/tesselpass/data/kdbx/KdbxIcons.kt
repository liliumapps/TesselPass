package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.constants.PredefinedIcon
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.modifiers.modifyMeta
import app.keemobile.kotpass.models.CustomDataValue
import app.keemobile.kotpass.models.CustomIcon
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import com.liliumapps.tesselpass.domain.ItemIcon
import com.liliumapps.tesselpass.domain.ItemIcons
import com.liliumapps.tesselpass.domain.VaultItem
import java.time.Instant
import java.util.UUID

/**
 * Item icons in KDBX. A symbol is written as the closest KeePass standard icon ID, with its
 * Tessel Pass name in the entry's CustomData ([KdbxMapper.DATA_ICON]) so the exact symbol comes
 * back; an image is a KDBX custom icon (PNG in `Meta.CustomIcons`, referenced by UUID), as
 * KeePassXC stores them. Custom icons no entry, history version or group uses any more are dropped.
 */
object KdbxIcons {

    /** The icon [entry] shows; [customIcon] looks up custom icon PNG data by UUID. */
    fun iconOf(entry: Entry, customIcon: (UUID) -> ByteArray?): ItemIcon? {
        entry.customIconUuid?.let { id -> return ItemIcon.Image(id.toString(), customIcon(id) ?: ByteArray(0)) }
        return ItemIcons.fromKdbx(entry.icon.ordinal, entry.customData[KdbxMapper.DATA_ICON]?.value)
    }

    /** The standard icon [icon] is written as; an image keeps [current] for clients without custom icons. */
    fun predefined(icon: ItemIcon?, current: PredefinedIcon = PredefinedIcon.Key): PredefinedIcon =
        when (icon) {
            null -> PredefinedIcon.Key
            is ItemIcon.Symbol -> ItemIcons.kdbxIdOf(icon.key)?.let { PredefinedIcon.entries.getOrNull(it) } ?: PredefinedIcon.Key
            is ItemIcon.Image -> current
        }

    fun customUuid(icon: ItemIcon?): UUID? =
        (icon as? ItemIcon.Image)?.let { runCatching { UUID.fromString(it.id) }.getOrNull() }

    /** Whether [entry] already shows [icon] (ignoring which of several same-ID symbols it is). */
    fun shows(entry: Entry, icon: ItemIcon?): Boolean =
        entry.customIconUuid == customUuid(icon) &&
            (icon is ItemIcon.Image || entry.icon == predefined(icon, entry.icon))

    /** Whether [entry] reads back as exactly [icon] (the same symbol, or the same custom icon). */
    fun sameChoice(entry: Entry, icon: ItemIcon?): Boolean {
        val current = iconOf(entry) { null }
        return if (icon is ItemIcon.Image) (current as? ItemIcon.Image)?.id == icon.id else current == icon
    }

    /** Record [icon]'s symbol name in [customData], or clear it. */
    fun putIconData(customData: MutableMap<String, CustomDataValue>, icon: ItemIcon?, now: Instant) {
        if (icon is ItemIcon.Symbol) {
            with(KdbxMapper) { customData.putData(KdbxMapper.DATA_ICON, icon.key, now) }
        } else {
            customData.remove(KdbxMapper.DATA_ICON)
        }
    }

    /**
     * Put [item]'s custom icon image into the database's custom icons, if it isn't there. An image
     * the database already holds (same bytes) is reused, so picking the same picture twice stores
     * it once; the returned item then refers to that one.
     */
    fun store(database: KeePassDatabase, item: VaultItem, now: Instant): Pair<KeePassDatabase, VaultItem> {
        val image = item.icon as? ItemIcon.Image ?: return database to item
        val icons = database.content.meta.customIcons
        val id = customUuid(image) ?: return database to item.copy(icon = null)
        if (id in icons || image.png.isEmpty()) return database to item
        icons.entries.firstOrNull { it.value.data.contentEquals(image.png) }?.let { (existing, icon) ->
            return database to item.copy(icon = ItemIcon.Image(existing.toString(), icon.data))
        }
        val updated = database.modifyMeta { copy(customIcons = customIcons + (id to CustomIcon(image.png, "", now))) }
        return updated to item
    }

    /** The custom icons [entry] and its history use. */
    fun iconsOf(entry: Entry?): Set<UUID> =
        if (entry == null) emptySet() else (entry.history + entry).mapNotNullTo(mutableSetOf()) { it.customIconUuid }

    /** Every custom icon in use by an entry, a history version or a group. */
    fun used(database: KeePassDatabase): Set<UUID> {
        val used = mutableSetOf<UUID>()
        fun walk(group: Group) {
            group.customIconUuid?.let(used::add)
            group.entries.forEach { used += iconsOf(it) }
            group.groups.forEach(::walk)
        }
        walk(database.content.group)
        return used
    }

    /** Drop those of [candidates] nothing uses any more; other unused icons are left alone. */
    fun prune(database: KeePassDatabase, candidates: Set<UUID>): KeePassDatabase {
        val icons = database.content.meta.customIcons
        val present = candidates.filterTo(mutableSetOf()) { it in icons }
        if (present.isEmpty()) return database
        val unused = present - used(database)
        if (unused.isEmpty()) return database
        return database.modifyMeta { copy(customIcons = customIcons - unused) }
    }

    /** After a merge: the custom icons of [incoming] that the merged entries use but [database] lacks. */
    fun withIconsFrom(database: KeePassDatabase, incoming: KeePassDatabase): KeePassDatabase {
        val have = database.content.meta.customIcons
        val theirs = incoming.content.meta.customIcons
        val missing = (used(database) - have.keys).mapNotNull { id -> theirs[id]?.let { id to it } }
        if (missing.isEmpty()) return database
        return database.modifyMeta { copy(customIcons = customIcons + missing) }
    }
}
