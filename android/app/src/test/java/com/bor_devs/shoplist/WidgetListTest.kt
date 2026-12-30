package com.bor_devs.shoplist

import com.bor_devs.shoplist.domain.Lang
import com.bor_devs.shoplist.domain.ShopItem
import com.bor_devs.shoplist.ui.components.attributionText
import com.bor_devs.shoplist.ui.i18n.stringsFor
import com.bor_devs.shoplist.ui.widget.*
import com.bor_devs.shoplist.wear.*
import org.junit.Assert.*
import org.junit.Test

class WidgetListTest {
    private val saved = WItem("milk", "Llet", checked = true)
    private val snapshot = WearSnapshot("Casa", listOf(WItem("milk", "Llet"), WItem("bread", "Pa", checked = true)),
        "home", 1, null, true, WearDirectory(listOf(WatchList("home", "Casa"), WatchList("other", "Feina",
            cached = listOf(saved)), WatchList("remote", "Estiu")), "ca"))
    private fun follow(s: WearSnapshot = snapshot, view: WidgetView = WidgetView()) = WidgetList(s, WidgetPrefs.ACTIVE, view)

    @Test fun actionsAreAbsoluteAndMembershipAndPermissionsMatter() {
        val widget = follow()
        assertTrue(widget.accepts("milk", true))
        assertTrue(widget.accepts("bread", false))
        assertFalse(widget.accepts("milk", false))
        assertFalse(widget.accepts("bread", true))
        assertFalse(widget.accepts("missing", true))
        assertFalse(follow(snapshot.copy(canCheck = false)).accepts("milk", true))
        assertFalse(follow(snapshot.copy(waiting = true)).accepts("milk", true))
        assertTrue(follow(snapshot.copy(serverUnavailable = true)).accepts("milk", true))
    }

    @Test fun pinnedListNeverWritesToAnotherListEvenWithTheSameItemId() {
        val pinned = WidgetList(snapshot, "other", WidgetView())
        assertFalse(pinned.active)
        assertFalse(pinned.accepts("milk", false))
        assertEquals(listOf(saved), pinned.items)
        val missing = WidgetList(snapshot, "deleted", WidgetView())
        assertNull(missing.list)
        assertTrue(missing.items.isEmpty())
        assertFalse(missing.accepts("milk", true))
        assertTrue(WidgetList(snapshot, "remote", WidgetView()).items.isEmpty())
    }

    @Test fun pendingAndBoughtAreReversibleAndReturnToShoppingWhenLastPurchaseIsUndone() {
        assertEquals(.5f, follow().progress)
        assertEquals(listOf("milk"), follow().products(true).rows.map { it.id })
        val bought = WidgetView(WidgetMode.BOUGHT)
        assertEquals(listOf("bread"), follow(view = bought).products(true).rows.map { it.id })
        assertEquals(2, follow().products(false).rows.size)
        val none = follow(snapshot.copy(items = listOf(snapshot.items.first())), bought)
        assertFalse(none.showingBought)
        assertEquals(WidgetView(), none.view)
        assertFalse(follow(snapshot, none.view).showingBought)
        assertEquals(1, none.products(true).rows.size)
        assertEquals(0f, follow(snapshot.copy(items = emptyList())).progress)
    }

    @Test fun largeListsAreReachableAndPageIsClampedAfterRemoval() {
        val items = (1..313).toList()
        val pages = (0..WidgetPage(items, 0).last).map { WidgetPage(items, it) }
        assertEquals(items, pages.flatMap { it.rows })
        assertTrue(pages.all { it.rows.size <= WIDGET_PAGE_SIZE })
        assertEquals(0, WidgetPage(items.take(2), pages.last().page).page)
        assertTrue(WidgetPage(emptyList<Int>(), -1).rows.isEmpty())
    }

    @Test fun hidingAddedByPreservesThePurchaseAndOriginalAuthor() {
        val t = stringsFor(Lang.CA)
        val row = ShopItem("one", "Pa", addedBy = "Anna")
        assertEquals("Afegit per Anna", attributionText(row, t, true))
        assertEquals("", attributionText(row, t, false))
        assertEquals("", attributionText(row.copy(checked = true), t, false))
        assertEquals("Comprat per Marc", attributionText(row.copy(checked = true, checkedBy = "Marc"), t, false))
        assertEquals("Anna", row.addedBy)
    }
}
