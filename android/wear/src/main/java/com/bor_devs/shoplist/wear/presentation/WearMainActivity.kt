package com.bor_devs.shoplist.wear.presentation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import com.bor_devs.shoplist.wear.*
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Mint = Color(0xFF40DDA9)
private val Ink = Color(0xFF062C21)

class WearMainActivity : ComponentActivity() {
    private val dataClient by lazy { Wearable.getDataClient(this) }
    private val messageClient by lazy { Wearable.getMessageClient(this) }
    private val nodeClient by lazy { Wearable.getNodeClient(this) }
    private var request = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by WearRepo.state.collectAsStateWithLifecycle()
            WearApp(state, ::check, ::refresh)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val attempt = ++request
        WearRepo.connection(Link.CHECKING)
        dataClient.dataItems.addOnSuccessListener { buffer ->
            try {
                buffer.forEach { readSnapshot(it, live = false) }
            } finally {
                buffer.release()
            }
        }
        send(WearPaths.REQUEST, ByteArray(0), null) {
            if (request == attempt && WearRepo.state.value.link == Link.CHECKING) WearRepo.connection(Link.OFFLINE)
        }
        lifecycleScope.launch {
            delay(6_000)
            if (request == attempt && WearRepo.state.value.link == Link.CHECKING) WearRepo.connection(Link.OFFLINE)
        }
    }

    private fun check(item: WItem) {
        val state = WearRepo.state.value
        val snap = state.snapshot ?: return
        val attempt = WearRepo.sending(state, item) ?: return
        val modern = snap.listId.isNotBlank()
        val path = if (modern) WearPaths.CHECK else WearPaths.TOGGLE
        val payload = if (modern) WatchCheck(snap.listId, item.id, attempt.checked).encode() else item.id.toByteArray()
        send(path, payload, snap.source) { WearRepo.fail(item.id, attempt) }
        lifecycleScope.launch {
            delay(8_000)
            WearRepo.fail(item.id, attempt)
        }
    }

    private fun send(path: String, payload: ByteArray, source: String?, failed: () -> Unit) {
        nodeClient.connectedNodes.addOnSuccessListener(this) { nodes ->
            val targets = nodes.filter { source == null || it.id == source }
            if (targets.isEmpty()) failed()
            for (node in targets) {
                messageClient.sendMessage(node.id, path, payload).addOnFailureListener(this) { failed() }
            }
        }.addOnFailureListener(this) { failed() }
    }
}

@Composable
internal fun WearApp(state: WatchState, onCheck: (WItem) -> Unit, refresh: () -> Unit) {
    val snap = state.snapshot
    val listState = rememberScalingLazyListState()
    val rows = snap?.items.orEmpty()
    val (bought, pending) = rows.partition { it.checked }
    val ready = state.link == Link.READY

    MaterialTheme {
        Scaffold(
            timeText = { TimeText() },
            vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
            positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
        ) {
            ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                item {
                    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(snap?.listName ?: "Haul", style = MaterialTheme.typography.title3,
                            color = Mint, maxLines = 1, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
                        if (rows.isNotEmpty()) Text("${bought.size}/${rows.size}", style = MaterialTheme.typography.caption1)
                    }
                }
                if (!ready) {
                    item {
                        Text(stringResource(when {
                            state.link == Link.CHECKING -> R.string.connecting
                            state.link == Link.FAILED -> R.string.not_confirmed
                            snap == null -> R.string.open_phone
                            else -> R.string.offline
                        }), style = MaterialTheme.typography.body2, textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 4.dp, horizontal = 6.dp))
                    }
                    if (state.link != Link.CHECKING) item { RefreshChip(R.string.retry, refresh) }
                } else if (snap?.canCheck == false) {
                    item { Text(stringResource(R.string.read_only), style = MaterialTheme.typography.caption1) }
                }
                if (snap != null && pending.isEmpty()) {
                    item { Text(stringResource(if (rows.isEmpty()) R.string.empty else R.string.done),
                        style = MaterialTheme.typography.body2, textAlign = TextAlign.Center) }
                }
                items(pending, key = { it.id }) { row -> ProductChip(row, state, onCheck) }
                if (bought.isNotEmpty()) {
                    item { Text(stringResource(R.string.bought), color = Mint, style = MaterialTheme.typography.caption1) }
                    items(bought, key = { it.id }) { row -> ProductChip(row, state, onCheck) }
                }
                if (ready) item { RefreshChip(R.string.refresh, refresh) }
            }
        }
    }
}

@Composable
private fun RefreshChip(label: Int, refresh: () -> Unit) {
    Chip(onClick = refresh, label = {
        Text(stringResource(label), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 2)
    }, colors = ChipDefaults.chipColors(backgroundColor = Mint, contentColor = Ink),
        modifier = Modifier.fillMaxWidth(.9f))
}

@Composable
private fun ProductChip(row: WItem, state: WatchState, onCheck: (WItem) -> Unit) {
    val caption = if (row.id in state.sending) stringResource(R.string.pending)
        else listOf(row.quantity, row.note).filter(String::isNotBlank).joinToString(" · ")
    val action = stringResource(if (row.checked) R.string.uncheck else R.string.check)
    Chip(
        onClick = { onCheck(row) },
        enabled = state.canSend(row),
        label = { Text(row.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = if (caption.isEmpty()) null else {
            { Text(caption, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        },
        icon = { Text(if (row.checked) "✓" else "○", color = Mint, style = MaterialTheme.typography.title3) },
        colors = ChipDefaults.secondaryChipColors(),
        modifier = Modifier.fillMaxWidth().semantics { role = Role.Button; stateDescription = action },
    )
}
