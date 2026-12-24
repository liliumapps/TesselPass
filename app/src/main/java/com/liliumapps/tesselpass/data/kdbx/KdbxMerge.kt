package com.liliumapps.tesselpass.data.kdbx

import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.modifiers.binaries
import app.keemobile.kotpass.database.modifiers.modifyBinaries
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.database.modifiers.removeUnusedBinaries
import app.keemobile.kotpass.models.BinaryReference
import app.keemobile.kotpass.models.DeletedObject
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.TimeData
import com.liliumapps.tesselpass.data.kdbx.KdbxTree.modified
import com.liliumapps.tesselpass.data.kdbx.KdbxTree.moved
import java.time.Instant
import java.util.UUID

/**
 * Merges another KDBX database into the vault by UUID, following KeePassXC's synchronize rules:
 * the most recently modified version of an entry or group wins and, for entries, the other joins
 * its history (kept within the vault's history limits); the most recent move decides where an
 * entry or group lives; deletions recorded in either database apply to entries not modified
 * since, and to groups not modified since that are left empty. Importing the same file twice
 * changes nothing.
 *
 * Unlike KeePassXC, an entry deleted in the other database goes to the recycle bin (when the
 * vault has one) rather than being removed, and deletion times later than now count as now, so
 * an imported file can't permanently erase entries or keep them from coming back.
 */
object KdbxMerge {

    data class Result(val database: KeePassDatabase, val added: Int, val updated: Int, val removed: Int)

    fun merge(local: KeePassDatabase, incoming: KeePassDatabase, now: Instant = Instant.now()): Result {
        var db = local
        var added = 0
        var updated = 0
        var removed = 0
        val incomingRoot = incoming.content.group
        val incomingBin = KdbxTree.recycleBinId(incoming)
        val localDeleted = local.content.deletedObjects.associate { it.id to KdbxTree.seconds(it.deletionTime) }
        // The vault's own limits apply to merged history; attachments may come from either side.
        val localSize = VaultDocument.attachmentSize(local)
        val incomingSize = VaultDocument.attachmentSize(incoming)
        val history = KdbxHistory.Limits(local.content.meta.historyMaxItems, local.content.meta.historyMaxSize.toLong()) { hash ->
            val ref = BinaryReference(hash, "")
            maxOf(localSize(ref), incomingSize(ref))
        }

        fun localRoot() = db.content.group
        fun localBin() = KdbxTree.recycleBinId(db)

        // Where an incoming parent maps to locally: same UUID if present outside the bin, else the root.
        fun mapParent(parent: UUID): UUID {
            if (parent == incomingRoot.uuid) return localRoot().uuid
            val root = localRoot()
            return parent.takeIf {
                KdbxTree.findGroup(root, it) != null && !KdbxTree.isInRecycleBin(root, it, localBin())
            } ?: root.uuid
        }

        // A group moved more recently in the other database follows it there (with its contents),
        // unless that would put it inside itself.
        fun moveGroupIfMovedLater(theirs: Group, theirParent: UUID) {
            val root = localRoot()
            val ours = KdbxTree.findGroup(root, theirs.uuid) ?: return
            if (theirs.moved <= ours.moved || ours.uuid == localBin()) return
            val parent = KdbxTree.parentOf(root, ours.uuid) ?: return
            val target = mapParent(theirParent)
            if (target == parent.uuid || KdbxTree.findGroup(ours, target) != null) return
            val moved = ours.copy(
                previousParentGroup = parent.uuid,
                times = (ours.times ?: TimeData.create(now)).copy(locationChanged = theirs.moved),
            )
            db = KdbxTree.withRoot(db, KdbxTree.addGroup(KdbxTree.removeGroup(root, ours.uuid), target, moved))
        }

        // 1. Groups, parents first, skipping the incoming recycle bin.
        fun mergeGroups(group: Group) {
            for (child in group.groups) {
                if (child.uuid == incomingBin) continue
                val root = localRoot()
                val existing = KdbxTree.findGroup(root, child.uuid)
                if (existing == null) {
                    if (child.uuid !in localDeleted) {
                        val bare = child.copy(groups = emptyList(), entries = emptyList())
                        db = KdbxTree.withRoot(db, KdbxTree.addGroup(root, mapParent(group.uuid), bare))
                    }
                } else {
                    moveGroupIfMovedLater(child, group.uuid)
                    if (child.modified > existing.modified && existing.uuid != localBin()) {
                        db = KdbxTree.withRoot(
                            db,
                            KdbxTree.updateGroup(localRoot(), child.uuid) {
                                it.copy(
                                    name = child.name,
                                    notes = child.notes,
                                    icon = child.icon,
                                    customIconUuid = child.customIconUuid,
                                    tags = child.tags,
                                    customData = it.customData + child.customData,
                                    // Where it lives was settled by the move above.
                                    times = child.times?.let { t -> t.copy(locationChanged = it.times?.locationChanged ?: t.locationChanged) },
                                )
                            },
                        )
                    }
                }
                mergeGroups(child)
            }
        }
        mergeGroups(incomingRoot)

        // 2. Entries.
        fun mergeEntries(group: Group, inBin: Boolean) {
            val here = inBin || group.uuid == incomingBin
            for (theirs in group.entries) {
                val root = localRoot()
                val located = KdbxTree.locate(root, theirs.uuid, localBin())
                if (located == null) {
                    val deletedAt = localDeleted[theirs.uuid]
                    if (here || (deletedAt != null && deletedAt >= theirs.modified)) continue
                    db = KdbxTree.withRoot(db, KdbxTree.addEntry(root, mapParent(group.uuid), KdbxHistory.trim(theirs, history)))
                    added++
                    continue
                }
                val ours = located.entry
                val content = when {
                    theirs.modified > ours.modified -> withMergedHistory(theirs, ours, history)
                    theirs.modified < ours.modified -> withMergedHistory(ours, theirs, history)
                    else -> mergeSameSecond(ours, theirs, history)
                }
                val target = when {
                    theirs.moved <= ours.moved -> located.parent
                    // Trashed there: into our bin, or left where it is when ours is turned off.
                    here -> if (located.inRecycleBin) {
                        located.parent
                    } else {
                        KdbxTree.ensureRecycleBin(db, now)?.let { (withBin, bin) -> db = withBin; bin } ?: located.parent
                    }
                    else -> mapParent(group.uuid)
                }
                val placed = if (target != located.parent) {
                    content.copy(previousParentGroup = located.parent, times = content.times?.copy(locationChanged = theirs.moved))
                } else {
                    content
                }
                if (placed != ours || target != located.parent) {
                    val current = KdbxTree.locate(localRoot(), theirs.uuid, localBin()) ?: continue
                    db = KdbxTree.withRoot(
                        db,
                        if (target == current.parent) {
                            KdbxTree.replaceEntry(localRoot(), placed)
                        } else {
                            KdbxTree.addEntry(KdbxTree.removeEntry(localRoot(), placed.uuid), target, placed)
                        },
                    )
                    updated++
                }
            }
            group.groups.forEach { mergeEntries(it, here) }
        }
        mergeEntries(incomingRoot, inBin = false)

        // 3. Deletions recorded by the other database: entries first, then groups.
        val latest = KdbxTree.seconds(now)
        // A deletion is never later than now, nor than when this vault already recorded it, so a
        // future-dated one can't keep winning against an entry restored since.
        val incomingDeleted = incoming.content.deletedObjects.map { deleted ->
            val cap = minOf(latest, localDeleted[deleted.id] ?: latest)
            if (KdbxTree.seconds(deleted.deletionTime) > cap) deleted.copy(deletionTime = cap) else deleted
        }
        for (deleted in incomingDeleted) {
            val located = KdbxTree.locate(localRoot(), deleted.id, localBin()) ?: continue
            // Edited or moved (such as restored from the bin) since it was deleted there: keep it.
            val kept = maxOf(located.entry.modified, located.entry.moved)
            if (located.inRecycleBin || kept > KdbxTree.seconds(deleted.deletionTime)) continue
            val bin = KdbxTree.ensureRecycleBin(db, now)
            if (bin == null) {
                // The vault has no recycle bin: deleting removes, as it does in the vault itself.
                db = KdbxTree.withRoot(db, KdbxTree.removeEntry(localRoot(), deleted.id))
            } else {
                val (withBin, binId) = bin
                val found = KdbxTree.locate(withBin.content.group, deleted.id, binId) ?: continue
                db = KdbxTree.withRoot(withBin, KdbxTree.moveEntry(withBin.content.group, found, found.entry, binId, now))
            }
            removed++
        }
        db = removeDeletedGroups(db, incomingDeleted)
        val deletedObjects = (local.content.deletedObjects + incomingDeleted)
            .groupBy { it.id }
            .map { (id, records) -> DeletedObject(id, records.maxOf { it.deletionTime }) }

        val incomingBinaries = incoming.binaries
        db = db.modifyContent { copy(deletedObjects = deletedObjects) }
            .modifyBinaries { it + incomingBinaries }
            .removeUnusedBinaries()
            .let { KdbxTemplates.adoptGroup(KdbxIcons.withIconsFrom(it, incoming), incoming) }
            .let(KdbxTree::withoutDanglingReferences)
        return Result(db, added, updated, removed)
    }

    /**
     * Remove the groups [deletions] name, as KeePassXC's merge does: deepest first, and only a
     * group not modified after it was deleted that is now empty (anything still in it, such as an
     * entry edited since, keeps it). The root, recycle bin and templates group stay, since Meta
     * refers to them.
     */
    private fun removeDeletedGroups(db: KeePassDatabase, deletions: List<DeletedObject>): KeePassDatabase {
        val root = db.content.group
        val kept = setOfNotNull(root.uuid, KdbxTree.recycleBinId(db), KdbxTemplates.groupId(db))
        val deletedAt = deletions.associate { it.id to KdbxTree.seconds(it.deletionTime) }
        fun depth(id: UUID): Int {
            var n = 0
            var current = KdbxTree.parentOf(root, id)
            while (current != null) {
                n++
                current = KdbxTree.parentOf(root, current.uuid)
            }
            return n
        }
        val candidates = KdbxTree.allGroups(root)
            .filter { it.uuid in deletedAt && it.uuid !in kept }
            .map { it.uuid }
            .sortedByDescending(::depth)
        var result = db
        for (id in candidates) {
            val group = KdbxTree.findGroup(result.content.group, id) ?: continue
            val deletionTime = deletedAt.getValue(id)
            if (group.modified > deletionTime || group.entries.isNotEmpty() || group.groups.isNotEmpty()) continue
            result = KdbxTree.withRoot(result, KdbxTree.removeGroup(result.content.group, id))
        }
        return result
    }

    /** [newer] as the current version, with [older] and both histories as its history, trimmed to [limits]. */
    private fun withMergedHistory(newer: Entry, older: Entry, limits: KdbxHistory.Limits): Entry {
        val versions = (newer.history + older.history + older.copy(history = emptyList()))
            .filter { it.modified < newer.modified }
            .distinctBy { it.modified to contentKey(it) }
            .sortedBy { it.modified }
        return newer.copy(history = KdbxHistory.trim(newer, versions, limits))
    }

    /**
     * When both copies were edited in the exact same second, keep [ours] as current but preserve
     * [theirs] in history if its content differs (and merge any distinct history versions), so
     * conflicting same-second edits are never silently lost while re-importing the same file stays
     * a no-op.
     */
    private fun mergeSameSecond(ours: Entry, theirs: Entry, limits: KdbxHistory.Limits): Entry {
        val oursKey = contentKey(ours)
        val theirsKey = contentKey(theirs)
        val sameContent = oursKey == theirsKey
        val extra = if (sameContent) emptyList() else listOf(theirs.copy(history = emptyList()))
        val combined = (ours.history + theirs.history + extra)
            .filter { it.modified < ours.modified || (it.modified == ours.modified && contentKey(it) != oursKey) }
            .distinctBy { it.modified to contentKey(it) }
            .sortedBy { it.modified }
        if (sameContent && combined.map { it.modified to contentKey(it) } == ours.history.map { it.modified to contentKey(it) }) {
            return ours
        }
        return ours.copy(history = KdbxHistory.trim(ours, combined, limits))
    }

    private fun contentKey(entry: Entry): List<Any?> = listOf(
        entry.fields.entries.sortedBy { it.key }.map { (k, v) -> k to v.content },
        entry.binaries.map { it.name to it.hash },
        entry.tags,
        entry.customData.entries.sortedBy { it.key }.map { (k, v) -> k to v.value },
        entry.overrideUrl,
        entry.icon,
        entry.customIconUuid,
        entry.foregroundColor,
        entry.backgroundColor,
    )
}
