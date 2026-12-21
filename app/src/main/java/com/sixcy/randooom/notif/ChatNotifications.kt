package com.sixcy.randooom.notif

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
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
import androidx.core.content.edit
import androidx.core.net.toUri
import com.sixcy.randooom.MainActivity
import com.sixcy.randooom.R

object ChatNotifications {
    const val CHANNEL_SERVICE = "randooom_service"
    const val CHANNEL_UPDATES = "randooom_updates"
    const val CHANNEL_FRIEND_REQUESTS = "randooom_friend_requests"
    const val SERVICE_NOTIF_ID = 1001
    const val UPDATE_NOTIF_ID = 2001
    const val CALL_NOTIF_ID = 3001
    const val FRIEND_REQUEST_NOTIF_ID = 4001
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
    var activeChatType: String? = null

    @Volatile
    var activeChatId: String? = null

    @Volatile
    private var activeRingtone: Ringtone? = null
    @Volatile
    private var activeCallRingtone: Ringtone? = null

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun normalizeType(type: String) = when (type) {
        "private", "group", "global", "cuy" -> type
        else -> "private"
    }

    fun isMuted(context: Context, type: String): Boolean {
        val p = prefs(context)
        return when (type) {
            "calls" -> p.getBoolean(KEY_MUTE_CALLS, false)
            "video_calls" -> p.getBoolean("mute_video_calls", false)
            else -> when (normalizeType(type)) {
                "private" -> p.getBoolean(KEY_MUTE_PRIVATE, false)
                "group" -> p.getBoolean(KEY_MUTE_GROUP, false)
                "global" -> p.getBoolean(KEY_MUTE_GLOBAL, false)
                "cuy" -> p.getBoolean("mute_cuy", false)
                else -> false
            }
        }
    }

    fun setMuted(context: Context, type: String, muted: Boolean) {
        val p = prefs(context)
        if (type == "calls" || type == "video_calls") {
            val ver = p.getInt("channel_ver_$type", 1) + 1
            val key = if (type == "calls") KEY_MUTE_CALLS else "mute_video_calls"
            p.edit { putBoolean(key, muted).putInt("channel_ver_$type", ver) }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notificationChannels.filter { it.id.startsWith("randooom_${type}_") }.forEach { nm.deleteNotificationChannel(it.id) }
        } else {
            val key = when (normalizeType(type)) {
                "private" -> KEY_MUTE_PRIVATE
                "group" -> KEY_MUTE_GROUP
                "global" -> KEY_MUTE_GLOBAL
                "cuy" -> "mute_cuy"
                else -> return
            }
            p.edit { putBoolean(key, muted) }
        }
        ensureChannels(context)
    }

    fun isVibrationEnabled(context: Context, type: String): Boolean {
        val p = prefs(context)
        return when (type) {
            "calls" -> p.getBoolean(KEY_VIBRATE_CALLS, true)
            "video_calls" -> p.getBoolean("vibrate_video_calls", true)
            else -> when (normalizeType(type)) {
                "private" -> p.getBoolean(KEY_VIBRATE_PRIVATE, true)
                "group" -> p.getBoolean(KEY_VIBRATE_GROUP, true)
                "global" -> p.getBoolean(KEY_VIBRATE_GLOBAL, true)
                "cuy" -> p.getBoolean("vibrate_cuy", true)
                else -> true
            }
        }
    }

    fun isChatMuted(context: Context, chatId: String): Boolean =
        prefs(context).getBoolean("mute_chat_$chatId", false)

    fun setChatMuted(context: Context, chatId: String, muted: Boolean) {
        prefs(context).edit { putBoolean("mute_chat_$chatId", muted) }
    }

    fun isChatVibrateEnabled(context: Context, chatId: String, default: Boolean): Boolean =
        if (prefs(context).contains("vibrate_chat_$chatId")) prefs(context).getBoolean("vibrate_chat_$chatId", default)
        else default

    fun setChatVibrateEnabled(context: Context, chatId: String, enabled: Boolean) {
        prefs(context).edit { putBoolean("vibrate_chat_$chatId", enabled) }
    }

    fun getChatRingtoneUri(context: Context, chatId: String): String =
        prefs(context).getString("ringtone_chat_$chatId", "") ?: ""

    fun setChatRingtoneUri(context: Context, chatId: String, uri: String) {
        prefs(context).edit { putString("ringtone_chat_$chatId", uri) }
    }

    fun setVibrationEnabled(context: Context, type: String, enabled: Boolean) {
        val p = prefs(context)
        if (type == "calls" || type == "video_calls") {
            val ver = p.getInt("channel_ver_$type", 1) + 1
            val key = if (type == "calls") KEY_VIBRATE_CALLS else "vibrate_video_calls"
            p.edit { putBoolean(key, enabled).putInt("channel_ver_$type", ver) }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notificationChannels.filter { it.id.startsWith("randooom_${type}_") }.forEach { nm.deleteNotificationChannel(it.id) }
        } else {
            val t = normalizeType(type)
            val key = when (t) {
                "private" -> KEY_VIBRATE_PRIVATE
                "group" -> KEY_VIBRATE_GROUP
                "global" -> KEY_VIBRATE_GLOBAL
                "cuy" -> "vibrate_cuy"
                else -> return
            }
            val ver = p.getInt(channelVerKey(t), 1) + 1
            p.edit { putBoolean(key, enabled).putInt(channelVerKey(t), ver) }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notificationChannels.filter { it.id.startsWith("randooom_${t}_") }.forEach { nm.deleteNotificationChannel(it.id) }
        }
        ensureChannels(context)
    }

    private fun soundUriKey(type: String) = "sound_uri_${normalizeType(type)}"
    private fun soundNameKey(type: String) = "sound_name_${normalizeType(type)}"
    private fun channelVerKey(type: String) = "channel_ver_${normalizeType(type)}"

    fun getSoundUri(context: Context, type: String): String {
        return if (type == "calls" || type == "video_calls") {
            prefs(context).getString("sound_uri_$type", "") ?: ""
        } else {
            prefs(context).getString(soundUriKey(type), "") ?: ""
        }
    }

    fun getSoundName(context: Context, type: String): String {
        return if (type == "calls" || type == "video_calls") {
            prefs(context).getString("sound_name_$type", "Default System") ?: "Default System"
        } else {
            prefs(context).getString(soundNameKey(type), "Default") ?: "Default"
        }
    }

    fun setSound(context: Context, type: String, uri: String?, name: String?) {
        val p = prefs(context)
        if (type == "calls" || type == "video_calls") {
            val ver = p.getInt("channel_ver_$type", 1) + 1
            p.edit {
                putString("sound_uri_$type", uri ?: "")
                putString("sound_name_$type", name ?: "Default System")
                putInt("channel_ver_$type", ver)
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notificationChannels.filter { it.id.startsWith("randooom_${type}_") }.forEach { nm.deleteNotificationChannel(it.id) }
        } else {
            val t = normalizeType(type)
            val ver = p.getInt(channelVerKey(t), 1) + 1
            p.edit {
                putString(soundUriKey(t), uri ?: "")
                putString(soundNameKey(t), name ?: "Default")
                putInt(channelVerKey(t), ver)
            }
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

    private fun callsChannelId(context: Context, type: String = "calls"): String {
        val ver = prefs(context).getInt("channel_ver_$type", 1)
        return "randooom_${type}_v$ver"
    }

    private fun channelLabel(type: String): String = when (normalizeType(type)) {
        "private" -> "Pesan Pribadi"
        "group" -> "Pesan Grup"
        "global" -> "Pesan Randooom"
        "cuy" -> "CUY!!"
        else -> "Pesan Chat"
    }

    private fun resolveSoundUri(context: Context, type: String): Uri? {
        val soundUriStr = getSoundUri(context, type)
        return when {
            soundUriStr == "none" -> null
            soundUriStr.isNotBlank() -> soundUriStr.toUri()
            else -> Settings.System.DEFAULT_NOTIFICATION_URI
        }
    }

    private fun resolveCallSoundUri(context: Context, type: String = "calls"): Uri? {
        val soundUriStr = getSoundUri(context, type)
        return when {
            soundUriStr == "none" -> null
            soundUriStr.isNotBlank() -> soundUriStr.toUri()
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
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            }
        } catch (_: Exception) {}
    }

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        listOf("private", "group", "global", "cuy").forEach { type ->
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
                    soundUriStr.isNotBlank() -> setSound(soundUriStr.toUri(), audioAttrs)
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
        listOf("calls" to "Panggilan Masuk", "video_calls" to "Video Call Masuk").forEach { (type, label) ->
            val callMuted = isMuted(context, type)
            val callSoundUri = resolveCallSoundUri(context, type)
            val callVibrate = isVibrationEnabled(context, type)
            val calls = NotificationChannel(
                callsChannelId(context, type),
                label,
                if (callMuted) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifikasi $label"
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

        val friendRequestsChannel = NotificationChannel(
            CHANNEL_FRIEND_REQUESTS,
            "Permintaan Pertemanan",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifikasi saat ada permintaan pertemanan baru"
            enableVibration(true)
        }
        nm.createNotificationChannel(friendRequestsChannel)
    }

    fun canPost(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun playNotificationSound(context: Context, type: String = "private") {
        try {
            stopNotificationSound()
            val uri = resolveSoundUri(context, type) ?: return
            val ringtone = RingtoneManager.getRingtone(context, uri) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone.isLooping = false
            }
            activeRingtone = ringtone
            ringtone.play()
        } catch (_: Exception) {}
    }

    fun stopNotificationSound() {
        try {
            activeRingtone?.stop()
            activeRingtone = null
        } catch (_: Exception) {}
    }

    fun playIncomingCallSound(context: Context, isVideo: Boolean = false) {
        try {
            stopIncomingCallSound()
            val type = if (isVideo) "video_calls" else "calls"
            val uri = resolveCallSoundUri(context, type) ?: return
            val ringtone = RingtoneManager.getRingtone(context, uri) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone.isLooping = true
            }
            activeCallRingtone = ringtone
            ringtone.play()
        } catch (_: Exception) {}
    }

    fun stopIncomingCallSound() {
        try {
            activeCallRingtone?.stop()
            activeCallRingtone = null
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    fun showMessageNotification(
        context: Context,
        key: String,
        title: String,
        body: String,
        type: String,
        isPing: Boolean = false,
        chatId: String? = null
    ) {
        ensureChannels(context)
        val normalizedType = normalizeType(type)
        val actualIsPing = isPing || normalizedType == "cuy"

        if (isChatMuted(context, chatId ?: "")) return
        if (isMuted(context, normalizedType)) return
        if (isAppInForeground && activeChatType == normalizedType) return

        val vibrateEnabled = isChatVibrateEnabled(context, chatId ?: "", isVibrationEnabled(context, normalizedType))
        val customRingtoneStr = getChatRingtoneUri(context, chatId ?: "")
        val soundUri = when {
            customRingtoneStr == "none" -> null
            customRingtoneStr.isNotBlank() -> customRingtoneStr.toUri()
            else -> resolveSoundUri(context, normalizedType)
        }

        if (isAppInForeground) {
            if (vibrateEnabled) vibrateDevice(context, if (actualIsPing) longArrayOf(0, 200, 100, 200, 100, 400) else longArrayOf(0, 250, 150, 250))
            if (soundUri != null) playNotificationSound(context, normalizedType)
        } else {
            stopNotificationSound()
        }

        if (!canPost(context)) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("chat_type", normalizedType)
            if (!chatId.isNullOrBlank()) putExtra("chat_id", chatId)
        }

        val pending = PendingIntent.getActivity(
            context,
            key.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = messageChannelId(context, normalizedType)
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)

        if (isAppInForeground) {
            builder.setSilent(true)
        } else {
            if (vibrateEnabled) {
                val pattern = if (actualIsPing) longArrayOf(0, 200, 100, 200, 100, 400) else longArrayOf(0, 250, 150, 250)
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

    fun showNotification(
        context: Context,
        title: String,
        body: String,
        chatType: String,
        chatId: String? = null,
        senderName: String? = null
    ) {
        val key = if (!chatId.isNullOrBlank()) "$chatType:$chatId" else title
        showMessageNotification(
            context = context,
            key = key,
            title = title,
            body = body,
            type = chatType,
            isPing = chatType == "cuy",
            chatId = chatId
        )
    }

    @SuppressLint("MissingPermission")
    fun showIncomingCallNotification(
        context: Context,
        callerName: String,
        isVideo: Boolean
    ) {
        ensureChannels(context)
        val type = if (isVideo) "video_calls" else "calls"
        val callMuted = isMuted(context, type)
        val callSoundUri = resolveCallSoundUri(context, type)

        // Foreground: mainkan ringtone & getaran manual jika tidak muted
        if (isAppInForeground) {
            if (!callMuted) playIncomingCallSound(context, isVideo)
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
        val vibrate = isVibrationEnabled(context, type)

        val builder = NotificationCompat.Builder(context, callsChannelId(context, type))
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

    @SuppressLint("MissingPermission")
    fun showUpdateNotification(
        context: Context,
        latestVersion: String,
        releaseNotes: String,
        downloadUrl: String
    ) {
        ensureChannels(context)
        if (!canPost(context)) return

        val target = if (downloadUrl.isNotBlank()) {
            Intent(Intent.ACTION_VIEW, downloadUrl.toUri())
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

    @SuppressLint("MissingPermission")
    fun showFriendRequestNotification(
        context: Context,
        senderUsername: String
    ) {
        ensureChannels(context)
        if (!canPost(context)) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("nav_tab", 1)
        }
        val pending = PendingIntent.getActivity(
            context,
            FRIEND_REQUEST_NOTIF_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = "Permintaan Pertemanan Baru"
        val body = "@$senderUsername ingin berteman dengan Anda."

        val builder = NotificationCompat.Builder(context, CHANNEL_FRIEND_REQUESTS)
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)

        try {
            NotificationManagerCompat.from(context).notify(FRIEND_REQUEST_NOTIF_ID + senderUsername.hashCode(), builder.build())
        } catch (_: SecurityException) {}
    }
}
