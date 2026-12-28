package com.bor_devs.shoplist

import com.bor_devs.shoplist.domain.*
import com.bor_devs.shoplist.wear.*
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class PhoneListsTest {
    private val saved = listOf(
        SavedList("a", "Personal", "🏠", "private-code", "record-id", false),
        SavedList("b", "Mercat", "🥦"),
        SavedList("c", "Compartida", "🧺", "public-token", "guest-record-id", false, "guest"),
        SavedList("d", null, recordId = "not-loaded", isLocal = false, role = "admin"),
    )
    private val apples = CachedItem("apple", "Pomes", true, "Verdes", "fruit", true, 0, 0, false,
        addedBy = "private-user", quantity = "2 kg")
    private val config = PhoneLists("a", saved, mapOf(
        "a" to listOf(apples.copy(name = "Stale")),
        "b" to listOf(apples, apples.copy(id = "hidden", inList = false)),
        "c" to emptyList(),
        "deleted" to listOf(apples.copy(name = "Discarded")),
    ), Lang.CA, SortOrder.ALPHA, true)
    private val rows = listOf(
        ShopItem("p", "Pera", category = "fruit"),
        ShopItem("w", "Aigua", category = "drinks", checked = true, quantity = "3 L", note = "Natural"),
        ShopItem("x", "Hidden", inList = false),
    )

    @Test fun activeRoomRowsAndOnlyConfiguredCachesAreMirrored() {
        val snap = config.snapshot("Casa", rows, false, "", Transport.LOCAL)
        assertTrue(snap.isValid())
        assertEquals(listOf("a", "b", "c", "d"), snap.lists.map { it.id })
        assertEquals(listOf("Casa", "Mercat", "Compartida", "La meva llista"), snap.lists.map { it.name })
        assertEquals("🥦", snap.lists[1].emoji)
        assertNull(snap.lists.first().cached)
        assertEquals(listOf("Aigua", "Pera"), snap.items.map { it.name })
        assertTrue(snap.items.first().checked)
        assertEquals("3 L", snap.items.first().quantity)
        assertEquals(listOf(WItem("apple", "Pomes", "fruit", true, "2 kg", "Verdes")), snap.rowsFor("b"))
        assertTrue(snap.rowsFor("c")!!.isEmpty())
        assertNull(snap.rowsFor("d"))
        assertEquals("ca", snap.directory?.language)
        assertTrue(snap.directory!!.inlineBought)
    }

    @Test fun changingAProductLeavesTheSavedListPayloadUnchanged() {
        val snap = config.snapshot(null, rows, false, "", Transport.LOCAL)
        val changed = config.snapshot(null, rows.map { it.copy(checked = !it.checked) }, false, "", Transport.LOCAL)
        assertNotEquals(snap.items, changed.items)
        assertEquals(snap.directory, changed.directory)
        val text = WearPaths.json.encodeToString(snap.directory)
        listOf("private-code", "record-id", "public-token", "private-user", "Discarded", "Stale").forEach {
            assertFalse(text.contains(it))
        }
    }

    @Test fun phoneLanguageAndProductOrderApplyToTheWatch() {
        val cfg = config.copy(language = Lang.ES, order = SortOrder.CATEGORY, inlineBought = false)
        val snap = cfg.snapshot(null, rows, false, "", Transport.LOCAL)
        assertEquals("Mi Lista", snap.listName)
        assertEquals("es", snap.directory?.language)
        assertFalse(snap.directory!!.inlineBought)
        assertEquals(listOf("Pera", "Aigua"), snap.items.map { it.name })
    }

    @Test fun roleAndPhonePermissionsSurviveListChangesAndColdStarts() {
        val other = config.copy(activeId = "c")
        for (mode in listOf("", "view", "unexpected")) {
            assertFalse(other.snapshot(null, rows, true, mode, Transport.POLLING).canCheck)
        }
        assertFalse(other.snapshot(null, rows, false, "", Transport.LOCAL).canCheck)
        for (mode in listOf("plan", "shop")) {
            assertTrue(other.snapshot(null, rows, true, mode, Transport.POLLING).canCheck)
        }
        assertTrue(config.snapshot(null, rows, false, "", Transport.LOCAL).canCheck)
        assertFalse(config.snapshot(null, rows, false, "", Transport.CONNECTING).waiting)
        assertTrue(config.snapshot(null, emptyList(), false, "", Transport.CONNECTING).waiting)
    }

    @Test fun localRowsNeverWaitForThePreviousListsServer() {
        val local = config.copy(activeId = "b")
        for (transport in Transport.entries) {
            val snap = local.snapshot(null, emptyList(), false, "", transport)
            assertTrue(snap.lists.first { it.id == "b" }.local)
            assertTrue(snap.canCheck)
            assertFalse(snap.serverUnavailable || snap.waiting)
        }
    }

    @Test fun phoneDisconnectionAndServerDisconnectionAreDifferent() {
        for (transport in listOf(Transport.OFFLINE, Transport.RETRYING, Transport.ERROR)) {
            val member = config.snapshot(null, rows, false, "", transport)
            assertTrue(member.serverUnavailable)
            assertTrue(member.canCheck)
            assertFalse(member.waiting)
            val guest = config.copy(activeId = "c").snapshot(null, rows, true, "shop", transport)
            assertTrue(guest.serverUnavailable)
            assertFalse(guest.canCheck)
            assertTrue(config.snapshot(null, emptyList(), false, "", transport).waiting)
        }
        assertFalse(config.snapshot(null, rows, false, "", Transport.LOCAL).serverUnavailable)
    }

    @Test fun removingInactiveListDoesNotLeaveItsContentsInTheDirectory() {
        val next = config.copy(lists = saved.filterNot { it.id == "b" })
        val snapshot = next.snapshot("Casa", rows, false, "", Transport.LOCAL)
        assertNull(snapshot.rowsFor("b"))
        assertFalse(snapshot.lists.any { it.id == "b" })
    }
}
