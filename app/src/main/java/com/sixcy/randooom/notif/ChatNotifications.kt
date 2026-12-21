package com.sixcy.randooom.notif

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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
    const val CALL_NOTIF_ID = 3001
    private const val PREFS = "randooom_notif_prefs"
    private const val KEY_MUTE_PRIVATE = "mute_private"
    private const val KEY_MUTE_GROUP = "mute_group"
    private const val KEY_MUTE_GLOBAL = "mute_global"
    private const val KEY_MUTE_CALLS = "mute_calls"
    private const val KEY_VIBRATE_PRIVATE = "vibrate_private"
    private const val KEY_VIBRATE_GROUP = "vibrate_group"
    private const val KEY_VIBRATE_GLOBAL = "vibrate_global"
    private const val KEY_VIBRATE_CALLS = "vibrate_calls"

    @Volatile
    var isAppInForeground: Boolean = false

    @Volatile
    private var activeRingtone: Ringtone? = null
    @Volatile
    private var activeCallRingtone: Ringtone? = null

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun normalizeType(type: String) = when (type) {
        "private", "group", "global" -> type
        else -> "private"
    }

    fun isMuted(context: Context, type: String): Boolean {
        val p = prefs(context)
        return when (type) {
            "private" -> p.getBoolean(KEY_MUTE_PRIVATE, false)
            "group" -> p.getBoolean(KEY_MUTE_GROUP, false)
            "global" -> p.getBoolean(KEY_MUTE_GLOBAL, false)
            "calls" -> p.getBoolean(KEY_MUTE_CALLS, false)
            else -> p.getBoolean(KEY_MUTE_PRIVATE, false)
        }
    }

    fun setMuted(context: Context, type: String, muted: Boolean) {
        val p = prefs(context)
        if (type == "calls") {
            val ver = p.getInt("channel_ver_calls", 1) + 1
            p.edit().putBoolean(KEY_MUTE_CALLS, muted).putInt("channel_ver_calls", ver).apply()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notificationChannels.filter { it.id.startsWith("randooom_calls_") }.forEach { nm.deleteNotificationChannel(it.id) }
            }
        } else {
            val key = when (normalizeType(type)) {
                "private" -> KEY_MUTE_PRIVATE
                "group" -> KEY_MUTE_GROUP
                "global" -> KEY_MUTE_GLOBAL
                else -> return
            }
            p.edit().putBoolean(key, muted).apply()
        }
        ensureChannels(context)
    }

    fun isVibrationEnabled(context: Context, type: String): Boolean {
        val p = prefs(context)
        return when (type) {
            "private" -> p.getBoolean(KEY_VIBRATE_PRIVATE, true)
            "group" -> p.getBoolean(KEY_VIBRATE_GROUP, true)
            "global" -> p.getBoolean(KEY_VIBRATE_GLOBAL, true)
            "calls" -> p.getBoolean(KEY_VIBRATE_CALLS, true)
            else -> true
        }
    }

    fun isChatMuted(context: Context, chatId: String): Boolean =
        prefs(context).getBoolean("mute_chat_$chatId", false)

    fun setChatMuted(context: Context, chatId: String, muted: Boolean) {
        prefs(context).edit().putBoolean("mute_chat_$chatId", muted).apply()
    }

    fun isChatVibrateEnabled(context: Context, chatId: String, default: Boolean): Boolean =
        if (prefs(context).contains("vibrate_chat_$chatId")) prefs(context).getBoolean("vibrate_chat_$chatId", default)
        else default

    fun setChatVibrateEnabled(context: Context, chatId: String, enabled: Boolean) {
        prefs(context).edit().putBoolean("vibrate_chat_$chatId", enabled).apply()
    }

    fun getChatRingtoneUri(context: Context, chatId: String): String =
        prefs(context).getString("ringtone_chat_$chatId", "") ?: ""

    fun setChatRingtoneUri(context: Context, chatId: String, uri: String) {
        prefs(context).edit().putString("ringtone_chat_$chatId", uri).apply()
    }

    fun setVibrationEnabled(context: Context, type: String, enabled: Boolean) {
        val p = prefs(context)
        if (type == "calls") {
            val ver = p.getInt("channel_ver_calls", 1) + 1
            p.edit().putBoolean(KEY_VIBRATE_CALLS, enabled).putInt("channel_ver_calls", ver).apply()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notificationChannels.filter { it.id.startsWith("randooom_calls_") }.forEach { nm.deleteNotificationChannel(it.id) }
            }
        } else {
            val t = normalizeType(type)
            val key = when (t) {
                "private" -> KEY_VIBRATE_PRIVATE
                "group" -> KEY_VIBRATE_GROUP
                "global" -> KEY_VIBRATE_GLOBAL
                else -> return
            }
            val ver = p.getInt(channelVerKey(t), 1) + 1
            p.edit().putBoolean(key, enabled).putInt(channelVerKey(t), ver).apply()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notificationChannels.filter { it.id.startsWith("randooom_${t}_") }.forEach { nm.deleteNotificationChannel(it.id) }
            }
        }
        ensureChannels(context)
    }

    private fun soundUriKey(type: String) = "sound_uri_${normalizeType(type)}"
    private fun soundNameKey(type: String) = "sound_name_${normalizeType(type)}"
    private fun channelVerKey(type: String) = "channel_ver_${normalizeType(type)}"

    fun getSoundUri(context: Context, type: String): String {
        return if (type == "calls") {
            prefs(context).getString("sound_uri_calls", "") ?: ""
        } else {
            prefs(context).getString(soundUriKey(type), "") ?: ""
        }
    }

    fun getSoundName(context: Context, type: String): String {
        return if (type == "calls") {
            prefs(context).getString("sound_name_calls", "Default System") ?: "Default System"
        } else {
            prefs(context).getString(soundNameKey(type), "Default") ?: "Default"
        }
    }

    fun setSound(context: Context, type: String, uri: String?, name: String?) {
        val p = prefs(context)
        if (type == "calls") {
            val ver = p.getInt("channel_ver_calls", 1) + 1
            p.edit()
                .putString("sound_uri_calls", uri ?: "")
                .putString("sound_name_calls", name ?: "Default System")
                .putInt("channel_ver_calls", ver)
                .apply()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notificationChannels.filter { it.id.startsWith("randooom_calls_") }.forEach { nm.deleteNotificationChannel(it.id) }
            }
        } else {
            val t = normalizeType(type)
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
        }
        ensureChannels(context)
    }

    private fun messageChannelId(context: Context, type: String): String {
        val t = normalizeType(type)
        val ver = prefs(context).getInt(channelVerKey(t), 1)
        return "randooom_${t}_v$ver"
    }

    private fun callsChannelId(context: Context): String {
        val ver = prefs(context).getInt("channel_ver_calls", 1)
        return "randooom_calls_v$ver"
    }

    private fun channelLabel(type: String): String = when (normalizeType(type)) {
        "private" -> "Pesan Pribadi"
        "group" -> "Pesan Grup"
        "global" -> "Pesan Randooom"
        else -> "Pesan Chat"
    }

    private fun resolveSoundUri(context: Context, type: String): Uri? {
        val soundUriStr = getSoundUri(context, type)
        return when {
            soundUriStr == "none" -> null
            soundUriStr.isNotBlank() -> Uri.parse(soundUriStr)
            else -> Settings.System.DEFAULT_NOTIFICATION_URI
        }
    }

    private fun resolveCallSoundUri(context: Context): Uri? {
        val soundUriStr = getSoundUri(context, "calls")
        return when {
            soundUriStr == "none" -> null
            soundUriStr.isNotBlank() -> Uri.parse(soundUriStr)
            else -> Settings.System.DEFAULT_RINGTONE_URI ?: Settings.System.DEFAULT_NOTIFICATION_URI
        }
    }

    fun vibrateDevice(context: Context, pattern: LongArray = longArrayOf(0, 250, 150, 250)) {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(pattern, -1)
                }
            }
        } catch (_: Exception) {}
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
                val vibrate = isVibrationEnabled(context, type)
                val channel = NotificationChannel(
                    messageChannelId(context, type),
                    channelLabel(type),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Notifikasi ${channelLabel(type)}"
                    enableVibration(vibrate)
                    if (vibrate) {
                        vibrationPattern = longArrayOf(0, 250, 150, 250)
                    }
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

            val callAudioAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val callMuted = isMuted(context, "calls")
            val callSoundUri = resolveCallSoundUri(context)
            val callVibrate = isVibrationEnabled(context, "calls")
            val calls = NotificationChannel(
                callsChannelId(context),
                "Panggilan Masuk",
                if (callMuted) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifikasi panggilan masuk"
                enableVibration(callVibrate)
                if (callVibrate) {
                    vibrationPattern = longArrayOf(0, 800, 800, 800)
                }
                if (callMuted || callSoundUri == null) {
                    setSound(null, null)
                } else {
                    setSound(callSoundUri, callAudioAttrs)
                }
            }
            nm.createNotificationChannel(calls)
        }
    }

    fun canPost(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun playMessageSound(context: Context, type: String = "private", isPing: Boolean = false, chatId: String = "") {
        val t = normalizeType(type)
        val chatMuted = chatId.isNotBlank() && isChatMuted(context, chatId)
        if (isMuted(context, t) || chatMuted) return
        val vibrate = if (chatId.isNotBlank() && prefs(context).contains("vibrate_chat_$chatId")) isChatVibrateEnabled(context, chatId, isVibrationEnabled(context, t)) else isVibrationEnabled(context, t)
        if (vibrate) {
            val pattern = if (isPing) longArrayOf(0, 200, 100, 200, 100, 400) else longArrayOf(0, 200)
            vibrateDevice(context, pattern)
        }
        val custom = if (chatId.isNotBlank()) getChatRingtoneUri(context, chatId) else ""
        val uri = when {
            custom == "none" -> null
            custom.isNotBlank() -> runCatching { Uri.parse(custom) }.getOrNull()
            else -> resolveSoundUri(context, t)
        } ?: return
        try {
            val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone.isLooping = false
            }
            ringtone.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            activeRingtone?.let { if (it.isPlaying) it.stop() }
            activeRingtone = ringtone
            ringtone.play()
        } catch (_: Exception) {
        }
    }

    fun playIncomingCallSound(context: Context) {
        try {
            stopIncomingCallSound()
            if (isMuted(context, "calls")) return
            if (isVibrationEnabled(context, "calls")) {
                vibrateDevice(context, longArrayOf(0, 800, 800, 800))
            }
            val uri = resolveCallSoundUri(context) ?: return
            val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone.isLooping = true
            }
            ringtone.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setLegacyStreamType(AudioManager.STREAM_RING)
                .build()
            activeCallRingtone = ringtone
            ringtone.play()
        } catch (_: Exception) {
        }
    }

    fun stopIncomingCallSound() {
        try {
            activeCallRingtone?.let { if (it.isPlaying) it.stop() }
        } catch (_: Exception) {
        } finally {
            activeCallRingtone = null
        }
    }

    fun showMessageNotification(
        context: Context,
        key: String,
        title: String,
        body: String,
        type: String = "private",
        isPing: Boolean = false,
        chatId: String = ""
    ) {
        ensureChannels(context)
        val t = normalizeType(type)
        val chatMuted = chatId.isNotBlank() && isChatMuted(context, chatId)
        val muted = isMuted(context, t) || chatMuted

        // Saat app di foreground, tetap bunyikan notifikasi / getarkan (tanpa spam tray)
        if (isAppInForeground) {
            if (!muted) playMessageSound(context, t, isPing, chatId)
            return
        }

        if (!canPost(context)) return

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
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)

        val custom = if (chatId.isNotBlank()) getChatRingtoneUri(context, chatId) else ""
        val soundUri = when {
            custom == "none" -> null
            custom.isNotBlank() -> runCatching { Uri.parse(custom) }.getOrNull()
            else -> resolveSoundUri(context, t)
        }
        val vibrate = if (chatId.isNotBlank() && prefs(context).contains("vibrate_chat_$chatId")) {
            isChatVibrateEnabled(context, chatId, isVibrationEnabled(context, t))
        } else {
            isVibrationEnabled(context, t)
        }
        if (muted || soundUri == null) {
            builder.setSilent(true)
            builder.setPriority(NotificationCompat.PRIORITY_LOW)
        } else {
            builder.setPriority(NotificationCompat.PRIORITY_HIGH)
            if (vibrate) {
                val pattern = if (isPing) longArrayOf(0, 200, 100, 200, 100, 400) else longArrayOf(0, 250, 150, 250)
                builder.setVibrate(pattern)
            } else {
                builder.setVibrate(longArrayOf(0L))
            }
            builder.setSound(soundUri)
        }

        try {
            NotificationManagerCompat.from(context).notify((key.hashCode() and 0x7fffffff), builder.build())
        } catch (_: SecurityException) {
            // permission denied
        }
    }

    fun showIncomingCallNotification(
        context: Context,
        callerName: String,
        isVideo: Boolean
    ) {
        ensureChannels(context)
        val callMuted = isMuted(context, "calls")
        val callSoundUri = resolveCallSoundUri(context)

        // Foreground: mainkan ringtone & getaran manual jika tidak muted
        if (isAppInForeground) {
            if (!callMuted) playIncomingCallSound(context)
        } else {
            stopIncomingCallSound()
        }

        if (!canPost(context)) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            CALL_NOTIF_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (isVideo) "Video call masuk" else "Panggilan masuk"
        val body = callerName.ifBlank { "Seseorang" }
        val vibrate = isVibrationEnabled(context, "calls")

        val builder = NotificationCompat.Builder(context, callsChannelId(context))
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(if (callMuted) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        if (isAppInForeground || callMuted || callSoundUri == null) {
            builder.setSilent(true)
        } else {
            if (vibrate) {
                builder.setVibrate(longArrayOf(0, 800, 800, 800))
            } else {
                builder.setVibrate(longArrayOf(0L))
            }
            builder.setSound(callSoundUri)
        }

        try {
            NotificationManagerCompat.from(context).notify(CALL_NOTIF_ID, builder.build())
        } catch (_: SecurityException) {
            // permission denied
        }
    }

    fun cancelIncomingCallNotification(context: Context) {
        stopIncomingCallSound()
        try {
            NotificationManagerCompat.from(context).cancel(CALL_NOTIF_ID)
        } catch (_: Exception) {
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
