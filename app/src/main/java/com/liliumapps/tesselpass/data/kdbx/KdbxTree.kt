package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.TimeData
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Immutable helpers for editing a KDBX group tree. */
internal object KdbxTree {

    val ZERO_UUID = UUID(0L, 0L)

    data class Located(val entry: Entry, val parent: UUID, val inRecycleBin: Boolean)

    /**
     * The recycle bin group's UUID, if the database uses one. KeePass uses all-zero for none; with
     * RecycleBinEnabled off there is no bin, and a group it still names is an ordinary group.
     */
    fun recycleBinId(database: KeePassDatabase): UUID? =
        database.content.meta.takeIf { it.recycleBinEnabled }?.recycleBinUuid
            ?.takeIf { it != ZERO_UUID && findGroup(database.content.group, it) != null }

    fun locate(root: Group, id: UUID, recycleBin: UUID?): Located? {
        fun walk(group: Group, inBin: Boolean): Located? {
            val here = inBin || group.uuid == recycleBin
            group.entries.firstOrNull { it.uuid == id }?.let { return Located(it, group.uuid, here) }
            for (child in group.groups) walk(child, here)?.let { return it }
            return null
        }
        return walk(root, false)
    }

    fun findGroup(root: Group, id: UUID): Group? {
        if (root.uuid == id) return root
        for (child in root.groups) findGroup(child, id)?.let { return it }
        return null
    }

    fun parentOf(root: Group, id: UUID): Group? {
        if (root.groups.any { it.uuid == id }) return root
        for (child in root.groups) parentOf(child, id)?.let { return it }
        return null
    }

    /** True when [id] is the recycle bin or one of its descendants. */
    fun isInRecycleBin(root: Group, id: UUID, recycleBin: UUID?): Boolean {
        if (recycleBin == null) return false
        val bin = findGroup(root, recycleBin) ?: return false
        return findGroup(bin, id) != null
    }

    fun updateGroup(root: Group, id: UUID, transform: (Group) -> Group): Group =
        if (root.uuid == id) {
            transform(root)
        } else {
            root.copy(groups = root.groups.map { updateGroup(it, id, transform) })
        }

    fun addGroup(root: Group, parent: UUID, group: Group): Group =
        updateGroup(root, parent) { it.copy(groups = it.groups + group) }

    fun removeGroup(root: Group, id: UUID): Group =
        root.copy(groups = root.groups.filter { it.uuid != id }.map { removeGroup(it, id) })

    fun addEntry(root: Group, parent: UUID, entry: Entry): Group =
        updateGroup(root, parent) { it.copy(entries = it.entries + entry) }

    fun removeEntry(root: Group, id: UUID): Group =
        root.copy(
            entries = root.entries.filter { it.uuid != id },
            groups = root.groups.map { removeEntry(it, id) },
        )

    fun replaceEntry(root: Group, entry: Entry): Group =
        root.copy(
            entries = root.entries.map { if (it.uuid == entry.uuid) entry else it },
            groups = root.groups.map { replaceEntry(it, entry) },
        )

    /** Move an entry between groups, recording where it came from as KeePass does. */
    fun moveEntry(root: Group, located: Located, entry: Entry, target: UUID, now: Instant): Group {
        if (located.parent == target) return replaceEntry(root, entry)
        val moved = entry.copy(
            previousParentGroup = located.parent,
            times = (entry.times ?: TimeData.create(now)).copy(locationChanged = now),
        )
        return addEntry(removeEntry(root, entry.uuid), target, moved)
    }

    fun allEntries(group: Group): List<Entry> = group.entries + group.groups.flatMap(::allEntries)

    fun allGroups(group: Group): List<Group> = group.groups + group.groups.flatMap(::allGroups)

    /**
     * The database with references to removed groups and entries repaired, since KDBX requires a
     * non-zero reference to resolve: Meta's last selected and top visible group point to the
     * root, and a group's top visible entry (which must be one of its own) and any group's or
     * entry's previous parent are cleared. History versions stay exactly as they were recorded.
     */
    fun withoutDanglingReferences(database: KeePassDatabase): KeePassDatabase {
        val root = database.content.group
        val groups = (allGroups(root) + root).mapTo(mutableSetOf()) { it.uuid }
        fun resolves(id: UUID?) = id == null || id == ZERO_UUID || id in groups
        fun repair(group: Group): Group {
            val topEntry = group.lastTopVisibleEntry
            val topValid = topEntry == null || topEntry == ZERO_UUID || group.entries.any { it.uuid == topEntry }
            val entriesValid = group.entries.all { resolves(it.previousParentGroup) }
            val children = group.groups.map(::repair)
            val childrenSame = children.indices.all { children[it] === group.groups[it] }
            if (topValid && entriesValid && resolves(group.previousParentGroup) && childrenSame) return group
            return group.copy(
                lastTopVisibleEntry = if (topValid) topEntry else null,
                previousParentGroup = group.previousParentGroup.takeIf(::resolves),
                entries = if (entriesValid) {
                    group.entries
                } else {
                    group.entries.map { if (resolves(it.previousParentGroup)) it else it.copy(previousParentGroup = null) }
                },
                groups = children,
            )
        }
        val meta = database.content.meta
        val repaired = repair(root)
        val selected = if (resolves(meta.lastSelectedGroup)) meta.lastSelectedGroup else root.uuid
        val topGroup = if (resolves(meta.lastTopVisibleGroup)) meta.lastTopVisibleGroup else root.uuid
        if (repaired === root && selected == meta.lastSelectedGroup && topGroup == meta.lastTopVisibleGroup) return database
        return database.modifyContent {
            copy(group = repaired, meta = meta.copy(lastSelectedGroup = selected, lastTopVisibleGroup = topGroup))
        }
    }

    fun withRoot(database: KeePassDatabase, root: Group): KeePassDatabase =
        database.modifyContent { copy(group = root) }

    /**
     * The database with a recycle bin (created like KeePassXC's if missing) and its UUID, or null
     * when the database has its recycle bin turned off; that setting is left as it is.
     */
    fun ensureRecycleBin(database: KeePassDatabase, now: Instant): Pair<KeePassDatabase, UUID>? {
        if (!database.content.meta.recycleBinEnabled) return null
        recycleBinId(database)?.let { return database to it }
        val bin = Group.createRecycleBin("Recycle Bin").copy(times = TimeData.create(now))
        val updated = database.modifyContent {
            copy(
                meta = meta.copy(recycleBinUuid = bin.uuid, recycleBinChanged = now),
                group = group.copy(groups = group.groups + bin),
            )
        }
        return updated to bin.uuid
    }

    // KDBX stores times to the second, so compare at that precision: an entry edited in memory
    // must equal its own saved copy.
    val Entry.modified: Instant get() = seconds(times?.lastModificationTime)
    val Entry.moved: Instant get() = seconds(times?.locationChanged)
    val Group.modified: Instant get() = seconds(times?.lastModificationTime)
    val Group.moved: Instant get() = seconds(times?.locationChanged)

    fun seconds(time: Instant?): Instant = (time ?: Instant.EPOCH).truncatedTo(ChronoUnit.SECONDS)
}
