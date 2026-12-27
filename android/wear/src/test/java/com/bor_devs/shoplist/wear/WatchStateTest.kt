package com.bor_devs.shoplist.wear

import org.junit.Assert.*
import org.junit.Test

class WatchStateTest {
    private fun apply(name: String, rows: String, id: String, ts: Long, source: String?, canCheck: Boolean, live: Boolean) {
        WearTransfer.parse(name, rows, id, ts, source, canCheck)?.let { WearRepo.receive(it, live) }
    }

    private val item = WItem("item", "Pomes", quantity = "2 kg", note = "Verdes")
    private val list = WearSnapshot("Casa", listOf(item), "list", 10, "phone", true)
    private val ready = WatchState(list, Link.READY)
    private val pending = ready.copy(sending = mapOf(item.id to PendingCheck(true)))

    @Test fun onlyConfirmedChangesRemoveThePendingIndicator() {
        assertTrue(ready.canSend(item))
        assertFalse(pending.canSend(item))
        val unchanged = pending.receive(list.copy(timestamp = 11), live = true)
        assertEquals(pending.sending, unchanged.sending)
        val bought = item.copy(checked = true)
        val updated = list.copy(timestamp = 12, items = listOf(bought))
        val confirmed = unchanged.receive(updated, live = true)
        assertTrue(confirmed.sending.isEmpty())
        assertFalse(confirmed.canSend(item))
        assertTrue(confirmed.canSend(bought))
        assertSame(confirmed, confirmed.receive(list, live = false))
        assertSame(confirmed, confirmed.receive(list, live = true))
    }

    @Test fun switchingPhoneListOrRemovingAnItemClearsPendingChecks() {
        assertTrue(pending.receive(list.copy(listId = "new"), live = true).sending.isEmpty())
        assertTrue(pending.receive(list.copy(source = "another"), live = true).sending.isEmpty())
        assertTrue(pending.receive(list.copy(items = emptyList()), live = true).sending.isEmpty())
        assertSame(pending, pending.receive(list.copy(source = "another"), live = false))
    }

    @Test fun cachedOfflineAndReadonlyListsCannotBeChecked() {
        val cached = WatchState().receive(list, live = false)
        assertEquals(list, cached.snapshot)
        assertFalse(cached.canSend(item))
        assertTrue(cached.receive(list, live = true).canSend(item))
        assertFalse(ready.copy(link = Link.OFFLINE).canSend(item))
        assertFalse(ready.copy(link = Link.FAILED).canSend(item))
        assertFalse(ready.copy(snapshot = list.copy(canCheck = false)).canSend(item))
    }

    @Test fun oldPhonesSupportBuyingOnly() {
        val old = WearPaths.json.decodeFromString<List<WItem>>("""[{"id":"a","name":"Pa","extra":5},{"id":"b","name":"Ous","checked":true}]""")
        val state = ready.copy(snapshot = list.copy(items = old, listId = ""))
        assertTrue(state.canSend(old.first()))
        assertFalse(state.canSend(old.last()))
        assertEquals("", old.first().note)
    }

    @Test fun commandsContainTheListItemAndExactDesiredState() {
        for (value in listOf(true, false)) {
            val check = WatchCheck("list", "item", value)
            assertEquals(check, WatchCheck.decode(check.encode()))
        }
        assertNull(WatchCheck.decode("not a command".toByteArray()))
        assertNull(WatchCheck.decode("""{"listId":"list","itemId":"item"}""".toByteArray()))
        assertNull(WatchCheck.decode(WatchCheck(" ", "item", true).encode()))
        assertNull(WatchCheck.decode(WatchCheck("list", "", true).encode()))
    }

    @Test fun previousTimeoutCannotCancelANewerTapOrCorruptTheLastGoodSnapshot() {
        val source = "phone"
        val json = """[{"id":"item","name":"Pomes"}]"""
        try {
            apply("Casa", json, "list", 1, source, true, true)
            val state = WearRepo.state.value
            val row = state.snapshot!!.items.single()
            val first = WearRepo.sending(state, row)!!
            assertNull(WearRepo.sending(state, row))
            apply("Casa", "[]", "list", 2, source, true, true)
            apply("Casa", json, "list", 3, source, true, true)
            val second = WearRepo.sending(WearRepo.state.value, row)!!
            WearRepo.fail(row.id, first)
            assertEquals(Link.READY, WearRepo.state.value.link)
            assertSame(second, WearRepo.state.value.sending[row.id])
            for (bad in listOf("[", """[{"id":"x","name":"A"},{"id":"x","name":"B"}]""", """[{"id":"","name":"B"}]""")) {
                apply("Casa", bad, "list", 4, source, true, true)
                assertEquals(3L, WearRepo.state.value.snapshot!!.timestamp)
            }
            WearRepo.fail(row.id, second)
            assertEquals(Link.FAILED, WearRepo.state.value.link)
            assertTrue(WearRepo.state.value.sending.isEmpty())
        } finally {
            WearRepo.clear(source)
            WearRepo.connection(Link.CHECKING)
        }
    }
}
