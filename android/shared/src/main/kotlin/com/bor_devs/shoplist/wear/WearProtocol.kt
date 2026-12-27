package com.bor_devs.shoplist.wear

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Both APKs compile these Data Layer keys. Old snapshots lack a list id. */
object WearPaths {
    const val PHONE = "haul_phone_lists"
    const val LIST = "/haul/list"
    const val TOGGLE = "/haul/toggle" // v1.13
    const val CHECK = "/haul/check"
    const val REQUEST = "/haul/request"
    const val SELECT = "/haul/select"
    const val VISIBLE = "/haul/visible"
    const val KEY_DIRECTORY = "directory"
    const val KEY_DIRECTORY_ASSET = "directoryAsset"
    const val KEY_ITEMS_ASSET = "itemsAsset"
    const val KEY_WAITING = "waiting"
    const val KEY_SERVER_UNAVAILABLE = "serverUnavailable"
    const val KEY_LIST_NAME = "listName"
    const val KEY_LIST_ID = "listId"
    const val KEY_CAN_CHECK = "canCheck"
    const val KEY_TS = "ts"
    const val KEY_ITEMS = "items"
    val json = Json { ignoreUnknownKeys = true }
}

@Serializable
data class WItem(
    val id: String,
    val name: String,
    val category: String = "other",
    val checked: Boolean = false,
    val quantity: String = "",
    val note: String = "",
)

/** Sending an absolute value makes a repeated delivery harmless. */
@Serializable
data class WatchCheck(val listId: String, val itemId: String, val checked: Boolean) {
    fun encode(): ByteArray = WearPaths.json.encodeToString(serializer(), this).toByteArray()

    companion object {
        fun decode(bytes: ByteArray): WatchCheck? = runCatching {
            WearPaths.json.decodeFromString(serializer(), bytes.toString(Charsets.UTF_8))
                .takeIf { it.listId.isNotBlank() && it.itemId.isNotBlank() }
        }.getOrNull()
    }
}

/** One shared selection. A delayed request cannot switch away from a newer phone list. */
@Serializable
data class WatchSelect(val fromId: String, val toId: String) {
    fun encode(): ByteArray = WearPaths.json.encodeToString(serializer(), this).toByteArray()

    companion object {
        fun decode(bytes: ByteArray): WatchSelect? = runCatching {
            WearPaths.json.decodeFromString(serializer(), bytes.toString(Charsets.UTF_8))
                .takeIf { it.fromId.isNotBlank() && it.toId.isNotBlank() && it.fromId != it.toId }
        }.getOrNull()
    }
}

/**
 * Active rows use the original /haul/list field. For other lists a null cache
 * means "never opened here", while an empty array really is an empty list.
 * No server URL, invite link, principal, credential or account data crosses the link.
 */
@Serializable
data class WatchList(
    val id: String,
    val name: String,
    val emoji: String = "🛒",
    val local: Boolean = false,
    val cached: List<WItem>? = null,
)

@Serializable
data class WearDirectory(
    val lists: List<WatchList>,
    val language: String,
    val inlineBought: Boolean = false,
)

data class WearSnapshot(
    val listName: String, val items: List<WItem>, val listId: String,
    val timestamp: Long, val source: String?, val canCheck: Boolean,
    val directory: WearDirectory? = null,
    val waiting: Boolean = false,
    val serverUnavailable: Boolean = false,
) {
    val lists get() = directory?.lists.orEmpty()
    fun rowsFor(id: String): List<WItem>? = if (id == listId) items else lists.find { it.id == id }?.cached

    fun isValid(): Boolean {
        fun validRows(rows: List<WItem>) = rows.none { it.id.isBlank() || it.name.isBlank() } &&
            rows.distinctBy { it.id }.size == rows.size
        if (!validRows(items)) return false
        if (directory == null) return true // v1.13 or v1.14 phone
        return lists.any { it.id == listId } && lists.distinctBy { it.id }.size == lists.size &&
            lists.all { it.id.isNotBlank() && it.name.isNotBlank() && (it.cached == null ||
                (it.id != listId && validRows(it.cached))) }
    }
}
