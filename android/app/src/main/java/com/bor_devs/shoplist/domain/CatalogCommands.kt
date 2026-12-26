package com.bor_devs.shoplist.domain

data class QuickDraft(
    val name: String,
    val category: String,
    val quantity: String = "",
    val note: String = "",
    val activeId: String? = null,
    val duplicate: Boolean = false,
)

/** A successful command is durably saved; remote confirmation may still be pending. */
enum class CommandStatus { SAVED_LOCAL, PENDING_SYNC, SYNCED, DUPLICATE, VALIDATION_ERROR, FAILED }

data class ProductCommandResult(
    val status: CommandStatus,
    val itemId: String? = null,
    val categoryKey: String? = null,
    val error: String? = null,
    val itemIds: List<String> = itemId?.let { listOf(it) }.orEmpty(),
    val undo: List<PurchaseChange> = emptyList(),
) {
    val success: Boolean get() = status == CommandStatus.SAVED_LOCAL || status == CommandStatus.PENDING_SYNC || status == CommandStatus.SYNCED
}

/** Reverse only the fields changed by this command. A later check-off or
 * removal by another shopper takes priority over an old undo button. */
data class PurchaseChange(val before: ShopItem?, val after: ShopItem) {
    fun revert(current: ShopItem): ShopItem? {
        if (current.id != after.id && current.externalId != after.id) return null
        if (current.checked != after.checked || current.inList != after.inList) return null
        if (before == null) return current.copy(inList = false)
        val restoreCategory = current.category == after.category && before.category != after.category
        return current.copy(
            inList = before.inList,
            checked = before.checked,
            quantity = if (current.quantity == after.quantity) before.quantity else current.quantity,
            note = if (current.note == after.note) before.note else current.note,
            category = if (restoreCategory) before.category else current.category,
            sourceId = if (restoreCategory) before.sourceId else current.sourceId,
            sourceKind = if (restoreCategory) before.sourceKind else current.sourceKind,
            sourceCategory = if (restoreCategory) before.sourceCategory else current.sourceCategory,
        )
    }
}

data class CategoryCommandResult(val status: CommandStatus, val key: String? = null, val error: String? = null) {
    val success: Boolean get() = status == CommandStatus.SAVED_LOCAL || status == CommandStatus.PENDING_SYNC || status == CommandStatus.SYNCED
}

internal fun validateProduct(name: String, category: String, quantity: String, note: String): String? = when {
    name.isBlank() -> "NAME_REQUIRED"
    name.codePointCount(0, name.length) > 200 -> "NAME_TOO_LONG"
    category.isBlank() -> "CATEGORY_REQUIRED"
    quantity.codePointCount(0, quantity.length) > 80 -> "QUANTITY_TOO_LONG"
    note.codePointCount(0, note.length) > 1000 -> "NOTE_TOO_LONG"
    else -> null
}

/** Identity keys distinguish a hidden global suggestion from its per-list variant. */
fun catalogVisibilityKey(item: LocalizedItem): String =
    if (item.sourceId.isNotBlank()) "source:${item.sourceKind}:${item.sourceId}"
    else item.en.ifBlank { item.es.ifBlank { item.ca } }.trim().lowercase()

/** Shared search/duplicate normalization; punctuation remains meaningful. */
fun normalizeProductName(name: String): String = java.text.Normalizer.normalize(name.trim(), java.text.Normalizer.Form.NFD)
    .replace("\\p{M}".toRegex(), "").lowercase().replace("\\s+".toRegex(), " ")
