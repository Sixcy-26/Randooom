package com.sixcy.randooom.backend

import android.os.Handler
import android.os.Looper
import android.util.Log
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

class PresenceSocketClient(
    private val backend: RandooomBackend,
    private val onPresence: (pubkey: String, state: String, lastSeen: Long) -> Unit,
    private val onTyping: (fromPubkey: String, roomId: String?, kind: String, isTyping: Boolean) -> Unit = { _, _, _, _ -> },
    private val onCallState: (event: JSONObject) -> Unit = { _ -> }
) {
    private val main = Handler(Looper.getMainLooper())
    private val watchers = ConcurrentHashMap<String, WatcherConn>()
    @Volatile private var ownerWs: WebSocket? = null
    @Volatile private var ownerDesired: Boolean = false
    @Volatile private var ownerState: String = "online_foreground"
    @Volatile private var ownerBackoffMs: Long = 1000L
    @Volatile private var closed: Boolean = false

    private data class WatcherConn(
        var ws: WebSocket? = null,
        var backoffMs: Long = 1000L,
        var desired: Boolean = true
    )

    fun connectOwner(initialState: String = "online_foreground") {
        closed = false
        ownerDesired = true
        ownerState = initialState
        openOwner()
    }

    fun updateOwnerState(state: String) {
        ownerState = state
        val ws = ownerWs ?: return
        val msg = JSONObject().put("type", "presence_update").put("state", state).toString()
        ws.send(msg)
    }

    fun sendTyping(toPubkeyOrRoom: String, kind: String, isTyping: Boolean) {
        val ws = ownerWs ?: return
        val key = if (kind == "group") "roomId" else "to"
        val msg = JSONObject().put("type", "typing").put(key, toPubkeyOrRoom).put("kind", kind).put("isTyping", isTyping).toString()
        runCatching { ws.send(msg) }
    }

    fun disconnectOwner(sendOffline: Boolean = true) {
        ownerDesired = false
        val ws = ownerWs
        ownerWs = null
        if (sendOffline) {
            runCatching { ws?.send(JSONObject().put("type", "presence_update").put("state", "offline").toString()) }
        }
        runCatching { ws?.close(1000, "bye") }
    }

    fun setWatchedPubkeys(pubkeys: Set<String>) {
        val normalized = pubkeys.map { it.trim().lowercase() }.filter { it.length == 64 }.toSet()
        // remove unwanted
        watchers.keys.toList().forEach { pk ->
            if (pk !in normalized) {
                val c = watchers.remove(pk) ?: return@forEach
                c.desired = false
                runCatching { c.ws?.close(1000, "unwatch") }
            }
        }
        // add new
        for (pk in normalized) {
            if (watchers.containsKey(pk)) continue
            val c = WatcherConn()
            watchers[pk] = c
            openWatcher(pk, c)
        }
    }

    fun closeAll() {
        closed = true
        disconnectOwner(sendOffline = false)
        watchers.keys.toList().forEach { pk ->
            val c = watchers.remove(pk) ?: return@forEach
            c.desired = false
            runCatching { c.ws?.close(1000, "close_all") }
        }
    }

    private fun openOwner() {
        if (closed || !ownerDesired) return
        try {
            val req = backend.buildPresenceWsRequest(null)
            ownerWs = backend.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    ownerBackoffMs = 1000L
                    Log.i(TAG, "owner presence WS open")
                    // announce current state
                    runCatching {
                        webSocket.send(JSONObject().put("type", "presence_update").put("state", ownerState).toString())
                    }
                }
                override fun onMessage(webSocket: WebSocket, text: String) { handleMessage(text) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { scheduleOwnerReconnect("closed:$code") }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w(TAG, "owner presence WS failure: ${t.message}")
                    scheduleOwnerReconnect("failure")
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "openOwner error: ${e.message}")
            scheduleOwnerReconnect("error")
        }
    }

    private fun scheduleOwnerReconnect(reason: String) {
        if (closed || !ownerDesired) return
        val delay = ownerBackoffMs
        ownerBackoffMs = min(ownerBackoffMs * 2, 30_000L)
        Log.i(TAG, "owner presence reconnect in ${delay}ms reason=$reason")
        main.postDelayed({ if (!closed && ownerDesired) openOwner() }, delay)
    }

    private fun openWatcher(pubkey: String, c: WatcherConn) {
        if (closed || !c.desired) return
        try {
            val req = backend.buildPresenceWsRequest(pubkey)
            c.ws = backend.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    c.backoffMs = 1000L
                    Log.i(TAG, "watcher WS open pk=${pubkey.take(8)}")
                }
                override fun onMessage(webSocket: WebSocket, text: String) { handleMessage(text) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { scheduleWatcherReconnect(pubkey, c, "closed") }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { scheduleWatcherReconnect(pubkey, c, "failure:${t.message}") }
            })
        } catch (e: Exception) {
            scheduleWatcherReconnect(pubkey, c, "error:${e.message}")
        }
    }

    private fun scheduleWatcherReconnect(pubkey: String, c: WatcherConn, reason: String) {
        if (closed || !c.desired) return
        val delay = c.backoffMs
        c.backoffMs = min(c.backoffMs * 2, 30_000L)
        main.postDelayed({ if (!closed && c.desired && watchers[pubkey] === c) openWatcher(pubkey, c) }, delay)
    }

    private fun handleMessage(text: String) {
        try {
            val obj = JSONObject(text)
            when (obj.optString("type")) {
                "presence", "presence_snapshot" -> {
                    val pk = obj.optString("pubkey", "").lowercase()
                    val state = obj.optString("state", "offline")
                    val lastSeen = obj.optLong("lastSeen", 0L)
                    if (pk.length == 64) onPresence(pk, state, lastSeen)
                }
                "typing" -> {
                    val from = obj.optString("pubkey", "").lowercase()
                    val roomId = obj.optString("roomId", "").ifBlank { null }
                    val kind = obj.optString("kind", "private")
                    val isTyping = obj.optBoolean("isTyping", false)
                    if (from.length == 64) onTyping(from, roomId, kind, isTyping)
                }
                "call_state" -> {
                    onCallState(obj)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "bad presence msg: ${e.message}")
        }
    }

    companion object { private const val TAG = "PresenceSocket" }
}
