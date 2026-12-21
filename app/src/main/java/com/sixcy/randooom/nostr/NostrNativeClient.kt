package com.sixcy.randooom.nostr

import android.util.Log
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.math.min

class NostrNativeClient(
    private val relays: List<String> = listOf(
        "wss://relay.damus.io",
        "wss://nos.lol",
        "wss://relay.nostr.band",
        "wss://relay.snort.social",
        "wss://relay.primal.net"
    )
) {
    interface Listener {
        fun onEvent(relay: String, eventJson: JSONObject)
        fun onRelayState(relay: String, connected: Boolean)
    }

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
    @Volatile private var closed = false

    fun addListener(listener: Listener) { listeners.add(listener) }
    fun removeListener(listener: Listener) { listeners.remove(listener) }

    fun connect() {
        closed = false
        relays.forEach { url -> connectRelay(url) }
    }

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
                    listeners.forEach { runCatching { it.onRelayState(url, false) } }
                    scheduleReconnect(url)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    sockets.remove(url)
                    connected.remove(url)
                    reconnecting.remove(url)
                    listeners.forEach { runCatching { it.onRelayState(url, false) } }
                    Log.w("NostrNativeClient", "Relay failure $url: ${t.message}")
                    scheduleReconnect(url)
                }
            })
        } catch (e: Exception) {
            connected.remove(url)
            reconnecting.remove(url)
            Log.w("NostrNativeClient", "Relay connect error $url: ${e.message}")
            scheduleReconnect(url)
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
        }.apply { isDaemon = true; name = "nostr-reconnect" }.start()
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
                    val event = arr.optJSONObject(2) ?: return
                    listeners.forEach { runCatching { it.onEvent(relay, event) } }
                }
                "OK" -> Log.d("NostrNativeClient", "OK $relay: $text")
                "NOTICE" -> Log.w("NostrNativeClient", "NOTICE $relay: ${arr.optString(1)}")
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
        var sent = false
        sockets.forEach { (url, ws) ->
            if (connected.contains(url)) {
                val ok = runCatching { ws.send(msg) }.getOrDefault(false)
                if (ok) sent = true
            }
        }
        if (!sent) {
            pendingPublishes.add(msg)
            while (pendingPublishes.size > 200) pendingPublishes.removeAt(0)
            if (connected.isEmpty()) relays.forEach { connectRelay(it) }
        }
    }

    fun hasConnectedRelay(): Boolean = connected.isNotEmpty()
    fun connectedCount(): Int = connected.size

    fun close() {
        closed = true
        sockets.values.forEach { runCatching { it.close(1000, "bye") }; runCatching { it.cancel() } }
        sockets.clear()
        connected.clear()
        reconnecting.clear()
    }
}

