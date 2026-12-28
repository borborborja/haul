package com.bor_devs.shoplist.wear

import com.bor_devs.shoplist.data.prefs.Settings
import com.bor_devs.shoplist.domain.CachedItem
import com.bor_devs.shoplist.domain.DefaultCatalog
import com.bor_devs.shoplist.domain.Lang
import com.bor_devs.shoplist.domain.SavedList
import com.bor_devs.shoplist.domain.ShopItem
import com.bor_devs.shoplist.domain.SortOrder
import com.bor_devs.shoplist.domain.Transport
import com.bor_devs.shoplist.ui.i18n.stringsFor
import com.bor_devs.shoplist.ui.i18n.systemLang

/** Only these settings invalidate the watch. Never serialize Settings or SavedList. */
internal data class PhoneLists(
    val activeId: String,
    val lists: List<SavedList>,
    val caches: Map<String, List<CachedItem>>,
    val language: Lang,
    val order: SortOrder,
    val inlineBought: Boolean,
) {
    private fun sorted(items: List<WItem>): List<WItem> {
        val byName = compareBy<WItem> { it.name.lowercase() }
        if (order == SortOrder.ALPHA) return items.sortedWith(byName)
        val byCategory = items.groupBy { it.category }
        return byCategory.keys.sortedBy { key ->
            DefaultCatalog.keys.indexOf(key).takeIf { it >= 0 } ?: Int.MAX_VALUE
        }.flatMap { byCategory.getValue(it).sortedWith(byName) }
    }

    /** Active rows come exclusively from Room, even if an old cache still exists. */
    fun snapshot(
        activeName: String?,
        activeRows: List<ShopItem>,
        guest: Boolean,
        shareMode: String,
        transport: Transport,
    ): WearSnapshot {
        val defaultName = stringsFor(language).myList
        val active = lists.firstOrNull { it.id == activeId } ?: SavedList(activeId)
        val name = activeName?.takeIf { it.isNotBlank() } ?: defaultName
        val all = if (lists.any { it.id == activeId }) lists else lists + active
        val directory = all.distinctBy { it.id }.map { list ->
            val current = list.id == activeId
            val rows = if (current) null else caches[list.id]?.let { items ->
                sorted(items.filter { it.inList }.map {
                    WItem(it.id, it.name, it.category, it.checked, it.quantity, it.note.take(80))
                })
            }
            WatchList(list.id, if (current) name else list.name?.takeIf { it.isNotBlank() } ?: defaultName,
                list.emoji, list.deviceOnly, rows)
        }
        val visible = sorted(activeRows.filter { it.inList }.map {
            WItem(it.id, it.name, it.category, it.checked, it.quantity, it.note.take(80))
        })
        val local = !guest && active.deviceOnly
        val unavailable = !local && (transport == Transport.OFFLINE || transport == Transport.RETRYING || transport == Transport.ERROR)
        // Guest operations use the public endpoint immediately. Members can
        // keep shopping from Room while their server is unreachable.
        val canCheck = if (guest || active.role == "guest") {
            !unavailable && (shareMode == "shop" || shareMode == "plan")
        } else true
        return WearSnapshot(name, visible, activeId, 0, null, canCheck,
            directory = WearDirectory(directory, language.code, inlineBought),
            waiting = !local && visible.isEmpty() && (unavailable || transport == Transport.CONNECTING),
            serverUnavailable = unavailable)
    }

    companion object {
        fun from(settings: Settings) = PhoneLists(settings.activeListId, settings.lists, settings.listCaches,
            settings.appLang?.let { Lang.from(it) } ?: systemLang(), settings.sortOrder, settings.showCompletedInline)
    }
}
