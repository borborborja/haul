package com.bor_devs.shoplist.wear

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Both APKs compile these Data Layer keys. Old snapshots lack a list id. */
object WearPaths {
    const val LIST = "/haul/list"
    const val TOGGLE = "/haul/toggle" // v1.13
    const val CHECK = "/haul/check"
    const val REQUEST = "/haul/request"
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
