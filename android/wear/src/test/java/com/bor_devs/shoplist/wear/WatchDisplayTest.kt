package com.bor_devs.shoplist.wear

import org.junit.Assert.*
import org.junit.Test

class WatchDisplayTest {
    private val fruit = WItem("fruit", "Pera", quantity = "2 kg", note = "Verda")
    private val milk = WItem("milk", "Llet", checked = true)
    private val water = WItem("water", "Aigua")
    private val rows = listOf(fruit, milk, water)
    private val phone = WearDirectory(emptyList(), "ca")

    @Test fun defaultsFollowPhoneChangesAndLegacySnapshots() {
        val view = WatchDisplay()
        assertEquals(listOf(fruit, water), view.rows(rows, phone).main)
        assertEquals(listOf(milk), view.rows(rows, null).completed)
        val inline = view.rows(rows, phone.copy(inlineBought = true))
        assertEquals(rows, inline.main)
        assertTrue(inline.completed.isEmpty())
        assertEquals(1, inline.boughtCount)
        assertEquals("2 kg · Verda", view.caption(fruit))
    }

    @Test fun hidingPreservesProgressAndUndoAndNeverLosesQuantity() {
        val view = WatchDisplay(compact = true, notes = false, bought = BoughtView.HIDDEN)
        val visible = view.rows(rows, phone.copy(inlineBought = true))
        assertTrue(visible.hideCompleted)
        assertEquals(1, visible.boughtCount)
        assertEquals(listOf(milk), visible.completed)
        assertEquals(listOf(fruit, water), visible.main)
        assertEquals("2 kg", view.caption(fruit))
        assertEquals("", view.caption(milk))
        assertEquals(1, view.rows(listOf(milk), phone).boughtCount)
        assertTrue(view.rows(emptyList(), phone).main.isEmpty())
    }

    @Test fun sortingAndPlacementAreIndependentOfThePhoneAndDoNotModifyItsRows() {
        val view = WatchDisplay(alphabetical = true, bought = BoughtView.INLINE)
        assertEquals(listOf(water, milk, fruit), view.rows(rows, phone).main)
        val grouped = view.copy(bought = BoughtView.END).rows(rows, phone.copy(inlineBought = true))
        assertEquals(listOf(water, fruit), grouped.main)
        assertEquals(listOf(milk), grouped.completed)
        assertEquals(listOf(fruit, milk, water), rows)
    }
}
