package com.bor_devs.shoplist.wear.presentation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.bor_devs.shoplist.wear.*
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

class WearMainActivity : ComponentActivity() {
    private val dataClient by lazy { Wearable.getDataClient(this) }
    private val messageClient by lazy { Wearable.getMessageClient(this) }
    private val nodeClient by lazy { Wearable.getNodeClient(this) }
    private val capabilities by lazy { Wearable.getCapabilityClient(this) }
    private var request: Job? = null
    private var heartbeat: Job? = null

    private val phoneListener = CapabilityClient.OnCapabilityChangedListener { info ->
        val snapshot = WearRepo.state.value.snapshot
        when {
            info.nodes.isNotEmpty() -> refresh()
            snapshot?.directory != null -> {
                request?.cancel()
                WearRepo.connection(Link.OFFLINE)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preferences = getSharedPreferences("watch_display", MODE_PRIVATE)
        setContent {
            val state by WearRepo.state.collectAsStateWithLifecycle()
            var display by remember { mutableStateOf(WatchDisplay.read(preferences)) }
            WearApp(state, { check(state, it) }, { select(state, it) }, ::refresh, display) {
                display = it
                it.save(preferences)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        capabilities.addListener(phoneListener, WearPaths.PHONE)
        refresh()
        heartbeat = lifecycleScope.launch {
            while (true) {
                delay(45_000)
                val state = WearRepo.state.value
                if (state.link != Link.READY) refresh()
                else if (state.snapshot?.directory != null) {
                    send(WearPaths.VISIBLE, ByteArray(0), state.snapshot.source) {
                        if (WearRepo.state.value.snapshot?.source == state.snapshot.source) WearRepo.connection(Link.OFFLINE)
                    }
                }
            }
        }
    }

    override fun onPause() {
        heartbeat?.cancel()
        capabilities.removeListener(phoneListener, WearPaths.PHONE)
        super.onPause()
    }

    private fun refresh() {
        val state = WearRepo.state.value
        if (state.selecting != null || state.sending.isNotEmpty()) return
        request?.cancel()
        WearRepo.connection(Link.CHECKING)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val buffer = dataClient.dataItems.await()
                try {
                    buffer.forEach { readSnapshot(dataClient, it, live = false) }
                } finally {
                    buffer.release()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A live request can succeed even when no cached item exists.
            }
        }
        request = lifecycleScope.launch {
            try {
                withTimeoutOrNull(9_000) {
                    val phone = findPhone() ?: return@withTimeoutOrNull
                    messageClient.sendMessage(phone.id, WearPaths.REQUEST, ByteArray(0)).await()
                    delay(8_000)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The watch can keep browsing the phone's last saved lists.
            }
            if (WearRepo.state.value.link == Link.CHECKING) WearRepo.connection(Link.OFFLINE)
        }
    }

    private suspend fun findPhone(): Node? {
        val current = WearRepo.state.value.snapshot?.source
        val phones = try {
            capabilities.getCapability(WearPaths.PHONE, CapabilityClient.FILTER_REACHABLE).await().nodes
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptySet()
        }
        // Older phones don't advertise a capability. Only the harmless
        // initial request can use this fallback. Writes require a source id.
        val nodes = phones.ifEmpty { nodeClient.connectedNodes.await().toSet() }
        return nodes.find { it.id == current } ?: nodes.find { it.isNearby } ?: nodes.firstOrNull()
    }

    private fun check(state: WatchState, item: WItem) {
        val snap = state.snapshot ?: return
        val attempt = WearRepo.sending(state, item) ?: return
        val modern = snap.listId.isNotBlank()
        val path = if (modern) WearPaths.CHECK else WearPaths.TOGGLE
        val payload = if (modern) WatchCheck(snap.listId, item.id, attempt.checked).encode() else item.id.toByteArray()
        send(path, payload, snap.source) { WearRepo.fail(item.id, attempt) }
        lifecycleScope.launch {
            delay(10_000)
            WearRepo.fail(item.id, attempt)
        }
    }

    private fun select(state: WatchState, id: String) {
        val attempt = WearRepo.selecting(state, id) ?: return
        send(WearPaths.SELECT, attempt.command.encode(), state.snapshot?.source) { WearRepo.fail(attempt) }
        lifecycleScope.launch {
            delay(10_000)
            WearRepo.fail(attempt)
        }
    }

    private fun send(path: String, payload: ByteArray, source: String?, failed: () -> Unit) {
        if (source.isNullOrBlank()) {
            failed()
            return
        }
        messageClient.sendMessage(source, path, payload).addOnFailureListener { failed() }
    }
}
