package com.bor_devs.shoplist.wear

import com.bor_devs.shoplist.data.repo.ShopRepository
import com.bor_devs.shoplist.di.AppScope
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WearServiceEntryPoint {
    fun shopRepository(): ShopRepository
    @AppScope fun appScope(): CoroutineScope
}

/** Use the same session, list lock, Room transactions and write queue as the phone UI. */
internal suspend fun ShopRepository.handleWearMessage(path: String, payload: ByteArray) {
    // A watch can wake the phone process without starting an activity.
    initialize()
    watchInUse()
    when (path) {
        WearPaths.SELECT -> {
            val command = WatchSelect.decode(payload) ?: return
            switchList(command.toId, expectedListId = command.fromId).join()
        }
        WearPaths.CHECK -> {
            val command = WatchCheck.decode(payload) ?: return
            toggleCheck(command.itemId, command.checked, command.listId).join()
        }
        WearPaths.TOGGLE -> {
            // v1.13 watches can only buy an item on the active list.
            val id = payload.toString(Charsets.UTF_8)
            if (id.isBlank()) return
            toggleCheck(id, desired = true).join()
        }
        WearPaths.REQUEST -> refresh()
        WearPaths.VISIBLE -> return // Renew the visibility timeout without resending the list.
        else -> return
    }
    // A stale request also receives the authoritative state, never a made-up list.
    publishWearSnapshot()
}

class WearMessageService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        val path = event.path
        if (path !in setOf(WearPaths.CHECK, WearPaths.TOGGLE, WearPaths.REQUEST, WearPaths.SELECT, WearPaths.VISIBLE)) return
        val payload = event.data
        val ep = EntryPointAccessors.fromApplication(applicationContext, WearServiceEntryPoint::class.java)
        val delivery = ep.appScope().launch { ep.shopRepository().handleWearMessage(path, payload) }
        // WearableListenerService calls us on its own HandlerThread. A cold
        // process needs to stay bound until Room has accepted the change.
        // Leave slow server work in the app scope if the time budget expires.
        runBlocking { withTimeoutOrNull(8_000) { delivery.join() } }
    }
}
