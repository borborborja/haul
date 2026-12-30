package com.bor_devs.shoplist.wear

import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun DataClient.decodeSnapshot(item: DataItem): WearSnapshot? {
    val map = DataMapItem.fromDataItem(item).dataMap
    return withTimeoutOrNull(7_000) {
        WearTransfer.decode(map, item.uri.host) { asset ->
            val response = getFdForAsset(asset).await()
            try {
                withContext(Dispatchers.IO) { WearTransfer.decompress(response.inputStream) }
            } finally {
                response.release()
            }
        }
    }
}

internal suspend fun readSnapshot(client: DataClient, item: DataItem, live: Boolean) {
    if (item.uri.path != WearPaths.LIST) return
    try {
        val snapshot = client.decodeSnapshot(item) ?: return
        WearRepo.receive(snapshot, live)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Keep the last complete snapshot if an asset is not available yet.
    }
}

class ListListenerService : WearableListenerService() {
    override fun onCapabilityChanged(info: CapabilityInfo) {
        if (info.name == WearPaths.PHONE) updateShoppingTile()
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        val client = Wearable.getDataClient(this)
        // WearableListenerService dispatches on a worker looper. Finish the
        // bounded asset read before the service releases the event buffer.
        val before = WearRepo.state.value.snapshot
        runBlocking {
            dataEvents.forEach { event ->
                val item = event.dataItem
                if (item.uri.path != WearPaths.LIST) return@forEach
                if (event.type == DataEvent.TYPE_CHANGED) readSnapshot(client, item, live = true)
                else if (event.type == DataEvent.TYPE_DELETED) WearRepo.clear(item.uri.host)
            }
        }
        if (WearRepo.state.value.snapshot !== before) updateShoppingTile()
    }
}
