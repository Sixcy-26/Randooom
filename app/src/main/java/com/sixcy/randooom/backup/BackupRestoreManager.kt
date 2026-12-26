package com.sixcy.randooom.backup

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object BackupRestoreManager {
    data class RestoreResult(val success: Boolean, val message: String, val format: String = "")

    fun restoreFromPayload(context: Context, rawPayload: String, passphrase: CharArray, targetPubkeyHex: String): RestoreResult {
        val cleanPub = targetPubkeyHex.trim().lowercase()
        if (cleanPub.isBlank()) return RestoreResult(false, "Akun aktif tidak ditemukan.")

        val trimmed = rawPayload.trim()
        // v2 encrypted container?
        val asObj = runCatching { JSONObject(trimmed) }.getOrNull()
        if (asObj != null && asObj.optString("format") == BackupEncryptionV2.FORMAT_V2 && asObj.has("ciphertext")) {
            val decrypted = runCatching { BackupEncryptionV2.decryptBackup(passphrase, trimmed) }
                .getOrElse { return RestoreResult(false, it.message ?: "Password salah atau file cadangan rusak.", "v2") }
            return runCatching { applyV2Snapshot(context, cleanPub, decrypted) }
                .getOrElse { RestoreResult(false, "File cadangan rusak atau tidak bisa dipulihkan.", "v2") }
        }

        // Legacy SAF/plain chat backup (v1-ish): JSON with group_messages/chat_groups/private_messages/group_chat_messages
        if (asObj != null && (asObj.has("group_messages") || asObj.has("private_messages") || asObj.has("chat_groups") || asObj.has("group_chat_messages"))) {
            return runCatching { applyLegacyChatBackup(context, cleanPub, asObj) }
                .getOrElse { RestoreResult(false, "Gagal memulihkan backup lama.", "v1") }
        }

        // Legacy ncryptsec/backup file text is not a Drive snapshot; fail closed.
        return RestoreResult(false, "Format file cadangan tidak dikenali.")
    }

    private fun applyV2Snapshot(context: Context, pubkey: String, data: JSONObject): RestoreResult {
        val prefs = context.getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        val p = data.optJSONObject("profile") ?: JSONObject()
        val friends = data.optJSONArray("friends") ?: JSONArray()
        val groups = data.optJSONArray("groups") ?: JSONArray()
        val chats = data.optJSONObject("chats") ?: JSONObject()

        // profile (do not overwrite with blanks)
        p.optString("full_name").takeIf { it.isNotBlank() }?.let { editor.putString(acctKey("current_fullname", pubkey), it) }
        p.optString("username").takeIf { it.isNotBlank() }?.let { editor.putString(acctKey("current_username", pubkey), it) }
        p.optString("status_message").takeIf { it.isNotBlank() }?.let { editor.putString(acctKey("current_status", pubkey), it) }
        p.optString("photo_base64").takeIf { it.isNotBlank() }?.let { editor.putString(acctKey("current_photo_base64", pubkey), it) }
        val blocked = p.optJSONArray("blocked_user_ids")
        if (blocked != null) {
            val set = mutableSetOf<String>()
            for (i in 0 until blocked.length()) blocked.optString(i).trim().lowercase().takeIf { it.isNotBlank() }?.let { set += it }
            editor.putStringSet(acctKey("blocked_user_ids", pubkey), set)
        }

        // friends
        run {
            val clean = JSONArray()
            for (i in 0 until friends.length()) friends.optString(i).trim().lowercase().takeIf { it.isNotBlank() }?.let { clean.put(it) }
            editor.putString(acctKey("friends_cache", pubkey), clean.toString())
        }

        // groups
        if (groups.length() > 0) editor.putString(acctKey("chat_groups", pubkey), groups.toString())

        // chats
        chats.optJSONArray("group_messages")?.let { editor.putString(acctKey("group_messages", pubkey), it.toString()) }
        chats.optJSONArray("chat_groups")?.let { editor.putString(acctKey("chat_groups", pubkey), it.toString()) }
        chats.optJSONObject("group_chat_messages")?.let { editor.putString(acctKey("group_chat_messages", pubkey), it.toString()) }
        chats.optJSONObject("private_messages")?.let { editor.putString(acctKey("private_messages", pubkey), it.toString()) }
        chats.optJSONObject("chat_metadata")?.let { editor.putString(acctKey("chat_metadata_json", pubkey), it.toString()) }
        chats.optJSONArray("global_messages")?.let { editor.putString(acctKey("global_messages", pubkey), it.toString()) }

        editor.apply()
        return RestoreResult(true, "Backup berhasil dipulihkan. Buka ulang chat/profil untuk memuat data.", "v2")
    }

    private fun applyLegacyChatBackup(context: Context, pubkey: String, root: JSONObject): RestoreResult {
        val prefs = context.getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        root.optJSONArray("group_messages")?.let { editor.putString(acctKey("group_messages", pubkey), it.toString()) }
        root.optJSONArray("chat_groups")?.let { editor.putString(acctKey("chat_groups", pubkey), it.toString()) }
        root.optJSONObject("group_chat_messages")?.let { editor.putString(acctKey("group_chat_messages", pubkey), it.toString()) }
        root.optJSONObject("private_messages")?.let { editor.putString(acctKey("private_messages", pubkey), it.toString()) }
        // legacy file may also carry these
        root.optJSONArray("groups")?.let { if (it.length() > 0) editor.putString(acctKey("chat_groups", pubkey), it.toString()) }
        editor.apply()
        return RestoreResult(true, "Backup lama (v1/SAF) berhasil dipulihkan.", "v1")
    }

    private fun acctKey(base: String, pubkey: String): String = "${base}_${pubkey}"
}
