package com.bor_devs.shoplist

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.bor_devs.shoplist.data.prefs.ListScope
import com.bor_devs.shoplist.data.remote.DirectoryList
import com.bor_devs.shoplist.data.remote.PbException
import com.bor_devs.shoplist.data.repo.RemovalPlan
import com.bor_devs.shoplist.domain.Lang
import com.bor_devs.shoplist.domain.SavedList
import com.bor_devs.shoplist.ui.components.EditListDialog
import com.bor_devs.shoplist.ui.components.ListSwitcherSheet
import com.bor_devs.shoplist.ui.components.RemoveListDialog
import com.bor_devs.shoplist.ui.i18n.LocalAppLang
import com.bor_devs.shoplist.ui.i18n.LocalStrings
import com.bor_devs.shoplist.ui.i18n.stringsFor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ListManagementTest {
    @get:Rule val compose = createComposeRule()
    private val t = stringsFor(Lang.CA)
    private val list = SavedList("id", "Casa", recordId = "remote")
    private val scope = ListScope("https://example.test", "user", list.id, list.recordId)
    private val admin = RemovalPlan(scope, false, true, DirectoryList("remote", "member", "admin"))

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalAppLang provides Lang.CA, LocalStrings provides t) {
                MaterialTheme { content() }
            }
        }
    }

    @Test fun adminDefaultsToLeavingOnlyTheAccount() {
        var answer: Boolean? = null
        show { RemoveListDialog(list, false, { admin }, { _, all -> answer = all }, {}) }
        compose.onNodeWithText("Els altres membres la continuaran veient", substring = true).assertExists()
        compose.onNode(isToggleable()).assertIsOff()
        compose.onNodeWithText("Treu-la del meu compte").performClick()
        compose.runOnIdle { assertEquals(false, answer) }
    }

    @Test fun globalRemovalHasASeparateWarningAndMustBeRecheckedAfterFailure() {
        var attempts = 0
        show { RemoveListDialog(list, false, { admin }, { _, all ->
            assertTrue(all)
            attempts++
            if (attempts == 1) throw PbException(409, "Expired")
        }, {}) }
        repeat(2) { index ->
            compose.onNode(isToggleable()).assertIsOff().performClick()
            compose.onNodeWithText("Tothom perdrà la llista", substring = true).assertExists()
            compose.onNodeWithText("Treu-la del meu compte").assertDoesNotExist()
            compose.onNode(hasText("Esborra per a tothom") and !isToggleable()).performClick()
            if (index == 0) compose.onNodeWithText("Torna-ho a provar").performClick()
        }
        compose.runOnIdle { assertEquals(2, attempts) }
    }

    @Test fun aFreshGuestRoleOverridesCachedOwnership() {
        val guest = admin.copy(account = false, access = DirectoryList("remote", "fresh", "guest"))
        var answer: Boolean? = null
        show { RemoveListDialog(list, false, { guest }, { _, all -> answer = all }, {}) }
        compose.onNodeWithText("Esborra per a tothom").assertDoesNotExist()
        compose.onNodeWithText("Surt de la llista").performClick()
        compose.runOnIdle { assertEquals(false, answer) }
    }

    @Test fun localLastListCanBeRemovedAndHasNoAccountOptions() {
        val local = SavedList("id", "Casa")
        val plan = RemovalPlan(scope.copy(recordId = null), true, false, null)
        var removed = false
        show { RemoveListDialog(local, true, { plan }, { action, all -> removed = action.local && !all }, {}) }
        compose.onNodeWithText("Aquesta llista només és en aquest dispositiu", substring = true).assertExists()
        compose.onNodeWithText("Es crearà una llista local buida.").assertExists()
        compose.onNode(isToggleable()).assertDoesNotExist()
        compose.onNodeWithText(t.delete).performClick()
        compose.runOnIdle { assertTrue(removed) }
    }

    @Test fun anUnverifiedServerHasNoDestructiveButton() {
        show { RemoveListDialog(list, false, { throw PbException(426, "Upgrade") }, { _, _ -> fail() }, {}) }
        compose.onNodeWithText("Cal actualitzar el servidor", substring = true).assertExists()
        compose.onNodeWithText("Esborra per a tothom").assertDoesNotExist()
        compose.onNodeWithText("Treu-la del meu compte").assertDoesNotExist()
        compose.onNodeWithText("Torna-ho a provar").assertExists()
    }

    @Test fun switchingEmojiWorksWithAnEmptyNameAndKeepsExistingCustomEmojiSelectable() {
        var result: Pair<String?, String>? = null
        show { EditListDialog(list.copy(name = null, emoji = "🚀"), { name, emoji -> result = name to emoji }, {}) }
        compose.onNode(hasText("🚀") and isSelected()).assertExists()
        compose.onNodeWithText("🥕").performScrollTo().performClick()
        compose.onNodeWithText(t.save).performClick()
        compose.runOnIdle { assertEquals(null to "🥕", result) }
    }

    @Test fun inactiveEditingDoesNotSwitchListsAndGuestsCannotEdit() {
        val second = SavedList("two", "Festa", emoji = "🎁")
        var saved: Pair<String, String>? = null
        show {
            ListSwitcherSheet(listOf(list, second, SavedList("g", "Visita", role = "guest", recordId = "g1")),
                list.id, emptyMap(), { fail() }, { _, _ -> fail() }, scope.server, scope.userId,
                { error("Unexpected removal") }, { _, _ -> fail() }, { fail() },
                { target, _, _, emoji -> saved = target.listId to emoji }, {})
        }
        compose.onNodeWithContentDescription("Edita la llista · Visita").assertDoesNotExist()
        compose.onNodeWithContentDescription("Elimina la llista · Visita").assertExists()
        compose.onNodeWithContentDescription("Edita la llista · Festa").performClick()
        compose.onNodeWithText("🍞").performScrollTo().performClick()
        compose.onNodeWithText(t.save).performClick()
        compose.runOnIdle { assertEquals("two" to "🍞", saved) }
    }
}
