package com.sixcy.randooom.nostr

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.math.min

data class RelayOkResult(
    val accepted: Boolean,
    val message: String,
    val timeout: Boolean = false,
    val sendFailed: Boolean = false
)

class NostrNativeClient(
    private val relays: List<String> = listOf(
        "wss://relay.damus.io",
        "wss://nos.lol",
        "wss://relay.primal.net",
        "wss://relay.snort.social",
        "wss://purplepag.es"
    )
) {
    interface Listener {
        fun onEvent(relay: String, eventJson: JSONObject)
        fun onRelayState(relay: String, connected: Boolean)
    }

    private data class QueryCollector(
        val subId: String,
        val events: MutableList<JSONObject> = mutableListOf(),
        val done: CompletableDeferred<List<JSONObject>> = CompletableDeferred()
    )

    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val connected = ConcurrentHashMap.newKeySet<String>()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val subscriptions = ConcurrentHashMap<String, String>()
    private val pendingPublishes = CopyOnWriteArrayList<String>()
    private val reconnectAttempts = ConcurrentHashMap<String, Int>()
    private val reconnecting = ConcurrentHashMap.newKeySet<String>()
    private val okWaiters = ConcurrentHashMap<String, CompletableDeferred<RelayOkResult>>()
    private val queryCollectors = ConcurrentHashMap<String, QueryCollector>()
    private val diagEventLabels = ConcurrentHashMap<String, String>()
    @Volatile private var closed = false

    fun addListener(listener: Listener) { listeners.add(listener) }
    fun removeListener(listener: Listener) { listeners.remove(listener) }

    fun markDiagnosticEvent(eventId: String?, label: String) {
        val id = eventId?.trim().orEmpty()
        if (id.isEmpty()) return
        diagEventLabels[id] = label
        // prevent unbounded growth
        if (diagEventLabels.size > 500) {
            val it = diagEventLabels.keys.iterator()
            var n = 0
            while (it.hasNext() && n < 100) { it.next(); it.remove(); n++ }
        }
    }

    fun connect() {
        closed = false
        relays.forEach { url -> connectRelay(url) }
    }

    fun relayUrls(): List<String> = relays.toList()

    private fun connectRelay(url: String) {
        if (closed) return
        if (connected.contains(url)) return
        if (!reconnecting.add(url)) return
        runCatching { sockets.remove(url)?.cancel() }
        try {
            val req = Request.Builder().url(url).build()
            client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    sockets[url] = webSocket
                    connected.add(url)
                    reconnecting.remove(url)
                    reconnectAttempts[url] = 0
                    listeners.forEach { runCatching { it.onRelayState(url, true) } }
                    subscriptions.forEach { (subId, filterJson) ->
                        runCatching { webSocket.send("""["REQ","$subId",$filterJson]""") }
                    }
                    flushPending(webSocket)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleMessage(url, text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    runCatching { webSocket.close(code, reason) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    sockets.remove(url)
                    connected.remove(url)
                    reconnecting.remove(url)
                    failPendingForRelay(url, "Koneksi relay terputus.")
                    listeners.forEach { runCatching { it.onRelayState(url, false) } }
                    scheduleReconnect(url)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    sockets.remove(url)
                    connected.remove(url)
                    reconnecting.remove(url)
                    failPendingForRelay(url, "Koneksi relay gagal.")
                    listeners.forEach { runCatching { it.onRelayState(url, false) } }
                    Log.w("NostrNativeClient", "Relay failure $url: ${t.message}")
                    scheduleReconnect(url)
                }
            })
        } catch (e: Exception) {
            connected.remove(url)
            reconnecting.remove(url)
            failPendingForRelay(url, "Koneksi relay gagal.")
            Log.w("NostrNativeClient", "Relay connect error $url: ${e.message}")
            scheduleReconnect(url)
        }
    }

    private fun failPendingForRelay(relay: String, message: String) {
        val prefix = "$relay|"
        okWaiters.entries.toList().forEach { (key, waiter) ->
            if (key.startsWith(prefix) && !waiter.isCompleted) {
                waiter.complete(RelayOkResult(accepted = false, message = message, sendFailed = true))
                okWaiters.remove(key)
            }
        }
    }

    private fun scheduleReconnect(url: String) {
        if (closed) return
        val attempt = (reconnectAttempts[url] ?: 0) + 1
        reconnectAttempts[url] = attempt
        val delayMs = min(30000L, 1500L * attempt)
        Thread {
            try {
                Thread.sleep(delayMs)
                if (!closed && !connected.contains(url)) connectRelay(url)
            } catch (_: Exception) {}
        }.apply { isDaemon = true; name = "nostr-v3-reconnect" }.start()
    }

    private fun flushPending(ws: WebSocket) {
        if (pendingPublishes.isEmpty()) return
        val copy = pendingPublishes.toList()
        for (msg in copy) {
            val ok = runCatching { ws.send(msg) }.getOrDefault(false)
            if (ok) pendingPublishes.remove(msg)
        }
    }

    private fun handleMessage(relay: String, text: String) {
        try {
            val arr = JSONArray(text)
            when (arr.optString(0)) {
                "EVENT" -> {
                    val subId = arr.optString(1, "")
                    val event = arr.optJSONObject(2) ?: return
                    val collector = queryCollectors[subId]
                    if (collector != null) {
                        synchronized(collector.events) { collector.events.add(event) }
                    }
                    listeners.forEach { runCatching { it.onEvent(relay, event) } }
                }
                "OK" -> {
                    val eventId = arr.optString(1, "")
                    val accepted = arr.optBoolean(2, false)
                    val message = arr.optString(3, "")
                    val waiter = okWaiters.remove("$relay|$eventId")
                    if (waiter != null && !waiter.isCompleted) {
                        waiter.complete(RelayOkResult(accepted = accepted, message = message))
                    }
                    val diagLabel = diagEventLabels.remove(eventId)
                    if (diagLabel != null) {
                        val levelMsg = "[RELAY_ACK] type=$diagLabel relay=$relay eventId=${eventId.take(12)} accepted=$accepted msg=$message"
                        if (accepted) Log.i("NostrRelay", levelMsg) else Log.w("NostrRelay", levelMsg)
                    }
                    Log.i("NostrNativeClient", "RELAY ACK (OK) from $relay: eventId=$eventId accepted=$accepted msg=$message")
                }
                "EOSE" -> {
                    // Biarkan timeout yang menyelesaikan agar event dari relay lain tetap terkumpul.
                    val subId = arr.optString(1, "")
                    queryCollectors[subId] ?: return
                }
                "NOTICE" -> {
                    val msg = arr.optString(1)
                    Log.w("NostrRelay", "[RELAY_NOTICE] relay=$relay msg=$msg")
                    Log.w("NostrNativeClient", "RELAY NOTICE from $relay: $msg")
                }
            }
        } catch (e: Exception) {
            Log.w("NostrNativeClient", "Bad message: ${e.message}")
        }
    }

    fun subscribe(subId: String, filterJson: String) {
        subscriptions[subId] = filterJson
        val msg = """["REQ","$subId",$filterJson]"""
        sockets.forEach { (url, ws) ->
            if (connected.contains(url)) runCatching { ws.send(msg) }
        }
    }

    fun unsubscribe(subId: String) {
        subscriptions.remove(subId)
        val msg = """["CLOSE","$subId"]"""
        sockets.forEach { (url, ws) ->
            if (connected.contains(url)) runCatching { ws.send(msg) }
        }
    }

    fun publish(eventJson: JSONObject) {
        val msg = JSONArray().put("EVENT").put(eventJson).toString()
        val eventId = eventJson.optString("id", "")
        val kind = eventJson.optInt("kind", 0)
        var sent = false
        sockets.forEach { (url, ws) ->
            if (connected.contains(url)) {
                val ok = runCatching { ws.send(msg) }.getOrDefault(false)
                if (ok) {
                    sent = true
                    Log.i("NostrNativeClient", "Published event kind=$kind id=$eventId to relay=$url")
                } else {
                    Log.w("NostrNativeClient", "Failed publishing event kind=$kind id=$eventId to relay=$url")
                }
            }
        }
        if (!sent) {
            pendingPublishes.add(msg)
            while (pendingPublishes.size > 200) pendingPublishes.removeAt(0)
            Log.w("NostrNativeClient", "No connected relays; queued event kind=$kind id=$eventId (connectedCount=${connected.size})")
            if (connected.isEmpty()) relays.forEach { connectRelay(it) }
        }
    }

    suspend fun publishAndAwaitOk(eventJson: JSONObject, timeoutMs: Long = 8000L): Map<String, RelayOkResult> = withContext(Dispatchers.IO) {
        val eventId = eventJson.optString("id", "").trim()
        val msg = JSONArray().put("EVENT").put(eventJson).toString()
        val targets = relays.toList()
        if (eventId.isBlank()) {
            return@withContext targets.associateWith { RelayOkResult(accepted = false, message = "ID event tidak valid.", sendFailed = true) }
        }

        val waiters = mutableMapOf<String, CompletableDeferred<RelayOkResult>>()
        targets.forEach { relay ->
            val d = CompletableDeferred<RelayOkResult>()
            waiters[relay] = d
            okWaiters["$relay|$eventId"] = d
        }

        for (relay in targets) {
            val ws = sockets[relay]
            val isConnected = connected.contains(relay) && ws != null
            if (!isConnected) {
                val waiter = waiters[relay]
                if (waiter != null && !waiter.isCompleted) {
                    waiter.complete(RelayOkResult(accepted = false, message = "Relay belum terhubung.", sendFailed = true))
                }
                okWaiters.remove("$relay|$eventId")
                connectRelay(relay)
                continue
            }
            val sent = runCatching { ws!!.send(msg) }.getOrDefault(false)
            if (!sent) {
                val waiter = waiters[relay]
                if (waiter != null && !waiter.isCompleted) {
                    waiter.complete(RelayOkResult(accepted = false, message = "Gagal mengirim ke relay.", sendFailed = true))
                }
                okWaiters.remove("$relay|$eventId")
            }
        }

        val results = mutableMapOf<String, RelayOkResult>()
        for ((relay, waiter) in waiters) {
            val result = withTimeoutOrNull(timeoutMs) { waiter.await() }
                ?: RelayOkResult(accepted = false, message = "Relay tidak merespons tepat waktu.", timeout = true)
            okWaiters.remove("$relay|$eventId")
            results[relay] = result
        }
        results
    }

    suspend fun queryEvents(filterJson: String, timeoutMs: Long = 8000L): List<JSONObject> = withContext(Dispatchers.IO) {
        val subId = "q-${UUID.randomUUID().toString().take(8)}"
        val collector = QueryCollector(subId)
        queryCollectors[subId] = collector

        val req = """["REQ","$subId",$filterJson]"""
        var sentAny = false
        sockets.forEach { (url, ws) ->
            if (connected.contains(url)) {
                val ok = runCatching { ws.send(req) }.getOrDefault(false)
                if (ok) sentAny = true
            }
        }
        if (!sentAny) {
            queryCollectors.remove(subId)
            return@withContext emptyList()
        }

        val result = withTimeoutOrNull(timeoutMs) { collector.done.await() }
            ?: synchronized(collector.events) { collector.events.toList() }

        runCatching {
            val closeMsg = """["CLOSE","$subId"]"""
            sockets.forEach { (url, ws) -> if (connected.contains(url)) runCatching { ws.send(closeMsg) } }
        }
        queryCollectors.remove(subId)

        val dedup = LinkedHashMap<String, JSONObject>()
        for (ev in result) {
            val id = ev.optString("id", "")
            if (id.isNotBlank()) dedup[id] = ev else dedup[UUID.randomUUID().toString()] = ev
        }
        dedup.values.toList()
    }

    fun hasConnectedRelay(): Boolean = connected.isNotEmpty()
    fun connectedCount(): Int = connected.size

    fun resetForAccountSwitch() {
        // Must be called during logout/account switch to prevent old account subs/events leaking.
        subscriptions.clear()
        pendingPublishes.clear()
        diagEventLabels.clear()
        Log.i("NostrNativeClient", "resetForAccountSwitch: cleared subs/pendingPublishes/diag labels")
    }

    fun close(clearQueues: Boolean = false) {
        closed = true
        okWaiters.values.forEach { if (!it.isCompleted) it.complete(RelayOkResult(false, "Klien ditutup.", sendFailed = true)) }
        okWaiters.clear()
        queryCollectors.values.forEach { if (!it.done.isCompleted) it.done.complete(emptyList()) }
        queryCollectors.clear()
        sockets.values.forEach { runCatching { it.close(1000, "bye") }; runCatching { it.cancel() } }
        sockets.clear()
        connected.clear()
        reconnecting.clear()
        if (clearQueues) resetForAccountSwitch()
    }
}

