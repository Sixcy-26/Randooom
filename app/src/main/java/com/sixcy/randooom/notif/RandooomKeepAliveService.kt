package com.sixcy.randooom.notif

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.sixcy.randooom.MainActivity
import com.sixcy.randooom.R
import com.sixcy.randooom.peer.AppUpdateChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class RandooomKeepAliveService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var updateLoopStarted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ChatNotifications.ensureChannels(this)
        startAsForeground()
        startUpdateCheckLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ChatNotifications.ensureChannels(this)
        startAsForeground()
        startUpdateCheckLoop()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // Restart service so notifications/network keep running after app is swiped away.
        val restartIntent = Intent(applicationContext, RandooomKeepAliveService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            applicationContext.startForegroundService(restartIntent)
        } else {
            applicationContext.startService(restartIntent)
        }
    }

    private fun startAsForeground() {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, ChatNotifications.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle("Randooom aktif")
            .setContentText("Notifikasi chat aktif dan aplikasi tetap berjalan.")
            .setOngoing(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                ChatNotifications.SERVICE_NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(ChatNotifications.SERVICE_NOTIF_ID, notif)
        }
    }

    private fun startUpdateCheckLoop() {
        if (updateLoopStarted) return
        updateLoopStarted = true
        serviceScope.launch {
            // Cek saat service mulai, lalu ulangi berkala.
            while (isActive) {
                checkForUpdateOnce()
                delay(6L * 60L * 60L * 1000L) // 6 jam
            }
        }
    }

    private suspend fun checkForUpdateOnce() {
        val minIntervalMs = 6L * 60L * 60L * 1000L
        if (!AppUpdateChecker.shouldCheckNow(this, minIntervalMs)) return

        val currentVersion = AppUpdateChecker.getCurrentVersionName(this)
        val info = AppUpdateChecker.checkForGitHubUpdate(currentVersion)
        AppUpdateChecker.markChecked(this)

        if (info.hasUpdate && AppUpdateChecker.shouldNotify(this, info.latestVersion)) {
            ChatNotifications.showUpdateNotification(
                context = this,
                latestVersion = info.latestVersion,
                releaseNotes = info.releaseNotes,
                downloadUrl = info.downloadUrl
            )
            AppUpdateChecker.markNotified(this, info.latestVersion)
        } else if (!info.hasUpdate) {
            AppUpdateChecker.markNotified(this, currentVersion)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, RandooomKeepAliveService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
