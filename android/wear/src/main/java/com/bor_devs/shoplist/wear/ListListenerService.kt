package com.bor_devs.shoplist.wear

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService

internal fun readSnapshot(item: DataItem, live: Boolean) {
    if (item.uri.path != WearPaths.LIST) return
    val map = runCatching { DataMapItem.fromDataItem(item).dataMap }.getOrNull() ?: return
    WearRepo.apply(
        map.getString(WearPaths.KEY_LIST_NAME, "Haul"),
        map.getString(WearPaths.KEY_ITEMS) ?: return,
        map.getString(WearPaths.KEY_LIST_ID, ""),
        map.getLong(WearPaths.KEY_TS),
        item.uri.host,
        map.getBoolean(WearPaths.KEY_CAN_CHECK, true),
        live,
    )
}

class ListListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        dataEvents.forEach { event ->
            val item = event.dataItem
            if (item.uri.path != WearPaths.LIST) return@forEach
            if (event.type == DataEvent.TYPE_CHANGED) readSnapshot(item, live = true)
            else if (event.type == DataEvent.TYPE_DELETED) WearRepo.clear(item.uri.host)
        }
    }
}
