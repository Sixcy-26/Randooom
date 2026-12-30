package com.sixcy.randooom.notif

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.sixcy.randooom.MainActivity
import com.sixcy.randooom.BuildConfig
import com.sixcy.randooom.nostr.NostrSignerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val callId = intent.getStringExtra("callId").orEmpty()
        Log.i("CallActionReceiver", "action=$action callId=$callId")

        // Always stop ring/vibrate and cancel incoming call notification immediately.
        ChatNotifications.cancelIncomingCallNotification(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.cancel(("call_" + callId).hashCode())
        if (callId.isNotBlank()) RandooomMessagingService.markCallCancelled(context, callId)

        when (action) {
            RandooomMessagingService.ACTION_DECLINE_CALL -> {
                // Send reject to backend without starting mic/camera foreground service.
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        sendCallAction(context.applicationContext, callId, "REJECT")
                    } catch (e: Exception) {
                        Log.w("CallActionReceiver", "reject call failed: ${e.message}")
                    } finally {
                        pending.finish()
                    }
                }
            }
            RandooomMessagingService.ACTION_ACCEPT_CALL -> {
                // Bring user to call Activity first; Activity/VM will perform ACCEPT + LiveKit join.
                val launch = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra("call_action", action)
                    putExtra("callId", callId)
                    putExtra("callerPubkey", intent.getStringExtra("callerPubkey"))
                    putExtra("callerName", intent.getStringExtra("callerName"))
                    putExtra("mode", intent.getStringExtra("mode"))
                    putExtra("kind", intent.getStringExtra("kind"))
                }
                context.startActivity(launch)
            }
            else -> {
                // Unknown action: just open app.
                val launch = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                context.startActivity(launch)
            }
        }
    }

    private fun sendCallAction(context: Context, callId: String, action: String) {
        if (callId.isBlank()) return
        val url = com.sixcy.randooom.backend.BackendConfig.safeHttpUrlOrNull("/v1/calls/$callId/action")
        if (url.isNullOrBlank()) {
            Log.w("CallActionReceiver", "call action skipped: backend URL belum dikonfigurasi")
            return
        }
        val signer = NostrSignerManager(context)
        val body = JSONObject().put("action", action).toString()
        val auth = "Nostr " + signer.signNip98AuthHeader(url = url, method = "POST", payloadBody = body)
        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json".toMediaType()))
            .header("Authorization", auth)
            .build()
        OkHttpClient().newCall(req).execute().use { resp ->
            Log.i("CallActionReceiver", "call action $action callId=$callId status=${resp.code}")
        }
    }
}
