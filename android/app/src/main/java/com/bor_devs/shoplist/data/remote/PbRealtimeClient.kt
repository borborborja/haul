package com.bor_devs.shoplist.data.remote

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.util.concurrent.TimeUnit
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

data class RealtimeEvent(val collection: String, val action: String, val record: JsonObject)

/**
 * PocketBase realtime over SSE. Connects to /api/realtime, captures the
 * clientId from the PB_CONNECT event, then POSTs the subscription set. Record
 * events are filtered by active list on the server and checked again locally.
 * A new positive epoch means the subscription is live and a catch-up is due.
 */
@Singleton
class PbRealtimeClient @Inject constructor(
    baseHttp: OkHttpClient,
    private val client: PocketBaseClient,
) {
    private val sseHttp: OkHttpClient = baseHttp.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS) // SSE stream stays open
        .retryOnConnectionFailure(true)
        .build()

    private val _events = MutableSharedFlow<RealtimeEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<RealtimeEvent> = _events

    private val _epoch = MutableStateFlow(0L)
    val epoch: StateFlow<Long> = _epoch

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var eventSource: EventSource? = null
    private var reconnectJob: Job? = null
    private var attempt = 0
    private var clientId: String? = null
    @Volatile private var generation = 0L

    @Volatile private var subscriptions: List<String> = emptyList()
    @Volatile private var running = false

    @Synchronized
    fun start(listId: String) {
        reconnectJob?.cancel()
        attempt = 0
        val query = buildJsonObject { put("query", buildJsonObject { put("filter", "list = \"$listId\"") }) }
        val suffix = "/*?options=" + URLEncoder.encode(query.toString(), "UTF-8").replace("+", "%20")
        subscriptions = listOf("shopping_items", "list_categories", "list_items",
            "list_disabled_products", "list_disabled_categories").map { it + suffix } +
            listOf("shopping_lists/$listId", "list_members/*")
        running = true
        connect()
    }

    @Synchronized
    fun networkChanged(online: Boolean) {
        if (!running) return
        reconnectJob?.cancel()
        generation++
        eventSource?.cancel()
        _epoch.value = 0
        if (online) {
            attempt = 0
            connect()
        }
    }

    @Synchronized
    fun stop() {
        _epoch.value = 0
        running = false
        generation++
        reconnectJob?.cancel()
        eventSource?.cancel()
        eventSource = null
        clientId = null
    }

    @Synchronized
    private fun connect() {
        val target = client.endpoint
        if (!running || target.baseUrl.isBlank()) return
        _epoch.value = 0
        val connection = ++generation
        eventSource?.cancel()
        val req = Request.Builder()
            .url(target.baseUrl + "/api/realtime")
            .header("Accept", "text/event-stream")
            .apply { target.token?.let { header("Authorization", it) } }
            .build()
        eventSource = EventSources.createFactory(sseHttp).newEventSource(req, listener(connection))
    }

    @Synchronized
    private fun scheduleReconnect(connection: Long) {
        if (connection != generation || !running) return
        val retry = ++generation
        _epoch.value = 0
        eventSource?.cancel()
        reconnectJob?.cancel()
        val backoff = minOf(30_000L, 1_000L * (1L shl minOf(attempt, 5)))
        attempt++
        reconnectJob = scope.launch {
            delay(backoff)
            if (running && retry == generation) connect()
        }
    }

    private fun submitSubscriptions(connection: Long) {
        val id = clientId ?: return
        val subs = subscriptions
        scope.launch {
            if (connection != generation || !running) return@launch
            runCatching {
                client.request("POST", "/api/realtime", buildJsonObject {
                    put("clientId", id)
                    put("subscriptions", buildJsonArray { subs.forEach { add(JsonPrimitive(it)) } })
                })
                synchronized(this@PbRealtimeClient) {
                    if (connection == generation && running) {
                        attempt = 0
                        _epoch.value = connection
                    }
                }
            }.onFailure { scheduleReconnect(connection) }
        }
    }

    private fun listener(connection: Long) = object : EventSourceListener() {
        override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
            if (connection != generation || !running) return
            if (data.isBlank()) return
            try {
                if (type == "PB_CONNECT") {
                    val obj = client.json.parseToJsonElement(data).jsonObject
                    clientId = obj["clientId"]?.jsonPrimitive?.content
                    submitSubscriptions(connection)
                    return
                }
                val msg = client.json.decodeFromString(RealtimeMessage.serializer(), data)
                val record = msg.record ?: return
                val collection = record["collectionName"]?.jsonPrimitive?.content ?: return
                // If the consumer is saturated, a reconnect closes the gap
                // with a delta rather than silently dropping a record.
                if (!_events.tryEmit(RealtimeEvent(collection, msg.action, record))) scheduleReconnect(connection)
            } catch (e: Exception) {
                Log.w(TAG, "Bad realtime event: ${e.message}")
            }
        }

        override fun onClosed(eventSource: EventSource) {
            scheduleReconnect(connection)
        }

        override fun onFailure(eventSource: EventSource, t: Throwable?, response: okhttp3.Response?) {
            scheduleReconnect(connection)
        }
    }

    companion object { private const val TAG = "PbRealtime" }
}
