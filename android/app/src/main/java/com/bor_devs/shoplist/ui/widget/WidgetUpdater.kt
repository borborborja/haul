package com.bor_devs.shoplist.ui.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidgetManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

object WidgetUpdater {
    private val receivers = mapOf(
        ShoppingListWidgetReceiver::class.java to ShoppingListWidget(),
        ShoppingProgressWidgetReceiver::class.java to ShoppingProgressWidget(),
        ShopModeWidgetReceiver::class.java to ShopModeWidget(),
    )
    private val requests = Channel<Context>(Channel.CONFLATED)
    internal val changes = MutableStateFlow(0L)

    init {
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            for (context in requests) {
                delay(120)
                updateAllNow(context)
            }
        }
    }

    fun updateAll(context: Context) {
        requests.trySend(context.applicationContext)
    }

    fun installed(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        return receivers.keys.any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
    }

    suspend fun updateAllNow(context: Context) {
        // Glance may reuse a live composition for several updates. Invalidate its
        // data as well as asking the launcher to restart expired sessions.
        changes.update { it + 1 }
        val manager = AppWidgetManager.getInstance(context)
        val glance = GlanceAppWidgetManager(context)
        receivers.forEach { (receiver, widget) ->
            manager.getAppWidgetIds(ComponentName(context, receiver)).forEach { id ->
                try {
                    widget.update(context, glance.getGlanceIdBy(id))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("Haul", "Unable to update widget $id", e)
                }
            }
        }
    }
}
