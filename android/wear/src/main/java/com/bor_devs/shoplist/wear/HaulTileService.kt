package com.bor_devs.shoplist.wear

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.wear.protolayout.DeviceParametersBuilders.SCREEN_SHAPE_RECT
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.tiles.EventBuilders.TileRemoveEvent
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.TileService
import com.google.android.gms.wearable.Wearable
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun Context.updateShoppingTile() {
    TileService.getUpdater(applicationContext).requestUpdate(HaulTileService::class.java)
}

private fun Context.tilePrefs(id: Int) = getSharedPreferences("shopping_tile_$id", Context.MODE_PRIVATE)

internal fun Context.tileResources(language: String?): Resources {
    if (language.isNullOrBlank()) return resources
    val localized = Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
    return createConfigurationContext(localized).resources
}

/** Load actions stay on the tile, including when Haul has no activity or process running. */
class HaulTileService : Material3TileService(allowDynamicTheme = false) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val device = requestParams.deviceConfiguration
        val size = minOf(device.screenWidthDp, device.screenHeightDp).takeIf { it > 0 } ?: 192
        val round = device.screenShape != SCREEN_SHAPE_RECT
        val click = requestParams.currentState.lastClickableId
        val context = this@HaulTileService
        return withContext(Dispatchers.IO) {
            val result = withTimeoutOrNull(7_500) {
                lock.withLock {
                    if (WearRepo.state.value.snapshot == null) {
                        attempt(1_750) { Wearable.getDataClient(context).readCache() }
                    }
                    val phone = attempt(1_500) {
                        context.findPhone(allowLegacy = WearRepo.state.value.snapshot?.directory == null)?.id
                    }
                    context.shoppingTile(requestParams.tileId, size, click, phone, round) { id, path, payload ->
                        Wearable.getMessageClient(context).sendMessage(id, path, payload).await()
                    }
                }
            }
            result ?: context.shoppingTile(requestParams.tileId, size, "", null, round) { _, _, _ -> }
        }
    }

    override fun onTileRemoveEvent(requestParams: TileRemoveEvent) {
        tilePrefs(requestParams.tileId).edit().clear().apply()
    }

    private companion object {
        val lock = Mutex()
    }
}

private suspend fun <T> attempt(millis: Long, block: suspend () -> T): T? = try {
    withTimeoutOrNull(millis) { block() }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    // A disconnected phone or a missing Data Layer must leave the saved list readable.
    null
}

/** Persist only navigation. The phone's confirmed DataItem is the sole source of products. */
internal suspend fun Context.shoppingTile(
    tileId: Int, size: Int, click: String, phone: String?, round: Boolean = true,
    send: suspend (String, String, ByteArray) -> Unit,
): Tile {
    val prefs = tilePrefs(tileId)
    val display = WatchDisplay.read(getSharedPreferences("watch_display", Context.MODE_PRIVATE))
    val capacity = tileCapacity(size, resources.configuration.fontScale)
    val before = WearRepo.state.value.snapshot
    var cursor = if (before != null && before.tileScope == prefs.getString("scope", null)) {
        val pane = TilePane.entries.find { it.name == prefs.getString("pane", null) }
        TileCursor(pane ?: TilePane.PENDING, prefs.getInt("page", 0))
    } else TileCursor()

    fun page(snap: WearSnapshot) = TilePage(snap, display, cursor, capacity, phone != null && phone == snap.source)
    val action = before?.let { page(it).resolve(click) }
    val now = System.currentTimeMillis()
    val stale = before != null && now - before.timestamp >= 5 * 60_000L &&
        now - prefs.getLong("requested", 0) >= 60_000L
    var failed = false
    when {
        action is TileTap.Navigate -> cursor = action.cursor
        phone != null && (before == null || phone != before.source || action == TileTap.Refresh) -> {
            // A new phone may only receive the initial, read-only snapshot request.
            val refreshed = attempt(2_500) {
                send(phone, WearPaths.REQUEST, ByteArray(0))
                WearRepo.state.first { it.snapshot?.source == phone && it.snapshot !== before }
            }
            failed = before != null && refreshed == null && phone == before.source
        }
        phone != null && click.isEmpty() && stale -> {
            // Show the cache immediately while an old list refreshes. The listener redraws it.
            prefs.edit().putLong("requested", now).apply()
            attempt(750) { send(phone, WearPaths.REQUEST, ByteArray(0)) }
        }
        phone != null && before != null && (action is TileTap.Purchase || action is TileTap.Select) -> {
            val state = WearRepo.state.value
            val idle = state.snapshot === before && state.sending.isEmpty() && state.selecting == null
            failed = !idle || attempt(3_250) {
                when (action) {
                    is TileTap.Purchase -> send(phone, WearPaths.CHECK, action.command.encode())
                    is TileTap.Select -> send(phone, WearPaths.SELECT, action.command.encode())
                    else -> error("Expected a shopping action")
                }
                WearRepo.state.first { action.confirmedBy(before, it.snapshot) }
            } == null
        }
    }
    val latest = WearRepo.state.value.snapshot
    if (before?.tileScope != latest?.tileScope) cursor = TileCursor()
    val result = latest?.let { page(it) }
    if (result != null) {
        prefs.edit().putString("scope", result.snapshot.tileScope)
            .putString("pane", result.pane.name).putInt("page", result.page).apply()
    }
    return TileLayout(tileResources(latest?.directory?.language), size, round).render(result, failed)
}
