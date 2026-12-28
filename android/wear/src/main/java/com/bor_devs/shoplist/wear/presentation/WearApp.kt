package com.bor_devs.shoplist.wear.presentation

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.*
import com.bor_devs.shoplist.wear.Link
import com.bor_devs.shoplist.wear.BoughtView
import com.bor_devs.shoplist.wear.WatchDisplay
import com.bor_devs.shoplist.wear.R
import com.bor_devs.shoplist.wear.WItem
import com.bor_devs.shoplist.wear.WatchList
import com.bor_devs.shoplist.wear.WatchState
import com.bor_devs.shoplist.wear.WearSnapshot
import java.util.Locale

private val Mint = Color(0xFF40DDA9)
private val Ink = Color(0xFF062C21)
private val Surface = Color(0xFF1D2725)
private val Secondary = Color(0xFFB7CCC5)

@Composable
internal fun WearApp(
    state: WatchState,
    onCheck: (WItem) -> Unit,
    onSelect: (String) -> Unit,
    refresh: () -> Unit,
    display: WatchDisplay = WatchDisplay(),
    onDisplay: (WatchDisplay) -> Unit = {},
) {
    val snap = state.snapshot
    val current = LocalContext.current
    val config = LocalConfiguration.current
    val language = snap?.directory?.language
    val localized = remember(current, config, language) {
        if (language.isNullOrBlank()) current else current.createConfigurationContext(
            Configuration(config).apply { setLocale(Locale.forLanguageTag(language)) }
        )
    }
    val direction = if (localized.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL)
        LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(
        LocalContext provides localized,
        LocalConfiguration provides localized.resources.configuration,
        LocalLayoutDirection provides direction,
    ) {
        MaterialTheme(colors = MaterialTheme.colors.copy(primary = Mint, onPrimary = Ink, surface = Surface)) {
            var choosing by rememberSaveable(snap?.source) { mutableStateOf(false) }
            var configuring by rememberSaveable { mutableStateOf(false) }
            // Offline browsing is read-only and never queues a delayed switch.
            var preview by rememberSaveable(snap?.source, snap?.listId, state.link == Link.READY) { mutableStateOf<String?>(null) }
            val cached = snap?.lists?.find { it.id == preview && it.cached != null }
            val pickable = snap != null && snap.lists.isNotEmpty()
            // Return to the same products after changing the view or cancelling the picker.
            val products = key(snap?.source, cached?.id ?: snap?.listId) {
                rememberScalingLazyListState(initialCenterItemIndex = 0)
            }
            BackHandler(configuring || choosing || cached != null) {
                when {
                    configuring -> configuring = false
                    choosing -> choosing = false
                    else -> preview = null
                }
            }
            if (configuring) {
                DisplaySettings(display, onDisplay) { configuring = false }
            } else if (choosing && pickable) {
                ListPicker(snap, state, cached?.id ?: snap.listId, { choosing = false }) { id ->
                    choosing = false
                    when {
                        id == snap.listId -> preview = null
                        state.link == Link.READY -> onSelect(id)
                        else -> preview = id
                    }
                }
            } else {
                key(snap?.source, cached?.id ?: snap?.listId) {
                    ShoppingList(state, cached, products, if (pickable) ({ choosing = true }) else null, onCheck, refresh,
                        display, openDisplay = { configuring = true })
                }
            }
        }
    }
}

@Composable
private fun WatchColumn(
    listState: ScalingLazyListState = rememberScalingLazyListState(initialCenterItemIndex = 0),
    compact: Boolean = false,
    content: ScalingLazyListScope.() -> Unit,
) {
    // Keep room for the clock even when the first product grows a second
    // line, or a status row appears and disappears during reconnection.
    val showClock by remember(listState) { derivedStateOf { !listState.canScrollBackward } }
    val bottom = (LocalConfiguration.current.screenHeightDp / 2 - 24).coerceAtLeast(16).dp
    Scaffold(
        timeText = { if (showClock) TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            autoCentering = null,
            verticalArrangement = Arrangement.spacedBy(if (compact) 1.dp else 4.dp),
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 24.dp, bottom = bottom),
            content = content,
        )
    }
}

@Composable
private fun ListPicker(
    snap: WearSnapshot,
    state: WatchState,
    viewedId: String,
    back: () -> Unit,
    choose: (String) -> Unit,
) {
    val online = state.link == Link.READY
    WatchColumn {
        item {
            Column(Modifier.fillMaxWidth(.87f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.my_lists), color = Mint, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.title3)
                Text(stringResource(when {
                    !online -> R.string.offline
                    snap.lists.size == 1 -> R.string.add_on_phone
                    else -> R.string.shared_selection
                }),
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.caption2, color = Secondary)
            }
        }
        items(snap.lists, key = { it.id }) { list ->
            val selected = list.id == viewedId
            val rows = snap.rowsFor(list.id)
            val progress = if (rows == null || list.id == snap.listId && snap.waiting)
                stringResource(if (online) R.string.on_phone else R.string.needs_phone)
            else "${rows.count { it.checked }} / ${rows.size}"
            val detail = when {
                selected && viewedId == snap.listId -> stringResource(R.string.active)
                rows == null -> ""
                !online -> stringResource(R.string.cached)
                list.local -> stringResource(R.string.local)
                else -> ""
            }
            val allowed = if (online) list.id == snap.listId || state.selection(list.id) != null else rows != null
            Chip(
                onClick = { choose(list.id) },
                enabled = allowed,
                icon = { Text(list.emoji) },
                label = { Text(list.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                secondaryLabel = { Text(listOf(progress, detail).filter { it.isNotBlank() }.joinToString(" · "),
                    maxLines = 2, overflow = TextOverflow.Ellipsis) },
                colors = ChipDefaults.chipColors(backgroundColor = if (selected) Ink else Surface,
                    contentColor = if (selected) Mint else Color.White, secondaryContentColor = Secondary),
                modifier = Modifier.fillMaxWidth().semantics { this.selected = selected },
            )
        }
        item { Action(R.string.back, back) }
    }
}

@Composable
private fun ShoppingList(
    state: WatchState,
    preview: WatchList?,
    products: ScalingLazyListState,
    openLists: (() -> Unit)?,
    onCheck: (WItem) -> Unit,
    refresh: () -> Unit,
    display: WatchDisplay,
    openDisplay: () -> Unit,
) {
    val snap = state.snapshot
    val rows = preview?.cached ?: snap?.items.orEmpty()
    val visible = remember(rows, snap?.directory?.inlineBought, snap?.directory?.language, display) {
        display.rows(rows, snap?.directory)
    }
    var revealBought by rememberSaveable(display.bought) { mutableStateOf(false) }
    val ready = state.link == Link.READY && preview == null
    val opening = state.selecting != null
    val name = preview?.name ?: snap?.listName ?: "Haul"
    val loading = snap?.waiting == true && preview == null
    WatchColumn(products, compact = display.compact) {
        item {
            val label = stringResource(R.string.pick)
            val progress = stringResource(R.string.progress, visible.boughtCount, rows.size)
            val screen = LocalConfiguration.current
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Inset the two touch targets below the clock on circular displays.
                Row(
                    Modifier.fillMaxWidth(if (screen.isScreenRound) .92f else 1f).padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val interactive = if (openLists == null) Modifier else Modifier
                        .clip(CircleShape).background(Ink)
                        .clickable(!opening && state.sending.isEmpty(), label, Role.Button, openLists)
                    Column(
                        modifier = Modifier.weight(1f).then(interactive)
                            .heightIn(min = 48.dp).padding(horizontal = 5.dp, vertical = 4.dp)
                            .semantics(mergeDescendants = true) {
                                if (!loading && rows.isNotEmpty()) stateDescription = progress
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(name, style = MaterialTheme.typography.title3, color = Mint, maxLines = 1,
                            textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
                        if (opening) Text(stringResource(R.string.opening), style = MaterialTheme.typography.caption2)
                        else if (openLists != null) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, style = MaterialTheme.typography.caption2, color = Secondary,
                                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false))
                            if (screen.screenWidthDp >= 200 && screen.fontScale <= 1f) Chevron()
                        }
                    }
                    DisplayButton(openDisplay)
                }
                if (!loading && rows.isNotEmpty()) {
                    Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val progressFraction = visible.boughtCount.toFloat() / rows.size
                        Box(Modifier.width(64.dp).height(4.dp).clip(CircleShape).background(Surface)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(progressFraction).background(Mint))
                        }
                        Text("${visible.boughtCount} / ${rows.size}", style = MaterialTheme.typography.caption1, color = Secondary)
                    }
                }
            }
        }
        if (!ready) {
            item {
                Status(when {
                    state.link == Link.CHECKING -> R.string.connecting
                    state.link == Link.FAILED -> R.string.not_confirmed
                    snap == null -> R.string.open_phone
                    else -> R.string.offline
                })
            }
            if (rows.isEmpty() && state.link != Link.CHECKING) item { Action(R.string.retry, refresh) }
        } else if (snap?.serverUnavailable == true) {
            item { Status(if (snap.canCheck && !loading) R.string.on_device else R.string.server_unavailable) }
        } else if (loading) {
            item { Status(R.string.loading_list) }
        } else if (snap?.canCheck == false) {
            item { Status(R.string.read_only) }
        }
        if (snap != null && !loading && visible.boughtCount == rows.size) {
            item { Status(if (rows.isEmpty()) R.string.empty else R.string.done) }
        }
        items(visible.main, key = { it.id }) { row ->
            ProductChip(row, state, ready, onCheck, display)
        }
        if (visible.completed.isNotEmpty()) {
            if (visible.hideCompleted) item {
                Action(if (revealBought) R.string.hide_bought else R.string.show_bought) { revealBought = !revealBought }
            } else item {
                Text(stringResource(R.string.bought), color = Mint, style = MaterialTheme.typography.caption1)
            }
            if (!visible.hideCompleted || revealBought) {
                items(visible.completed, key = { it.id }) { row -> ProductChip(row, state, ready, onCheck, display) }
            }
        }
        if (ready && !opening && state.sending.isEmpty()) {
            if (openLists != null && rows.size > 3) item { Action(R.string.pick, openLists) }
            item { Action(R.string.refresh, refresh) }
        }
        else if (!ready && rows.isNotEmpty() && state.link != Link.CHECKING) item { Action(R.string.retry, refresh) }
        item { Action(R.string.display, openDisplay) }
    }
}

@Composable
private fun DisplayButton(open: () -> Unit) {
    val label = stringResource(R.string.display)
    Button(onClick = open, colors = ButtonDefaults.secondaryButtonColors(),
        modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        Canvas(Modifier.size(21.dp)) {
            for (i in 0..2) {
                val y = size.height * (.18f + i * .32f)
                drawLine(Mint, Offset(0f, y), Offset(size.width, y), 1.6.dp.toPx(), StrokeCap.Round)
                val knob = Offset(size.width * if (i == 1) .7f else .3f, y)
                drawCircle(Mint, 2.8.dp.toPx(), knob)
                drawCircle(Surface, 1.2.dp.toPx(), knob)
            }
        }
    }
}

@Composable
private fun DisplaySettings(display: WatchDisplay, change: (WatchDisplay) -> Unit, back: () -> Unit) {
    WatchColumn {
        item {
            Column(Modifier.fillMaxWidth(.87f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.display), color = Mint, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.title3)
                Text(stringResource(R.string.watch_only), color = Secondary, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.caption2)
            }
        }
        item { DisplayToggle(R.string.compact, display.compact) { change(display.copy(compact = it)) } }
        item { DisplayToggle(R.string.notes, display.notes) { change(display.copy(notes = it)) } }
        item { DisplayToggle(R.string.alphabetical, display.alphabetical) { change(display.copy(alphabetical = it)) } }
        item { Text(stringResource(R.string.bought), color = Mint, style = MaterialTheme.typography.title3) }
        items(BoughtView.entries, key = { it.name }) { value ->
            val label = when (value) {
                BoughtView.PHONE -> R.string.like_phone
                BoughtView.END -> R.string.at_end
                BoughtView.INLINE -> R.string.in_place
                BoughtView.HIDDEN -> R.string.hide_bought
            }
            val checked = display.bought == value
            ToggleChip(
                checked = checked,
                onCheckedChange = { change(display.copy(bought = value)) },
                label = { Text(stringResource(label), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                toggleControl = { RadioButton(selected = checked) },
                modifier = Modifier.fillMaxWidth().semantics { role = Role.RadioButton; selected = checked },
            )
        }
        item { Action(R.string.reset_display) { change(WatchDisplay()) } }
        item { Action(R.string.back, back) }
    }
}

@Composable
private fun DisplayToggle(label: Int, checked: Boolean, change: (Boolean) -> Unit) {
    ToggleChip(
        checked = checked, onCheckedChange = change,
        label = { Text(stringResource(label), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        toggleControl = { Switch(checked = checked) },
        modifier = Modifier.fillMaxWidth().semantics { role = Role.Switch },
    )
}

@Composable
private fun Status(id: Int) {
    Text(stringResource(id), style = MaterialTheme.typography.body2, textAlign = TextAlign.Center,
        modifier = Modifier.padding(vertical = 3.dp, horizontal = 5.dp))
}

@Composable
private fun Action(label: Int, action: () -> Unit) {
    Chip(onClick = action, label = {
        Text(stringResource(label), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 2)
    }, colors = ChipDefaults.chipColors(backgroundColor = Mint, contentColor = Ink),
        modifier = Modifier.fillMaxWidth(.9f))
}

@Composable
private fun Chevron() {
    Canvas(Modifier.padding(start = 3.dp).size(10.dp)) {
        val mid = Offset(size.width / 2, size.height * .68f)
        for (x in listOf(.12f, .88f)) drawLine(Mint, Offset(size.width * x, size.height * .32f),
            mid, 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun ProductChip(row: WItem, state: WatchState, ready: Boolean, onCheck: (WItem) -> Unit, display: WatchDisplay) {
    val caption = if (row.id in state.sending && ready) stringResource(R.string.pending)
        else display.caption(row)
    val action = stringResource(if (row.checked) R.string.uncheck else R.string.check)
    Chip(
        onClick = { onCheck(row) },
        enabled = ready && state.canSend(row),
        label = {
            Text(row.name, maxLines = if (display.compact) 1 else 2, overflow = TextOverflow.Ellipsis,
                style = if (display.compact) MaterialTheme.typography.caption1 else MaterialTheme.typography.button,
                textDecoration = if (row.checked) TextDecoration.LineThrough else null)
        },
        secondaryLabel = if (caption.isEmpty()) null else {
            { Text(caption, maxLines = if (display.compact) 1 else 2, overflow = TextOverflow.Ellipsis) }
        },
        icon = {
            Canvas(Modifier.size(20.dp)) {
                if (!row.checked) drawCircle(Mint, radius = size.minDimension * .44f, style = Stroke(width = 1.6.dp.toPx()))
                else {
                    drawCircle(Mint)
                    val mid = Offset(size.width * .42f, size.height * .68f)
                    drawLine(Ink, Offset(size.width * .23f, size.height * .5f), mid, 2.dp.toPx(), StrokeCap.Round)
                    drawLine(Ink, mid, Offset(size.width * .77f, size.height * .32f), 2.dp.toPx(), StrokeCap.Round)
                }
            }
        },
        colors = ChipDefaults.chipColors(backgroundColor = Surface, contentColor = Color.White,
            secondaryContentColor = Secondary, disabledContentColor = Secondary, disabledSecondaryContentColor = Secondary),
        contentPadding = if (display.compact) PaddingValues(horizontal = 10.dp, vertical = 2.dp) else ChipDefaults.ContentPadding,
        modifier = Modifier.fillMaxWidth().then(if (display.compact && LocalConfiguration.current.fontScale <= 1.15f)
            Modifier.height(48.dp) else Modifier).semantics {
            role = Role.Checkbox
            toggleableState = androidx.compose.ui.state.ToggleableState(row.checked)
            if (ready && state.canSend(row)) onClick(label = action, action = null)
        },
    )
}
