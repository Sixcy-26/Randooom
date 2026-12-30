package com.sixcy.randooom.notif

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.sixcy.randooom.MainActivity
import com.sixcy.randooom.R

class RandooomMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.i(TAG, "FCM token refreshed")
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_FCM_TOKEN, token).apply()
        // Actual backend registration is done by PeerViewModel when user is logged in.
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        if (data.isEmpty()) return
        Log.i(TAG, "FCM data received type=${data["type"]}")
        when (data["type"]) {
            "INCOMING_CALL" -> handleIncomingCall(data)
            "CALL_CANCELLED", "CALL_ENDED" -> handleCallCancelled(data)
            "CHAT_WAKE" -> handleChatWake(data)
        }
    }

    private fun handleIncomingCall(data: Map<String, String>) {
        val callId = data["callId"].orEmpty()
        val callerPubkey = data["callerPubkey"].orEmpty().lowercase()
        val mode = data["mode"].orEmpty().ifBlank { "voice" }
        val kind = data["kind"].orEmpty().ifBlank { "direct" }
        val expiresAt = data["expiresAt"]?.toLongOrNull() ?: 0L
        val now = System.currentTimeMillis()
        if (callId.isBlank()) return
        if (expiresAt > 0L && now > expiresAt) {
            Log.i(TAG, "Ignoring expired incoming call $callId")
            return
        }
        if (isCallCancelled(callId)) {
            Log.i(TAG, "Ignoring cancelled/ended incoming call $callId")
            return
        }
        // If same account is not active, ignore (account-switch isolation)
        val activePk = getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)
            .getString("current_user_id", "")?.trim()?.lowercase().orEmpty()
        if (activePk.isBlank()) return

        val displayName = resolveDisplayName(callerPubkey)
        val isVideo = mode == "video"

        // Ring + notification
        ChatNotifications.showIncomingCallNotification(this, displayName, isVideo)
        showIncomingCallUi(callId, callerPubkey, displayName, mode, kind, expiresAt)
    }

    private fun handleCallCancelled(data: Map<String, String>) {
        val callId = data["callId"].orEmpty()
        if (callId.isNotBlank()) markCallCancelled(callId)
        ChatNotifications.cancelIncomingCallNotification(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.cancel(("call_" + callId).hashCode())
        // Also broadcast to UI so in-call screen can close
        sendBroadcast(Intent(ACTION_CALL_CANCELLED).setPackage(packageName).apply {
            putExtra("callId", callId)
            putExtra("type", data["type"])
            putExtra("state", data["state"])
        })
    }

    private fun handleChatWake(data: Map<String, String>) {
        val roomId = data["roomId"].orEmpty()
        val senderPubkey = data["senderPubkey"].orEmpty().lowercase()
        val preview = data["preview"].orEmpty().ifBlank { "Pesan baru" }

        val activePk = getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)
            .getString("current_user_id", "")?.trim()?.lowercase().orEmpty()
        if (activePk.isBlank()) return
        // Skip if user is actively viewing this room
        if (roomId.isNotBlank() && ChatNotifications.activeChatType == "group" && ChatNotifications.activeChatId == roomId.lowercase()) {
            return
        }
        val title = resolveDisplayName(senderPubkey).ifBlank { "Randooom 2.0" }
        ChatNotifications.showMessageNotification(
            context = this,
            key = "wake:$roomId:${data["ts"]}",
            title = title,
            body = preview,
            type = "group",
            isPing = false,
            chatId = roomId
        )
    }

    private fun showIncomingCallUi(callId: String, callerPubkey: String, callerName: String, mode: String, kind: String, expiresAt: Long) {
        ChatNotifications.ensureChannels(this)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("incoming_call", true)
            putExtra("callId", callId)
            putExtra("callerPubkey", callerPubkey)
            putExtra("callerName", callerName)
            putExtra("mode", mode)
            putExtra("kind", kind)
            putExtra("expiresAt", expiresAt)
        }
        val fullScreenPending = PendingIntent.getActivity(
            this, ("fs_" + callId).hashCode(), openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Accept opens the call Activity first (safe for Android 14+ FGS mic/camera start).
        val acceptIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("call_action", ACTION_ACCEPT_CALL)
            putExtra("callId", callId)
            putExtra("callerPubkey", callerPubkey)
            putExtra("callerName", callerName)
            putExtra("mode", mode)
            putExtra("kind", kind)
            putExtra("expiresAt", expiresAt)
        }
        val declineIntent = Intent(this, CallActionReceiver::class.java).apply {
            action = ACTION_DECLINE_CALL
            putExtra("callId", callId)
            putExtra("callerPubkey", callerPubkey)
        }
        val acceptPending = PendingIntent.getActivity(this, ("acc_" + callId).hashCode(), acceptIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val declinePending = PendingIntent.getBroadcast(this, ("dec_" + callId).hashCode(), declineIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val isVideo = mode == "video"
        val builder = NotificationCompat.Builder(this, ChatNotifications.callsChannelId(this, if (isVideo) "video_calls" else "calls"))
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle(if (isVideo) "Video call masuk" else "Panggilan masuk")
            .setContentText(callerName.ifBlank { "Seseorang" })
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fullScreenPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Tolak", declinePending)
            .addAction(android.R.drawable.ic_menu_call, "Terima", acceptPending)

        val canFullScreen = if (android.os.Build.VERSION.SDK_INT >= 34) {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            runCatching { nm.canUseFullScreenIntent() }.getOrDefault(false)
        } else true
        if (canFullScreen) {
            builder.setFullScreenIntent(fullScreenPending, true)
        } else {
            Log.w(TAG, "Full-screen intent not allowed; using heads-up notification fallback")
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        try { nm.notify(("call_" + callId).hashCode(), builder.build()) } catch (e: SecurityException) { Log.w(TAG, "notify failed: ${e.message}") }
    }

    private fun resolveDisplayName(pubkeyHex: String): String {
        val pk = pubkeyHex.trim().lowercase()
        if (pk.isBlank()) return "Seseorang"
        // Read from cached known_users file (per-account storage layout)
        return try {
            val prefs = getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)
            val active = prefs.getString("current_user_id", "")?.trim()?.lowercase().orEmpty()
            val candidates = listOfNotNull(
                if (active.isNotBlank()) java.io.File(filesDir, "account_$active/known_users.json") else null,
                java.io.File(filesDir, "known_users.json")
            )
            for (f in candidates) {
                if (!f.exists()) continue
                val arr = org.json.JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim().lowercase()
                    if (id == pk) {
                        val full = o.optString("fullName", "").trim()
                        val user = o.optString("username", "").trim()
                        return when {
                            full.isNotBlank() -> full
                            user.isNotBlank() -> "@$user"
                            else -> pk.take(10) + "..."
                        }
                    }
                }
            }
            pk.take(10) + "..."
        } catch (_: Exception) {
            pk.take(10) + "..."
        }
    }

    companion object {
        private const val TAG = "RandooomFCM"
        const val PREFS = "randooom_fcm"
        const val KEY_FCM_TOKEN = "fcm_token"
        const val ACTION_CALL_CANCELLED = "com.sixcy.randooom2.action.CALL_CANCELLED"
        const val ACTION_ACCEPT_CALL = "com.sixcy.randooom2.action.ACCEPT_CALL"
        const val ACTION_DECLINE_CALL = "com.sixcy.randooom2.action.DECLINE_CALL"
        private const val KEY_CANCELLED_CALL_IDS = "cancelled_call_ids"

        @Synchronized
        fun markCallCancelled(context: Context, callId: String) {
            if (callId.isBlank()) return
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val set = prefs.getStringSet(KEY_CANCELLED_CALL_IDS, emptySet())?.toMutableSet() ?: mutableSetOf()
            set.add(callId)
            // keep small
            val trimmed = set.toList().takeLast(100).toSet()
            prefs.edit().putStringSet(KEY_CANCELLED_CALL_IDS, trimmed).apply()
        }

        @Synchronized
        fun isCallCancelled(context: Context, callId: String): Boolean {
            if (callId.isBlank()) return false
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return prefs.getStringSet(KEY_CANCELLED_CALL_IDS, emptySet())?.contains(callId) == true
        }
    }

    private fun markCallCancelled(callId: String) = markCallCancelled(this, callId)
    private fun isCallCancelled(callId: String): Boolean = isCallCancelled(this, callId)
}


