package com.bor_devs.shoplist.wear

import org.junit.Assert.*
import org.junit.Test

class TilePageTest {
    private val milk = WItem("milk", "Llet", quantity = "1 L")
    private val apple = WItem("apple", "Poma", checked = true)
    private val list = WearSnapshot("Casa", listOf(milk, WItem("oil", "Oli"), apple), "home", 7,
        "phone", true, WearDirectory(listOf(WatchList("home", "Casa"), WatchList("work", "Feina")), "ca"))

    private fun page(snap: WearSnapshot = list, pane: TilePane = TilePane.PENDING,
        position: Int = 0, capacity: Int = 2, online: Boolean = true) =
        TilePage(snap, WatchDisplay(), TileCursor(pane, position), capacity, online)

    @Test fun purchasesAreAbsoluteScopedAndConfirmedByNewPhoneData() {
        val page = page()
        val key = requireNotNull(page.checkId(milk))
        val action = requireNotNull(page.resolve(key))
        assertEquals(TileTap.Purchase(WatchCheck("home", "milk", true)), action)
        val checked = list.copy(timestamp = 8, items = listOf(milk.copy(checked = true)))
        assertTrue(action.confirmedBy(list, checked))
        assertFalse(action.confirmedBy(list, list.copy(timestamp = 8)))
        assertFalse(action.confirmedBy(list, checked.copy(timestamp = 7)))
        assertFalse(action.confirmedBy(list, checked.copy(source = "other")))
        assertFalse(action.confirmedBy(list, checked.copy(listId = "work")))
        assertNull(page(checked).resolve(key))
        assertNull(page(list.copy(source = "other")).resolve(key))
        assertNull(page(list.copy(listId = "work")).resolve(key))
        assertNull(page(list.copy(items = listOf(apple))).resolve(key))
        assertNull(page(pane = TilePane.BOUGHT).resolve(key))
    }

    @Test fun countOpensBoughtAndUndoOfLastItemReturnsToPending() {
        val page = page()
        val bought = TileCursor(TilePane.BOUGHT)
        assertEquals(TileTap.Navigate(bought), page.resolve(page.progressAction))
        val done = page(pane = TilePane.BOUGHT)
        assertEquals(listOf(apple), done.products)
        val action = done.resolve(requireNotNull(done.checkId(apple)))
        assertEquals(TileTap.Purchase(WatchCheck("home", "apple", false)), action)
        val after = page(list.copy(items = listOf(milk)), TilePane.BOUGHT)
        assertEquals(TileCursor(), after.cursor)
        assertEquals(listOf(milk), after.products)
        assertEquals(TileTap.Navigate(TileCursor()), done.resolve(done.progressAction))
    }

    @Test fun listsCanBeChosenOnlyFromTheActiveChooserWithTheSameSource() {
        val home = page()
        assertEquals(TileTap.Navigate(TileCursor(TilePane.LISTS)), home.resolve(home.titleAction))
        val picker = page(pane = TilePane.LISTS)
        val key = picker.selectId(picker.lists.last())
        val action = requireNotNull(picker.resolve(key))
        assertEquals(TileTap.Select(WatchSelect("home", "work")), action)
        assertTrue(action.confirmedBy(list, list.copy(timestamp = 9, listId = "work")))
        assertFalse(action.confirmedBy(list, list.copy(timestamp = 9, listId = "other")))
        assertNull(home.resolve(key))
        assertNull(page(list.copy(source = "other"), TilePane.LISTS).resolve(key))
        assertNull(page(pane = TilePane.LISTS, online = false).resolve(key))
        assertEquals(TileTap.Navigate(TileCursor()), picker.resolve(picker.selectId(picker.lists.first())))
    }

    @Test fun noWritesFromCachedDisconnectedGuestOrWaitingViews() {
        val key = requireNotNull(page().checkId(milk))
        listOf(page(online = false), page(list.copy(canCheck = false)),
            page(list.copy(waiting = true)), page(list.copy(source = null)), page(list.copy(listId = ""))
        ).forEach {
            assertNull(it.checkId(milk))
            assertNull(it.resolve(key))
            assertTrue(it.products.contains(milk))
        }
    }

    @Test fun everyProductIsReachableAndNavigationSurvivesShrinkingLists() {
        val rows = List(313) { WItem("id$it", "Item $it") }
        val snap = list.copy(items = rows)
        val first = page(snap)
        assertEquals(rows, (0 until first.pages).flatMap { page(snap, position = it).products })
        val next = requireNotNull(first.next)
        assertEquals(TileTap.Navigate(TileCursor(page = 1)), first.resolve(next))
        assertNull(page(snap, position = 1).resolve(next))
        assertEquals(TileTap.Navigate(TileCursor(page = 156)), first.resolve(requireNotNull(first.previous)))
        assertEquals(0, page(position = 156).page)
        assertEquals(0, page(position = -1).page)
        assertNull(page(list.copy(items = emptyList())).next)
        assertEquals(1, tileCapacity(166, 1f))
        assertEquals(1, tileCapacity(210, 1.3f))
        assertEquals(2, tileCapacity(192, 1f))
    }

    @Test fun prefersWatchOrderingAndNotesButKeepsUndoAccessible() {
        val oats = WItem("a", "Civada", note = "Ecològica", quantity = "200 g")
        val view = WatchDisplay(alphabetical = true, notes = false, bought = BoughtView.HIDDEN)
        val page = TilePage(list.copy(items = listOf(milk, apple, oats)), view, TileCursor(), 2, true)
        assertEquals(listOf(oats, milk), page.products)
        assertEquals("200 g", page.display.caption(oats))
        assertEquals(1, page.bought)
        assertEquals(TileTap.Navigate(TileCursor(TilePane.BOUGHT)), page.resolve(page.progressAction))
    }
}
