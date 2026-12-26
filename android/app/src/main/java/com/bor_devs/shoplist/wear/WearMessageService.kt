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

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WearServiceEntryPoint {
    fun shopRepository(): ShopRepository
    @AppScope fun appScope(): CoroutineScope
}

/** Receives toggle / refresh requests from the watch and applies them via the repo. */
class WearMessageService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        val path = event.path
        if (path !in setOf(WearPaths.CHECK, WearPaths.TOGGLE, WearPaths.REQUEST)) return
        val payload = event.data
        val ep = EntryPointAccessors.fromApplication(applicationContext, WearServiceEntryPoint::class.java)
        ep.appScope().launch {
            val repo = ep.shopRepository()
            // A Data Layer message can start the process without an Activity.
            // Restore auth/list state before mutating or replying to the watch.
            repo.initialize()
            when (path) {
                WearPaths.CHECK -> WatchCheck.decode(payload)?.let { command ->
                    repo.toggleCheck(command.itemId, command.checked, command.listId).join()
                }
                WearPaths.TOGGLE -> {
                    // Older watches display only products still to buy.
                    val id = payload.toString(Charsets.UTF_8)
                    if (id.isNotBlank()) repo.toggleCheck(id, desired = true).join()
                }
                WearPaths.REQUEST -> repo.refresh()
            }
            repo.publishWearSnapshot()
        }
    }
}
