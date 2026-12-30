package com.bor_devs.shoplist.wear

import android.content.Context
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

internal suspend fun DataClient.readCache() {
    val buffer = dataItems.await()
    try {
        buffer.forEach { readSnapshot(this, it, live = false) }
    } finally {
        buffer.release()
    }
}

internal suspend fun Context.findPhone(allowLegacy: Boolean = true): Node? {
    val current = WearRepo.state.value.snapshot?.source
    val phones = try {
        Wearable.getCapabilityClient(this).getCapability(WearPaths.PHONE, CapabilityClient.FILTER_REACHABLE).await().nodes
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptySet()
    }
    // Older phones don't advertise a capability. Only the harmless
    // initial request can use this fallback. Writes require a source id.
    if (phones.isEmpty() && !allowLegacy) return null
    val nodes = phones.ifEmpty { Wearable.getNodeClient(this).connectedNodes.await().toSet() }
    return nodes.find { it.id == current } ?: nodes.find { it.isNearby } ?: nodes.firstOrNull()
}
