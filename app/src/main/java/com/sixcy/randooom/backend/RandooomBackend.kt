package com.sixcy.randooom.backend

import android.util.Log
import com.sixcy.randooom.BuildConfig
import com.sixcy.randooom.nostr.NostrSignerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min

object BackendConfig {
    val baseUrl: String = normalizeHttpBaseUrl(BuildConfig.BACKEND_BASE_URL)
    val wsUrl: String = normalizeWsBaseUrl(BuildConfig.BACKEND_WS_URL)
    val livekitUrl: String = BuildConfig.LIVEKIT_URL.trim()

    const val CALL_SERVICE_NOT_READY_MESSAGE =
        "Layanan panggilan belum siap. Periksa koneksi atau coba lagi nanti."
    const val CONFIG_NOT_READY_MESSAGE =
        "Layanan backend belum siap. Coba lagi nanti."

    fun isConfigured(): Boolean = baseUrl.isNotBlank() && wsUrl.isNotBlank() && livekitUrl.isNotBlank()
    fun warnIfMissing() {
        if (!isConfigured()) android.util.Log.w("RandooomBackend", "BACKEND_BASE_URL/BACKEND_WS_URL/LIVEKIT_URL kosong atau tidak valid. Set di local.properties lalu rebuild.")
    }

    fun requireHttpUrl(path: String): String {
        val base = baseUrl
        require(base.isNotBlank()) { CONFIG_NOT_READY_MESSAGE }
        return joinUrl(base, path)
    }

    fun requireWsUrl(path: String): String {
        val base = wsUrl
        require(base.isNotBlank()) { CONFIG_NOT_READY_MESSAGE }
        return joinUrl(base, path)
    }

    fun safeHttpUrlOrNull(path: String): String? = runCatching { requireHttpUrl(path) }.getOrNull()

    private fun normalizeHttpBaseUrl(raw: String): String {
        val v = raw.trim().trimEnd('/')
        return if (v.startsWith("https://", true) || v.startsWith("http://", true)) v else ""
    }

    private fun normalizeWsBaseUrl(raw: String): String {
        val v = raw.trim().trimEnd('/')
        return if (v.startsWith("wss://", true) || v.startsWith("ws://", true)) v else ""
    }

    private fun joinUrl(base: String, path: String): String {
        val cleanPath = "/" + path.trim().removePrefix("/")
        return base.trimEnd('/') + cleanPath
    }
}

class BackendMisconfiguredException(message: String) : IllegalStateException(message)

class RandooomBackend(
    private val signerProvider: () -> NostrSignerManager?
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val wsClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun signer(): NostrSignerManager = signerProvider() ?: error("Nostr signer not ready")

    private fun authHeader(url: String, method: String, body: String? = null): String {
        val token = signer().signNip98AuthHeader(url = url, method = method, payloadBody = body)
        return "Nostr $token"
    }

    private suspend fun postJson(path: String, payload: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val url = BackendConfig.safeHttpUrlOrNull(path)
            ?: throw BackendMisconfiguredException(BackendConfig.CONFIG_NOT_READY_MESSAGE)
        val bodyStr = payload.toString()
        val req = Request.Builder()
            .url(url)
            .post(bodyStr.toRequestBody("application/json".toMediaType()))
            .header("Authorization", authHeader(url, "POST", bodyStr))
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: $text")
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    private suspend fun deleteJson(path: String, payload: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val url = BackendConfig.safeHttpUrlOrNull(path)
            ?: throw BackendMisconfiguredException(BackendConfig.CONFIG_NOT_READY_MESSAGE)
        val bodyStr = payload.toString()
        val req = Request.Builder()
            .url(url)
            .delete(bodyStr.toRequestBody("application/json".toMediaType()))
            .header("Authorization", authHeader(url, "DELETE", bodyStr))
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: $text")
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    suspend fun registerFcmToken(fcmToken: String, oldPubkey: String? = null) {
        val payload = JSONObject().apply {
            put("fcmToken", fcmToken)
            put("platform", "android")
            if (!oldPubkey.isNullOrBlank()) put("oldPubkey", oldPubkey)
        }
        runCatching { postJson("/v1/auth/fcm", payload) }
            .onFailure { Log.w(TAG, "registerFcmToken failed: ${it.message}") }
    }

    suspend fun deleteFcmToken(fcmToken: String) {
        val payload = JSONObject().apply { put("fcmToken", fcmToken) }
        runCatching { deleteJson("/v1/auth/fcm", payload) }
            .onFailure { Log.w(TAG, "deleteFcmToken failed: ${it.message}") }
    }

    suspend fun joinRandomMatchmaking(): JSONObject {
        return postJson("/v1/matchmaking/join", JSONObject())
    }

    suspend fun initiateCall(callId: String, calleePubkeys: List<String>, mode: String, kind: String): JSONObject {
        val payload = JSONObject().apply {
            put("callId", callId)
            put("mode", mode) // voice|video
            put("kind", kind) // direct|group
            put("calleePubkeys", JSONArray(calleePubkeys))
        }
        return postJson("/v1/calls/initiate", payload)
    }

    suspend fun callAction(callId: String, action: String): JSONObject {
        return postJson("/v1/calls/$callId/action", JSONObject().apply { put("action", action) })
    }

    suspend fun fetchLiveKitToken(scope: String, callId: String? = null, roomId: String? = null): JSONObject {
        val payload = JSONObject().apply {
            put("scope", scope) // call | room
            if (!callId.isNullOrBlank()) put("callId", callId)
            if (!roomId.isNullOrBlank()) put("roomId", roomId)
        }
        return postJson("/v1/livekit/token", payload)
    }

    fun buildPresenceWsRequest(targetPubkey: String? = null): Request {
        val base = BackendConfig.requireWsUrl("/v1/ws/presence") +
            (if (!targetPubkey.isNullOrBlank()) "?pubkey=$targetPubkey" else "")
        val auth = authHeader(base, "GET", null)
        return Request.Builder().url(base).header("Authorization", auth).build()
    }

    fun buildRoomWsRequest(roomId: String): Request {
        val cleanRoomId = roomId.trim()
        val base = BackendConfig.requireWsUrl("/v1/ws/room/$cleanRoomId")
        val auth = authHeader(base, "GET", null)
        return Request.Builder().url(base).header("Authorization", auth).build()
    }

    fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket = wsClient.newWebSocket(request, listener)

    fun cancelAll() {
        client.dispatcher.executorService.shutdown()
        wsClient.dispatcher.executorService.shutdown()
    }

    companion object {
        private const val TAG = "RandooomBackend"
    }
}
