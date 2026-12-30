package com.sixcy.randooom.backend

import android.util.Log
import com.sixcy.randooom.BuildConfig
import com.sixcy.randooom.nostr.NostrSignerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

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
    private val signerProvider: () -> NostrSignerManager?,
    private val firebaseTokenProvider: (suspend () -> String?)? = null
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

    @Volatile private var cachedFirebaseIdToken: String? = null
    fun setCachedFirebaseIdToken(token: String?) { cachedFirebaseIdToken = token?.trim()?.takeIf { it.isNotBlank() } }

    private fun signer(): NostrSignerManager = signerProvider() ?: error("Nostr signer not ready")

    private fun nip98AuthHeader(url: String, method: String, body: String? = null): String {
        val token = signer().signNip98AuthHeader(url = url, method = method, payloadBody = body)
        return "Nostr $token"
    }

    private suspend fun authHeaderValue(url: String, method: String, body: String? = null): String {
        val firebaseToken = runCatching { firebaseTokenProvider?.invoke() }.getOrNull()?.trim().orEmpty()
        if (firebaseToken.isNotBlank()) {
            cachedFirebaseIdToken = firebaseToken
            return "Bearer $firebaseToken"
        }
        val cached = cachedFirebaseIdToken
        if (!cached.isNullOrBlank()) return "Bearer $cached"
        // Fallback sementara untuk endpoint lama.
        return nip98AuthHeader(url, method, body)
    }

    private fun authHeaderValueSync(url: String, method: String, body: String? = null): String {
        val cached = cachedFirebaseIdToken
        if (!cached.isNullOrBlank()) return "Bearer $cached"
        return nip98AuthHeader(url, method, body)
    }

    private suspend fun postJson(path: String, payload: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val url = BackendConfig.safeHttpUrlOrNull(path)
            ?: throw BackendMisconfiguredException(BackendConfig.CONFIG_NOT_READY_MESSAGE)
        val bodyStr = payload.toString()
        val req = Request.Builder()
            .url(url)
            .post(bodyStr.toRequestBody("application/json".toMediaType()))
            .header("Authorization", authHeaderValue(url, "POST", bodyStr))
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
            .header("Authorization", authHeaderValue(url, "DELETE", bodyStr))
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

    suspend fun registerFirebaseBinding(uid: String, npub: String, displayName: String, email: String) {
        val url = BackendConfig.safeHttpUrlOrNull("/v1/auth/firebase-bind")
            ?: throw BackendMisconfiguredException(BackendConfig.CONFIG_NOT_READY_MESSAGE)
        val payload = JSONObject().apply {
            put("firebaseUid", uid)
            put("npub", npub)
            put("displayName", displayName)
            put("email", email)
            put("appId", BuildConfig.APPLICATION_ID)
            // Proof-of-possession: NIP-98 token signed by local Nostr key for this URL.
            put("nostrProof", signer().signNip98AuthHeader(url = url, method = "POST", payloadBody = null))
        }
        runCatching { postJson("/v1/auth/firebase-bind", payload) }
            .onFailure { Log.w(TAG, "registerFirebaseBinding failed: ${it.message}") }
    }

    suspend fun joinRandomMatchmaking(preferences: JSONObject = JSONObject()): JSONObject {
        return postJson("/v1/matchmaking/join", preferences)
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
        val auth = authHeaderValueSync(base, "GET", null)
        return Request.Builder().url(base).header("Authorization", auth).build()
    }

    fun buildRoomWsRequest(roomId: String): Request {
        val cleanRoomId = roomId.trim()
        val base = BackendConfig.requireWsUrl("/v1/ws/room/$cleanRoomId")
        val auth = authHeaderValueSync(base, "GET", null)
        return Request.Builder().url(base).header("Authorization", auth).build()
    }

    data class FeedAiReplyResponse(
        val skipped: Boolean,
        val eventId: String,
        val pubkey: String,
        val content: String,
        val remainingQuota: Int?,
        val eventJson: JSONObject?,
        val acceptedRelays: List<String>
    )

    class BackendHttpException(val code: Int, override val message: String) : IOException(message)

    suspend fun fetchAiBotInfo(): JSONObject? = withContext(Dispatchers.IO) {
        val url = BackendConfig.safeHttpUrlOrNull("/v1/ai/bot-info") ?: return@withContext null
        val req = Request.Builder().url(url).get().build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val text = resp.body?.string().orEmpty()
                if (text.isBlank()) null else JSONObject(text)
            }
        }.getOrNull()
    }

    /**
     * Calls POST /v1/ai/reply strictly authenticated with Firebase ID Token.
     * Never sends user nsec, vault state, or NIP-98 fallback credentials.
     */
    suspend fun requestFeedAiReply(
        rootEventId: String,
        replyToEventId: String,
        authorPubkey: String,
        postContent: String,
        commentContent: String,
        relays: List<String>,
        postImageDataUrl: String? = null
    ): FeedAiReplyResponse = withContext(Dispatchers.IO) {
        val url = BackendConfig.safeHttpUrlOrNull("/v1/ai/reply")
            ?: throw BackendMisconfiguredException(BackendConfig.CONFIG_NOT_READY_MESSAGE)
        val firebaseToken = runCatching { firebaseTokenProvider?.invoke() }.getOrNull()?.trim().orEmpty()
            .ifBlank { cachedFirebaseIdToken.orEmpty() }
        if (firebaseToken.isBlank()) {
            throw BackendHttpException(401, "Sesi login Firebase tidak aktif. Silakan masuk ulang.")
        }
        cachedFirebaseIdToken = firebaseToken

        val payload = JSONObject().apply {
            put("rootEventId", rootEventId)
            put("replyToEventId", replyToEventId)
            put("authorPubkey", authorPubkey)
            put("postContent", postContent.take(800))
            put("commentContent", commentContent.take(500))
            if (!postImageDataUrl.isNullOrBlank()) put("postImageDataUrl", postImageDataUrl)
            if (relays.isNotEmpty()) put("relays", JSONArray(relays.take(8)))
        }

        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .header("Authorization", "Bearer $firebaseToken")
            .build()

        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val obj = runCatching { if (text.isBlank()) JSONObject() else JSONObject(text) }.getOrDefault(JSONObject())
            if (!resp.isSuccessful) {
                val friendly = obj.optString("error").trim().ifBlank {
                    when (resp.code) {
                        429 -> "Batas tanya @randooomAI harian kamu sudah tercapai (15/15). Coba lagi besok."
                        401 -> "Sesi login tidak valid. Silakan masuk ulang."
                        503 -> "Layanan @randooomAI belum siap. Coba lagi nanti."
                        else -> "Gagal meminta balasan @randooomAI (HTTP ${resp.code})."
                    }
                }
                throw BackendHttpException(resp.code, friendly)
            }
            val accepted = buildList {
                val arr = obj.optJSONObject("broadcast")?.optJSONArray("accepted")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val r = arr.optString(i).trim()
                        if (r.isNotEmpty()) add(r)
                    }
                }
            }
            val remaining = if (obj.has("remainingQuota") && !obj.isNull("remainingQuota")) {
                obj.optInt("remainingQuota")
            } else {
                null
            }
            FeedAiReplyResponse(
                skipped = obj.optBoolean("skipped", false),
                eventId = obj.optString("eventId").trim(),
                pubkey = obj.optString("pubkey").trim().lowercase(),
                content = obj.optString("content").trim(),
                remainingQuota = remaining,
                eventJson = obj.optJSONObject("event"),
                acceptedRelays = accepted
            )
        }
    }

    data class AiImageResponse(
        val mimeType: String,
        val imageBase64: String,
        val dataUrl: String,
        val caption: String,
        val aspectRatio: String,
        val remainingQuota: Int?,
        val dailyLimit: Int?
    )

    /**
     * Calls POST /v1/ai/image strictly authenticated with Firebase ID Token.
     * Never sends user nsec or vault state.
     */
    suspend fun generateAiImage(
        prompt: String,
        aspectRatio: String = "1:1"
    ): AiImageResponse = withContext(Dispatchers.IO) {
        val url = BackendConfig.safeHttpUrlOrNull("/v1/ai/image")
            ?: throw BackendMisconfiguredException(BackendConfig.CONFIG_NOT_READY_MESSAGE)
        val firebaseToken = runCatching { firebaseTokenProvider?.invoke() }.getOrNull()?.trim().orEmpty()
            .ifBlank { cachedFirebaseIdToken.orEmpty() }
        if (firebaseToken.isBlank()) {
            throw BackendHttpException(401, "Sesi login Firebase tidak aktif. Silakan masuk ulang.")
        }
        cachedFirebaseIdToken = firebaseToken

        val payload = JSONObject().apply {
            put("prompt", prompt.trim().take(500))
            put("aspectRatio", aspectRatio.trim().ifBlank { "1:1" })
        }

        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .header("Authorization", "Bearer $firebaseToken")
            .build()

        val imageHttpClient = client.newBuilder()
            .readTimeout(45, TimeUnit.SECONDS)
            .build()

        imageHttpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val obj = runCatching { if (text.isBlank()) JSONObject() else JSONObject(text) }.getOrDefault(JSONObject())
            if (!resp.isSuccessful) {
                val friendly = obj.optString("error").trim().ifBlank {
                    when (resp.code) {
                        429 -> "Batas buat gambar AI harian kamu sudah tercapai. Coba lagi besok."
                        401 -> "Sesi login tidak valid. Silakan masuk ulang."
                        503 -> "Layanan pembuat gambar AI belum siap. Coba lagi nanti."
                        else -> "Gagal membuat gambar AI (HTTP ${resp.code})."
                    }
                }
                throw BackendHttpException(resp.code, friendly)
            }
            val mimeType = obj.optString("mimeType", "image/png").trim().ifBlank { "image/png" }
            val imageBase64 = obj.optString("imageBase64").replace("\\s+".toRegex(), "").trim()
            if (imageBase64.isBlank()) {
                throw IOException("AI tidak mengembalikan data gambar.")
            }
            val remaining = if (obj.has("remainingQuota") && !obj.isNull("remainingQuota")) obj.optInt("remainingQuota") else null
            val limit = if (obj.has("dailyLimit") && !obj.isNull("dailyLimit")) obj.optInt("dailyLimit") else null
            AiImageResponse(
                mimeType = mimeType,
                imageBase64 = imageBase64,
                dataUrl = "data:$mimeType;base64,$imageBase64",
                caption = obj.optString("caption").trim(),
                aspectRatio = obj.optString("aspectRatio", aspectRatio).trim(),
                remainingQuota = remaining,
                dailyLimit = limit
            )
        }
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
