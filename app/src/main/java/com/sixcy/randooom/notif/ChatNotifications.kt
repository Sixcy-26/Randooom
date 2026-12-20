package com.sixcy.randooom.notif

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.sixcy.randooom.MainActivity
import com.sixcy.randooom.R

object ChatNotifications {
    const val CHANNEL_SERVICE = "randooom_service"
    const val CHANNEL_UPDATES = "randooom_updates"
    const val SERVICE_NOTIF_ID = 1001
    const val UPDATE_NOTIF_ID = 2001
    private const val PREFS = "randooom_notif_prefs"
    private const val KEY_MUTE_PRIVATE = "mute_private"
    private const val KEY_MUTE_GROUP = "mute_group"
    private const val KEY_MUTE_GLOBAL = "mute_global"

    @Volatile
    var isAppInForeground: Boolean = false

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun normalizeType(type: String) = when (type) {
        "private", "group", "global" -> type
        else -> "private"
    }

    fun isMuted(context: Context, type: String): Boolean {
        val p = prefs(context)
        return when (normalizeType(type)) {
            "private" -> p.getBoolean(KEY_MUTE_PRIVATE, false)
            "group" -> p.getBoolean(KEY_MUTE_GROUP, false)
            "global" -> p.getBoolean(KEY_MUTE_GLOBAL, false)
            else -> false
        }
    }

    fun setMuted(context: Context, type: String, muted: Boolean) {
        val key = when (normalizeType(type)) {
            "private" -> KEY_MUTE_PRIVATE
            "group" -> KEY_MUTE_GROUP
            "global" -> KEY_MUTE_GLOBAL
            else -> return
        }
        prefs(context).edit().putBoolean(key, muted).apply()
    }

    private fun soundUriKey(type: String) = "sound_uri_${normalizeType(type)}"
    private fun soundNameKey(type: String) = "sound_name_${normalizeType(type)}"
    private fun channelVerKey(type: String) = "channel_ver_${normalizeType(type)}"

    fun getSoundUri(context: Context, type: String): String = prefs(context).getString(soundUriKey(type), "") ?: ""
    fun getSoundName(context: Context, type: String): String = prefs(context).getString(soundNameKey(type), "Default") ?: "Default"

    fun setSound(context: Context, type: String, uri: String?, name: String?) {
        val t = normalizeType(type)
        val p = prefs(context)
        val ver = p.getInt(channelVerKey(t), 1) + 1
        p.edit()
            .putString(soundUriKey(t), uri ?: "")
            .putString(soundNameKey(t), name ?: "Default")
            .putInt(channelVerKey(t), ver)
            .apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notificationChannels.filter { it.id.startsWith("randooom_${t}_") }.forEach { nm.deleteNotificationChannel(it.id) }
        }
        ensureChannels(context)
    }

    private fun messageChannelId(context: Context, type: String): String {
        val t = normalizeType(type)
        val ver = prefs(context).getInt(channelVerKey(t), 1)
        return "randooom_${t}_v$ver"
    }

    private fun channelLabel(type: String): String = when (normalizeType(type)) {
        "private" -> "Pesan Pribadi"
        "group" -> "Pesan Grup"
        "global" -> "Pesan Randooom"
        else -> "Pesan Chat"
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val audioAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            listOf("private", "group", "global").forEach { type ->
                val soundUriStr = getSoundUri(context, type)
                val channel = NotificationChannel(
                    messageChannelId(context, type),
                    channelLabel(type),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Notifikasi ${channelLabel(type)}"
                    when {
                        soundUriStr == "none" -> setSound(null, null)
                        soundUriStr.isNotBlank() -> setSound(Uri.parse(soundUriStr), audioAttrs)
                        else -> setSound(Settings.System.DEFAULT_NOTIFICATION_URI, audioAttrs)
                    }
                }
                nm.createNotificationChannel(channel)
            }

            val service = NotificationChannel(
                CHANNEL_SERVICE,
                "Layanan Randooom",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menjaga Randooom tetap aktif"
                setShowBadge(false)
            }
            nm.createNotificationChannel(service)

            val updates = NotificationChannel(
                CHANNEL_UPDATES,
                "Pembaruan Aplikasi",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifikasi ketika versi baru Randooom tersedia"
            }
            nm.createNotificationChannel(updates)
        }
    }

    fun canPost(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun showMessageNotification(
        context: Context,
        key: String,
        title: String,
        body: String,
        type: String = "private"
    ) {
        ensureChannels(context)
        if (!canPost(context)) return
        val t = normalizeType(type)
        val muted = isMuted(context, t)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            key.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, messageChannelId(context, t))
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pending)

        val soundUriStr = getSoundUri(context, t)
        if (muted || soundUriStr == "none") {
            builder.setSilent(true)
            builder.setPriority(NotificationCompat.PRIORITY_LOW)
        } else {
            builder.setPriority(NotificationCompat.PRIORITY_HIGH)
            val soundUri = if (soundUriStr.isNotBlank()) Uri.parse(soundUriStr) else Settings.System.DEFAULT_NOTIFICATION_URI
            builder.setSound(soundUri)
        }

        try {
            NotificationManagerCompat.from(context).notify((key.hashCode() and 0x7fffffff), builder.build())
        } catch (_: SecurityException) {
            // permission denied
        }
    }

    fun showUpdateNotification(
        context: Context,
        latestVersion: String,
        releaseNotes: String,
        downloadUrl: String
    ) {
        ensureChannels(context)
        if (!canPost(context)) return

        val target = if (downloadUrl.isNotBlank()) {
            Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl))
        } else {
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }

        val pending = PendingIntent.getActivity(
            context,
            UPDATE_NOTIF_ID,
            target,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val body = "Versi v$latestVersion tersedia. Ketuk untuk memperbarui."
        val bigText = buildString {
            append("Versi v")
            append(latestVersion)
            append(" tersedia.")
            val notes = releaseNotes.trim()
            if (notes.isNotBlank()) {
                append("\n\n")
                append(notes.take(500))
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle("Update Randooom tersedia")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)

        try {
            NotificationManagerCompat.from(context).notify(UPDATE_NOTIF_ID, builder.build())
        } catch (_: SecurityException) {
            // permission denied
        }
    }
}
