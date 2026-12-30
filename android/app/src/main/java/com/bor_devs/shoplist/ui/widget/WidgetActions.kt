package com.bor_devs.shoplist.ui.widget

import android.content.Context
import androidx.annotation.Keep
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import com.bor_devs.shoplist.wear.WItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private val ListId = ActionParameters.Key<String>("list")
private val ActiveId = ActionParameters.Key<String>("active")
private val ItemId = ActionParameters.Key<String>("item")
private val Desired = ActionParameters.Key<Boolean>("desired")
private val Select = ActionParameters.Key<String>("select")
private val Mode = ActionParameters.Key<String>("mode")
private val Page = ActionParameters.Key<Int>("page")

internal fun WidgetList.check(item: WItem) = actionRunCallback<ShoppingAction>(
    actionParametersOf(ListId to listId, ItemId to item.id, Desired to !item.checked),
)

internal fun WidgetList.show(mode: WidgetMode, page: Int = 0) = actionRunCallback<ShoppingAction>(
    actionParametersOf(ListId to listId, Mode to mode.name, Page to page),
)

internal fun WidgetList.activate(id: String) = actionRunCallback<ShoppingAction>(
    actionParametersOf(ListId to listId, ActiveId to snapshot.listId, Select to id),
)

internal fun WidgetList.refresh() = actionRunCallback<ShoppingAction>(actionParametersOf(ListId to listId))

/** Recheck both the widget binding and the live list. A replay is never a second toggle. */
@Keep
class ShoppingAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = WidgetData.appWidgetId(context, glanceId)
        val repo = WidgetDatabase.repository(context)
        try {
            val current = WidgetData.forWidget(context, id)
            if (current.listId != parameters[ListId]) return
            val item = parameters[ItemId]
            val target = parameters[Select]
            val mode = parameters[Mode]
            when {
                item != null -> {
                    val desired = parameters[Desired] ?: return
                    // A cold guest session must fetch the current link mode before it can write.
                    val live = if (repo.isGuest.value && repo.shareMode.value.isBlank()) {
                        refreshList(context)
                        WidgetData.forWidget(context, id)
                    } else current
                    if (live.listId == current.listId && live.accepts(item, desired)) {
                        repo.toggleCheck(item, desired, live.listId).join()
                    }
                }
                target != null -> {
                    if (parameters[ActiveId] != current.snapshot.listId ||
                        !current.followsPhone && target != current.listId ||
                        current.snapshot.lists.none { it.id == target }) return
                    WidgetPrefs.show(context, id, target, WidgetView())
                    repo.switchList(target, current.snapshot.listId).join()
                    if (repo.isGuest.value) refreshList(context)
                }
                mode != null -> {
                    val next = WidgetMode.entries.firstOrNull { it.name == mode } ?: return
                    WidgetPrefs.show(context, id, current.listId, WidgetView(next, parameters[Page] ?: 0))
                }
                current.active -> refreshList(context)
            }
        } finally {
            WidgetUpdater.updateAllNow(context)
        }
    }
}

internal suspend fun refreshList(context: Context) {
    val repo = WidgetDatabase.repository(context)
    repo.initialize()
    withTimeoutOrNull(5_000) {
        repo.refresh().join()
        repo.refreshing.first { !it }
    }
}
