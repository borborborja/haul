package com.bor_devs.shoplist

import com.bor_devs.shoplist.data.local.*
import com.bor_devs.shoplist.data.prefs.CachedListExtras
import com.bor_devs.shoplist.data.sync.localListCopy
import org.junit.Assert.*
import org.junit.Test

class LocalListCopyTest {
    private val extras = CachedListExtras(
        categories = listOf(CustomCategoryEntity("bakery", "🥖", "Fleca", "previousCategory")),
        items = listOf(CustomItemEntity(1, "bakery", "Pa de pagès", "previousBread")),
        disabledProducts = listOf(DisabledProductEntity("source:custom:previousBread"), DisabledProductEntity("salt")),
        disabledCategories = setOf("drinks"),
    )
    private val bread = ItemEntity("previous", "Pa de pagès", true, "Tallat", "bakery",
        true, 800, 900, true, "Nom", "Nom", "1 kg",
        "previousBread", "custom", "bakery", "checked", "local_previous")
    private val history = bread.copy(id = "local_milk", name = "Llet", checked = false, inList = false,
        sourceKind = "global", sourceId = "milk", quantity = "2 L")
    private val rows = listOf(bread, history)

    @Test fun promotionPreservesShoppingHistoryAndRebuildsCatalogReferencesAndHiddenEntries() {
        val copy = localListCopy(rows, extras, "https://new.example.test", "a", disconnecting = false)
        val newId = copy.extras.items.single().sourceId
        assertNotEquals("previousBread", newId)
        assertEquals(15, newId.length)
        assertEquals("source:custom:$newId", copy.extras.disabledProducts.first().name)
        assertEquals("salt", copy.extras.disabledProducts.last().name)
        assertEquals(extras.disabledCategories, copy.extras.disabledCategories)
        assertEquals("Fleca", copy.extras.categories.single().displayName)
        assertEquals(5, copy.mutations.map { it.entityId }.distinct().size)
        assertEquals(2, copy.mutations.count { it.collection == "list_disabled_products" })
        assertEquals(newId, copy.mutations.single { it.collection == "list_items" }.entityId)
        assertTrue(copy.mutations.all {
            it.localListId == "a" && it.origin == "https://new.example.test" && it.remoteId.isEmpty() &&
                it.remoteListId.isEmpty() && it.principalId.isEmpty() && !it.payload.contains("previous")
        })
        val fresh = copy.purchases.first()
        assertTrue(fresh.id.startsWith("local_"))
        assertEquals(bread.copy(id = fresh.id, externalId = fresh.id, sourceId = newId, serverUpdated = 0,
            dirty = false, pendingFields = ""), fresh)
        assertEquals(history.copy(serverUpdated = 0, pendingFields = "", dirty = false, externalId = history.id),
            copy.purchases.last())
    }

    @Test fun detachedRowsNeverReuseIdentifiersFromTheOriginalServerOrItsUnsentQueue() {
        val copy = localListCopy(rows, extras, "server", "a", disconnecting = true)
        val originalIds = rows.flatMap { listOf(it.id, it.externalId) }
        assertEquals(rows.size, copy.purchases.map { it.id }.distinct().size)
        assertTrue(copy.purchases.all { it.id == it.externalId && it.id.startsWith("local_") && it.id !in originalIds })
        val next = localListCopy(copy.purchases, copy.extras, "server", "a", disconnecting = false)
        assertEquals(copy.purchases.map { it.id }, next.purchases.map { it.id })
        assertEquals(next.extras.items.single().sourceId, next.purchases.first().sourceId)
        assertEquals("milk", next.purchases.last().sourceId)
    }

    @Test fun changingHostsRemapsHiddenCustomProductsAndKeepsGlobalVisibilityByName() {
        val catalog = extras.copy(disabledProducts = extras.disabledProducts + listOf(
            DisabledProductEntity("source:global:milk"),
            DisabledProductEntity("source:global:builtin_coffee"),
            DisabledProductEntity("source:global:old_salt_id"),
        ))
        val copy = localListCopy(rows, catalog, "", "a", disconnecting = true,
            previousGlobalNames = mapOf("milk" to "milk powder", "old_salt_id" to "salt"))
        val product = copy.extras.items.single()
        assertEquals(product.sourceId, copy.purchases.first().sourceId)
        assertEquals(listOf("source:custom:${product.sourceId}", "salt", "milk powder", "source:global:builtin_coffee"),
            copy.extras.disabledProducts.map { it.name })
        assertTrue(copy.purchases.last().sourceId.isEmpty())
        assertTrue(copy.purchases.last().sourceKind.isEmpty())
        assertTrue(copy.purchases.last().sourceCategory.isEmpty())
        assertTrue(copy.mutations.all { it.origin.isBlank() && !it.payload.contains("previous") })
        assertEquals(4, copy.mutations.count { it.collection == "list_disabled_products" })
    }
}
