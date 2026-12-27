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
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.*
import com.bor_devs.shoplist.wear.Link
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
        MaterialTheme {
            var choosing by rememberSaveable(snap?.source) { mutableStateOf(false) }
            // Offline browsing is read-only and never queues a delayed switch.
            var preview by rememberSaveable(snap?.source, snap?.listId, state.link == Link.READY) { mutableStateOf<String?>(null) }
            val cached = snap?.lists?.find { it.id == preview && it.cached != null }
            val pickable = snap != null && snap.lists.size > 1
            BackHandler(choosing || cached != null) {
                if (choosing) choosing = false else preview = null
            }
            if (choosing && pickable) {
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
                    ShoppingList(state, cached, if (pickable) ({ choosing = true }) else null, onCheck, refresh)
                }
            }
        }
    }
}

@Composable
private fun WatchColumn(content: androidx.wear.compose.foundation.lazy.ScalingLazyListScope.() -> Unit) {
    // Keep room for the clock even when the first product grows a second
    // line, or a status row appears and disappears during reconnection.
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val showClock by remember { derivedStateOf { !listState.canScrollBackward } }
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
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.my_lists), color = Mint, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.title3)
                Text(stringResource(if (online) R.string.shared_selection else R.string.offline),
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
    openLists: (() -> Unit)?,
    onCheck: (WItem) -> Unit,
    refresh: () -> Unit,
) {
    val snap = state.snapshot
    val rows = preview?.cached ?: snap?.items.orEmpty()
    val (bought, pending) = rows.partition { it.checked }
    val inline = snap?.directory?.inlineBought == true
    val ready = state.link == Link.READY && preview == null
    val opening = state.selecting != null
    val name = preview?.name ?: snap?.listName ?: "Haul"
    val loading = snap?.waiting == true && preview == null
    WatchColumn {
        item {
            val label = stringResource(R.string.pick)
            val progress = stringResource(R.string.progress, bought.size, rows.size)
            val interactive = if (openLists == null) Modifier else Modifier
                .clip(CircleShape).background(Ink)
                .clickable(!opening && state.sending.isEmpty(), label, Role.Button, openLists)
                .heightIn(min = 48.dp)
            Column(
                modifier = Modifier.fillMaxWidth(.94f).then(interactive).padding(horizontal = 8.dp, vertical = 3.dp)
                    .semantics(mergeDescendants = true) { if (!loading && rows.isNotEmpty()) stateDescription = progress },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Text(name, style = MaterialTheme.typography.title3, color = Mint, maxLines = 1,
                        textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    if (openLists != null) Chevron()
                }
                if (opening) Text(stringResource(R.string.opening), style = MaterialTheme.typography.caption2)
                else if (!loading && rows.isNotEmpty()) {
                    Text("${bought.size} / ${rows.size}", style = MaterialTheme.typography.caption1, color = Secondary)
                } else if (openLists != null) Text(label, style = MaterialTheme.typography.caption2, color = Secondary)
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
        if (snap != null && !loading && pending.isEmpty()) {
            item { Status(if (rows.isEmpty()) R.string.empty else R.string.done) }
        }
        items(if (inline) rows else pending, key = { it.id }) { row ->
            ProductChip(row, state, ready, onCheck)
        }
        if (!inline && bought.isNotEmpty()) {
            item { Text(stringResource(R.string.bought), color = Mint, style = MaterialTheme.typography.caption1) }
            items(bought.sortedBy { it.name.lowercase() }, key = { it.id }) { row -> ProductChip(row, state, ready, onCheck) }
        }
        if (ready && !opening && state.sending.isEmpty()) {
            if (openLists != null && rows.size > 3) item { Action(R.string.pick, openLists) }
            item { Action(R.string.refresh, refresh) }
        }
        else if (!ready && rows.isNotEmpty() && state.link != Link.CHECKING) item { Action(R.string.retry, refresh) }
    }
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
    Canvas(Modifier.padding(start = 5.dp).size(12.dp)) {
        val mid = Offset(size.width / 2, size.height * .68f)
        for (x in listOf(.12f, .88f)) drawLine(Mint, Offset(size.width * x, size.height * .32f),
            mid, 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun ProductChip(row: WItem, state: WatchState, ready: Boolean, onCheck: (WItem) -> Unit) {
    val caption = if (row.id in state.sending && ready) stringResource(R.string.pending)
        else listOf(row.quantity, row.note).filter(String::isNotBlank).joinToString(" · ")
    val action = stringResource(if (row.checked) R.string.uncheck else R.string.check)
    Chip(
        onClick = { onCheck(row) },
        enabled = ready && state.canSend(row),
        label = {
            Text(row.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textDecoration = if (row.checked) TextDecoration.LineThrough else null)
        },
        secondaryLabel = if (caption.isEmpty()) null else {
            { Text(caption, maxLines = 2, overflow = TextOverflow.Ellipsis) }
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
        modifier = Modifier.fillMaxWidth().semantics {
            role = Role.Checkbox
            toggleableState = androidx.compose.ui.state.ToggleableState(row.checked)
            if (ready && state.canSend(row)) onClick(label = action, action = null)
        },
    )
}
