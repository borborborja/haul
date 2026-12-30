package com.bor_devs.shoplist.wear

/** A single tap always identifies an absolute destination or purchase, never a row position. */
internal enum class TilePane { PENDING, BOUGHT, LISTS }
internal data class TileCursor(val pane: TilePane = TilePane.PENDING, val page: Int = 0)

internal sealed interface TileTap {
    data class Navigate(val cursor: TileCursor) : TileTap
    data class Purchase(val command: WatchCheck) : TileTap
    data class Select(val command: WatchSelect) : TileTap
    data object Refresh : TileTap
}

/** Binding to the phone as well as the list prevents a delayed tap reaching another source. */
internal val WearSnapshot.tileScope: String
    get() = "${source.orEmpty().length}:${source.orEmpty()}${listId.length}:$listId"

internal fun tileCapacity(sizeDp: Int, fontScale: Float) = if (sizeDp < 180 || fontScale > 1.15f) 1 else 2

internal class TilePage(
    val snapshot: WearSnapshot,
    val display: WatchDisplay,
    requested: TileCursor,
    capacity: Int,
    val online: Boolean,
) {
    val total = snapshot.items.size
    val bought = snapshot.items.count { it.checked }
    val canChoose = online && snapshot.lists.size > 1 && snapshot.listId.isNotBlank() && !snapshot.source.isNullOrBlank()
    val canBuy = online && snapshot.canCheck && !snapshot.waiting &&
        snapshot.listId.isNotBlank() && !snapshot.source.isNullOrBlank()
    val pane = when {
        requested.pane == TilePane.LISTS && canChoose -> TilePane.LISTS
        requested.pane == TilePane.BOUGHT && bought != 0 -> TilePane.BOUGHT
        else -> TilePane.PENDING
    }
    private val rows: List<WItem> = if (pane == TilePane.LISTS) emptyList() else {
        val split = display.copy(bought = BoughtView.END).rows(snapshot.items, snapshot.directory)
        if (pane == TilePane.BOUGHT) split.completed else split.main
    }
    private val rowCount = if (pane == TilePane.LISTS) snapshot.lists.size else rows.size
    val pages = ((rowCount + capacity - 1) / capacity).coerceAtLeast(1)
    val page = if (pane != requested.pane) 0 else requested.page.coerceIn(0, pages - 1)
    val cursor = TileCursor(pane, page)
    val products = rows.drop(page * capacity).take(capacity)
    val lists = if (pane == TilePane.LISTS) snapshot.lists.drop(page * capacity).take(capacity) else emptyList()

    val titleAction = when {
        pane != TilePane.PENDING -> go(TilePane.PENDING)
        canChoose -> go(TilePane.LISTS)
        else -> REFRESH
    }
    val progressAction = when {
        pane != TilePane.PENDING -> go(TilePane.PENDING)
        bought > 0 -> go(TilePane.BOUGHT)
        else -> REFRESH
    }
    val next = if (pages > 1) go(pane, (page + 1) % pages) else null
    val previous = if (pages > 2) go(pane, (page + pages - 1) % pages) else null

    private val transitions = mutableMapOf<String, TileTap>()

    private fun go(target: TilePane, index: Int = 0) =
        "${snapshot.tileScope}/nav/$pane/$page/$target/$index"

    fun checkId(item: WItem) = if (canBuy) "${snapshot.tileScope}/check/${!item.checked}/${item.id}" else null
    fun selectId(list: WatchList) = if (list.id == snapshot.listId) go(TilePane.PENDING)
        else "${snapshot.tileScope}/select/${list.id}"

    init {
        transitions[REFRESH] = TileTap.Refresh
        transitions[go(TilePane.PENDING)] = TileTap.Navigate(TileCursor())
        if (canChoose) transitions[go(TilePane.LISTS)] = TileTap.Navigate(TileCursor(TilePane.LISTS))
        if (bought > 0) transitions[go(TilePane.BOUGHT)] = TileTap.Navigate(TileCursor(TilePane.BOUGHT))
        next?.let { transitions[it] = TileTap.Navigate(TileCursor(pane, (page + 1) % pages)) }
        previous?.let { transitions[it] = TileTap.Navigate(TileCursor(pane, (page + pages - 1) % pages)) }
        products.forEach { item ->
            checkId(item)?.let { transitions[it] = TileTap.Purchase(WatchCheck(snapshot.listId, item.id, !item.checked)) }
        }
        lists.filter { it.id != snapshot.listId }.forEach { list ->
            transitions[selectId(list)] = TileTap.Select(WatchSelect(snapshot.listId, list.id))
        }
    }

    /** Only actions on this page of this list with current permissions are valid. */
    fun resolve(click: String) = transitions[click]

    companion object {
        const val REFRESH = "refresh"
    }
}

/** A successful transport send is not confirmation that the list changed. */
internal fun TileTap.confirmedBy(before: WearSnapshot, next: WearSnapshot?): Boolean {
    if (next == null || before.source != next.source || next.timestamp <= before.timestamp) return false
    return when (this) {
        is TileTap.Purchase -> next.listId == command.listId &&
            next.items.any { it.id == command.itemId && it.checked == command.checked }
        is TileTap.Select -> next.listId == command.toId
        else -> false
    }
}
