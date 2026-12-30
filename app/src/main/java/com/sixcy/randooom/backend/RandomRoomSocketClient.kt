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

class RandomRoomSocketClient(
    private val backend: RandooomBackend,
    private val onEvent: (roomId: String, event: JSONObject) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val rooms = ConcurrentHashMap<String, RoomConn>()

    private data class RoomConn(
        val roomId: String,
        var ws: WebSocket? = null,
        var desired: Boolean = true,
        var backoffMs: Long = 1000L,
        var lastSeq: Long = 0L
    )

    fun joinRoom(roomId: String, lastSeq: Long = 0L) {
        val c = rooms.getOrPut(roomId) { RoomConn(roomId = roomId, lastSeq = lastSeq) }
        c.desired = true
        if (lastSeq > c.lastSeq) c.lastSeq = lastSeq
        open(c)
    }

    fun leaveRoom(roomId: String) {
        val c = rooms.remove(roomId) ?: return
        c.desired = false
        runCatching { c.ws?.close(1000, "leave") }
    }

    fun sendMessage(roomId: String, clientMsgId: String, body: String, replyTo: String? = null, mediaUrl: String? = null) {
        val ws = rooms[roomId]?.ws ?: return
        val obj = JSONObject().apply {
            put("type", "message")
            put("clientMsgId", clientMsgId)
            put("body", body)
            if (!replyTo.isNullOrBlank()) put("replyTo", replyTo)
            if (!mediaUrl.isNullOrBlank()) put("mediaUrl", mediaUrl)
            put("createdAt", System.currentTimeMillis())
        }
        ws.send(obj.toString())
    }

    fun sendTyping(roomId: String, isTyping: Boolean) {
        rooms[roomId]?.ws?.send(JSONObject().put("type", "typing").put("isTyping", isTyping).toString())
    }

    fun sendReaction(roomId: String, seq: Long, emoji: String) {
        rooms[roomId]?.ws?.send(JSONObject().put("type", "reaction").put("seq", seq).put("emoji", emoji).toString())
    }

    fun deleteMessage(roomId: String, seq: Long = 0, clientMsgId: String? = null) {
        val obj = JSONObject().put("type", "delete")
        if (seq > 0) obj.put("seq", seq)
        if (!clientMsgId.isNullOrBlank()) obj.put("clientMsgId", clientMsgId)
        rooms[roomId]?.ws?.send(obj.toString())
    }

    fun kick(roomId: String, targetPubkey: String) {
        rooms[roomId]?.ws?.send(JSONObject().put("type", "kick").put("targetPubkey", targetPubkey).toString())
    }
    fun ban(roomId: String, targetPubkey: String) {
        rooms[roomId]?.ws?.send(JSONObject().put("type", "ban").put("targetPubkey", targetPubkey).toString())
    }

    fun sync(roomId: String) {
        val c = rooms[roomId] ?: return
        c.ws?.send(JSONObject().put("type", "sync").put("sinceSeq", c.lastSeq).toString())
    }

    fun closeAll() {
        rooms.keys.toList().forEach { leaveRoom(it) }
    }

    private fun open(c: RoomConn) {
        if (!c.desired) return
        try {
            val req = backend.buildRoomWsRequest(c.roomId)
            c.ws = backend.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    c.backoffMs = 1000L
                    Log.i(TAG, "room ws open ${c.roomId}")
                    // sync on connect
                    runCatching { webSocket.send(JSONObject().put("type", "sync").put("sinceSeq", c.lastSeq).toString()) }
                }
                override fun onMessage(webSocket: WebSocket, text: String) { handle(c.roomId, c, text) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { scheduleReconnect(c, "closed:$code") }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w(TAG, "room ws fail ${c.roomId}: ${t.message}")
                    scheduleReconnect(c, "failure")
                }
            })
        } catch (e: Exception) {
            scheduleReconnect(c, "error")
        }
    }

    private fun scheduleReconnect(c: RoomConn, reason: String) {
        if (!c.desired) return
        val delay = c.backoffMs
        c.backoffMs = min(c.backoffMs * 2, 30_000L)
        main.postDelayed({ if (c.desired && rooms[c.roomId] === c) open(c) }, delay)
    }

    private fun handle(roomId: String, c: RoomConn, text: String) {
        try {
            val obj = JSONObject(text)
            // track seq
            val msg = obj.optJSONObject("message")
            val seq = when {
                msg != null -> msg.optLong("seq", 0L)
                obj.has("seq") -> obj.optLong("seq", 0L)
                else -> 0L
            }
            if (seq > c.lastSeq) c.lastSeq = seq
            if (obj.optString("type") == "sync_result") {
                val arr = obj.optJSONArray("messages")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val m = arr.optJSONObject(i) ?: continue
                        val s = m.optLong("seq", 0L)
                        if (s > c.lastSeq) c.lastSeq = s
                    }
                }
            }
            onEvent(roomId, obj)
        } catch (e: Exception) {
            Log.w(TAG, "bad room msg: ${e.message}")
        }
    }

    companion object { private const val TAG = "RandomRoomSocket" }
}
