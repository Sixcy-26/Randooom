package com.sixcy.randooom.backup

import android.content.Context
import android.util.Base64
import com.sixcy.randooom.nostr.KeyEncryption
import com.sixcy.randooom.nostr.NostrSignerManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

object BackupSnapshotBuilder {
    const val PREFS_BACKUP = "randooom_backup_prefs"
    const val KEY_FREQ_HOURS = "gdrive_freq_hours"
    const val KEY_WIFI_ONLY = "gdrive_wifi_only"
    const val KEY_INCLUDE_MEDIA = "gdrive_include_media"
    const val KEY_AUTO_ENABLED = "gdrive_auto_backup_enabled"
    const val KEY_STATUS = "gdrive_backup_status"
    const val KEY_LAST_TIME = "gdrive_last_backup_time"
    const val KEY_LAST_SIZE = "gdrive_last_backup_size"
    const val KEY_LAST_ERROR = "gdrive_last_error"
    const val KEY_CONNECTED = "gdrive_connected"
    const val KEY_ACCOUNT_EMAIL = "gdrive_account_email"
    const val DEFAULT_FREQ_HOURS = 24L

    fun accountFileName(pubkeyHex: String): String {
        val uid = activeFirebaseUidFromAny(pubkeyHex)
        return "randooom2_backup_${uidHash16(uid)}.json"
    }

    fun accountFileNameForUid(firebaseUid: String): String = "randooom2_backup_${uidHash16(firebaseUid)}.json"

    fun uidHash16(uid: String): String {
        val clean = uid.trim()
        val digest = MessageDigest.getInstance("SHA-256").digest(clean.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) } // 16 hex chars
    }

    fun shortPubkeyHash(pubkeyHex: String): String {
        val clean = pubkeyHex.trim().lowercase()
        val digest = MessageDigest.getInstance("SHA-256").digest(clean.toByteArray(Charsets.UTF_8))
        return digest.take(6).joinToString("") { "%02x".format(it) } // 12 hex chars
    }

    fun activePubkey(context: Context): String {
        val appPrefs = context.getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)
        return appPrefs.getString("current_user_id", "")?.trim()?.lowercase().orEmpty()
    }

    fun activeFirebaseUid(context: Context): String {
        val appPrefs = context.getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)
        return appPrefs.getString("firebase_active_uid", "")?.trim().orEmpty()
    }

    private fun activeFirebaseUidFromAny(pubkeyOrUid: String): String {
        val v = pubkeyOrUid.trim()
        return if (v.startsWith("uid:")) v.removePrefix("uid:") else v
    }

    fun workName(pubkeyHex: String): String {
        val uid = activeFirebaseUidFromAny(pubkeyHex)
        return "com.sixcy.randooom2.drive_backup.${uidHash16(uid)}"
    }

    suspend fun buildEncryptedPayload(
        context: Context,
        pubkeyHex: String,
        passphrase: CharArray,
        includeMedia: Boolean
    ): Pair<String, Int> {
        val cleanPub = pubkeyHex.trim().lowercase()
        require(cleanPub.isNotBlank()) { "Akun aktif tidak ditemukan." }

        // Build NIP-49 (ncryptsec) from local private key. Never store raw nsec.
        val signer = NostrSignerManager(context.applicationContext)
        val privHex = signer.privKeyHex()?.trim()?.lowercase().orEmpty()
        require(privHex.length == 64) { "Kunci akun belum tersedia." }
        val logN = KeyEncryption.recommendedLogN(context.applicationContext)
        val ncryptsec = KeyEncryption.encryptPrivKeyHexToNip49(privHex, passphrase, logN)
        // privHex is a String (immutable) but we avoid logging; best-effort minimize lifetime.

        val profileJson = buildProfileJson(context, cleanPub)
        val friendsJson = buildFriendsJson(context, cleanPub)
        val groupsJson = buildGroupsJson(context, cleanPub)
        val chatsJson = buildChatsJson(context, cleanPub, includeMedia)

        val payload = BackupEncryptionV2.encryptBackup(
            passphrase = passphrase,
            ncryptsec = ncryptsec,
            profileJson = profileJson,
            friendsJson = friendsJson,
            groupsJson = groupsJson,
            chatsJson = chatsJson
        )
        return payload to payload.toByteArray(Charsets.UTF_8).size
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)

    private fun acctKey(base: String, pubkey: String): String = "_"

    private fun getScopedString(context: Context, base: String, pubkey: String): String? {
        val p = prefs(context)
        val scoped = p.getString(acctKey(base, pubkey), null)
        if (scoped != null) return scoped
        // legacy fallback read-only
        return p.getString(base, null)
    }

    private fun buildProfileJson(context: Context, pubkey: String): String {
        val p = prefs(context)
        val obj = JSONObject().apply {
            put("pubkey_hex", pubkey)
            put("username", p.getString(acctKey("current_username", pubkey), "") ?: "")
            put("full_name", p.getString(acctKey("current_fullname", pubkey), "") ?: "")
            put("status_message", p.getString(acctKey("current_status", pubkey), "") ?: "")
            put("photo_base64", p.getString(acctKey("current_photo_base64", pubkey), "") ?: "")
            put("blocked_user_ids", JSONArray((p.getStringSet(acctKey("blocked_user_ids", pubkey), emptySet()) ?: emptySet()).toList()))
            put("exported_at", System.currentTimeMillis())
        }
        return obj.toString()
    }

    private fun buildFriendsJson(context: Context, pubkey: String): String {
        val p = prefs(context)
        val key = "friends_"
        val raw = p.getString(key, null) ?: return "[]"
        return runCatching { JSONArray(raw).toString() }.getOrDefault("[]")
    }

    private fun buildGroupsJson(context: Context, pubkey: String): String {
        val raw = getScopedString(context, "chat_groups", pubkey) ?: return "[]"
        return runCatching { JSONArray(raw).toString() }.getOrDefault("[]")
    }

    private fun buildChatsJson(context: Context, pubkey: String, includeMedia: Boolean): String {
        val p = prefs(context)
        val root = JSONObject()
        // global/group timeline
        root.put("group_messages", parseJsonArrayOrEmpty(getScopedString(context, "group_messages", pubkey)))
        root.put("chat_groups", parseJsonArrayOrEmpty(getScopedString(context, "chat_groups", pubkey)))
        root.put("group_chat_messages", parseJsonObjectOrEmpty(getScopedString(context, "group_chat_messages", pubkey)))
        root.put("private_messages", parseJsonObjectOrEmpty(getScopedString(context, "private_messages", pubkey)))
        root.put("chat_metadata", parseJsonObjectOrEmpty(getScopedString(context, "chat_metadata_json", pubkey)))
        root.put("global_messages", parseJsonArrayOrEmpty(getScopedString(context, "global_messages", pubkey)))
        root.put("include_media", includeMedia)
        if (includeMedia) {
            root.put("media", collectLocalMedia(root))
        } else {
            root.put("media", JSONArray())
        }
        return root.toString()
    }

    private fun parseJsonArrayOrEmpty(raw: String?): JSONArray =
        runCatching { if (raw.isNullOrBlank()) JSONArray() else JSONArray(raw) }.getOrDefault(JSONArray())

    private fun parseJsonObjectOrEmpty(raw: String?): JSONObject =
        runCatching { if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw) }.getOrDefault(JSONObject())

    private fun collectLocalMedia(chatsRoot: JSONObject): JSONArray {
        val out = JSONArray()
        val seen = LinkedHashSet<String>()
        fun maybeAdd(path: String?) {
            val clean = path?.trim().orEmpty()
            if (clean.isBlank() || !seen.add(clean)) return
            val file = when {
                clean.startsWith("file://") -> File(clean.removePrefix("file://"))
                clean.startsWith("/") -> File(clean)
                else -> return
            }
            if (!file.exists() || !file.isFile) return
            val len = file.length()
            if (len <= 0L || len > 2_000_000L) return // cap per file
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            bytes.fill(0)
            out.put(JSONObject().apply {
                put("path", clean)
                put("name", file.name)
                put("size", len)
                put("base64", b64)
            })
            if (out.length() >= 40) return // cap total count
        }
        fun scanAny(value: Any?) {
            if (out.length() >= 40) return
            when (value) {
                is JSONObject -> {
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = value.opt(k)
                        if (v is String && (k.contains("media", true) || k.contains("photo", true) || k.contains("image", true) || k.contains("file", true) || k.contains("path", true))) {
                            maybeAdd(v)
                        } else {
                            scanAny(v)
                        }
                    }
                }
                is JSONArray -> for (i in 0 until value.length()) scanAny(value.opt(i))
                is String -> {
                    if (value.startsWith("file://") || (value.startsWith("/") && File(value).exists())) maybeAdd(value)
                }
            }
        }
        scanAny(chatsRoot.opt("group_messages"))
        scanAny(chatsRoot.opt("private_messages"))
        scanAny(chatsRoot.opt("group_chat_messages"))
        scanAny(chatsRoot.opt("global_messages"))
        return out
    }

    fun markStatus(context: Context, status: DriveBackupStatus, error: String? = null, sizeBytes: Int? = null, successTime: Long? = null) {
        val p = context.getSharedPreferences(PREFS_BACKUP, Context.MODE_PRIVATE).edit()
        p.putString(KEY_STATUS, status.name)
        if (error != null) p.putString(KEY_LAST_ERROR, error) else if (status == DriveBackupStatus.SUCCESS) p.remove(KEY_LAST_ERROR)
        if (sizeBytes != null) p.putLong(KEY_LAST_SIZE, sizeBytes.toLong())
        if (successTime != null) p.putLong(KEY_LAST_TIME, successTime)
        p.apply()
    }

    fun readStatus(context: Context): DriveBackupStatus {
        val raw = context.getSharedPreferences(PREFS_BACKUP, Context.MODE_PRIVATE).getString(KEY_STATUS, DriveBackupStatus.IDLE.name).orEmpty()
        return runCatching { DriveBackupStatus.valueOf(raw) }.getOrElse {
            // migrate old inconsistent values
            when (raw.uppercase()) {
                "NEEDS_REAUTH_OR_PASSWORD", "NEEDS_REAUTH" -> DriveBackupStatus.NEEDS_REAUTH
                "CONNECTED", "SUCCESS" -> DriveBackupStatus.SUCCESS
                else -> DriveBackupStatus.IDLE
            }
        }
    }
}

enum class DriveBackupStatus {
    IDLE,
    RUNNING,
    SUCCESS,
    FAILED,
    NEEDS_REAUTH,
    NEEDS_PASSWORD,
    NEED_RECONNECT,
    QUOTA_EXCEEDED
}
