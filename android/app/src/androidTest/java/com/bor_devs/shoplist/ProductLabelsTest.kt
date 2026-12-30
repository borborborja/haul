package com.bor_devs.shoplist

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.bor_devs.shoplist.domain.AppMode
import com.bor_devs.shoplist.domain.Lang
import com.bor_devs.shoplist.domain.ShopItem
import com.bor_devs.shoplist.ui.components.GridItemCard
import com.bor_devs.shoplist.ui.components.ItemRow
import com.bor_devs.shoplist.ui.i18n.LocalStrings
import com.bor_devs.shoplist.ui.i18n.stringsFor
import com.bor_devs.shoplist.ui.widget.WidgetDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class ProductLabelsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun preferenceIsDurableAndCoversEveryProductLayout() = runBlocking<Unit> {
        val prefs = WidgetDatabase.settings(InstrumentationRegistry.getInstrumentation().targetContext)
        val previous = prefs.snapshot().showAddedBy
        val show = mutableStateOf(true)
        val row = ShopItem("one", "Pomes", addedBy = "Anna")
        try {
            compose.setContent {
                CompositionLocalProvider(LocalStrings provides stringsFor(Lang.CA)) {
                    MaterialTheme {
                        Column {
                            for (compact in listOf(false, true)) {
                                ItemRow(row, AppMode.PLANNING, "", show.value, compact,
                                    onToggle = {}, onDelete = {}, onEditNote = {}, onRemoveFromList = {}, onAddBack = {})
                            }
                            GridItemCard(row, "", show.value) {}
                        }
                    }
                }
            }
            compose.onAllNodesWithText("Afegit per Anna").assertCountEquals(3)
            prefs.setShowAddedBy(false)
            show.value = prefs.snapshot().showAddedBy
            assertFalse(show.value)
            compose.onAllNodesWithText("Afegit per Anna").assertCountEquals(0)
            compose.onAllNodesWithText("Pomes").assertCountEquals(3)
        } finally {
            prefs.setShowAddedBy(previous)
        }
    }
}
