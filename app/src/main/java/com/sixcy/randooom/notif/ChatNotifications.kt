package com.sixcy.randooom.notif

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import com.sixcy.randooom.MainActivity
import com.sixcy.randooom.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max

object ChatNotifications {
    const val CHANNEL_SERVICE = "randooom_service_status"
    const val CHANNEL_CALL_SERVICE = "randooom_call_service"
    private const val LEGACY_CHANNEL_SERVICE = "randooom_service"
    const val CHANNEL_UPDATES = "randooom_updates"
    const val CHANNEL_FRIEND_REQUESTS = "randooom_friend_requests"
    const val CHANNEL_FEED = "randooom_feed_activity"
    const val SERVICE_NOTIF_ID = 1001
    const val UPDATE_NOTIF_ID = 2001
    const val CALL_NOTIF_ID = 3001
    const val FRIEND_REQUEST_NOTIF_ID = 4001
    const val UNREAD_NOTIF_ID = 4100
    private const val FEED_NOTIF_BASE_ID = 5000
    private const val PREFS = "randooom_notif_prefs"
    private const val KEY_MUTE_PRIVATE = "mute_private"
    private const val KEY_MUTE_GROUP = "mute_group"
    private const val KEY_MUTE_GLOBAL = "mute_global"
    private const val KEY_MUTE_CALLS = "mute_calls"
    private const val KEY_VIBRATE_PRIVATE = "vibrate_private"
    private const val KEY_VIBRATE_GROUP = "vibrate_group"
    private const val KEY_VIBRATE_GLOBAL = "vibrate_global"
    private const val KEY_VIBRATE_CALLS = "vibrate_calls"
    private const val TAG = "NOTIF_TRACE"
    private const val MAX_STACK_LINES = 7
    private const val SOUND_COOLDOWN_MS = 2500L

    data class ActiveChat(val type: String = "none", val id: String = "")

    private data class UnreadEntry(
        val key: String,
        val type: String,
        val chatId: String,
        val title: String,
        val body: String,
        val timestamp: Long,
        val isPing: Boolean
    )

    @Volatile var isAppInForeground: Boolean = false
    @Volatile var activeChatType: String? = null
    @Volatile var activeChatId: String? = null
    @Volatile var activeAccountPubKey: String = ""

    @Volatile private var activeRingtone: Ringtone? = null
    @Volatile private var activeCallRingtone: Ringtone? = null
    @Volatile private var lastAlertAtMs: Long = 0L

    private val lock = Any()
    private val unreadStack = mutableListOf<UnreadEntry>()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun normalizeType(type: String) = when (type) {
        "private", "group", "global", "cuy" -> type
        else -> "private"
    }

    private fun normalizePubkey(value: String?): String = value?.trim()?.lowercase().orEmpty()
    private fun isValidPubkey(value: String): Boolean = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

    private fun accountScope(context: Context): String {
        val pk = normalizePubkey(activeAccountPubKey)
        if (isValidPubkey(pk)) return pk
        // fallback to last known active account from app prefs
        val appPrefs = context.getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)
        val fromPrefs = normalizePubkey(appPrefs.getString("current_user_id", null))
        return if (isValidPubkey(fromPrefs)) fromPrefs else "anon"
    }

    private fun stackFile(context: Context): File {
        val dir = File(context.filesDir, "notif_stacks")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "stack_${accountScope(context)}.json")
    }

    private fun loadStackLocked(context: Context) {
        if (unreadStack.isNotEmpty()) return
        val f = stackFile(context)
        if (!f.exists()) return
        runCatching {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                unreadStack.add(
                    UnreadEntry(
                        key = o.optString("key"),
                        type = o.optString("type", "private"),
                        chatId = o.optString("chatId", ""),
                        title = o.optString("title", "Randooom 2.0"),
                        body = o.optString("body", ""),
                        timestamp = o.optLong("timestamp", System.currentTimeMillis()),
                        isPing = o.optBoolean("isPing", false)
                    )
                )
            }
            val maxTs = unreadStack.maxOfOrNull { it.timestamp } ?: 0L
            if (maxTs > lastAlertAtMs) lastAlertAtMs = maxTs
        }.onFailure { Log.w(TAG, "[NOTIF_TRACE] load stack failed: ${it.message}") }
    }

    private fun persistStackLocked(context: Context) {
        runCatching {
            val arr = JSONArray()
            unreadStack.takeLast(50).forEach { e ->
                arr.put(JSONObject().apply {
                    put("key", e.key)
                    put("type", e.type)
                    put("chatId", e.chatId)
                    put("title", e.title)
                    put("body", e.body)
                    put("timestamp", e.timestamp)
                    put("isPing", e.isPing)
                })
            }
            stackFile(context).writeText(arr.toString())
        }.onFailure { Log.w(TAG, "[NOTIF_TRACE] persist stack failed: ${it.message}") }
    }

    fun setActiveAccount(pubKey: String?) {
        val normalized = normalizePubkey(pubKey)
        if (activeAccountPubKey != normalized) {
            synchronized(lock) { unreadStack.clear() }
            activeAccountPubKey = normalized
        }
    }

    fun onEnterChatRoom(context: Context, type: String, chatId: String?) {
        val t = normalizeType(type)
        val id = chatId?.trim()?.lowercase().orEmpty()
        activeChatType = t
        activeChatId = id
        clearRoomNotifications(context, t, id)
        Log.i(TAG, "[NOTIF_TRACE] enterRoom type=$t id=${id.take(12)}")
    }

    fun onLeaveChatRoom(context: Context, type: String, chatId: String?) {
        val t = normalizeType(type)
        val id = chatId?.trim()?.lowercase().orEmpty()
        if (activeChatType == t && activeChatId == id) {
            activeChatType = null
            activeChatId = null
        }
        Log.i(TAG, "[NOTIF_TRACE] leaveRoom type=$t id=${id.take(12)} active=${activeChatType}/${activeChatId?.take(12)}")
    }

    fun clearRoomNotifications(context: Context, type: String, chatId: String?) {
        val t = normalizeType(type)
        val id = chatId?.trim()?.lowercase().orEmpty()
        synchronized(lock) {
            loadStackLocked(context)
            val before = unreadStack.size
            unreadStack.removeAll { it.type == t && (id.isEmpty() || it.chatId == id) }
            if (before != unreadStack.size) {
                persistStackLocked(context)
                Log.i(TAG, "[NOTIF_TRACE] clearRoom type=$t id=${id.take(12)} removed=${before - unreadStack.size} remaining=${unreadStack.size}")
            }
        }
        refreshOrCancelSummary(context)
    }

    fun clearAllUnread(context: Context) {
        synchronized(lock) {
            unreadStack.clear()
            runCatching { stackFile(context).delete() }
        }
        lastAlertAtMs = 0L
        cancelSummary(context)
        Log.i(TAG, "[NOTIF_TRACE] clearAllUnread account=${accountScope(context).take(12)}")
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

    fun callsChannelId(context: Context, type: String = "calls"): String {
        val ver = prefs(context).getInt("channel_ver_$type", 1)
        return "randooom_${type}_v$ver"
    }

    private fun channelLabel(type: String): String = when (normalizeType(type)) {
        "private" -> "Pesan Pribadi"
        "group" -> "Pesan Grup"
        "global" -> "Pesan Randooom 2.0"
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
                if (vibrate) vibrationPattern = longArrayOf(0, 250, 150, 250)
                when {
                    soundUriStr == "none" -> setSound(null, null)
                    soundUriStr.isNotBlank() -> setSound(soundUriStr.toUri(), audioAttrs)
                    else -> setSound(Settings.System.DEFAULT_NOTIFICATION_URI, audioAttrs)
                }
            }
            nm.createNotificationChannel(channel)
        }

        ensureServiceNotificationChannel(context)

        val updates = NotificationChannel(
            CHANNEL_UPDATES,
            "Pembaruan Aplikasi",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = "Notifikasi ketika versi baru Randooom 2.0 tersedia" }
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
                if (callVibrate) vibrationPattern = longArrayOf(0, 800, 800, 800)
                if (callMuted || callSoundUri == null) setSound(null, null) else setSound(callSoundUri, callAudioAttrs)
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

        val feedChannel = NotificationChannel(
            CHANNEL_FEED,
            "Aktivitas Feed",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifikasi saat ada yang menyukai atau mengomentari postingan kamu"
            enableVibration(true)
        }
        nm.createNotificationChannel(feedChannel)
    }

    fun ensureServiceNotificationChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Hapus channel lama agar tidak tertinggal sebagai duplikat di Pengaturan HP.
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_SERVICE) }

        val existing = nm.getNotificationChannel(CHANNEL_SERVICE)
        if (existing == null) {
            val service = NotificationChannel(
                CHANNEL_SERVICE,
                "Status Aplikasi Aktif",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Menampilkan penanda bahwa aplikasi tetap aktif menerima pesan."
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(service)
        }

        val callExisting = nm.getNotificationChannel(CHANNEL_CALL_SERVICE)
        if (callExisting == null) {
            val callService = NotificationChannel(
                CHANNEL_CALL_SERVICE,
                "Layanan Panggilan",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menjaga panggilan tetap aktif saat sedang berlangsung."
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(callService)
        }
    }

    fun isServiceNotificationEnabled(context: Context): Boolean {
        val globalEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (!globalEnabled) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = nm.getNotificationChannel(CHANNEL_SERVICE)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) ringtone.isLooping = false
            activeRingtone = ringtone
            ringtone.play()
        } catch (_: Exception) {}
    }

    fun stopNotificationSound() {
        try { activeRingtone?.stop(); activeRingtone = null } catch (_: Exception) {}
    }

    fun playIncomingCallSound(context: Context, isVideo: Boolean = false) {
        try {
            stopIncomingCallSound()
            val type = if (isVideo) "video_calls" else "calls"
            val uri = resolveCallSoundUri(context, type) ?: return
            val ringtone = RingtoneManager.getRingtone(context, uri) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) ringtone.isLooping = true
            activeCallRingtone = ringtone
            ringtone.play()
        } catch (_: Exception) {}
    }

    fun stopIncomingCallSound() {
        try { activeCallRingtone?.stop(); activeCallRingtone = null } catch (_: Exception) {}
    }

    private fun shouldSuppressForActiveRoom(normalizedType: String, chatId: String): Boolean {
        if (!isAppInForeground) return false
        val activeType = normalizeType(activeChatType ?: return false)
        if (activeType != normalizedType) return false
        val activeId = activeChatId?.trim()?.lowercase().orEmpty()
        val incomingId = chatId.trim().lowercase()
        // Global has one room; private/group must match exact room id.
        return when (normalizedType) {
            "global" -> true
            else -> activeId.isNotEmpty() && incomingId.isNotEmpty() && activeId == incomingId
        }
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
        val normalizedChatId = chatId?.trim()?.lowercase().orEmpty()
        val actualIsPing = isPing || normalizedType == "cuy"

        if (isChatMuted(context, chatId ?: "")) {
            Log.i(TAG, "[NOTIF_TRACE] suppressed=chat_muted type=$normalizedType id=${normalizedChatId.take(12)}")
            return
        }
        if (isMuted(context, normalizedType)) {
            Log.i(TAG, "[NOTIF_TRACE] suppressed=type_muted type=$normalizedType id=${normalizedChatId.take(12)}")
            return
        }

        if (shouldSuppressForActiveRoom(normalizedType, normalizedChatId)) {
            Log.i(TAG, "[NOTIF_TRACE] suppressed=active_chat type=$normalizedType id=${normalizedChatId.take(12)} active=${activeChatType}/${activeChatId?.take(12)}")
            clearRoomNotifications(context, normalizedType, normalizedChatId)
            return
        }

        val vibrateEnabled = isChatVibrateEnabled(context, chatId ?: "", isVibrationEnabled(context, normalizedType))
        val customRingtoneStr = getChatRingtoneUri(context, chatId ?: "")
        val soundUri = when {
            customRingtoneStr == "none" -> null
            customRingtoneStr.isNotBlank() -> customRingtoneStr.toUri()
            else -> resolveSoundUri(context, normalizedType)
        }

        val now = System.currentTimeMillis()
        val allowAlert = (now - lastAlertAtMs) >= SOUND_COOLDOWN_MS
        if (isAppInForeground) {
            if (allowAlert && vibrateEnabled) vibrateDevice(context, if (actualIsPing) longArrayOf(0, 200, 100, 200, 100, 400) else longArrayOf(0, 250, 150, 250))
            if (allowAlert && soundUri != null) playNotificationSound(context, normalizedType)
        } else {
            stopNotificationSound()
        }
        if (allowAlert) lastAlertAtMs = now

        synchronized(lock) {
            loadStackLocked(context)
            unreadStack.removeAll { it.key == key }
            unreadStack.add(
                UnreadEntry(
                    key = key,
                    type = normalizedType,
                    chatId = normalizedChatId,
                    title = title,
                    body = body,
                    timestamp = now,
                    isPing = actualIsPing
                )
            )
            while (unreadStack.size > 50) unreadStack.removeAt(0)
            persistStackLocked(context)
            Log.i(TAG, "[NOTIF_TRACE] shown=stacked type=$normalizedType id=${normalizedChatId.take(12)} stack=${unreadStack.size} foreground=$isAppInForeground alert=$allowAlert")
        }
        postSummaryNotification(context, allowAlert, vibrateEnabled, soundUri, actualIsPing)
    }

    @SuppressLint("MissingPermission")
    private fun postSummaryNotification(
        context: Context,
        allowAlert: Boolean,
        vibrateEnabled: Boolean,
        soundUri: Uri?,
        isPing: Boolean
    ) {
        if (!canPost(context)) return
        val snapshot = synchronized(lock) { unreadStack.toList() }
        if (snapshot.isEmpty()) { cancelSummary(context); return }

        val latest = snapshot.last()
        val distinctRooms = snapshot.map { it.type to it.chatId }.distinct()
        val singleRoom = distinctRooms.size == 1
        val title = if (singleRoom) latest.title else "${snapshot.size} pesan baru di Randooom 2.0"
        val summaryText = if (singleRoom) {
            "${snapshot.size} pesan belum dibaca"
        } else {
            val roomCount = distinctRooms.size
            "$roomCount ruang chat"
        }

        val style = NotificationCompat.InboxStyle().setBigContentTitle(title)
        snapshot.takeLast(MAX_STACK_LINES).forEach { e ->
            val line = when (e.type) {
                "global" -> "[Global] ${e.body}"
                "group" -> "[Grup] ${e.body}"
                else -> "[Pribadi] ${e.body}"
            }
            style.addLine(line)
        }
        if (snapshot.size > MAX_STACK_LINES) {
            style.setSummaryText("+${snapshot.size - MAX_STACK_LINES} pesan lainnya • $summaryText")
        } else {
            style.setSummaryText(summaryText)
        }

        val intent = buildTapIntent(context, snapshot)
        val pending = PendingIntent.getActivity(
            context,
            UNREAD_NOTIF_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val deletePending = PendingIntent.getBroadcast(
            context,
            UNREAD_NOTIF_ID + 1,
            Intent(context, NotificationDismissReceiver::class.java).setAction(ACTION_DISMISS_UNREAD),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = messageChannelId(context, latest.type)
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle(title)
            .setContentText(latest.body)
            .setStyle(style)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setDeleteIntent(deletePending)
            .setOnlyAlertOnce(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setNumber(snapshot.size)

        if (isAppInForeground) {
            builder.setSilent(true)
        } else {
            // Sound/vibrate throttled to avoid noisy bursts; channel defaults still apply on some devices.
            if (allowAlert && vibrateEnabled) {
                val pattern = if (isPing) longArrayOf(0, 200, 100, 200, 100, 400) else longArrayOf(0, 250, 150, 250)
                builder.setVibrate(pattern)
            } else {
                builder.setVibrate(longArrayOf(0L))
            }
            if (allowAlert) builder.setSound(soundUri) else builder.setSilent(true)
        }

        try {
            NotificationManagerCompat.from(context).notify(UNREAD_NOTIF_ID, builder.build())
        } catch (_: SecurityException) {
        }
    }

    private fun buildTapIntent(context: Context, snapshot: List<UnreadEntry>): Intent {
        val distinctRooms = snapshot.map { it.type to it.chatId }.distinct()
        val target = if (distinctRooms.size == 1) snapshot.last() else null
        return Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (target != null) {
                putExtra("chat_type", target.type)
                if (target.chatId.isNotBlank()) putExtra("chat_id", target.chatId)
                putExtra("notif_target_single", true)
            } else {
                putExtra("notif_target_single", false)
                putExtra("chat_type", "mixed")
            }
        }
    }

    private fun refreshOrCancelSummary(context: Context) {
        val snapshot = synchronized(lock) { unreadStack.toList() }
        if (snapshot.isEmpty()) {
            cancelSummary(context)
        } else {
            val latest = snapshot.last()
            postSummaryNotification(context, allowAlert = false, vibrateEnabled = false, soundUri = null, isPing = latest.isPing)
        }
    }

    fun cancelSummary(context: Context) {
        try { NotificationManagerCompat.from(context).cancel(UNREAD_NOTIF_ID) } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    fun showFeedActivityNotification(
        context: Context,
        targetPostId: String,
        title: String,
        body: String,
        isComment: Boolean
    ) {
        ensureChannels(context)
        if (!canPost(context)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("nav_tab", 4)
            putExtra("feed_post_id", targetPostId)
            putExtra("feed_notif_type", if (isComment) "comment" else "like")
        }
        val notifId = FEED_NOTIF_BASE_ID + (targetPostId.hashCode() and 0x7fffffff) % 1000
        val pending = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_FEED)
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setOnlyAlertOnce(true)
        try {
            NotificationManagerCompat.from(context).notify(notifId, builder.build())
        } catch (_: SecurityException) {
        }
    }

    // Backward-compatible wrapper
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
    fun showIncomingCallNotification(context: Context, callerName: String, isVideo: Boolean) {
        ensureChannels(context)
        val type = if (isVideo) "video_calls" else "calls"
        val callMuted = isMuted(context, type)
        val callSoundUri = resolveCallSoundUri(context, type)
        if (isAppInForeground) {
            if (!callMuted) playIncomingCallSound(context, isVideo)
        } else {
            stopIncomingCallSound()
        }
        if (!canPost(context)) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(context, CALL_NOTIF_ID, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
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
            if (vibrate) builder.setVibrate(longArrayOf(0, 800, 800, 800)) else builder.setVibrate(longArrayOf(0L))
            builder.setSound(callSoundUri)
        }
        try { NotificationManagerCompat.from(context).notify(CALL_NOTIF_ID, builder.build()) } catch (_: SecurityException) {}
    }

    fun cancelIncomingCallNotification(context: Context) {
        stopIncomingCallSound()
        try { NotificationManagerCompat.from(context).cancel(CALL_NOTIF_ID) } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    fun showUpdateNotification(context: Context, latestVersion: String, releaseNotes: String, downloadUrl: String) {
        ensureChannels(context)
        if (!canPost(context)) return
        val target = if (downloadUrl.isNotBlank()) {
            Intent(Intent.ACTION_VIEW, downloadUrl.toUri())
        } else {
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP }
        }
        val pending = PendingIntent.getActivity(context, UPDATE_NOTIF_ID, target, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val body = "Versi v$latestVersion tersedia. Ketuk untuk memperbarui."
        val bigText = buildString {
            append("Versi v"); append(latestVersion); append(" tersedia.")
            val notes = releaseNotes.trim()
            if (notes.isNotBlank()) { append("\n\n"); append(notes.take(500)) }
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle("Pembaruan Randooom 2.0 tersedia")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        try { NotificationManagerCompat.from(context).notify(UPDATE_NOTIF_ID, builder.build()) } catch (_: SecurityException) {}
    }

    @SuppressLint("MissingPermission")
    fun showFriendRequestNotification(context: Context, senderUsername: String) {
        ensureChannels(context)
        if (!canPost(context)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("nav_tab", 1)
        }
        val pending = PendingIntent.getActivity(context, FRIEND_REQUEST_NOTIF_ID, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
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
        try { NotificationManagerCompat.from(context).notify(FRIEND_REQUEST_NOTIF_ID + senderUsername.hashCode(), builder.build()) } catch (_: SecurityException) {}
    }

    const val ACTION_DISMISS_UNREAD = "com.sixcy.randooom2.action.DISMISS_UNREAD"
}

class NotificationDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == ChatNotifications.ACTION_DISMISS_UNREAD) {
            ChatNotifications.clearAllUnread(context)
            Log.i("NOTIF_TRACE", "[NOTIF_TRACE] dismissed_by_user action=clear_stack")
        }
    }
}


