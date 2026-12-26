package com.bor_devs.shoplist.ui.list

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListRefreshBox(
    enabled: Boolean,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    state: PullToRefreshState = rememberPullToRefreshState(),
    content: @Composable BoxScope.() -> Unit,
) {
    if (!enabled) {
        Box(modifier, content = content)
        return
    }
    // Material 3 hides the indicator on a true → false transition. A quick
    // delta or an offline return can finish between two frames. Latch only
    // the UI for one frame and start the real refresh immediately.
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(pulled) {
        if (pulled) {
            withFrameNanos { }
            pulled = false
        }
    }
    PullToRefreshBox(
        isRefreshing = refreshing || pulled,
        onRefresh = {
            pulled = true
            onRefresh()
        },
        modifier = modifier,
        state = state,
        content = content,
    )
}
