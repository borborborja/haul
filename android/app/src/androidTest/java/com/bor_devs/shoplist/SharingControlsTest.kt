package com.bor_devs.shoplist

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.bor_devs.shoplist.data.prefs.SettingsDataStore
import com.bor_devs.shoplist.di.AppModule
import com.bor_devs.shoplist.domain.*
import com.bor_devs.shoplist.ui.components.ActivateSync
import com.bor_devs.shoplist.ui.components.syncDisplay
import com.bor_devs.shoplist.ui.i18n.*
import com.bor_devs.shoplist.ui.settings.SharingButtons
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SharingControlsTest {
    @get:Rule val compose = createComposeRule()
    private val t = stringsFor(Lang.CA)
    private val server = "https://compra.example.test"
    private val owner = SavedList("a", "Casa")
    private val settings by lazy {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { SettingsDataStore(context, AppModule.provideJson()).snapshot() }.copy(
            serverUrl = server, activeListId = owner.id, lists = listOf(owner), listName = owner.name,
            auth = AuthState(isLoggedIn = true, userId = "me", email = "prova@example.test"),
        )
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalAppLang provides Lang.CA, LocalStrings provides t) {
                MaterialTheme { Column { content() } }
            }
        }
    }

    @Test fun sharingActionsAreDisabledLocallyAndFollowTheConfirmedRoleAndQueue() {
        val list = mutableStateOf(owner)
        val sync = mutableStateOf(SyncState())
        val pending = mutableStateOf(0)
        var links = 0
        var members = 0
        show {
            val view = syncDisplay(actions(Lang.CA), list.value, server, sync.value, false,
                emptyList(), 0, pending.value, null)
            SharingButtons(view, { links++ }, { members++ })
        }
        compose.onNodeWithText(t.publicLink).assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText(t.members).assertIsDisplayed().assertIsNotEnabled()
        compose.runOnIdle {
            list.value = SavedList("a", "Casa", recordId = "remote")
            sync.value = SyncState(true, recordId = "remote", lastSync = 1, transport = Transport.POLLING)
            pending.value = 2
        }
        compose.onNodeWithText(t.publicLink).assertIsNotEnabled()
        compose.onNodeWithText(t.members).assertIsNotEnabled()
        compose.runOnIdle { pending.value = 0 }
        compose.onNodeWithText(t.publicLink).assertIsEnabled().performClick()
        compose.onNodeWithText(t.members).assertIsEnabled().performClick()
        compose.runOnIdle { list.value = list.value.copy(role = "admin") }
        compose.onNodeWithText(t.publicLink).assertIsNotEnabled()
        compose.onNodeWithText(t.members).assertIsEnabled()
        compose.runOnIdle { list.value = list.value.copy(role = "guest") }
        compose.onNodeWithText(t.publicLink).assertDoesNotExist()
        compose.onNodeWithText(t.members).assertDoesNotExist()
        assertEquals(1, links)
        assertEquals(1, members)
    }

    @Test fun anUploadRequiresExplicitConfirmationForThisServerAccountAndList() {
        val current = mutableStateOf(settings)
        val stage = mutableStateOf(Activation.IDLE)
        var activated = 0
        show {
            ActivateSync(current.value, stage.value, busy = false, onActivate = {
                activated++
                stage.value = Activation.CREATING
            }, onSettings = {})
        }
        val activate = "Activa la sincronització"
        compose.onNodeWithText(activate).performClick()
        compose.onNodeWithText("Vols sincronitzar «Casa»?").assertExists()
        compose.onNodeWithText(server).assertExists()
        compose.onNodeWithText("prova@example.test").assertExists()
        compose.onNodeWithText("historial de compra", substring = true).assertExists()
        compose.onNodeWithText("La llista serà privada", substring = true).assertExists()
        compose.onNodeWithText(t.cancel).performClick()
        assertEquals(0, activated)
        compose.onNodeWithText(activate).performClick()
        // A switch from the watch invalidates the pending phone confirmation.
        compose.runOnIdle {
            current.value = settings.copy(activeListId = "b", lists = listOf(SavedList("b", "Mercat")), listName = "Mercat")
        }
        compose.onNode(isDialog()).assertDoesNotExist()
        assertEquals(0, activated)
        compose.onNodeWithText(activate).performClick()
        compose.onNodeWithText("Vols sincronitzar «Mercat»?").assertExists()
        compose.onNode(hasText(activate) and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithText("S’està creant la llista", substring = true).assertExists()
        compose.onNodeWithText(activate).assertDoesNotExist()
        assertEquals(1, activated)
        compose.runOnIdle { stage.value = Activation.OFFLINE }
        compose.onNodeWithText("La llista està desada aquí", substring = true).assertExists()
        compose.onNodeWithText(activate).assertIsEnabled()
    }

    @Test fun aGuestCanSeeHowToAssociateTheListWithAnAccountBeforeCreatingIt() {
        val signedOut = settings.copy(auth = AuthState())
        var login = false
        show { ActivateSync(signedOut, Activation.IDLE, false, { fail("unexpected upload") }, { login = true }) }
        compose.onNodeWithText("Activa la sincronització").performClick()
        compose.onNodeWithText("Sessió de convidat", substring = true).assertExists()
        compose.onNodeWithText(t.cancel).performClick()
        compose.onNodeWithText(t.login).performClick()
        assertTrue(login)
    }
}
