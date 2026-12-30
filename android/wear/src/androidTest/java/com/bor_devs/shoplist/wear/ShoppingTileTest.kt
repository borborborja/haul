package com.bor_devs.shoplist.wear

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.renderer.TileRenderer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Exercise the real ProtoLayout renderer, click dispatch and a phone that confirms commands. */
class ShoppingTileTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val phone = "haul-tile-test"
    private val sample = WearSnapshot("Casa", listOf(
        WItem("p", "Pomes", quantity = "2 kg"), WItem("l", "Llet", quantity = "1 L"),
        WItem("f", "Formatge"), WItem("t", "Tomàquets"), WItem("b", "Pa"), WItem("a", "Arròs", checked = true)
    ), "home", System.currentTimeMillis(), phone, true,
        WearDirectory(listOf(WatchList("home", "Casa"), WatchList("work", "Feina")), "ca"))

    @Test fun purchasesUndoAndListSelectionStayOnTile() = runBlocking<Unit> {
        val original = WearRepo.state.value
        val tileId = -101
        val prefs = context.getSharedPreferences("shopping_tile_$tileId", 0)
        prefs.edit().clear().apply()
        val sent = mutableListOf<String>()
        suspend fun load(id: String = "", connected: String? = phone) =
            context.shoppingTile(tileId, 192, id, connected) { target, path, payload ->
                assertEquals(phone, target)
                sent.add(path)
                val snap = requireNotNull(WearRepo.state.value.snapshot)
                val changed = when (path) {
                    WearPaths.CHECK -> {
                        val cmd = requireNotNull(WatchCheck.decode(payload))
                        assertEquals(snap.listId, cmd.listId)
                        snap.copy(items = snap.items.map { if (it.id == cmd.itemId) it.copy(checked = cmd.checked) else it })
                    }
                    WearPaths.SELECT -> {
                        val cmd = requireNotNull(WatchSelect.decode(payload))
                        assertEquals(WatchSelect("home", "work"), cmd)
                        snap.copy(listId = "work", listName = "Feina", items = listOf(WItem("w", "Cafè")))
                    }
                    else -> error("Unexpected message $path")
                }
                WearRepo.receive(changed.copy(timestamp = snap.timestamp + 1), live = true)
            }
        try {
            WearRepo.receive(sample, live = true)
            val buy = draw(load(), "compra", click = "Pomes")
            val failure = context.shoppingTile(tileId, 192, buy, phone) { _, _, _ -> error("Phone left") }
            assertEquals(sample, WearRepo.state.value.snapshot)
            draw(failure, "fallida", expected = "El mòbil no ha confirmat")
            // Refreshes can change the list, but a stale action can never buy something twice.
            val counter = draw(load(buy), "marcat", click = "2/6")
            load(buy)
            val undo = draw(load(counter), "comprats", click = "Pomes")
            val back = draw(load(undo), "desfet", click = "Enrere")
            val title = draw(load(back), "tornada", click = "Casa")
            val select = draw(load(title), "llistes", click = "Feina")
            draw(load(select), "canvi", expected = "Cafè")
            draw(load(buy), "antic", expected = "Cafè")
            draw(load(buy, null), "desconnectat", expected = "Cafè")
            assertEquals(listOf(WearPaths.CHECK, WearPaths.CHECK, WearPaths.SELECT), sent)
        } finally {
            prefs.edit().clear().apply()
            WearRepo.clear(phone)
            original.snapshot?.let { WearRepo.receive(it, live = true) }
            WearRepo.connection(original.link)
        }
    }

    @Test fun smallEmptyOfflineAndPreviewLayoutsRender() {
        val layout = TileLayout(context.tileResources("ca"), 192)
        draw(layout.render(null), "inici", expected = "Haul")
        draw(layout.render(TilePage(sample.copy(items = emptyList()), WatchDisplay(), TileCursor(), 2, true)),
            "buida", expected = "La llista és buida")
        draw(TileLayout(context.tileResources("ca"), 160).render(
            TilePage(sample, WatchDisplay(), TileCursor(), 1, true)), "petita", 160, expected = "Pomes")
        val saved = TilePage(sample.copy(items = sample.items.takeLast(2)), WatchDisplay(), TileCursor(), 2, false)
        val counter = draw(layout.render(saved), "copia", click = "1/2")
        assertEquals(TileTap.Navigate(TileCursor(TilePane.BOUGHT)), saved.resolve(counter))
        val english = sample.copy(listName = "Groceries", items = listOf(
            WItem("p", "Apples", quantity = "2 kg"), WItem("l", "Milk", quantity = "1 L")
        ) + sample.items.drop(2))
        draw(TileLayout(context.tileResources("en"), 192).render(
            TilePage(english, WatchDisplay(), TileCursor(), 2, true)), "preview", expected = "Apples")
        val spanish = sample.copy(items = listOf(
            WItem("p", "Manzanas", quantity = "2 kg"), WItem("l", "Leche", quantity = "1 L")
        ) + sample.items.drop(2))
        draw(TileLayout(context.tileResources("es"), 192).render(
            TilePage(spanish, WatchDisplay(), TileCursor(), 2, true)), "preview-es", expected = "Manzanas")
        for ((language, snap) in mapOf("ca" to sample, "en" to english, "es" to spanish)) {
            draw(TileLayout(context.tileResources(language), 192, round = false).render(
                TilePage(snap, WatchDisplay(), TileCursor(), 2, true)), "square-$language", expected = snap.items.first().name)
        }
    }

    private fun draw(tile: Tile, name: String, dp: Int = 192, click: String? = null, expected: String? = null): String {
        val px = (dp * context.resources.displayMetrics.density).roundToInt()
        val layout = requireNotNull(tile.tileTimeline?.timelineEntries?.single()?.layout)
        val resources = ResourceBuilders.Resources.Builder().setVersion(tile.resourcesVersion).build()
        val events = LinkedBlockingQueue<String>()
        // TileRenderer and its theme live in the test APK, not in the app on the watch.
        val ui = instrumentation.context
        val parent = FrameLayout(ui)
        val renderer = TileRenderer.Builder(ui, ui.mainExecutor) { events.add(it.lastClickableId) }.build()
        val view = renderer.inflateAsync(layout, resources, parent).get(8, TimeUnit.SECONDS)
        instrumentation.runOnMainSync {
            val spec = View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY)
            parent.measure(spec, spec)
            parent.layout(0, 0, px, px)
            val nodes = view.tree().filterIsInstance<TextView>().toList()
            val label = expected ?: click
            val row = nodes.firstOrNull { it.text.contains(label.orEmpty()) }
            assertNotNull("$label missing in $name: " + nodes.map { it.text }, row)
            assertTrue("$name has no width", row!!.width > 0)
            if (click != null) {
                val button = generateSequence<View>(row) { it.parent as? View }.first { it.isClickable }
                assertTrue(button.performClick())
            }
        }
        if (InstrumentationRegistry.getArguments().getString("saveTilePreviews") == "true") {
            val bitmap = capture(parent, px)
            context.cacheDir.resolve("tile-$name.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        return if (click == null) "" else requireNotNull(events.poll(3, TimeUnit.SECONDS))
    }

    // A real hardware-rendered window preserves the launcher's rounded clipping in previews.
    private fun capture(parent: FrameLayout, px: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val rendered = CountDownLatch(1)
            scenario.onActivity { activity ->
                val root = FrameLayout(activity).apply { setBackgroundColor(Color.BLACK) }
                root.addView(parent, FrameLayout.LayoutParams(px, px, Gravity.CENTER))
                activity.setContentView(root)
                root.viewTreeObserver.registerFrameCommitCallback { rendered.countDown() }
            }
            assertTrue(rendered.await(5, TimeUnit.SECONDS))
            val result = LinkedBlockingQueue<Int>()
            scenario.onActivity { activity ->
                val pos = IntArray(2)
                parent.getLocationInWindow(pos)
                val rect = Rect(pos[0], pos[1], pos[0] + px, pos[1] + px)
                PixelCopy.request(activity.window, rect, bitmap, { result.add(it) }, Handler(Looper.getMainLooper()))
            }
            assertEquals(PixelCopy.SUCCESS, result.poll(5, TimeUnit.SECONDS))
        }
        return bitmap
    }

    private fun View.tree(): Sequence<View> = sequence {
        yield(this@tree)
        if (this@tree is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).tree())
    }
}
