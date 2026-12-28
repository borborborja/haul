package com.bor_devs.shoplist.data.sync

import com.bor_devs.shoplist.data.local.CatalogMutationEntity
import com.bor_devs.shoplist.data.local.DisabledProductEntity
import com.bor_devs.shoplist.data.local.ItemEntity
import com.bor_devs.shoplist.data.prefs.CachedListExtras
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

internal data class LocalListCopy(
    val purchases: List<ItemEntity>,
    val extras: CachedListExtras,
    val mutations: List<CatalogMutationEntity>,
)

/**
 * Seed a fresh list from what is on the device, including history, hidden
 * suggestions and previously acknowledged custom products. Replaying the old
 * queue would omit acknowledged rows and could target a previous membership.
 */
internal fun localListCopy(
    purchases: List<ItemEntity>,
    extras: CachedListExtras,
    origin: String,
    listId: String,
    disconnecting: Boolean,
    previousGlobalNames: Map<String, String>? = null,
): LocalListCopy {
    val mutations = mutableListOf<CatalogMutationEntity>()
    val sources = mutableMapOf<String, String>()
    fun create(collection: String, data: JsonObject): String {
        val id = UUID.randomUUID().toString().replace("-", "").take(15)
        mutations.add(CatalogMutationEntity(origin, listId, id, collection, data.toString()))
        return id
    }

    val categories = extras.categories.map { category ->
        category.copy(sourceId = create("list_categories", buildJsonObject {
            put("key", category.key)
            put("icon", category.icon)
            put("name", category.displayName.ifBlank { category.key })
        }))
    }
    val products = extras.items.map { item ->
        val id = create("list_items", buildJsonObject {
            put("category_key", item.categoryKey)
            put("name", item.name)
        })
        if (item.sourceId.isNotBlank()) sources[item.sourceId] = id
        item.copy(sourceId = id)
    }
    // Global ids only have meaning on the host that assigned them. A
    // canonical name also works with the built-in catalog in local mode.
    val disabled = extras.disabledProducts.mapNotNull { row ->
        when {
            row.name.startsWith("source:custom:") ->
                sources[row.name.removePrefix("source:custom:")]?.let { "source:custom:$it" }
            previousGlobalNames != null && row.name.startsWith("source:global:") &&
                !row.name.startsWith("source:global:builtin_") ->
                previousGlobalNames[row.name.removePrefix("source:global:")]?.takeIf { it.isNotBlank() }
            else -> row.name
        }
    }.distinct().map { name ->
        create("list_disabled_products", buildJsonObject { put("name", name) })
        DisabledProductEntity(name)
    }
    extras.disabledCategories.forEach { key ->
        create("list_disabled_categories", buildJsonObject { put("key", key) })
    }
    val rows = purchases.map { row ->
        val id = if (!disconnecting && row.id.startsWith("local_")) row.id else "local_" + UUID.randomUUID()
        val source = when {
            row.sourceKind == "custom" -> sources[row.sourceId].orEmpty()
            previousGlobalNames != null && !row.sourceId.startsWith("builtin_") -> ""
            else -> row.sourceId
        }
        row.copy(
            id = id, externalId = id, dirty = false, pendingFields = "", serverUpdated = 0,
            sourceId = source,
            sourceKind = if (source.isBlank()) "" else row.sourceKind,
            sourceCategory = if (source.isBlank()) "" else row.sourceCategory,
        )
    }
    return LocalListCopy(rows, extras.copy(categories = categories, items = products, disabledProducts = disabled), mutations)
}
