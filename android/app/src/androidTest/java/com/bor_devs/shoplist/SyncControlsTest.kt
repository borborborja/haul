package com.bor_devs.shoplist

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.bor_devs.shoplist.domain.Lang
import com.bor_devs.shoplist.domain.Transport
import com.bor_devs.shoplist.ui.components.SyncStatusButton
import com.bor_devs.shoplist.ui.i18n.LocalAppLang
import com.bor_devs.shoplist.ui.i18n.actions
import com.bor_devs.shoplist.ui.list.ListRefreshBox
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalMaterial3Api::class)
class SyncControlsTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var indicator: PullToRefreshState
    private val loading = mutableStateOf(false)
    private var calls = 0

    private fun list(enabled: Boolean = true, immediate: Boolean = true) {
        compose.setContent {
            MaterialTheme {
                indicator = rememberPullToRefreshState()
                ListRefreshBox(enabled, loading.value, onRefresh = {
                    calls++
                    loading.value = true
                    if (immediate) loading.value = false
                }, modifier = Modifier.fillMaxSize(), state = indicator) {
                    Column(Modifier.fillMaxSize().testTag("shopping").verticalScroll(rememberScrollState())) {
                        Spacer(Modifier.fillMaxWidth().height(1600.dp))
                    }
                }
            }
        }
    }

    private fun pull() {
        compose.onNodeWithTag("shopping").performTouchInput { swipeDown() }
        compose.waitForIdle()
    }

    @Test fun anInstantRefreshReturnsTheIndicatorToRestAfterEveryGesture() {
        list()
        repeat(2) { index ->
            pull()
            compose.runOnIdle {
                assertEquals(index + 1, calls)
                assertEquals(0f, indicator.distanceFraction, .01f)
            }
        }
    }

    @Test fun aLongRefreshStaysVisibleUntilTheServerReplies() {
        list(immediate = false)
        pull()
        compose.runOnIdle {
            assertEquals(1, calls)
            assertEquals(1f, indicator.distanceFraction, .01f)
            loading.value = false
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0f, indicator.distanceFraction, .01f) }
    }

    @Test fun pullingALocalListDoesNotRequestAServer() {
        list(enabled = false)
        pull()
        compose.runOnIdle {
            assertEquals(0, calls)
            assertEquals(0f, indicator.distanceFraction, .01f)
        }
    }

    @Test fun aLongStatusCannotHideThePendingCount() = checkPendingButton(compact = false)

    @Test fun aNarrowHeaderPreservesTheAccessibleStatusAndCount() = checkPendingButton(compact = true)

    private fun checkPendingButton(compact: Boolean) {
        val a = actions(Lang.CA)
        compose.setContent {
            CompositionLocalProvider(LocalAppLang provides Lang.CA) {
                MaterialTheme {
                    Box(Modifier.width(126.dp)) {
                        SyncStatusButton(a.offline, Transport.OFFLINE, 100, compact) { calls++ }
                    }
                }
            }
        }
        compose.onNodeWithText("100", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription(a.pending.replace("{n}", "100"), substring = true)
            .assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals(1, calls) }
    }
}
