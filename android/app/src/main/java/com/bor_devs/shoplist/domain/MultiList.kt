package com.bor_devs.shoplist.domain

import kotlinx.serialization.Serializable

/**
 * v2 multi-list ("Les meves llistes"). Each saved list is local-only until it
 * gains a sync [code]/[recordId]. The shared server catalog stays global; custom
 * categories/products and disabled entries are cached per list. The active list's items live
 * in the Room `items` table; switching swaps them through the DataStore cache.
 */
@Serializable
data class SavedList(
    val id: String,
    val name: String? = null,
    val emoji: String = "🛒", // 🛒
    val code: String? = null,
    val recordId: String? = null,
    val isLocal: Boolean = recordId.isNullOrBlank() && code.isNullOrBlank(),
    /** "owner" | "admin" (full member) | "guest" (opened a share link, mode-limited). */
    val role: String = "owner",
    /** Legacy opt-out. A true value alone is never permission to upload a local list. */
    val autoSync: Boolean = true,
    val pendingName: Boolean = false,
    val pendingEmoji: Boolean = false,
) {
    // A code without a record id is a legacy connection to restore. A record
    // without a code is normal for members. Neither implies ownership.
    val deviceOnly: Boolean
        get() = role != "guest" && (isLocal || !autoSync || recordId.isNullOrBlank() && code.isNullOrBlank())
}

/** Snapshot of a non-active list's item, persisted in DataStore. */
@Serializable
data class CachedItem(
    val id: String,
    val name: String,
    val checked: Boolean,
    val note: String,
    val category: String,
    val inList: Boolean,
    val serverUpdated: Long,
    val updatedAt: Long,
    val dirty: Boolean,
    val addedBy: String = "",
    val checkedBy: String = "",
    val quantity: String = "",
    val sourceId: String = "",
    val sourceKind: String = "",
    val sourceCategory: String = "",
    val pendingFields: String = "",
    val externalId: String = "",
)
