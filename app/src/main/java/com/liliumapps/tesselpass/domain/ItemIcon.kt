package com.liliumapps.tesselpass.domain

/**
 * The icon an item shows instead of its type's mark ([VaultItem.icon]); choosing one is part of
 * Tessel Pass Pro. Null on an item means "no choice": its type icon or monogram shows.
 */
sealed interface ItemIcon {

    /** One of the curated symbols in [ItemIcons], by [ItemIcons.Choice.key]. */
    data class Symbol(val key: String) : ItemIcon

    /**
     * A KDBX custom icon: [png] is stored once in the database's Meta and referenced by [id] (its
     * UUID). [png] is empty when the database doesn't hold the image (a dangling reference).
     */
    class Image(val id: String, val png: ByteArray) : ItemIcon {
        override fun equals(other: Any?): Boolean =
            other is Image && other.id == id && other.png.contentEquals(png)

        override fun hashCode(): Int = 31 * id.hashCode() + png.contentHashCode()

        override fun toString(): String = "Image($id, ${png.size} bytes)"
    }
}

/**
 * The icons an item can show. [standard] is KeePass's set of 69 standard icons as the KeePassXC
 * KDBX XML specification lists them (IDs 1–68; ID 0, the generic key, means "no icon of its own"),
 * one symbol per ID so every icon round-trips exactly. [extra] adds a few symbols the standard set
 * lacks: each is written as its nearest standard ID, and Tessel Pass keeps the exact one in the
 * entry's CustomData.
 */
object ItemIcons {

    /** A symbol: [key] names it in Tessel Pass (and its CustomData), [kdbxId] is written for KeePass. */
    data class Choice(val key: String, val kdbxId: Int)

    /** KeePass's default icon: an entry with it (and no custom icon) has no icon of its own. */
    const val DEFAULT_KDBX_ID = 0

    /** The highest standard icon ID the specification defines. */
    const val MAX_KDBX_ID = 68

    /** The specification's standard icons 1–68, in ID order. */
    val standard: List<Choice> = listOf(
        Choice("network", 1),
        Choice("warning", 2),
        Choice("server", 3),
        Choice("clipboard", 4),
        Choice("communication", 5),
        Choice("blocks", 6),
        Choice("text_editor", 7),
        Choice("network_socket", 8),
        Choice("identity", 9),
        Choice("address_book", 10),
        Choice("camera", 11),
        Choice("wireless", 12),
        Choice("keys", 13),
        Choice("power", 14),
        Choice("scanner", 15),
        Choice("bookmarks", 16),
        Choice("disc", 17),
        Choice("monitor", 18),
        Choice("email", 19),
        Choice("settings", 20),
        Choice("checklist", 21),
        Choice("document", 22),
        Choice("desktop", 23),
        Choice("remote", 24),
        Choice("inbox", 25),
        Choice("save", 26),
        Choice("cloud", 27),
        Choice("media", 28),
        Choice("secure_shell", 29),
        Choice("terminal", 30),
        Choice("printer", 31),
        Choice("disk_usage", 32),
        Choice("launch", 33),
        Choice("wrench", 34),
        Choice("internet", 35),
        Choice("compressed", 36),
        Choice("percent", 37),
        Choice("file_share", 38),
        Choice("time", 39),
        Choice("search", 40),
        Choice("graphics", 41),
        Choice("memory", 42),
        Choice("trash", 43),
        Choice("sticky_note", 44),
        Choice("cancel", 45),
        Choice("help", 46),
        Choice("package", 47),
        Choice("folder", 48),
        Choice("folder_open", 49),
        Choice("archive", 50),
        Choice("decrypt", 51),
        Choice("encrypt", 52),
        Choice("ok", 53),
        Choice("signature", 54),
        Choice("thumbnail", 55),
        Choice("book", 56),
        Choice("table", 57),
        Choice("private_key", 58),
        Choice("development", 59),
        Choice("home", 60),
        Choice("star", 61),
        Choice("linux", 62),
        Choice("web_server", 63),
        Choice("macos", 64),
        Choice("wiki", 65),
        Choice("money", 66),
        Choice("certificate", 67),
        Choice("mobile", 68),
    )

    /** Symbols beyond the standard set, written as the nearest standard icon. */
    val extra: List<Choice> = listOf(
        Choice("person", 9),
        Choice("group", 5),
        Choice("fingerprint", 58),
        Choice("shield", 52),
        Choice("bank", 66),
        Choice("card", 66),
        Choice("shopping", 66),
        Choice("bitcoin", 66),
        Choice("work", 47),
        Choice("games", 33),
        Choice("music", 28),
        Choice("movie", 28),
        Choice("favorite", 61),
    )

    /** Everything the picker offers: the standard icons, then the extras. */
    val choices: List<Choice> = standard + extra

    private val byKey = choices.associateBy { it.key }
    private val byId: Map<Int, String> = standard.associate { it.kdbxId to it.key }

    fun isKnown(key: String): Boolean = key in byKey

    /** The KeePass standard icon ID [key] is written as, or null for an unknown key. */
    fun kdbxIdOf(key: String): Int? = byKey[key]?.kdbxId

    /** The standard symbol for KeePass icon [id]; null for the default key (0) and unknown IDs. */
    fun keyForKdbxId(id: Int): String? = if (id == DEFAULT_KDBX_ID) null else byId[id]

    /**
     * The icon an entry shows, from its standard icon ID and the symbol Tessel Pass saved beside
     * it. The saved symbol counts only while the ID still matches it, so an icon changed in
     * KeePassXC wins.
     */
    fun fromKdbx(kdbxId: Int, savedKey: String?): ItemIcon.Symbol? {
        if (savedKey != null && kdbxIdOf(savedKey) == kdbxId) return ItemIcon.Symbol(savedKey)
        return keyForKdbxId(kdbxId)?.let(ItemIcon::Symbol)
    }
}
