package com.bor_devs.shoplist.wear

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.bor_devs.shoplist.wear.presentation.WearApp
import com.google.android.gms.wearable.DataMap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WearAppTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val milk = WItem("milk", "Llet", quantity = "2 L", note = "Sencera")
    private val bread = WItem("bread", "Pa")
    private val home = WatchList("a", "Casa", "🏠")
    private val market = WatchList("b", "Mercat", "🥦", cached = listOf(bread))
    private val directory = WearDirectory(listOf(home, market), "ca")
    private val snap = WearSnapshot("Casa", listOf(milk), "a", 9, "phone", true, directory)
    private val state = mutableStateOf(WatchState(snap, Link.READY))
    private val checked = mutableListOf<WItem>()
    private val selected = mutableListOf<String>()
    private val display = mutableStateOf(WatchDisplay())

    private fun show() {
        compose.setContent {
            WearApp(state.value, { checked.add(it) }, { selected.add(it) }, {}, display.value) { display.value = it }
        }
    }

    @Test fun listChangeWaitsForPhoneAndSwitchesToItsRows() {
        show()
        compose.onNodeWithText("Canvia de llista").assertIsDisplayed().assertHasClickAction().performClick()
        compose.onNodeWithText("Les meves llistes").assertExists()
        compose.onNodeWithText("Mercat").performClick()
        assertEquals(listOf("b"), selected)
        compose.onNodeWithText("Llet").assertExists()
        compose.runOnIdle {
            state.value = state.value.receive(snap.copy(listId = "b", listName = "Mercat", timestamp = 10,
                items = listOf(bread), directory = directory.copy(lists = listOf(
                    home.copy(cached = listOf(milk)), market.copy(cached = null)))), true)
        }
        compose.onNodeWithText("Mercat").assertExists()
        compose.onNodeWithText("Pa").assertIsEnabled().performClick()
        assertEquals(listOf(bread), checked)
        compose.onNodeWithText("Llet").assertDoesNotExist()
    }

    @Test fun displayIsAvailableWithOneListAndAdjustsOnlyThisWatch() {
        state.value = WatchState(snap.copy(directory = directory.copy(lists = listOf(home))), Link.READY)
        show()
        compose.onNodeWithContentDescription("Opcions de vista").assertIsDisplayed().performClick()
        compose.onNodeWithText("Vista compacta").assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("Mostra les notes").assertIsOn().performClick().assertIsOff()
        compose.runOnIdle {
            assertTrue(display.value.compact)
            assertFalse(display.value.notes)
            assertEquals("Sencera", state.value.snapshot!!.items.single().note)
        }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("2 L").assertExists()
        compose.onNodeWithText("2 L · Sencera").assertDoesNotExist()
        compose.onNodeWithText("Canvia de llista").performClick()
        compose.onNodeWithText("Afegeix més llistes al mòbil").assertExists()
        assertTrue(checked.isEmpty() && selected.isEmpty())
    }

    @Test fun theViewMenuCanChangeAndResetTheOrderAndBoughtSection() {
        show()
        compose.onNodeWithContentDescription("Opcions de vista").performClick()
        fun choose(label: String) {
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
            compose.onNodeWithText(label).assertIsDisplayed().performClick()
        }
        choose("Ordre A–Z")
        choose("Al final")
        compose.runOnIdle { assertEquals(WatchDisplay(alphabetical = true, bought = BoughtView.END), display.value) }
        choose("Al seu lloc")
        compose.runOnIdle { assertEquals(BoughtView.INLINE, display.value.bought) }
        choose("Amaga els comprats")
        compose.runOnIdle { assertEquals(BoughtView.HIDDEN, display.value.bought) }
        choose("Restableix la vista")
        compose.runOnIdle { assertEquals(WatchDisplay(), display.value) }
        assertTrue(checked.isEmpty() && selected.isEmpty())
    }

    @Test fun hiddenPurchasesCanStillBeReturnedWithoutChangingThePreference() {
        val done = milk.copy(checked = true)
        display.value = WatchDisplay(bought = BoughtView.HIDDEN)
        state.value = WatchState(snap.copy(items = listOf(done)), Link.READY)
        show()
        compose.onNodeWithText("Tot comprat").assertExists()
        compose.onNodeWithText("1 / 1").assertExists()
        compose.onNodeWithText("Llet").assertDoesNotExist()
        compose.onNodeWithText("Mostra els comprats").performClick()
        compose.onNodeWithText("Llet").assertIsEnabled().performClick()
        assertEquals(listOf(done), checked)
        assertEquals(BoughtView.HIDDEN, display.value.bought)
    }

    @Test fun displayPreferencesSurviveAReopenAndCanBeReset() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("watch_display_test", 0)
        try {
            val chosen = WatchDisplay(compact = true, notes = false, alphabetical = true, bought = BoughtView.END)
            chosen.save(prefs)
            assertEquals(chosen, WatchDisplay.read(context.getSharedPreferences("watch_display_test", 0)))
            prefs.edit().putString("bought", "unknown").apply()
            assertEquals(BoughtView.PHONE, WatchDisplay.read(prefs).bought)
            WatchDisplay().save(prefs)
            assertEquals(WatchDisplay(), WatchDisplay.read(prefs))
        } finally { prefs.edit().clear().apply() }
    }

    @Test fun previewingOfflineDoesNotChangeThePhoneAndResumingFollowsIt() {
        state.value = WatchState(snap, Link.OFFLINE)
        show()
        compose.onNodeWithText("Casa").performClick()
        compose.onNodeWithText("Mercat").performClick()
        compose.onNodeWithText("Pa").assertIsNotEnabled()
        assertTrue(selected.isEmpty())
        assertTrue(checked.isEmpty())
        // A periodic reconnect attempt must not kick the user out of a saved list.
        compose.runOnIdle { state.value = WatchState(snap, Link.CHECKING) }
        compose.onNodeWithText("Pa").assertIsNotEnabled()
        compose.runOnIdle { state.value = WatchState(snap, Link.READY) }
        compose.onNodeWithText("Casa").assertExists()
        compose.onNodeWithText("Llet").assertIsEnabled()
        assertTrue(selected.isEmpty())
    }

    @Test fun phoneLanguageAndReadOnlyPermissionApplyWithoutRestart() {
        state.value = WatchState(snap.copy(canCheck = false), Link.READY)
        show()
        compose.onNodeWithText("Només lectura").assertExists()
        compose.onNodeWithText("Llet").assertIsNotEnabled()
        compose.runOnIdle {
            state.value = WatchState(snap.copy(canCheck = false, directory = directory.copy(language = "es")), Link.READY)
        }
        compose.onNodeWithText("Solo lectura").assertExists()
        compose.onNodeWithText("Només lectura").assertDoesNotExist()
    }

    @Test fun changingPhoneLanguageWhilePickingAListKeepsThePickerOpen() {
        show()
        compose.onNodeWithText("Casa").performClick()
        val titles = mapOf(
            "ca" to "Les meves llistes", "es" to "Mis listas", "en" to "My lists",
            "fr" to "Mes listes", "it" to "Le mie liste", "de" to "Meine Listen",
            "pt" to "Minhas listas", "tr" to "Listelerim", "ru" to "Мои списки",
            "zh" to "我的清单", "ja" to "マイリスト", "ko" to "내 목록",
            "hi" to "मेरी सूचियाँ", "bn" to "আমার তালিকা", "ar" to "قوائمي",
        )
        for ((language, title) in titles) {
            compose.runOnIdle {
                state.value = WatchState(snap.copy(directory = directory.copy(language = language)), Link.READY)
            }
            compose.onNodeWithText(title).assertExists()
        }
        compose.onNodeWithText("Casa").performClick()
        assertTrue(selected.isEmpty())
        compose.onNodeWithText("Llet").assertIsEnabled()
    }

    @Test fun offlinePickerDistinguishesUnopenedFromEmptyLists() {
        val more = directory.copy(lists = listOf(home, market.copy(cached = null),
            WatchList("c", "Feina", cached = emptyList())))
        state.value = WatchState(snap.copy(directory = more), Link.OFFLINE)
        show()
        compose.onNodeWithText("Casa").performClick()
        compose.onNodeWithText("Mercat").assertIsNotEnabled()
        compose.onNodeWithText("Cal el mòbil").assertExists()
        compose.onNodeWithText("Feina").assertIsEnabled().performClick()
        compose.onNodeWithText("La llista és buida").assertExists()
        assertTrue(selected.isEmpty())
    }

    @Test fun serverFailureStillAllowsLocalPurchasesButPhoneLossDoesNot() {
        state.value = WatchState(snap.copy(serverUnavailable = true), Link.READY)
        show()
        compose.onNodeWithText("Desat al mòbil · sense servidor").assertExists()
        compose.onNodeWithText("Llet").assertIsEnabled().performClick()
        assertEquals(listOf(milk), checked)
        compose.runOnIdle { state.value = state.value.copy(link = Link.OFFLINE) }
        compose.onNodeWithText("Mòbil desconnectat").assertExists()
        compose.onNodeWithText("Llet").assertIsNotEnabled()
    }

    @Test fun anUnconfirmedTapCannotBeSentTwiceOrChangeLists() {
        state.value = WatchState(snap, Link.READY, mapOf("milk" to PendingCheck(true)))
        show()
        compose.onNodeWithText("Casa").assertIsNotEnabled()
        compose.onNodeWithText("Llet").assertIsNotEnabled()
        compose.onNodeWithText("Enviant…").assertExists()
        compose.onNodeWithText("Actualitza").assertDoesNotExist()
    }

    @Test fun dataMapRetainsSettingsAndUsesAssetsOnlyAboveTheByteLimit() = runBlocking {
        val encoder = WearTransfer.Encoder()
        val request = encoder.encode(snap)
        assertTrue(request.assets.isEmpty())
        val map = DataMap.fromByteArray(request.data!!)
        assertEquals(snap, WearTransfer.decode(map, "phone") { error("Unexpected asset") })
        val rows = List(750) { WItem("i$it", "Tomàquet 🍅 $it", quantity = "500 g", note = "Llarg".repeat(12)) }
        val full = snap.copy(items = rows, directory = directory.copy(lists = listOf(home, market.copy(cached = rows))))
        val large = encoder.dataMap(full)
        assertNotNull(large.dataMap.getAsset(WearPaths.KEY_ITEMS_ASSET))
        assertNotNull(large.dataMap.getAsset(WearPaths.KEY_DIRECTORY_ASSET))
        val changed = encoder.dataMap(full.copy(items = listOf(milk.copy(checked = true)))).dataMap
        assertSame(large.dataMap.getAsset(WearPaths.KEY_DIRECTORY_ASSET), changed.getAsset(WearPaths.KEY_DIRECTORY_ASSET))
        assertNull(changed.getAsset(WearPaths.KEY_ITEMS_ASSET))
        val smaller = encoder.dataMap(snap).dataMap
        assertNull(smaller.getAsset(WearPaths.KEY_DIRECTORY_ASSET))
        assertEquals(snap, WearTransfer.decode(smaller, "phone") { error("Stale directory") })
        val encoded = large.asPutDataRequest()
        // The Play services wire format assigns numeric keys to the assets.
        assertEquals(2, encoded.assets.size)
        assertTrue(encoded.data!!.size < 100_000)
    }
}
