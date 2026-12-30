package com.bor_devs.shoplist.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.bor_devs.shoplist.ui.components.ProductFlowHost
import com.bor_devs.shoplist.ui.components.SyncSheet
import com.bor_devs.shoplist.ui.i18n.LocalAppLang
import com.bor_devs.shoplist.ui.i18n.LocalStrings
import com.bor_devs.shoplist.ui.i18n.stringsFor
import com.bor_devs.shoplist.ui.i18n.effectiveLanguage
import com.bor_devs.shoplist.ui.list.MainScreen
import com.bor_devs.shoplist.ui.settings.SettingsScreen
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.bor_devs.shoplist.ui.theme.ShoppingListTheme
import com.bor_devs.shoplist.ui.theme.haulBackgroundBrush
import com.bor_devs.shoplist.ui.wizard.ServerWizardScreen

@Composable
fun AppRoot(vm: MainViewModel) {
    val settings by vm.settings.collectAsState()
    val request by vm.syncRequest.collectAsState()
    val requireAccount by vm.requireAccount.collectAsState()
    val registrationOpen by vm.registrationOpen.collectAsState()

    val activeListId by vm.activeListId.collectAsState()
    val savedScreens = rememberSaveableStateHolder()
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var openAccount by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showSettings) { showSettings = false }
    val context = LocalContext.current
    val appLang = remember(settings.appLang, context, LocalConfiguration.current) {
        settings.effectiveLanguage(context)
    }
    ShoppingListTheme(themeMode = settings.theme) {
        CompositionLocalProvider(
            LocalStrings provides stringsFor(appLang),
            LocalAppLang provides appLang,
        ) {
            ProductFlowHost(vm) { productActions ->
                Box(Modifier.fillMaxSize().background(haulBackgroundBrush())) {
                    Surface(
                        color = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        val needsAccount = requireAccount && settings.serverUrl.isNotBlank() && !settings.auth.isLoggedIn
                        when {
                            !settings.wizardDone -> ServerWizardScreen(vm) {}
                            needsAccount -> AuthGateScreen(vm, registrationOpen)
                            showSettings -> savedScreens.SaveableStateProvider("settings") {
                                SettingsScreen(vm, productActions, openAccount, onAccountShown = { openAccount = false }) {
                                    showSettings = false
                                }
                            }
                            else -> savedScreens.SaveableStateProvider("main:${settings.serverUrl}:${settings.auth.userId.orEmpty()}:$activeListId") {
                                MainScreen(vm, productActions) { showSettings = true }
                            }
                        }
                    }
                }
            }
            if (request != null && settings.wizardDone && (!requireAccount || settings.auth.isLoggedIn || settings.serverUrl.isBlank())) {
                SyncSheet(vm, request?.joinCode, onSettings = {
                    openAccount = true
                    showSettings = true
                }, onDismiss = vm::dismissSync)
            }
        }
    }
}
