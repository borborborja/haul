package com.bor_devs.shoplist.wear

import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class DataLayerTest {
    @Test fun playServicesRoundTripsBothAssetsInOneItem() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = Wearable.getDataClient(context)
        val rows = List(750) { WItem("id$it", "Tomàquet 🍅 $it", quantity = "500 g", note = "Producte local ".repeat(4)) }
        val snap = WearSnapshot("Casa", rows, "a", 9, null, true, WearDirectory(listOf(
            WatchList("a", "Casa"), WatchList("b", "Mercat", cached = rows.reversed())), "ca"),
            serverUnavailable = true)
        // Keep even test data out of the user's live /haul namespace.
        val request = PutDataMapRequest.createWithAutoAppendedId("/haul-verification/probe").apply {
            dataMap.putAll(WearTransfer.Encoder().dataMap(snap).dataMap)
        }.asPutDataRequest()
        assertEquals(2, request.assets.size)
        val uri = withTimeout(15_000) { client.putDataItem(request).await().uri }
        try {
            val item = withTimeout(10_000) { requireNotNull(client.getDataItem(uri).await()) }
            assertEquals(snap.copy(source = uri.host), client.decodeSnapshot(item))
        } finally {
            withTimeout(10_000) { client.deleteDataItems(uri).await() }
        }
    }
}
