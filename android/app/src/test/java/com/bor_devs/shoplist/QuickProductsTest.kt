package com.bor_devs.shoplist

import com.bor_devs.shoplist.domain.*
import com.bor_devs.shoplist.util.invitationCode
import com.bor_devs.shoplist.util.joinLink
import org.junit.Assert.*
import org.junit.Test

class QuickProductsTest {
    private val categories = linkedMapOf(
        "drinks" to Category("drinks", "🥛", listOf(
            LocalizedItem("Leche", "Llet", "Milk"), LocalizedItem("Café", "Cafè", "Coffee", "coffee"),
            LocalizedItem("Café molido", "Cafè molt", "Ground coffee"),
        )),
        "fruit" to Category("fruit", "🍏", listOf(LocalizedItem("Manzanas", "Pomes", "Apples"))),
        "other" to Category("other", "📦"),
    )
    private val catalog = QuickCatalog(categories, emptySet(), Lang.CA, emptyList())

    @Test fun undoRestoresPreviousQuantityButKeepsOtherShoppersEdits() {
        val old = ShopItem("a", "Llet", checked = true, quantity = "2 L", note = "sencera")
        val added = old.copy(checked = false, quantity = "4 L", note = "fresca")
        val change = PurchaseChange(old, added)
        assertEquals(old, change.revert(added))
        assertEquals(old.copy(note = "sense lactosa"), change.revert(added.copy(note = "sense lactosa")))
        assertNull(change.revert(added.copy(checked = true)))
        assertNull(change.revert(added.copy(id = "different")))
    }

    @Test fun undoWorksAfterReplacingTheLocalIdAndAfterRemovingAProduct() {
        val old = ShopItem("local_a", "Llet", quantity = "2 L")
        val remote = old.copy(id = "real_a", externalId = old.id)
        assertEquals(false, PurchaseChange(null, old).revert(remote)?.inList)
        val removed = old.copy(inList = false)
        assertEquals(remote, PurchaseChange(old, removed).revert(remote.copy(inList = false)))
        assertNull(PurchaseChange(old, removed).revert(remote))
    }

    @Test fun prefixSuffixFractionsAndNotes() {
        assertEquals(QuickDraft("Llet", "drinks", "2 L", "sencera"), catalog.resolve(" • 2L de llet # sencera  "))
        assertEquals(QuickDraft("Pomes", "fruit", "1,5 kg"), catalog.resolve("Pomes 1,5kg"))
        assertEquals(QuickDraft("Pomes", "fruit", "1/2 kg"), catalog.resolve("[ ] 1/2 kg of apples"))
        assertEquals(QuickDraft("arròs", "", "2"), parseProduct("2 x arròs"))
        assertEquals("oli", parseProduct("1 l d’oli").name)
        assertEquals("3", parseProduct("Pomes × 3").quantity)
        assertEquals("7 Up", parseProduct("7 Up").name)
        assertEquals("3 en 1", parseProduct("3 en 1").name)
        assertEquals("Llet sense lactosa", catalog.resolve("Llet sense lactosa").name)
        assertEquals("drinks", catalog.resolve("Llet sense lactosa").category)
        assertEquals("other", catalog.resolve("Paper").category)
    }

    @Test fun pasteMatchesAliasesAndSkipsExistingItemsAndRepeatedLines() {
        val active = listOf(ShopItem("one", "Milk"), ShopItem("two", "Manzanas", checked = true))
        val ready = QuickCatalog(categories, emptySet(), Lang.CA, active)
        val rows = ready.review("Llet\r\n\n LEChE \n2 pomes\nCAFÉ\ncoffee")
        assertEquals(5, rows.size)
        assertEquals("one", rows.first().activeId)
        assertNull(rows[2].activeId)
        assertEquals(listOf("Pomes", "Cafè"), rows.filter { !it.duplicate && it.activeId == null }.map { it.name })
        assertTrue(rows[1].duplicate && rows.last().duplicate)
        assertEquals(101, ready.review("X\n".repeat(300)).size)
        assertFalse(ready.starters.any { it.second.name == "Llet" })
    }

    @Test fun filteringAndRankingUseVisibleCatalogOnly() {
        assertEquals(listOf("caf", "Cafè", "Cafè molt"), catalog.suggestions("caf").map { it.name })
        assertEquals("2", catalog.suggestions("2 coff")[1].quantity)
        val filtered = QuickCatalog(categories - "fruit", setOf("source:global:coffee"), Lang.ES, emptyList())
        assertFalse(filtered.suggestions("caf").any { it.name == "Café" })
        assertEquals("other", filtered.resolve("Pomes").category)
    }

    @Test fun invitesAcceptFormattedCodesAndOnlyTheConfiguredServer() {
        val code = "ABC234DEFG"
        val base = "https://shop.example/haul/"
        assertEquals(code, invitationCode(" abc23-4deFg ", base))
        assertEquals(code, invitationCode(joinLink(base, code), base))
        assertEquals(code, invitationCode(base + "?code=" + code, base))
        assertNull(invitationCode("https://another.example/haul/?c=" + code, base))
        assertNull(invitationCode("https://shop.example/?c=" + code, base))
        assertNull(invitationCode("https://shop.example:444/haul/?c=" + code, base))
        assertNull(invitationCode("BAD!", base))
        assertNull(invitationCode(code + "x", base))
    }
}
