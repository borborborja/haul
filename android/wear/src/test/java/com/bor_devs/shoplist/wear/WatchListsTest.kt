package com.bor_devs.shoplist.wear

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class WatchListsTest {
    private val milk = WItem("milk", "Llet", quantity = "2 l")
    private val bread = WItem("bread", "Pa")
    private val lists = listOf(
        WatchList("a", "Casa"),
        WatchList("b", "Mercat", cached = listOf(bread)),
        WatchList("c", "Feina", cached = emptyList()),
        WatchList("d", "Escola"),
    )
    private val directory = WearDirectory(lists, "ca")
    private val snap = WearSnapshot("Casa", listOf(milk), "a", 9, "device", true, directory)
    private val ready = WatchState(snap, Link.READY)

    @Test fun neverLoadedIsDifferentFromEmptyAndOnlyActiveRowsAreEditable() {
        assertEquals(listOf(milk), snap.rowsFor("a"))
        assertEquals(listOf(bread), snap.rowsFor("b"))
        assertEquals(emptyList<WItem>(), snap.rowsFor("c"))
        assertNull(snap.rowsFor("d"))
        assertNull(snap.rowsFor("deleted"))
        assertFalse(ready.canSend(bread))
        assertTrue(ready.canSend(milk))
        assertFalse(ready.copy(link = Link.OFFLINE).canSend(milk))
    }

    @Test fun selectionRequiresARealDestinationAndAnIdleConnectedWatch() {
        assertNull(ready.selection("a"))
        assertNull(ready.selection("gone"))
        assertNull(ready.copy(link = Link.OFFLINE).selection("b"))
        assertNull(ready.copy(sending = mapOf("milk" to PendingCheck(true))).selection("b"))
        assertEquals(WatchSelect("a", "b"), ready.selection("b"))
        assertEquals(WatchSelect("a", "d"), ready.selection("d"))
        assertEquals(WatchSelect("a", "c"), ready.copy(snapshot = snap.copy(canCheck = false)).selection("c"))
        assertNull(ready.copy(snapshot = snap.copy(directory = null)).selection("b"))
    }

    @Test fun unrelatedUpdatesKeepASelectionPendingUntilPhoneChangesOrDeletesTheList() {
        val pending = PendingSelection(WatchSelect("a", "b"))
        val state = ready.copy(selecting = pending)
        assertFalse(state.canSend(milk))
        assertNull(state.selection("c"))
        assertSame(pending, state.receive(snap.copy(timestamp = 10), true).selecting)
        assertNull(state.receive(snap.copy(timestamp = 11, listId = "b"), true).selecting)
        assertNull(state.receive(snap.copy(source = "another"), true).selecting)
        val removed = snap.copy(directory = directory.copy(lists = lists.filterNot { it.id == "b" }))
        assertNull(state.receive(removed, true).selecting)
        assertSame(state, state.receive(removed.copy(timestamp = 5), true))
    }

    @Test fun staleTimeoutCannotFailANewerRequestOrAnAlreadyConfirmedSwitch() {
        try {
            WearRepo.receive(snap, true)
            val state = WearRepo.state.value
            val first = WearRepo.selecting(state, "b")!!
            assertNull(WearRepo.selecting(state, "b"))
            WearRepo.connection(Link.OFFLINE)
            WearRepo.receive(snap.copy(timestamp = 10), true)
            val next = WearRepo.selecting(WearRepo.state.value, "b")!!
            WearRepo.fail(first)
            assertSame(next, WearRepo.state.value.selecting)
            val switched = snap.copy(timestamp = 11, listId = "b", items = listOf(bread))
            WearRepo.receive(switched, true)
            WearRepo.fail(next)
            assertEquals(Link.READY, WearRepo.state.value.link)
            assertEquals("b", WearRepo.state.value.snapshot?.listId)
            assertTrue(WearRepo.state.value.canSend(bread))
        } finally {
            WearRepo.clear(snap.source)
            WearRepo.connection(Link.CHECKING)
        }
    }

    @Test fun invalidDirectoriesAndIncompleteRowsAreRejectedTogether() {
        fun parse(dir: WearDirectory) = WearTransfer.parse("Casa", "[]", "a", 10, "phone", true,
            WearPaths.json.encodeToString(dir))
        assertEquals(directory, parse(directory)?.directory)
        assertNull(parse(directory.copy(lists = lists.drop(1))))
        assertNull(parse(directory.copy(lists = lists + lists.first())))
        assertNull(parse(directory.copy(lists = lists + WatchList("e", "Bad", cached = listOf(bread, bread)))))
        assertNull(parse(directory.copy(lists = listOf(WatchList("a", "Bad", cached = listOf(bread))))))
        assertNull(WearTransfer.parse("Casa", "[]", "a", 10, "phone", true, "{"))
        assertTrue(WearTransfer.parse("Casa", "[]", "", 0, "legacy", true)!!.lists.isEmpty())
    }

    @Test fun switchingUsesExplicitListIdsAndRejectsBadPayloads() {
        val command = WatchSelect("a", "b")
        assertEquals(command, WatchSelect.decode(command.encode()))
        assertNull(WatchSelect.decode(WatchSelect("", "b").encode()))
        assertNull(WatchSelect.decode(WatchSelect("a", "a").encode()))
        assertNull(WatchSelect.decode(WatchSelect("a", " ").encode()))
        assertNull(WatchSelect.decode(WatchCheck("a", "b", true).encode()))
        assertNull(WatchSelect.decode("bad".toByteArray()))
    }

    @Test fun bigMultilingualListsSurviveTheCompressedTransfer() {
        val rows = List(750) { WItem("id$it", "Tomàquets 🍅 $it", quantity = "250 g", note = "低糖 · sense sal") }
        val text = WearPaths.json.encodeToString(rows)
        assertTrue(text.toByteArray().size > WearTransfer.ROW_BYTES)
        val packed = WearTransfer.compress(text.toByteArray())
        assertArrayEquals(packed, WearTransfer.compress(text.toByteArray()))
        assertTrue(packed.size < text.toByteArray().size)
        val decoded = WearTransfer.decompress(packed.inputStream())
        assertEquals(rows, WearTransfer.parse("Llista", decoded, "a", 5, "phone", true)?.items)
    }
}
