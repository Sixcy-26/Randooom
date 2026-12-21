package com.sixcy.randooom.nostr

import android.util.Log
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class NostrNativeClient(
    private val relays: List<String> = listOf(
        "wss://relay.damus.io",
        "wss://nos.lol",
        "wss://relay.nostr.band"
    )
) {
    interface Listener {
        fun onEvent(relay: String, eventJson: JSONObject)
        fun onRelayState(relay: String, connected: Boolean)
    }

    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val subscriptions = ConcurrentHashMap<String, String>()

    fun addListener(listener: Listener) { listeners.add(listener) }
    fun removeListener(listener: Listener) { listeners.remove(listener) }

    fun connect() {
        relays.forEach { url -> connectRelay(url) }
    }

    private fun connectRelay(url: String) {
        if (sockets.containsKey(url)) return
        val req = Request.Builder().url(url).build()
        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                sockets[url] = webSocket
                listeners.forEach { it.onRelayState(url, true) }
                subscriptions.forEach { (subId, filterJson) ->
                    webSocket.send("""["REQ","$subId",$filterJson]""")
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleMessage(url, text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                sockets.remove(url)
                listeners.forEach { it.onRelayState(url, false) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                sockets.remove(url)
                listeners.forEach { it.onRelayState(url, false) }
                Log.w("NostrNativeClient", "Relay failure $url: ${t.message}")
            }
        })
        sockets[url] = ws
    }

    private fun handleMessage(relay: String, text: String) {
        try {
            val arr = JSONArray(text)
            when (arr.optString(0)) {
                "EVENT" -> {
                    val event = arr.optJSONObject(2) ?: return
                    listeners.forEach { it.onEvent(relay, event) }
                }
            }
        } catch (e: Exception) {
            Log.w("NostrNativeClient", "Bad message: ${e.message}")
        }
    }

    fun subscribe(subId: String, filterJson: String) {
        subscriptions[subId] = filterJson
        val msg = """["REQ","$subId",$filterJson]"""
        sockets.values.forEach { it.send(msg) }
    }

    fun unsubscribe(subId: String) {
        subscriptions.remove(subId)
        val msg = """["CLOSE","$subId"]"""
        sockets.values.forEach { it.send(msg) }
    }

    fun publish(eventJson: JSONObject) {
        val msg = JSONArray().put("EVENT").put(eventJson).toString()
        sockets.values.forEach { it.send(msg) }
    }

    fun close() {
        sockets.values.forEach { runCatching { it.close(1000, "bye") } }
        sockets.clear()
    }
}
