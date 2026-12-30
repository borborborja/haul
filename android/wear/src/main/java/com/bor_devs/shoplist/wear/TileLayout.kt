package com.bor_devs.shoplist.wear

import android.content.res.Resources
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders.*
import androidx.wear.protolayout.ModifiersBuilders.SEMANTICS_ROLE_BUTTON
import androidx.wear.protolayout.layout.*
import androidx.wear.protolayout.modifiers.*
import androidx.wear.protolayout.types.*
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.protolayout.TimelineBuilders.Timeline

private val Float.dp get() = DimensionBuilders.dp(this)

private val mint = 0xff4cdeb0.argb
private val ink = 0xff06231a.argb
private val paper = 0xfff1faf6.argb
private val panel = 0xff182c26.argb
private val detail = 0xffbad5c9.argb

/** Stay inside the circular screen. The product pills get the widest part of the dial. */
internal class TileLayout(private val res: Resources, size: Int, private val round: Boolean = true) {
    private val diameter = size.toFloat()
    private val rowWidth = diameter * if (round) .84f else .93f
    private val rowHeight = diameter * .225f
    private val pillHeight = if (tileCapacity(size, res.configuration.fontScale) == 1) diameter * .32f else rowHeight
    private val headerHeight = diameter * if (round) .17f else .20f
    private val navHeight = diameter * if (round) .195f else .225f

    fun render(page: TilePage?, failed: Boolean = false): Tile {
        val content = if (page == null) disconnected() else shopping(page, failed)
        val root = box(content, width = expand(), height = expand(),
            horizontalAlignment = HORIZONTAL_ALIGN_CENTER, verticalAlignment = VERTICAL_ALIGN_CENTER)
        return Tile.Builder()
            .setTileTimeline(Timeline.fromLayoutElement(root))
            .setFreshnessIntervalMillis(60_000L)
            .build()
    }

    private fun disconnected(): LayoutElement = column(
        label(res.getString(R.string.app_name), 16f, mint),
        spacer(height = 6f.dp),
        box(label(res.getString(R.string.open_phone), 13f, paper, lines = 4), width = rowWidth.dp),
        spacer(height = 8f.dp),
        button(res.getString(R.string.retry), TilePage.REFRESH, diameter * .64f, navHeight),
        horizontalAlignment = HORIZONTAL_ALIGN_CENTER,
    )

    private fun shopping(page: TilePage, failed: Boolean): LayoutElement {
        val snap = page.snapshot
        val title = when (page.pane) {
            TilePane.LISTS -> res.getString(R.string.my_lists)
            TilePane.BOUGHT -> res.getString(R.string.bought)
            TilePane.PENDING -> snap.listName
        }
        val status = when {
            !page.online -> res.getString(R.string.offline)
            !snap.canCheck && page.pane != TilePane.LISTS -> res.getString(R.string.read_only)
            else -> null
        }
        val select = page.canChoose && page.pane == TilePane.PENDING
        val titleTap = if (failed || !page.online) TilePage.REFRESH else page.titleAction
        val titleLabel = when {
            titleTap == TilePage.REFRESH -> res.getString(R.string.refresh)
            select -> res.getString(R.string.pick)
            else -> res.getString(R.string.back)
        }
        val message = res.getString(R.string.not_confirmed)
        val heading = if (select) "$title ⌄" else title
        val content = when {
            failed -> label(message, 11.5f, mint, lines = 2)
            status != null -> column(
                box(label(heading, 11.5f, mint), width = (diameter * .48f).dp),
                label(status, 10.5f, detail), horizontalAlignment = HORIZONTAL_ALIGN_CENTER)
            else -> label(heading, 14f, mint)
        }
        val description = if (failed) message else listOfNotNull(title, status).joinToString(". ")
        val header = box(content, width = (diameter * if (round) .59f else .91f).dp, height = headerHeight.dp,
            modifier = tap(titleTap, "$description. $titleLabel"))
        val central = when {
            page.lists.isNotEmpty() -> page.lists.map { choice ->
                val selected = choice.id == snap.listId
                val caption = res.getString(if (selected) R.string.active else R.string.tile_switch)
                pill(choice.name, caption, selected, page.selectId(choice), "${choice.name}. $caption")
            }
            page.products.isNotEmpty() -> page.products.map { item ->
                val action = if (!page.canBuy) "" else res.getString(if (item.checked) R.string.uncheck else R.string.check)
                val caption = page.display.caption(item)
                pill(item.name, caption, item.checked, page.checkId(item),
                    listOf(action, item.name, caption).filter(String::isNotBlank).joinToString(". "))
            }
            else -> emptyList()
        }
        val body = when (central.size) {
            0 -> {
                val status = when {
                    snap.waiting && snap.serverUnavailable -> R.string.server_unavailable
                    snap.waiting -> R.string.loading_list
                    page.total == 0 -> R.string.empty
                    else -> R.string.done
                }
                label(res.getString(status), 17f, paper, lines = 2)
            }
            1 -> central.single()
            else -> column(central[0], spacer(height = 4f.dp), central[1], horizontalAlignment = HORIZONTAL_ALIGN_CENTER)
        }
        return column(header, spacer(height = 2f.dp),
            box(body, width = rowWidth.dp, height = (rowHeight * 2 + 4f).dp),
            spacer(height = 4f.dp), navigation(page),
            // Leave room beneath the two outer buttons for the curved edge.
            spacer(height = (diameter * if (round) .045f else .01f).dp), horizontalAlignment = HORIZONTAL_ALIGN_CENTER)
    }

    private fun pill(name: String, caption: String, checked: Boolean, id: String?, description: String): LayoutElement {
        val marker = when {
            id == null -> spacer(width = 0f.dp)
            checked -> box(label("✓", 14f, ink), width = 19f.dp, height = 19f.dp,
                modifier = LayoutModifier.background(mint).clip(10f))
            else -> box(width = 18f.dp, height = 18f.dp, modifier = LayoutModifier.border(1.7f, mint).clip(10f))
        }
        val textWidth = rowWidth - if (id == null) 16f else 47f
        val text = if (caption.isBlank()) label(name, 14f, paper, lines = 2) else column(
            label(name, 14f, paper), label(caption, 11.5f, detail), horizontalAlignment = HORIZONTAL_ALIGN_START,
        )
        val content = row(marker, spacer(width = if (id == null) 0f.dp else 8f.dp),
            box(text, width = textWidth.dp, horizontalAlignment = if (id == null) HORIZONTAL_ALIGN_CENTER else HORIZONTAL_ALIGN_START),
            verticalAlignment = VERTICAL_ALIGN_CENTER)
        return box(content, width = rowWidth.dp, height = pillHeight.dp,
            modifier = (if (id == null) LayoutModifier else tap(id, description)).background(panel).clip(pillHeight / 2))
    }

    private fun navigation(page: TilePage): LayoutElement {
        val progress = res.getString(R.string.progress, page.bought.toString(), page.total.toString())
        val back = page.pane != TilePane.PENDING
        val action = when {
            back -> res.getString(R.string.back)
            page.bought > 0 -> res.getString(R.string.show_bought)
            else -> res.getString(R.string.refresh)
        }
        val count = if (back) "↩" else "${page.bought}/${page.total}"
        val center = if (page.next == null) {
            val text = when {
                back -> action
                !page.online && page.bought == 0 -> action
                page.total == 0 -> action
                page.bought == page.total -> res.getString(R.string.bought)
                else -> "✓  $count"
            }
            button(text, page.progressAction, diameter * .53f, navHeight, "$progress. $action")
        } else {
            button(count, page.progressAction, diameter * if (round) .245f else .36f, navHeight, "$progress. $action",
                textSize = if (count.length > 5) 10f else 13f)
        }
        val controls = buildList {
            page.previous?.let {
                add(button("‹", it, navHeight, navHeight, res.getString(R.string.tile_previous), arrow = true))
                add(spacer(width = 2f.dp))
            }
            add(center)
            page.next?.let {
                add(spacer(width = 2f.dp))
                add(button("›", it, navHeight, navHeight, res.getString(R.string.tile_next), arrow = true))
            }
        }
        return row(*controls.toTypedArray(), verticalAlignment = VERTICAL_ALIGN_CENTER)
    }

    private fun button(text: String, id: String, width: Float, height: Float, description: String = text,
        arrow: Boolean = false, textSize: Float = 13f) = box(
        label(text, if (arrow) 23f else textSize, if (arrow) paper else ink),
        width = width.dp, height = height.dp,
        modifier = tap(id, description).background(if (arrow) panel else mint).clip(height / 2)
            .padding(horizontal = 4f, vertical = 0f),
    )

    private fun tap(id: String, description: String) = LayoutModifier.clickable(id = id)
        .contentDescription(description).semanticsRole(SEMANTICS_ROLE_BUTTON)

    // The original ellipsis mode also works on Wear OS 3 (schema 1.0).
    @Suppress("DEPRECATION")
    private fun label(text: String, size: Float, color: LayoutColor, lines: Int = 1) =
        basicText(text.take(140).layoutString, fontStyle(size = size,
            weight = if (color == detail) FONT_WEIGHT_NORMAL else FONT_WEIGHT_BOLD, color = color),
            maxLines = lines, overflow = TEXT_OVERFLOW_ELLIPSIZE_END, alignment = TEXT_ALIGN_CENTER)
}
