package com.bor_devs.shoplist.wear

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class WearSnapshot(
    val listName: String, val items: List<WItem>, val listId: String,
    val timestamp: Long, val source: String?, val canCheck: Boolean,
)

enum class Link { CHECKING, READY, OFFLINE, FAILED }

// A late failure from a previous tap must not cancel the next operation.
class PendingCheck(val checked: Boolean)

data class WatchState(
    val snapshot: WearSnapshot? = null,
    val link: Link = Link.CHECKING,
    val sending: Map<String, PendingCheck> = emptyMap(),
) {
    /** The phone's confirmed snapshot drives progress. A late cache read
     * cannot undo a newer check-off received by the background service. */
    fun receive(next: WearSnapshot, live: Boolean): WatchState {
        val old = snapshot
        if (old != null && old.source == next.source && next.timestamp < old.timestamp) return this
        if (!live && old != null && old.source != next.source) return this
        val pending = if (old?.listId != next.listId || old.source != next.source) emptyMap()
            else sending.filter { (id, value) -> next.items.any { it.id == id && it.checked != value.checked } }
        return copy(snapshot = next, link = if (live) Link.READY else link, sending = pending)
    }

    fun canSend(item: WItem): Boolean = link == Link.READY && snapshot?.canCheck == true &&
        item.id !in sending && item in snapshot.items && (snapshot.listId.isNotBlank() || !item.checked)
}

object WearRepo {
    private val current = MutableStateFlow(WatchState())
    val state = current.asStateFlow()

    fun apply(listName: String, itemsJson: String, id: String, timestamp: Long, source: String?, canCheck: Boolean, live: Boolean) {
        val items = runCatching { WearPaths.json.decodeFromString<List<WItem>>(itemsJson) }.getOrNull() ?: return
        if (items.any { it.id.isBlank() || it.name.isBlank() } || items.distinctBy { it.id }.size != items.size) return
        current.update { it.receive(WearSnapshot(listName, items, id, timestamp, source, canCheck), live) }
    }

    fun clear(source: String?) {
        current.update { if (it.snapshot?.source == source) WatchState(link = Link.OFFLINE) else it }
    }

    fun connection(link: Link) {
        current.update { it.copy(link = link, sending = if (link == Link.READY) it.sending else emptyMap()) }
    }

    fun sending(state: WatchState, item: WItem): PendingCheck? {
        if (!state.canSend(item)) return null
        val attempt = PendingCheck(!item.checked)
        val next = state.copy(sending = state.sending + (item.id to attempt))
        return if (current.compareAndSet(state, next)) attempt else null
    }

    fun fail(id: String, attempt: PendingCheck) {
        current.update { if (it.sending[id] === attempt) it.copy(link = Link.FAILED, sending = emptyMap()) else it }
    }
}
