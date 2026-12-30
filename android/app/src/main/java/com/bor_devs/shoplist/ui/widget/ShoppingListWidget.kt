package com.bor_devs.shoplist.ui.widget

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.ColorRes
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.LazyListScope
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider as DayNightColor
import androidx.glance.layout.*
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.bor_devs.shoplist.R
import com.bor_devs.shoplist.wear.WItem
import kotlinx.coroutines.flow.map

class ShoppingListWidget : HaulWidget()

class ShoppingListWidgetReceiver : HaulWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ShoppingListWidget()
}

abstract class HaulWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetUpdateWorker.schedule(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetUpdateWorker.schedule(context)
    }
}

abstract class HaulWidget : GlanceAppWidget() {
    open val shop = false
    open val progressOnly = false
    override val sizeMode = SizeMode.Exact

    override suspend fun onDelete(context: Context, glanceId: GlanceId) {
        WidgetPrefs.remove(context, WidgetData.appWidgetId(context, glanceId))
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val widgetId = WidgetData.appWidgetId(context, id)
        val updates = WidgetUpdater.changes.map { WidgetData.forWidget(context, widgetId) }
        val initial = WidgetData.forWidget(context, widgetId)
        val colors = WidgetPalette(context)
        provideContent {
            val data by updates.collectAsState(initial)
            val resources = context.widgetResources(data.snapshot.directory?.language)
            colors.WidgetContent(data, resources, shop, progressOnly)
        }
    }
}

private class WidgetPalette(context: Context) {
    private fun theme(context: Context, night: Int): Context {
        val config = Configuration(context.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        return context.createConfigurationContext(config)
    }

    private val light = theme(context, Configuration.UI_MODE_NIGHT_NO)
    private val dark = theme(context, Configuration.UI_MODE_NIGHT_YES)
    private fun color(@ColorRes id: Int) = DayNightColor(Color(light.getColor(id)), Color(dark.getColor(id)))

    val ink = color(R.color.widget_ink)
    val muted = color(R.color.widget_subtle)
    val accent = color(R.color.widget_accent)
    val tint = color(R.color.widget_tint)
    val paper = color(R.color.widget_surface)
    val rowColor = color(R.color.widget_row)
    val brand = color(R.color.brand)
    val track = color(R.color.widget_track)
    val heading = TextStyle(color = ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    val label = TextStyle(color = accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    val hint = TextStyle(color = muted, fontSize = 12.sp)
}

@Composable
private fun WidgetPalette.WidgetContent(data: WidgetList, res: Resources, shop: Boolean, progressOnly: Boolean) {
    val context = LocalContext.current
    val open = openListAction(context, data.list?.id.orEmpty())
    val narrow = LocalSize.current.width < 200.dp
    val name = data.list?.let { if (narrow) it.name else "${it.emoji}  ${it.name}" } ?: "Haul"
    val body = GlanceModifier.fillMaxSize().appWidgetBackground().background(paper).cornerRadius(24.dp)
        .padding(horizontal = if (narrow) 8.dp else 12.dp, vertical = 6.dp)
    if (progressOnly || data.list == null) {
        Column(body.clickable(open), verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = heading, maxLines = 1)
            if (data.list == null) Text(res.getString(R.string.widget_unavailable), style = hint)
            else {
                Text("${data.bought}/${data.items.size}", style = TextStyle(color = accent, fontSize = 22.sp, fontWeight = FontWeight.Bold))
                Progress(data)
                Text(res.getString(when {
                    data.items.isEmpty() -> R.string.widget_empty
                    data.pending == 0 -> R.string.widget_done
                    else -> R.string.widget_bought
                }), style = hint, maxLines = 1)
            }
        }
        return
    }
    Column(body) {
        if (data.picking) {
            HeaderButton(res.getString(R.string.widget_back), data.show(WidgetMode.ITEMS), R.drawable.widget_back)
            val choices = WidgetPage(data.snapshot.lists, data.view.page)
            ScrollablePage(choices.page) {
                if (choices.page > 0) item { PageControls(data, res, choices) }
                item { Text(res.getString(R.string.widget_lists_hint), style = hint, modifier = GlanceModifier.fillMaxWidth()) }
                items(choices.rows.size) { i ->
                    val choice = choices.rows[i]
                    HeaderButton("${choice.emoji}  ${choice.name}", data.activate(choice.id),
                        if (choice.id == data.listId) R.drawable.widget_checked else null)
                }
                if (choices.last > 0) item { PageControls(data, res, choices) }
            }
        } else {
            val choose = data.followsPhone && data.snapshot.lists.size > 1
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val titleAction = if (choose) data.show(WidgetMode.LISTS) else open
                val actionLabel = res.getString(if (choose) R.string.widget_lists else R.string.widget_open)
                Row(GlanceModifier.defaultWeight().height(44.dp).clickable(titleAction)
                    .semantics { contentDescription = "$name. $actionLabel" },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(name, modifier = GlanceModifier.defaultWeight(), style = heading, maxLines = 1)
                    if (choose) Image(ImageProvider(R.drawable.widget_down), null, GlanceModifier.size(18.dp))
                }
                if (data.active && !narrow) Box(GlanceModifier.size(44.dp).clickable(data.refresh()), contentAlignment = Alignment.Center) {
                    Image(ImageProvider(R.drawable.widget_refresh), res.getString(R.string.widget_refresh), GlanceModifier.size(21.dp))
                }
                val counter = "${data.bought}/${data.items.size}"
                val canChange = shop && data.bought > 0
                val nextMode = if (data.showingBought) WidgetMode.ITEMS else WidgetMode.BOUGHT
                val nextLabel = res.getString(if (data.showingBought) R.string.widget_pending else R.string.widget_bought)
                val counterModifier = GlanceModifier.height(44.dp)
                val countButton = when {
                    canChange -> counterModifier.clickable(data.show(nextMode)).semantics {
                        contentDescription = "$counter. $nextLabel"
                    }
                    data.active && narrow -> counterModifier.clickable(data.refresh()).semantics {
                        contentDescription = "$counter. " + res.getString(R.string.widget_refresh)
                    }
                    else -> counterModifier
                }
                Box(countButton, contentAlignment = Alignment.Center) {
                    Text(counter, style = label, maxLines = 1,
                        modifier = GlanceModifier.background(tint).cornerRadius(18.dp).padding(horizontal = 8.dp, vertical = 5.dp))
                }
            }
            Progress(data)
            val page = data.products(shop)
            val mode = if (data.showingBought) WidgetMode.BOUGHT else WidgetMode.ITEMS
            ScrollablePage(page.page) {
                if (page.page > 0) item { PageControls(data, res, page) }
                if (!data.active) {
                    item { HeaderButton(res.getString(R.string.widget_activate), data.activate(data.listId)) }
                } else if (data.snapshot.waiting || !data.canCheck || data.snapshot.serverUnavailable) {
                    item {
                        Text(res.getString(when {
                            data.snapshot.serverUnavailable -> R.string.widget_offline
                            data.snapshot.waiting -> R.string.widget_waiting
                            else -> R.string.widget_read_only
                        }), style = hint, modifier = GlanceModifier.fillMaxWidth().padding(vertical = 3.dp))
                    }
                }
                if (shop && data.showingBought) {
                    item { HeaderButton(res.getString(R.string.widget_pending), data.show(WidgetMode.ITEMS), R.drawable.widget_back) }
                }
                if (page.rows.isEmpty() && data.active && !data.snapshot.waiting) {
                    item {
                        Text(res.getString(if (data.items.isEmpty()) R.string.widget_empty else R.string.widget_done),
                            modifier = GlanceModifier.fillMaxWidth().padding(vertical = 10.dp), style = heading)
                    }
                }
                items(page.rows.size) { i -> Product(page.rows[i], data, res) }
                if (page.last > 0) item { PageControls(data, res, page) }
                if (shop && data.bought > 0 && mode == WidgetMode.ITEMS) {
                    item { HeaderButton(res.getString(R.string.widget_bought) + " · " + data.bought, data.show(WidgetMode.BOUGHT)) }
                }
                if (data.active && narrow) item { HeaderButton(res.getString(R.string.widget_refresh), data.refresh(), R.drawable.widget_refresh) }
                if (choose) item { HeaderButton(res.getString(R.string.widget_open), open) }
            }
        }
    }
}

/** A launcher reuses its ListView and scroll offset on data updates. A different
 * container on adjacent pages starts the next page at the top, while ordinary
 * check-offs keep the current position. */
@Composable
private fun ColumnScope.ScrollablePage(index: Int, content: LazyListScope.() -> Unit) {
    val space = GlanceModifier.fillMaxWidth().defaultWeight()
    if (index % 2 == 0) LazyColumn(space, content = content)
    else Box(space) { LazyColumn(GlanceModifier.fillMaxSize(), content = content) }
}

@Composable
private fun WidgetPalette.Progress(data: WidgetList) {
    LinearProgressIndicator(data.progress, GlanceModifier.fillMaxWidth().height(6.dp).cornerRadius(3.dp),
        color = brand, backgroundColor = track)
    Spacer(GlanceModifier.height(4.dp))
}

@Composable
private fun WidgetPalette.Product(item: WItem, data: WidgetList, res: Resources) {
    val caption = listOf(item.quantity, item.note).filter(String::isNotBlank).joinToString(" · ")
    val text = listOf(item.name.take(140), caption.take(140)).filter(String::isNotBlank).joinToString(", ")
    val action = res.getString(if (item.checked) R.string.widget_undo else R.string.widget_check)
    val base = GlanceModifier.fillMaxWidth().background(rowColor).cornerRadius(14.dp)
    val interactive = if (!data.canCheck) base else base.clickable(data.check(item))
        .semantics { contentDescription = "$action. $text" }
    Column(GlanceModifier.fillMaxWidth()) {
        Row(interactive.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(GlanceModifier.width(4.dp).height(32.dp)
                .background(ColorProvider(com.bor_devs.shoplist.ui.theme.categoryColor(item.category))).cornerRadius(2.dp)) {}
            Spacer(GlanceModifier.width(8.dp))
            Column(GlanceModifier.defaultWeight()) {
                Text(item.name.take(140), style = TextStyle(color = if (item.checked) muted else ink, fontSize = 15.sp,
                    fontWeight = FontWeight.Bold), maxLines = 2)
                if (caption.isNotBlank()) Text(caption.take(140), style = hint, maxLines = 1)
            }
            if (data.canCheck || item.checked) {
                Spacer(GlanceModifier.width(6.dp))
                Image(ImageProvider(if (item.checked) R.drawable.widget_checked else R.drawable.widget_unchecked),
                    if (data.canCheck) null else res.getString(R.string.widget_bought), GlanceModifier.size(24.dp))
            }
        }
        Spacer(GlanceModifier.height(4.dp))
    }
}

@Composable
private fun WidgetPalette.HeaderButton(text: String, action: Action, icon: Int? = null) {
    Row(GlanceModifier.fillMaxWidth().height(48.dp).clickable(action).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Image(ImageProvider(icon), null, GlanceModifier.size(20.dp))
            Spacer(GlanceModifier.width(6.dp))
        }
        Text(text, style = label, maxLines = 2)
    }
}

@Composable
private fun WidgetPalette.PageControls(data: WidgetList, res: Resources, page: WidgetPage<*>) {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (page.page > 0) Box(GlanceModifier.defaultWeight()) {
            HeaderButton(res.getString(R.string.widget_previous), data.show(data.view.mode, page.page - 1))
        }
        Text("${page.page + 1}/${page.last + 1}", style = hint, maxLines = 1)
        if (page.page < page.last) Box(GlanceModifier.defaultWeight()) {
            HeaderButton(res.getString(R.string.widget_next), data.show(data.view.mode, page.page + 1))
        }
    }
}
