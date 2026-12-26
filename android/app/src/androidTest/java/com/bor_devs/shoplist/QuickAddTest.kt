package com.bor_devs.shoplist

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.bor_devs.shoplist.domain.*
import com.bor_devs.shoplist.ui.components.ProductActions
import com.bor_devs.shoplist.ui.components.QuickAddBar
import com.bor_devs.shoplist.ui.i18n.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class QuickAddTest {
    @get:Rule val compose = createComposeRule()
    private val purchases = mutableListOf<List<QuickDraft>>()
    private val categories = mapOf(
        "dairy" to Category("dairy", "🥛", listOf(LocalizedItem("Leche", "Llet", "Milk"))),
        "other" to Category("other", "📦"),
    )
    private var edited: String? = null
    private fun setup(items: List<ShopItem> = emptyList()) {
        val commands = ProductActions(
            createProduct = { _, _, _ -> }, createCategory = {}, details = {},
            quickAdd = { purchases.add(it); ProductCommandResult(CommandStatus.SAVED_LOCAL) },
            editProduct = { edited = it.id }, removeItem = {}, hideProduct = { _, _ -> }, addProduct = { _, _ -> },
        )
        val catalog = QuickCatalog(categories, emptySet(), Lang.CA, items)
        compose.setContent {
            CompositionLocalProvider(LocalAppLang provides Lang.CA, LocalStrings provides stringsFor(Lang.CA)) {
                MaterialTheme { QuickAddBar(catalog, items, commands, true) }
            }
        }
    }

    @Test fun consecutiveEntriesParseQuantitiesAndNotes() {
        setup()
        val field = compose.onNodeWithContentDescription(actions(Lang.CA).quick)
        field.performClick().performTextInput("2 L de llet # sencera")
        compose.onNodeWithText("2 L").assertExists()
        field.performImeAction()
        compose.waitUntil(5000) { purchases.size == 1 }
        field.performTextInput("3 pans")
        field.performImeAction()
        compose.waitUntil(5000) { purchases.size == 2 }
        assertEquals(QuickDraft("Llet", "dairy", "2 L", "sencera"), purchases.first().single())
        assertEquals("pans", purchases.last().single().name)
    }

    @Test fun pasteRequiresReviewAndSkipsExistingItemsAndDuplicates() {
        setup(listOf(ShopItem("one", "Milk")))
        val a = actions(Lang.CA)
        compose.onNodeWithContentDescription(a.paste).performClick()
        compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("Leche\n2 pans\npans\nPaper")
        compose.onNodeWithText(a.review + " · 2 / 4").assertExists()
        assertTrue(purchases.isEmpty())
        compose.onNodeWithText(a.addCount.replace("{n}", "2")).performClick()
        compose.waitUntil(5000) { purchases.size == 1 }
        assertEquals(listOf("pans", "Paper"), purchases.single().map { it.name })
    }

    @Test fun existingItemOpensTheEditorWithoutCreatingADuplicate() {
        setup(listOf(ShopItem("old", "Milk")))
        val field = compose.onNodeWithContentDescription(actions(Lang.CA).quick)
        field.performClick().performTextInput("llet")
        field.performImeAction()
        compose.waitUntil(5000) { edited == "old" }
        assertTrue(purchases.isEmpty())
    }
}
