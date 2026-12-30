package com.sixcy.randooom.peer

import org.json.JSONObject
import java.util.UUID

data class PeerMessage(
    val id: String = UUID.randomUUID().toString(),
    val type: String, // "group", "private", "ping", "typing", "receipt", "reaction", "image", "video"
    val senderId: String,
    val senderName: String,
    val senderUsername: String = "",
    val targetId: String? = null,
    val groupId: String? = null,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val expiresAt: Long = 0L,
    val msgStatus: String = "sent", // "sent", "delivered", "read"
    val isTyping: Boolean = false,
    val replyToId: String? = null,
    val replyToName: String? = null,
    val replyToContent: String? = null,
    val reactions: Map<String, String> = emptyMap(), // userId -> emoji
    val nostrEventId: String? = null,
    val outgoingMediaState: String? = null, // UPLOADING, SENDING_EVENT, SENT, FAILED_UPLOAD, FAILED_SEND
    val uploadedUrl: String? = null,
    val localMediaPath: String? = null,
    val mediaError: String? = null,
    val isDeleted: Boolean = false,
    val mentions: List<String> = emptyList(), // pubkey hex lowercase (stable mention refs)
    val rawEncryptedContent: String? = null, // local-only: original ciphertext when decrypt failed
    val rawEncryptedReplyContent: String? = null // local-only: original ciphertext when decrypt failed
) {
    fun isOutgoingMediaFor(userId: String): Boolean = senderId.equals(userId, true) && (type == "image" || type == "video")

    /**
     * Wire format for Nostr publish. MUST NOT include local-only fields
     * (localMediaPath/uploadedUrl/mediaError/outgoingMediaState) to avoid leaking
     * device-local paths or sender-local state to relays/receivers.
     */
    fun toWireJson(secret: String = EncryptionHelper.DEFAULT_SECRET, encryptFn: ((String) -> String)? = null): String {
        val enc: (String) -> String = encryptFn ?: { EncryptionHelper.encrypt(it, secret) }
        val json = JSONObject()
        json.put("id", id)
        json.put("type", type)
        json.put("senderId", senderId)
        json.put("senderName", senderName)
        json.put("senderUsername", senderUsername)
        if (targetId != null) json.put("targetId", targetId)
        if (groupId != null) json.put("groupId", groupId)
        val contentOut = when {
            !rawEncryptedContent.isNullOrBlank() && content == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER -> rawEncryptedContent
            content.isBlank() -> content
            else -> enc(content)
        }
        json.put("content", contentOut)
        json.put("timestamp", timestamp)
        if (expiresAt > 0L) json.put("expiresAt", expiresAt)
        json.put("msgStatus", msgStatus)
        json.put("isTyping", isTyping)
        if (replyToId != null) json.put("replyToId", replyToId)
        if (replyToName != null) json.put("replyToName", replyToName)
        if (replyToContent != null) {
            val replyOut = when {
                !rawEncryptedReplyContent.isNullOrBlank() && replyToContent == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER -> rawEncryptedReplyContent
                replyToContent.isBlank() -> replyToContent
                else -> enc(replyToContent)
            }
            json.put("replyToContent", replyOut)
        }
        if (reactions.isNotEmpty()) {
            val r = JSONObject()
            reactions.forEach { (k, v) -> r.put(k, v) }
            json.put("reactions", r)
        }
        if (!nostrEventId.isNullOrBlank()) json.put("nostrEventId", nostrEventId)
        if (mentions.isNotEmpty()) {
            val arr = org.json.JSONArray()
            mentions.map { it.trim().lowercase() }.filter { it.matches(Regex("^[0-9a-f]{64}$")) }.distinct().forEach { arr.put(it) }
            if (arr.length() > 0) json.put("mentions", arr)
        }
        return json.toString()
    }

    fun toJson(secret: String = EncryptionHelper.DEFAULT_SECRET, encryptFn: ((String) -> String)? = null): String {
        val activeSecret = when {
            secret != EncryptionHelper.DEFAULT_SECRET -> secret
            !targetId.isNullOrBlank() && senderId.isNotBlank() -> EncryptionHelper.secretForPeers(senderId, targetId)
            !groupId.isNullOrBlank() && groupId != GLOBAL_GROUP_ID -> EncryptionHelper.secretForGroup(groupId)
            else -> EncryptionHelper.DEFAULT_SECRET
        }
        val enc: (String) -> String = encryptFn ?: { EncryptionHelper.encrypt(it, activeSecret) }
        val json = JSONObject()
        json.put("id", id)
        json.put("type", type)
        json.put("senderId", senderId)
        json.put("senderName", senderName)
        json.put("senderUsername", senderUsername)
        if (targetId != null) {
            json.put("targetId", targetId)
        }
        if (groupId != null) {
            json.put("groupId", groupId)
        }
        val contentOut = when {
            !rawEncryptedContent.isNullOrBlank() && content == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER -> rawEncryptedContent
            content.isBlank() -> content
            else -> enc(content)
        }
        json.put("content", contentOut)
        json.put("timestamp", timestamp)
        if (expiresAt > 0L) json.put("expiresAt", expiresAt)
        json.put("msgStatus", msgStatus)
        json.put("isTyping", isTyping)
        if (replyToId != null) json.put("replyToId", replyToId)
        if (replyToName != null) json.put("replyToName", replyToName)
        if (replyToContent != null) {
            val replyOut = when {
                !rawEncryptedReplyContent.isNullOrBlank() && replyToContent == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER -> rawEncryptedReplyContent
                replyToContent.isBlank() -> replyToContent
                else -> enc(replyToContent)
            }
            json.put("replyToContent", replyOut)
        }
        if (!rawEncryptedContent.isNullOrBlank()) json.put("rawEncryptedContent", rawEncryptedContent)
        if (!rawEncryptedReplyContent.isNullOrBlank()) json.put("rawEncryptedReplyContent", rawEncryptedReplyContent)
        if (reactions.isNotEmpty()) {
            val r = JSONObject()
            reactions.forEach { (k, v) -> r.put(k, v) }
            json.put("reactions", r)
        }
        if (!nostrEventId.isNullOrBlank()) json.put("nostrEventId", nostrEventId)
        if (!outgoingMediaState.isNullOrBlank()) json.put("outgoingMediaState", outgoingMediaState)
        if (!uploadedUrl.isNullOrBlank()) json.put("uploadedUrl", uploadedUrl)
        if (!localMediaPath.isNullOrBlank()) json.put("localMediaPath", localMediaPath)
        if (!mediaError.isNullOrBlank()) json.put("mediaError", mediaError)
        if (mentions.isNotEmpty()) {
            val arr = org.json.JSONArray()
            mentions.map { it.trim().lowercase() }.filter { it.matches(Regex("^[0-9a-f]{64}$")) }.distinct().forEach { arr.put(it) }
            if (arr.length() > 0) json.put("mentions", arr)
        }
        return json.toString()
    }

    fun toMap(secret: String = EncryptionHelper.DEFAULT_SECRET, encryptFn: ((String) -> String)? = null): Map<String, Any?> {
        val activeSecret = when {
            secret != EncryptionHelper.DEFAULT_SECRET -> secret
            !targetId.isNullOrBlank() && senderId.isNotBlank() -> EncryptionHelper.secretForPeers(senderId, targetId)
            !groupId.isNullOrBlank() && groupId != GLOBAL_GROUP_ID -> EncryptionHelper.secretForGroup(groupId)
            else -> EncryptionHelper.DEFAULT_SECRET
        }
        val enc: (String) -> String = encryptFn ?: { EncryptionHelper.encrypt(it, activeSecret) }
        val contentOut = when {
            !rawEncryptedContent.isNullOrBlank() && content == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER -> rawEncryptedContent
            content.isBlank() -> content
            else -> enc(content)
        }
        val map = mutableMapOf<String, Any?>(
            "id" to id,
            "type" to type,
            "senderId" to senderId,
            "senderName" to senderName,
            "senderUsername" to senderUsername,
            "content" to contentOut,
            "timestamp" to timestamp,
            "msgStatus" to msgStatus,
            "isTyping" to isTyping
        )
        if (expiresAt > 0L) map["expiresAt"] = expiresAt
        if (targetId != null) map["targetId"] = targetId
        if (groupId != null) map["groupId"] = groupId
        if (replyToId != null) map["replyToId"] = replyToId
        if (replyToName != null) map["replyToName"] = replyToName
        if (replyToContent != null) {
            val replyOut = when {
                !rawEncryptedReplyContent.isNullOrBlank() && replyToContent == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER -> rawEncryptedReplyContent
                replyToContent.isBlank() -> replyToContent
                else -> enc(replyToContent)
            }
            map["replyToContent"] = replyOut
        }
        if (!rawEncryptedContent.isNullOrBlank()) map["rawEncryptedContent"] = rawEncryptedContent
        if (!rawEncryptedReplyContent.isNullOrBlank()) map["rawEncryptedReplyContent"] = rawEncryptedReplyContent
        if (reactions.isNotEmpty()) map["reactions"] = reactions
        if (!nostrEventId.isNullOrBlank()) map["nostrEventId"] = nostrEventId
        if (!outgoingMediaState.isNullOrBlank()) map["outgoingMediaState"] = outgoingMediaState
        if (!uploadedUrl.isNullOrBlank()) map["uploadedUrl"] = uploadedUrl
        if (!localMediaPath.isNullOrBlank()) map["localMediaPath"] = localMediaPath
        if (!mediaError.isNullOrBlank()) map["mediaError"] = mediaError
        if (mentions.isNotEmpty()) map["mentions"] = mentions.map { it.trim().lowercase() }.filter { it.matches(Regex("^[0-9a-f]{64}$")) }.distinct()
        return map
    }

    companion object {
        const val GLOBAL_GROUP_ID = "r2:global"
        private const val LEGACY_GLOBAL_GROUP_ID = "global"

        fun isGlobalGroupId(id: String?): Boolean {
            val v = id?.trim().orEmpty()
            return v.isEmpty() || v == GLOBAL_GROUP_ID || v == LEGACY_GLOBAL_GROUP_ID
        }

        fun chatIdFor(userA: String, userB: String): String {
            return listOf(userA.trim().lowercase(), userB.trim().lowercase())
                .sorted()
                .joinToString("__")
        }

        fun fromMap(data: Map<String, Any?>, fallbackId: String = "", secret: String = EncryptionHelper.DEFAULT_SECRET, decryptFn: ((String) -> String)? = null): PeerMessage {
            val idValue = (data["id"] as? String)?.takeIf { it.isNotEmpty() }
                ?: fallbackId.takeIf { it.isNotEmpty() }
                ?: UUID.randomUUID().toString()
            val reactions = mutableMapOf<String, String>()
            val rawReactions = data["reactions"]
            when (rawReactions) {
                is Map<*, *> -> rawReactions.forEach { (k, v) ->
                    val key = k?.toString()?.trim().orEmpty()
                    val value = v?.toString()?.trim().orEmpty()
                    if (key.isNotEmpty() && value.isNotEmpty()) reactions[key] = value
                }
                is String -> {}
            }
            val mentions = mutableListOf<String>()
            when (val rawMentions = data["mentions"]) {
                is List<*> -> rawMentions.forEach { v -> (v?.toString() ?: "").trim().lowercase().takeIf { it.matches(Regex("^[0-9a-f]{64}$")) }?.let { mentions.add(it) } }
                is String -> rawMentions.split(",", " ").forEach { v -> v.trim().lowercase().takeIf { it.matches(Regex("^[0-9a-f]{64}$")) }?.let { mentions.add(it) } }
                is org.json.JSONArray -> { for (i in 0 until rawMentions.length()) { val v = rawMentions.optString(i,"").trim().lowercase(); if (v.matches(Regex("^[0-9a-f]{64}$"))) mentions.add(v) } }
            }
            val rawContent = data["content"] as? String ?: data["text"] as? String ?: ""
            val persistedRawContent = (data["rawEncryptedContent"] as? String)?.takeIf { it.isNotBlank() }
            val rawContentFinal = if (persistedRawContent != null && (rawContent.isNullOrBlank() || rawContent == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER)) persistedRawContent else rawContent
            val rawReplyContent = data["replyToContent"] as? String
            val persistedRawReplyContent = (data["rawEncryptedReplyContent"] as? String)?.takeIf { it.isNotBlank() }
            val rawReplyContentFinal = if (persistedRawReplyContent != null && (rawReplyContent.isNullOrBlank() || rawReplyContent == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER)) persistedRawReplyContent else rawReplyContent

            val target = data["targetId"] as? String
            val sender = data["senderId"] as? String ?: ""
            val group = data["groupId"] as? String

            val activeSecret = when {
                secret != EncryptionHelper.DEFAULT_SECRET -> secret
                !target.isNullOrBlank() && sender.isNotBlank() -> EncryptionHelper.secretForPeers(sender, target)
                !group.isNullOrBlank() && group != GLOBAL_GROUP_ID -> EncryptionHelper.secretForGroup(group)
                else -> EncryptionHelper.DEFAULT_SECRET
            }
            fun decryptField(raw: String?): String {
                val value = raw ?: return ""
                if (value.isBlank()) return value
                // 1) Caller-provided decrypt (wire/Nostr receive path, v3 DM/group key).
                if (decryptFn != null) {
                    val r = runCatching { decryptFn.invoke(value) }.getOrNull()
                    if (r != null && r != EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER) return r
                }
                // 2) Local-storage/per-message secret (current format).
                val r1 = EncryptionHelper.decryptAuto(value, activeSecret)
                if (r1 != EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER) return r1
                // 3) Legacy fallback: older local JSON saved with DEFAULT_SECRET.
                if (activeSecret != EncryptionHelper.DEFAULT_SECRET) {
                    val r2 = EncryptionHelper.decryptAuto(value, EncryptionHelper.DEFAULT_SECRET)
                    if (r2 != EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER) return r2
                }
                // 4) Keep placeholder for UI only; original JSON ciphertext remains untouched on disk.
                return EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER
            }

            val decryptedContent = decryptField(rawContentFinal)
            val decryptedReply = rawReplyContentFinal?.let { decryptField(it) }
            return PeerMessage(
                id = idValue,
                type = data["type"] as? String ?: "group",
                senderId = sender,
                senderName = data["senderName"] as? String ?: "Unknown",
                senderUsername = data["senderUsername"] as? String ?: "",
                targetId = target,
                groupId = group,
                content = decryptedContent,
                timestamp = when (val ts = data["timestamp"]) {
                    is Long -> ts
                    is Int -> ts.toLong()
                    is Double -> ts.toLong()
                    is Float -> ts.toLong()
                    else -> System.currentTimeMillis()
                },
                expiresAt = (data["expiresAt"] as? Number)?.toLong() ?: 0L,
                msgStatus = data["msgStatus"] as? String ?: "sent",
                isTyping = data["isTyping"] as? Boolean ?: false,
                replyToId = data["replyToId"] as? String,
                replyToName = data["replyToName"] as? String,
                replyToContent = decryptedReply,
                reactions = reactions,
                nostrEventId = (data["nostrEventId"] as? String)?.takeIf { it.isNotBlank() },
                outgoingMediaState = (data["outgoingMediaState"] as? String)?.takeIf { it.isNotBlank() },
                uploadedUrl = (data["uploadedUrl"] as? String)?.takeIf { it.isNotBlank() },
                localMediaPath = (data["localMediaPath"] as? String)?.takeIf { it.isNotBlank() },
                mediaError = (data["mediaError"] as? String)?.takeIf { it.isNotBlank() },
                mentions = mentions.distinct(),
                rawEncryptedContent = if (decryptedContent == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER && rawContentFinal.isNotBlank()) rawContentFinal else null,
                rawEncryptedReplyContent = if (decryptedReply == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER && !rawReplyContentFinal.isNullOrBlank()) rawReplyContentFinal else null
            )
        }

        fun parseJson(jsonStr: String, secret: String = EncryptionHelper.DEFAULT_SECRET, decryptFn: ((String) -> String)? = null): PeerMessage? {
            return try {
                val json = JSONObject(jsonStr)
                val reactions = mutableMapOf<String, String>()
                val reactionsObj = json.optJSONObject("reactions")
                if (reactionsObj != null) {
                    val keys = reactionsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = reactionsObj.optString(k, "")
                        if (k.isNotBlank() && v.isNotBlank()) reactions[k] = v
                    }
                }
                val mentions = mutableListOf<String>()
                val mentionsArr = json.optJSONArray("mentions")
                if (mentionsArr != null) {
                    for (i in 0 until mentionsArr.length()) {
                        val v = mentionsArr.optString(i, "").trim().lowercase()
                        if (v.matches(Regex("^[0-9a-f]{64}$"))) mentions.add(v)
                    }
                }
                val rawContent = json.optString("content", json.optString("text", ""))
                val persistedRawContent = if (json.has("rawEncryptedContent") && !json.isNull("rawEncryptedContent")) json.getString("rawEncryptedContent") else null
                val rawContentFinal = if (persistedRawContent != null && (rawContent.isNullOrBlank() || rawContent == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER)) persistedRawContent else rawContent
                val rawReplyContent = if (json.has("replyToContent") && !json.isNull("replyToContent")) json.getString("replyToContent") else null
                val persistedRawReplyContent = if (json.has("rawEncryptedReplyContent") && !json.isNull("rawEncryptedReplyContent")) json.getString("rawEncryptedReplyContent") else null
                val rawReplyContentFinal = if (persistedRawReplyContent != null && (rawReplyContent.isNullOrBlank() || rawReplyContent == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER)) persistedRawReplyContent else rawReplyContent

                val target = if (json.has("targetId") && !json.isNull("targetId")) json.getString("targetId") else null
                val sender = json.optString("senderId", "")
                val group = if (json.has("groupId") && !json.isNull("groupId")) json.getString("groupId") else null

                val activeSecret = when {
                    secret != EncryptionHelper.DEFAULT_SECRET -> secret
                    !target.isNullOrBlank() && sender.isNotBlank() -> EncryptionHelper.secretForPeers(sender, target)
                    !group.isNullOrBlank() && group != GLOBAL_GROUP_ID -> EncryptionHelper.secretForGroup(group)
                    else -> EncryptionHelper.DEFAULT_SECRET
                }
                fun decryptField(raw: String?): String {
                    val value = raw ?: return ""
                    if (value.isBlank()) return value
                    if (decryptFn != null) {
                        val r = runCatching { decryptFn.invoke(value) }.getOrNull()
                        if (r != null && r != EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER) return r
                    }
                    val r1 = EncryptionHelper.decryptAuto(value, activeSecret)
                    if (r1 != EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER) return r1
                    if (activeSecret != EncryptionHelper.DEFAULT_SECRET) {
                        val r2 = EncryptionHelper.decryptAuto(value, EncryptionHelper.DEFAULT_SECRET)
                        if (r2 != EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER) return r2
                    }
                    return EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER
                }

                val decryptedContent = decryptField(rawContentFinal)
                val decryptedReply = rawReplyContentFinal?.let { decryptField(it) }
                PeerMessage(
                    id = json.optString("id", UUID.randomUUID().toString()),
                    type = json.optString("type", "group"),
                    senderId = sender,
                    senderName = json.optString("senderName", sender.take(8).ifEmpty { "Unknown" }),
                    senderUsername = json.optString("senderUsername", ""),
                    targetId = target,
                    groupId = group,
                    content = decryptedContent,
                    timestamp = json.optLong("timestamp", System.currentTimeMillis()),
                    expiresAt = json.optLong("expiresAt", 0L),
                    msgStatus = json.optString("msgStatus", "sent"),
                    isTyping = json.optBoolean("isTyping", false),
                    replyToId = if (json.has("replyToId") && !json.isNull("replyToId")) json.getString("replyToId") else null,
                    replyToName = if (json.has("replyToName") && !json.isNull("replyToName")) json.getString("replyToName") else null,
                    replyToContent = decryptedReply,
                    reactions = reactions,
                    nostrEventId = json.optString("nostrEventId", "").takeIf { it.isNotBlank() },
                    outgoingMediaState = json.optString("outgoingMediaState", "").takeIf { it.isNotBlank() },
                    uploadedUrl = json.optString("uploadedUrl", "").takeIf { it.isNotBlank() },
                    localMediaPath = json.optString("localMediaPath", "").takeIf { it.isNotBlank() },
                    mediaError = json.optString("mediaError", "").takeIf { it.isNotBlank() },
                    mentions = mentions.distinct(),
                    rawEncryptedContent = if (decryptedContent == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER && rawContentFinal.isNotBlank()) rawContentFinal else null,
                    rawEncryptedReplyContent = if (decryptedReply == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER && !rawReplyContentFinal.isNullOrBlank()) rawReplyContentFinal else null
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
