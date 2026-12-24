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

class DriveBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        val prefs = context.getSharedPreferences(BackupSnapshotBuilder.PREFS_BACKUP, Context.MODE_PRIVATE)
        val autoBackupEnabled = prefs.getBoolean(BackupSnapshotBuilder.KEY_AUTO_ENABLED, false)
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        if (!autoBackupEnabled && !manual) return@withContext Result.success()

        val pubkeyHex = inputData.getString(KEY_PUBKEY)?.trim()?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: BackupSnapshotBuilder.activePubkey(context)
        if (pubkeyHex.isBlank()) {
            BackupSnapshotBuilder.markStatus(context, DriveBackupStatus.FAILED, "Akun aktif tidak ditemukan.")
            return@withContext Result.failure()
        }

        BackupSnapshotBuilder.markStatus(context, DriveBackupStatus.RUNNING)

        val passphrase = BackupEncryptionV2.loadSecureLocal(context, pubkeyHex, "autobackup_pass")
        if (passphrase.isNullOrBlank()) {
            BackupSnapshotBuilder.markStatus(context, DriveBackupStatus.NEEDS_PASSWORD, "Password auto-backup belum diatur.")
            showSubtleNotification(
                "Randooom Backup",
                "Password auto-backup belum diatur. Buka Pengaturan untuk mengaktifkan.",
                openBackupSettings = true,
                throttleKey = "needs_password",
                manual = manual
            )
            return@withContext Result.success()
        }

        val auth = authorizeWithOneRetry(context)
        if (auth.status != GoogleDriveClient.AuthStatus.AUTHORIZED || auth.accessToken.isNullOrBlank()) {
            BackupSnapshotBuilder.markStatus(context, DriveBackupStatus.NEEDS_REAUTH, "Otentikasi Google Drive diperlukan.")
            showSubtleNotification(
                "Randooom Backup",
                "Sambungkan ulang Google Drive untuk melanjutkan backup.",
                openBackupSettings = true,
                throttleKey = "needs_reauth",
                manual = manual
            )
            return@withContext Result.success()
        }
        auth.email?.let { prefs.edit().putString(BackupSnapshotBuilder.KEY_ACCOUNT_EMAIL, it).apply() }

        val includeMedia = prefs.getBoolean(BackupSnapshotBuilder.KEY_INCLUDE_MEDIA, false)
        val built = runCatching {
            BackupSnapshotBuilder.buildEncryptedPayload(
                context = context,
                pubkeyHex = pubkeyHex,
                passphrase = passphrase.toCharArray(),
                includeMedia = includeMedia
            )
        }.getOrElse { e ->
            val msg = when {
                e.message?.contains("Kunci akun belum tersedia", true) == true -> "Kunci akun belum tersedia."
                e.message?.contains("Password", true) == true -> "Password backup tidak valid."
                else -> "Gagal menyiapkan data backup."
            }
            val status = if (msg.contains("Kunci akun")) DriveBackupStatus.FAILED else DriveBackupStatus.FAILED
            BackupSnapshotBuilder.markStatus(context, status, msg)
            return@withContext Result.failure()
        }

        val (encryptedPayload, sizeBytes) = built
        val fileName = BackupSnapshotBuilder.accountFileName(pubkeyHex)
        val pubkeyHash = BackupSnapshotBuilder.shortPubkeyHash(pubkeyHex)
        val upload = runCatching {
            GoogleDriveClient.uploadBackupAtomic(auth.accessToken, fileName, encryptedPayload, pubkeyHash)
        }.getOrElse { e ->
            Log.w(TAG, "backup upload error: ")
            BackupSnapshotBuilder.markStatus(context, DriveBackupStatus.FAILED, "Gagal mengunggah backup.")
            return@withContext Result.retry()
        }

        return@withContext when {
            upload.success -> {
                BackupSnapshotBuilder.markStatus(context, DriveBackupStatus.SUCCESS, sizeBytes = sizeBytes, successTime = System.currentTimeMillis())
                if (manual) showSubtleNotification("Randooom Backup", "Backup terenkripsi berhasil disimpan ke Google Drive.", openBackupSettings = false, manual = true)
                Result.success()
            }
            upload.needsReauth -> {
                // one retry already attempted at auth stage; mark needs reauth
                BackupSnapshotBuilder.markStatus(context, DriveBackupStatus.NEEDS_REAUTH, "Sesi Google Drive berakhir.")
                showSubtleNotification(
                    "Randooom Backup",
                    "Sambungkan ulang Google Drive untuk melanjutkan backup.",
                    openBackupSettings = true,
                    throttleKey = "needs_reauth",
                    manual = manual
                )
                Result.success()
            }
            else -> {
                BackupSnapshotBuilder.markStatus(context, DriveBackupStatus.FAILED, "Gagal mengunggah backup.")
                Result.retry()
            }
        }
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

        fun schedule(context: Context, pubkeyHex: String, frequencyHours: Long = BackupSnapshotBuilder.DEFAULT_FREQ_HOURS, wifiOnly: Boolean = true) {
            val cleanPub = pubkeyHex.trim().lowercase()
            if (cleanPub.isBlank()) return
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<DriveBackupWorker>(frequencyHours.coerceAtLeast(12), TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .setInputData(androidx.work.workDataOf(KEY_PUBKEY to cleanPub))
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                BackupSnapshotBuilder.workName(cleanPub),
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun runNow(context: Context, pubkeyHex: String) {
            val cleanPub = pubkeyHex.trim().lowercase()
            if (cleanPub.isBlank()) return
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<DriveBackupWorker>()
                .setConstraints(constraints)
                .setInputData(androidx.work.workDataOf(KEY_PUBKEY to cleanPub, KEY_MANUAL to true))
                .build()
            WorkManager.getInstance(context).enqueue(req)
        }

        fun cancel(context: Context, pubkeyHex: String) {
            val cleanPub = pubkeyHex.trim().lowercase()
            if (cleanPub.isBlank()) return
            WorkManager.getInstance(context).cancelUniqueWork(BackupSnapshotBuilder.workName(cleanPub))
        }

        fun cancelAllForAccount(context: Context, pubkeyHex: String) {
            cancel(context, pubkeyHex)
        }
    }
}
