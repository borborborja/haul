package com.bor_devs.shoplist.data.sync

import com.bor_devs.shoplist.data.local.ItemEntity
import com.bor_devs.shoplist.data.remote.ItemRecord

/** The same field names are used on disk, in PATCH requests and for acknowledgements. */
private fun ItemEntity.fields(): Map<String, Any> = mapOf(
    "name" to name, "category" to category, "checked" to checked, "note" to note, "in_list" to inList,
    "quantity" to quantity, "catalog_source_id" to sourceId, "catalog_source_kind" to sourceKind,
    "catalog_source_category" to sourceCategory,
)

private fun ItemEntity.pendingKeys(): Set<String> = when {
    pendingFields.isNotBlank() -> pendingFields.split(',').toSet()
    dirty -> fields().keys // v5 dirty items predate per-field tracking
    else -> emptySet()
}

internal fun ItemEntity.pendingPatch(): Map<String, Any> {
    val keys = pendingKeys()
    return fields().filterKeys { it in keys }
}

/** Update the mask in the SAME transaction as the optimistic edit. */
internal fun ItemEntity.edit(change: ItemEntity.() -> ItemEntity): ItemEntity {
    val next = change()
    val old = fields()
    val keys = pendingKeys() + next.fields().filter { (key, value) -> old[key] != value }.keys
    return next.copy(dirty = !id.startsWith("local_") && keys.isNotEmpty(), pendingFields = keys.joinToString(","))
}

private fun ItemRecord.asEntity(previous: ItemEntity?, now: Long) = ItemEntity(
    id = id, name = name, checked = checked, note = note, category = category.ifBlank { "other" },
    inList = inList, serverUpdated = SyncMeta.parsePbDate(updated),
    updatedAt = if (previous != null && previous.checked == checked && previous.inList == inList) previous.updatedAt else now,
    dirty = false, addedBy = addedBy, checkedBy = checkedBy,
    quantity = quantity ?: previous?.quantity.orEmpty(), sourceId = sourceId ?: previous?.sourceId.orEmpty(),
    sourceKind = sourceKind ?: previous?.sourceKind.orEmpty(), sourceCategory = sourceCategory ?: previous?.sourceCategory.orEmpty(),
    externalId = externalId.ifBlank { previous?.externalId.orEmpty() },
)

private fun ItemEntity.withIntent(local: ItemEntity, keys: Set<String>): ItemEntity {
    if (keys.isEmpty()) return copy(dirty = false, pendingFields = "")
    return copy(
        name = if ("name" in keys) local.name else name,
        category = if ("category" in keys) local.category else category,
        checked = if ("checked" in keys) local.checked else checked,
        note = if ("note" in keys) local.note else note,
        inList = if ("in_list" in keys) local.inList else inList,
        quantity = if ("quantity" in keys) local.quantity else quantity,
        sourceId = if ("catalog_source_id" in keys) local.sourceId else sourceId,
        sourceKind = if ("catalog_source_kind" in keys) local.sourceKind else sourceKind,
        sourceCategory = if ("catalog_source_category" in keys) local.sourceCategory else sourceCategory,
        updatedAt = if ("checked" in keys || "in_list" in keys) local.updatedAt else updatedAt,
        dirty = true, pendingFields = keys.joinToString(","),
    )
}

internal fun ItemEntity.matches(record: ItemRecord): Boolean =
    (record.quantity != null || quantity.isBlank()) && fields() == record.asEntity(this, updatedAt).fields()

/** Reconcile missed responses after a restart without replaying remote edits as local ones. */
internal fun reconcileCreatedItem(local: ItemEntity, record: ItemRecord): ItemEntity {
    val remote = record.asEntity(local, local.updatedAt).copy(externalId = local.id)
    val received = remote.fields()
    val intended = if (local.externalId == local.id) local.pendingPatch() else local.fields()
    val pending = intended.filter { (key, value) -> received[key] != value }.keys.toMutableSet()
    if (record.quantity == null && local.quantity.isNotBlank()) pending.add("quantity")
    return remote.withIntent(local, pending)
}

/** A response can only acknowledge the exact values that were sent. */
internal fun ItemEntity.acknowledge(sent: Map<String, Any?>, record: ItemRecord, now: Long): ItemEntity {
    val remote = record.asEntity(this, now)
    val received = remote.fields()
    val pending = pendingPatch().filter { (key, value) ->
        sent[key] != value || received[key] != value || key == "quantity" && record.quantity == null && quantity.isNotEmpty()
    }.keys
    val latest = if (remote.serverUpdated < serverUpdated) this else remote
    return latest.withIntent(this, pending)
}

internal fun mergeItemRecord(record: ItemRecord, local: ItemEntity?, writing: Boolean, now: Long): ItemEntity {
    val remote = record.asEntity(local, now)
    if (local == null) return remote
    if (remote.serverUpdated < local.serverUpdated) return local
    if (local.pendingFields.isEmpty() && (local.dirty || writing)) return local
    val pending = local.pendingKeys().toMutableSet()
    if (record.quantity == null && local.quantity.isNotBlank()) pending.add("quantity")
    return remote.withIntent(local, pending)
}

internal fun reconcileItemSnapshot(
    local: List<ItemEntity>,
    records: List<ItemRecord>,
    deletedIds: Set<String>,
    hasPendingWrite: (String) -> Boolean,
    nowMillis: Long,
    full: Boolean = true,
    snapshotIds: Set<String>? = null,
): List<ItemEntity> {
    val byId = local.associateBy { it.id }
    val seen = HashSet<String>()
    val merged = records.mapNotNull { record ->
        if (record.id in deletedIds || record.externalId in deletedIds || !seen.add(record.id)) return@mapNotNull null
        val temp = byId[record.externalId]?.takeIf { it.id.startsWith("local_") }
        val existing = byId[record.id]
        if (temp != null) seen.add(temp.id)
        if (temp != null && existing == null) reconcileCreatedItem(temp, record)
        else mergeItemRecord(record, existing, hasPendingWrite(record.id), nowMillis)
    }
    // A delta omits unchanged items. A snapshot can race an SSE create or a
    // local acknowledgement that replaced its optimistic id during the read.
    val retained = local.filter {
        it.id !in deletedIds && it.id !in seen && (!full || it.id.startsWith("local_") ||
            snapshotIds != null && it.id !in snapshotIds)
    }
    return retained + merged
}

/** Use the same id on every create retry, including after process death. */
internal fun stableItemId(externalId: String): String? {
    if (!externalId.startsWith("local_")) return null
    val hex = externalId.removePrefix("local_").replace("-", "").lowercase()
    return hex.takeIf { it.length == 32 && it.all { c -> c in "0123456789abcdef" } }?.take(15)
}

internal fun canSyncQuantity(quantity: String, supported: Boolean): Boolean = quantity.isBlank() || supported
