package com.bor_devs.shoplist.ui.widget

import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale
import androidx.glance.GlanceId
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.GlanceAppWidgetManager
import com.bor_devs.shoplist.MainActivity
import com.bor_devs.shoplist.wear.WItem
import com.bor_devs.shoplist.wear.WearSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun Context.widgetResources(language: String?): Resources {
    if (language.isNullOrBlank()) return resources
    val config = Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
    return createConfigurationContext(config).resources
}

private val OpenListKey = ActionParameters.Key<String>(MainActivity.EXTRA_OPEN_LIST)

internal fun openListAction(context: Context, listId: String): Action =
    actionStartActivity(ComponentName(context, MainActivity::class.java), actionParametersOf(OpenListKey to listId))

internal enum class WidgetMode { ITEMS, BOUGHT, LISTS }
internal data class WidgetView(val mode: WidgetMode = WidgetMode.ITEMS, val page: Int = 0)

// Bound each RemoteViews collection. Hundreds of notes must not overflow a Binder transaction.
internal const val WIDGET_PAGE_SIZE = 30

internal data class WidgetPage<T>(val all: List<T>, val requested: Int) {
    val last = (all.size - 1).coerceAtLeast(0) / WIDGET_PAGE_SIZE
    val page = requested.coerceIn(0, last)
    val rows = all.drop(page * WIDGET_PAGE_SIZE).take(WIDGET_PAGE_SIZE)
}

/** The widget only needs the same sanitized projection that the watch receives. */
internal class WidgetList(val snapshot: WearSnapshot, val configured: String, requested: WidgetView) {
    val followsPhone = configured == WidgetPrefs.ACTIVE
    val listId = if (followsPhone) snapshot.listId else configured
    val list = snapshot.lists.firstOrNull { it.id == listId }
    val active = listId == snapshot.listId
    val canCheck = active && list != null && snapshot.canCheck && !snapshot.waiting
    val items = if (list == null) emptyList() else snapshot.rowsFor(listId).orEmpty()
    val bought = items.count { it.checked }
    val pending = items.size - bought
    val progress = if (items.isEmpty()) 0f else bought.toFloat() / items.size
    val view = when {
        requested.mode == WidgetMode.BOUGHT && bought == 0 -> WidgetView()
        requested.mode == WidgetMode.LISTS && !followsPhone -> WidgetView()
        else -> requested
    }
    val picking = view.mode == WidgetMode.LISTS
    val showingBought = view.mode == WidgetMode.BOUGHT

    fun products(shop: Boolean): WidgetPage<WItem> {
        val visible = when {
            !shop -> items
            showingBought -> items.filter { it.checked }
            else -> items.filterNot { it.checked }
        }
        return WidgetPage(visible, view.page)
    }

    fun accepts(itemId: String, desired: Boolean): Boolean =
        canCheck && items.any { it.id == itemId && it.checked != desired }
}

internal object WidgetData {
    fun appWidgetId(context: Context, glanceId: GlanceId) =
        GlanceAppWidgetManager(context).getAppWidgetId(glanceId)

    suspend fun forWidget(context: Context, id: Int): WidgetList = withContext(Dispatchers.IO) {
        val repo = WidgetDatabase.repository(context)
        repo.initialize()
        val snapshot = repo.shoppingSnapshot()
        val configured = WidgetPrefs.getListId(context, id)
        val selected = if (configured == WidgetPrefs.ACTIVE) snapshot.listId else configured
        val requested = WidgetPrefs.view(context, id, selected)
        val data = WidgetList(snapshot, configured, requested)
        if (requested != data.view) WidgetPrefs.show(context, id, selected, data.view)
        data
    }
}
