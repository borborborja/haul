package com.bor_devs.shoplist.wear

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class Link { CHECKING, READY, OFFLINE, FAILED }

// Identity prevents a late timeout from cancelling a newer attempt.
class PendingCheck(val checked: Boolean)
class PendingSelection(val command: WatchSelect)

data class WatchState(
    val snapshot: WearSnapshot? = null,
    val link: Link = Link.CHECKING,
    val sending: Map<String, PendingCheck> = emptyMap(),
    val selecting: PendingSelection? = null,
) {
    /** The phone's confirmed snapshot drives progress and selection. */
    fun receive(next: WearSnapshot, live: Boolean): WatchState {
        val old = snapshot
        if (old != null && old.source == next.source && next.timestamp < old.timestamp) return this
        if (!live && old != null && old.source != next.source) return this
        val switched = old?.listId != next.listId || old.source != next.source
        val pending = if (switched || !next.canCheck) emptyMap()
            else sending.filter { (id, value) -> next.items.any { it.id == id && it.checked != value.checked } }
        val selection = selecting?.takeIf { request ->
            !switched && next.lists.any { it.id == request.command.toId }
        }
        return copy(snapshot = next, link = if (live) Link.READY else link,
            sending = pending, selecting = selection)
    }

    fun canSend(item: WItem): Boolean = link == Link.READY && snapshot?.canCheck == true &&
        selecting == null && item.id !in sending && item in snapshot.items &&
        (snapshot.listId.isNotBlank() || !item.checked)

    fun selection(id: String): WatchSelect? {
        val snap = snapshot ?: return null
        if (link != Link.READY || sending.isNotEmpty() || selecting != null || id == snap.listId ||
            snap.lists.none { it.id == id }) return null
        return WatchSelect(snap.listId, id)
    }
}

object WearRepo {
    private val current = MutableStateFlow(WatchState())
    val state = current.asStateFlow()

    fun receive(snapshot: WearSnapshot, live: Boolean) {
        current.update { it.receive(snapshot, live) }
    }

    fun clear(source: String?) {
        current.update { if (it.snapshot?.source == source) WatchState(link = Link.OFFLINE) else it }
    }

    fun connection(link: Link) {
        current.update {
            if (link == Link.READY) it.copy(link = link)
            else it.copy(link = link, sending = emptyMap(), selecting = null)
        }
    }

    fun sending(state: WatchState, item: WItem): PendingCheck? {
        if (!state.canSend(item)) return null
        val attempt = PendingCheck(!item.checked)
        val next = state.copy(sending = state.sending + (item.id to attempt))
        return if (current.compareAndSet(state, next)) attempt else null
    }

    fun selecting(state: WatchState, id: String): PendingSelection? {
        val attempt = PendingSelection(state.selection(id) ?: return null)
        return if (current.compareAndSet(state, state.copy(selecting = attempt))) attempt else null
    }

    fun fail(id: String, attempt: PendingCheck) {
        current.update { if (it.sending[id] === attempt) it.copy(link = Link.FAILED, sending = emptyMap()) else it }
    }

    fun fail(attempt: PendingSelection) {
        current.update { if (it.selecting === attempt) it.copy(link = Link.FAILED, selecting = null) else it }
    }
}
