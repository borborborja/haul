package com.bor_devs.shoplist.wear

import android.content.Context
import com.bor_devs.shoplist.domain.ShopItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.encodeToString
import javax.inject.Inject
import javax.inject.Singleton

private data class Snapshot(val id: String, val name: String, val canCheck: Boolean, val items: List<WItem>)

/** Only fields displayed on the watch participate in change detection. */
@Singleton
class WearBridge @Inject constructor(@ApplicationContext private val context: Context) {
    @Volatile private var sent: Snapshot? = null
    private var timestamp = 0L

    @Synchronized
    fun pushSnapshot(listId: String, listName: String?, items: List<ShopItem>, canCheck: Boolean, force: Boolean = false) {
        val snapshot = Snapshot(listId, listName ?: "Haul", canCheck, items.filter { it.inList }.map {
            WItem(it.id, it.name, it.category, it.checked, it.quantity, it.note.take(80))
        })
        if (!force && snapshot == sent) return
        sent = snapshot
        runCatching {
            timestamp = maxOf(timestamp + 1, System.currentTimeMillis())
            val req = PutDataMapRequest.create(WearPaths.LIST).apply {
                dataMap.putString(WearPaths.KEY_LIST_ID, snapshot.id)
                dataMap.putString(WearPaths.KEY_LIST_NAME, snapshot.name)
                dataMap.putBoolean(WearPaths.KEY_CAN_CHECK, canCheck)
                dataMap.putLong(WearPaths.KEY_TS, timestamp)
                dataMap.putString(WearPaths.KEY_ITEMS, WearPaths.json.encodeToString(snapshot.items))
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(req).addOnFailureListener {
                if (sent === snapshot) sent = null
            }
        }.onFailure { sent = null }
    }
}
