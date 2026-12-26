package com.sixcy.randooom.backup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sixcy.randooom.MainActivity
import com.sixcy.randooom.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

@Deprecated("Google Drive backup dinonaktifkan. Gunakan cadangan PIN Firestore.")
class DriveBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // No-op: backup Google Drive dinonaktifkan. Worker lama bisa masih terjadwal di perangkat yang update.
        runCatching { cancelLegacyWorkOnce(applicationContext) }
        return Result.success()
    }

    private suspend fun authorizeWithOneRetry(context: Context): GoogleDriveClient.AuthResult {
        val first = GoogleDriveClient.authorizeSilent(context)
        if (first.status == GoogleDriveClient.AuthStatus.AUTHORIZED && !first.accessToken.isNullOrBlank()) return first
        // 401/expired-session style recovery: clear token state then try once more silently.
        GoogleDriveClient.clearAuthState(context, first.accessToken)
        val second = GoogleDriveClient.authorizeSilent(context)
        return if (second.status == GoogleDriveClient.AuthStatus.AUTHORIZED && !second.accessToken.isNullOrBlank()) second else second
    }

    private fun showSubtleNotification(
        title: String,
        message: String,
        openBackupSettings: Boolean = false,
        throttleKey: String? = null,
        manual: Boolean = false
    ) {
        val context = applicationContext
        val prefs = context.getSharedPreferences(BackupSnapshotBuilder.PREFS_BACKUP, Context.MODE_PRIVATE)
        if (!manual && !throttleKey.isNullOrBlank()) {
            val key = "last_notif_$throttleKey"
            val last = prefs.getLong(key, 0L)
            val now = System.currentTimeMillis()
            if (now - last < 24L * 60L * 60L * 1000L) return
            prefs.edit().putLong(key, now).apply()
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "randooom_backup_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Backup Status", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(channel)
        }

        val contentIntent = if (openBackupSettings) {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("open_backup_settings", true)
            }
            PendingIntent.getActivity(
                context,
                9912,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else null

        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .apply { if (contentIntent != null) setContentIntent(contentIntent) }
            .build()
        runCatching { nm.notify(9912, notif) }
    }

    companion object {
        private const val TAG = "DriveBackupWorker"
        private const val KEY_MANUAL = "manual"
        private const val KEY_PUBKEY = "pubkey_hex"
        private const val KEY_FIREBASE_UID = "firebase_uid"
        private const val PREFS_LEGACY_CLEANUP = "randooom_prefs"
        private const val KEY_LEGACY_DRIVE_WORK_CANCELLED = "legacy_drive_backup_work_cancelled_v232"

        @Deprecated("Google Drive backup dinonaktifkan.")
        fun schedule(context: Context, pubkeyHex: String, frequencyHours: Long = BackupSnapshotBuilder.DEFAULT_FREQ_HOURS, wifiOnly: Boolean = true) {
            cancelLegacyWorkOnce(context)
        }

        @Deprecated("Google Drive backup dinonaktifkan.")
        fun runNow(context: Context, pubkeyHex: String) {
            cancelLegacyWorkOnce(context)
        }

        fun cancel(context: Context, pubkeyHex: String) {
            val cleanPub = pubkeyHex.trim().lowercase()
            val uid = BackupSnapshotBuilder.activeFirebaseUid(context)
            val name = BackupSnapshotBuilder.workName(uid.ifBlank { cleanPub.ifBlank { "none" } })
            runCatching { WorkManager.getInstance(context).cancelUniqueWork(name) }
            if (cleanPub.isNotBlank()) runCatching { WorkManager.getInstance(context).cancelUniqueWork(BackupSnapshotBuilder.workName(cleanPub)) }
        }

        fun cancelAllForAccount(context: Context, pubkeyHex: String) {
            cancel(context, pubkeyHex)
        }

        /** Batalkan antrean worker Drive lama secara aman (idempotent). */
        fun cancelLegacyWorkOnce(context: Context) {
            val wm = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
            val prefs = context.getSharedPreferences(PREFS_LEGACY_CLEANUP, Context.MODE_PRIVATE)
            val uid = BackupSnapshotBuilder.activeFirebaseUid(context)
            val pub = BackupSnapshotBuilder.activePubkey(context)
            if (uid.isNotBlank()) runCatching { wm.cancelUniqueWork(BackupSnapshotBuilder.workName(uid)) }
            if (pub.isNotBlank()) runCatching { wm.cancelUniqueWork(BackupSnapshotBuilder.workName(pub)) }
            // Tag "DriveBackupWorker" dipakai untuk worker lama yang mungkin punya tag implisit; aman walau tidak ada.
            runCatching { wm.cancelAllWorkByTag(TAG) }
            // Tandai bahwa cleanup global sudah pernah dicoba; cancellation by uid/pub tetap boleh dipanggil lagi.
            if (!prefs.getBoolean(KEY_LEGACY_DRIVE_WORK_CANCELLED, false)) {
                prefs.edit().putBoolean(KEY_LEGACY_DRIVE_WORK_CANCELLED, true).apply()
            }
        }

        /** Panggil saat UID sudah diketahui agar nama work berbasis UID juga dibatalkan. */
        fun cancelLegacyWorkForUid(context: Context, firebaseUid: String) {
            val uid = firebaseUid.trim()
            if (uid.isBlank()) return
            val wm = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
            runCatching { wm.cancelUniqueWork(BackupSnapshotBuilder.workName(uid)) }
        }
    }
}

