package com.bor_devs.shoplist.data.repo

import com.bor_devs.shoplist.data.prefs.ListScope
import com.bor_devs.shoplist.data.prefs.Settings
import com.bor_devs.shoplist.data.remote.DirectoryList
import com.bor_devs.shoplist.data.remote.ListDirectory
import com.bor_devs.shoplist.domain.SavedList

/** A list may be inactive in the picker. Never apply a confirmation to whatever
 * list happens to be active by the time the network replies. */
data class RemovalPlan(
    val target: ListScope,
    val local: Boolean,
    val account: Boolean,
    val access: DirectoryList?,
    val pending: Boolean = false,
) {
    val canDeleteEveryone get() = !local && access?.id == target.recordId &&
        access?.role in setOf("owner", "admin") && !access?.membershipId.isNullOrBlank()
}

internal fun Settings.targetList(target: ListScope): SavedList? {
    if (serverUrl != target.server || auth.userId != target.userId) return null
    return lists.firstOrNull { it.id == target.listId && it.recordId == target.recordId }
}

/** Never delete by omission. Only apply a server removal to the same linked
 * list it was requested for, including any duplicate legacy bindings. */
internal fun removedListIds(lists: List<SavedList>, removed: Set<String>): Set<String> = lists
    .filter { !it.deviceOnly && !it.recordId.isNullOrBlank() && it.recordId in removed }
    .mapTo(mutableSetOf()) { it.id }

internal fun mergeDirectory(
    lists: List<SavedList>,
    activeId: String,
    directory: ListDirectory,
    restoreMemberships: Boolean,
    newId: () -> String,
): List<SavedList> {
    val members = directory.lists.filter { it.role != "guest" }.associateBy { it.id }
    val known = lists.filterNot { it.deviceOnly }.mapNotNull { it.recordId }.toSet()
    val updated = lists.map { saved ->
        if (saved.deviceOnly) return@map saved
        val remote = members[saved.recordId] ?: return@map saved
        // The active connection merges its own newer metadata, including pending edits.
        saved.copy(
            name = if (saved.id == activeId || saved.pendingName) saved.name else remote.name.ifBlank { null },
            emoji = if (saved.id == activeId || saved.pendingEmoji) saved.emoji else remote.emoji.ifBlank { saved.emoji },
            code = if (saved.role == "guest" || remote.role != "owner") null else saved.code,
            role = remote.role, autoSync = true, isLocal = false,
        )
    }
    if (!restoreMemberships) return updated
    return updated + members.values.filterNot { it.id in known }.map { list ->
        SavedList(id = newId(), name = list.name.ifBlank { null }, emoji = list.emoji.ifBlank { "🛒" },
            recordId = list.id, isLocal = false, role = list.role)
    }
}

internal fun SavedList.edited(name: String?, emoji: String): SavedList {
    val linked = !deviceOnly && !recordId.isNullOrBlank()
    return copy(
        name = name, emoji = emoji,
        pendingName = linked && (pendingName || name != this.name),
        pendingEmoji = linked && (pendingEmoji || emoji != this.emoji),
    )
}
