package com.sixcy.randooom.notif

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.sixcy.randooom.MainActivity
import com.sixcy.randooom.R

class CallForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        val callId = intent?.getStringExtra("callId").orEmpty()
        val mode = intent?.getStringExtra("mode") ?: "voice"
        val title = intent?.getStringExtra("title") ?: if (mode == "video") "Video call aktif" else "Panggilan suara aktif"
        val text = intent?.getStringExtra("text") ?: "Randooom call"
        val notif = buildNotification(callId, title, text, mode)

        val wantsCamera = mode == "video"
        val cameraGranted = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val type = if (wantsCamera && cameraGranted) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                try {
                    startForeground(NOTIF_ID, notif, type)
                } catch (se: SecurityException) {
                    // Android 14+ may throw if camera FGS is started without eligible state/permission.
                    Log.w("CallForegroundService", "startForeground failed with type=$type, retrying mic-only: ${se.message}")
                    startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                }
            } else {
                @Suppress("DEPRECATION")
                startForeground(NOTIF_ID, notif)
            }
        } catch (se: SecurityException) {
            Log.w("CallForegroundService", "startForeground failed: ${se.message}")
            @Suppress("DEPRECATION")
            startForeground(NOTIF_ID, notif)
        }
        return START_STICKY
    }

    private fun buildNotification(callId: String, title: String, text: String, mode: String): Notification {
        ChatNotifications.ensureChannels(this)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_call", true)
            putExtra("callId", callId)
            putExtra("mode", mode)
        }
        val pending = PendingIntent.getActivity(this, 3101, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, ChatNotifications.CHANNEL_CALL_SERVICE)
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pending)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    companion object {
        private const val NOTIF_ID = 3002
        const val ACTION_START = "com.sixcy.randooom2.action.CALL_FG_START"
        const val ACTION_STOP = "com.sixcy.randooom2.action.CALL_FG_STOP"

        fun start(context: Context, callId: String, mode: String, title: String, text: String) {
            val i = Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_START
                putExtra("callId", callId)
                putExtra("mode", mode)
                putExtra("title", title)
                putExtra("text", text)
            }
            androidx.core.content.ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            val i = Intent(context, CallForegroundService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(i) }
        }
    }
}

