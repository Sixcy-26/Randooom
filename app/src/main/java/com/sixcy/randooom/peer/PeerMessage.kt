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
    val msgStatus: String = "sent", // "sent", "delivered", "read"
    val isTyping: Boolean = false,
    val replyToId: String? = null,
    val replyToName: String? = null,
    val replyToContent: String? = null,
    val reactions: Map<String, String> = emptyMap() // userId -> emoji
) {
    fun toJson(): String {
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
        json.put("content", EncryptionHelper.encrypt(content))
        json.put("timestamp", timestamp)
        json.put("msgStatus", msgStatus)
        json.put("isTyping", isTyping)
        if (replyToId != null) json.put("replyToId", replyToId)
        if (replyToName != null) json.put("replyToName", replyToName)
        if (replyToContent != null) json.put("replyToContent", EncryptionHelper.encrypt(replyToContent))
        if (reactions.isNotEmpty()) {
            val r = JSONObject()
            reactions.forEach { (k, v) -> r.put(k, v) }
            json.put("reactions", r)
        }
        return json.toString()
    }

    fun toMap(): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>(
            "id" to id,
            "type" to type,
            "senderId" to senderId,
            "senderName" to senderName,
            "senderUsername" to senderUsername,
            "content" to EncryptionHelper.encrypt(content),
            "timestamp" to timestamp,
            "msgStatus" to msgStatus,
            "isTyping" to isTyping
        )
        if (targetId != null) map["targetId"] = targetId
        if (groupId != null) map["groupId"] = groupId
        if (replyToId != null) map["replyToId"] = replyToId
        if (replyToName != null) map["replyToName"] = replyToName
        if (replyToContent != null) map["replyToContent"] = EncryptionHelper.encrypt(replyToContent)
        if (reactions.isNotEmpty()) map["reactions"] = reactions
        return map
    }

    companion object {
        const val GLOBAL_GROUP_ID = "global"

        fun chatIdFor(userA: String, userB: String): String {
            return listOf(userA.trim().lowercase(), userB.trim().lowercase())
                .sorted()
                .joinToString("__")
        }

        fun fromMap(data: Map<String, Any?>, fallbackId: String = ""): PeerMessage {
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
                is String -> {
                    // ignore legacy string format
                }
            }
            val rawContent = data["content"] as? String ?: data["text"] as? String ?: ""
            val rawReplyContent = data["replyToContent"] as? String

            return PeerMessage(
                id = idValue,
                type = data["type"] as? String ?: "group",
                senderId = data["senderId"] as? String ?: "",
                senderName = data["senderName"] as? String ?: "Unknown",
                senderUsername = data["senderUsername"] as? String ?: "",
                targetId = data["targetId"] as? String,
                groupId = data["groupId"] as? String,
                content = EncryptionHelper.decrypt(rawContent),
                timestamp = when (val ts = data["timestamp"]) {
                    is Long -> ts
                    is Int -> ts.toLong()
                    is Double -> ts.toLong()
                    is Float -> ts.toLong()
                    else -> System.currentTimeMillis()
                },
                msgStatus = data["msgStatus"] as? String ?: "sent",
                isTyping = data["isTyping"] as? Boolean ?: false,
                replyToId = data["replyToId"] as? String,
                replyToName = data["replyToName"] as? String,
                replyToContent = rawReplyContent?.let { EncryptionHelper.decrypt(it) },
                reactions = reactions
            )
        }

        fun parseJson(jsonStr: String): PeerMessage? {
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
                val rawContent = json.optString("content", json.optString("text", ""))
                val rawReplyContent = if (json.has("replyToContent") && !json.isNull("replyToContent")) json.getString("replyToContent") else null

                PeerMessage(
                    id = json.optString("id", UUID.randomUUID().toString()),
                    type = json.optString("type", "group"),
                    senderId = json.optString("senderId", ""),
                    senderName = json.optString("senderName", "Unknown"),
                    senderUsername = json.optString("senderUsername", ""),
                    targetId = if (json.has("targetId") && !json.isNull("targetId")) json.getString("targetId") else null,
                    groupId = if (json.has("groupId") && !json.isNull("groupId")) json.getString("groupId") else null,
                    content = EncryptionHelper.decrypt(rawContent),
                    timestamp = json.optLong("timestamp", System.currentTimeMillis()),
                    msgStatus = json.optString("msgStatus", "sent"),
                    isTyping = json.optBoolean("isTyping", false),
                    replyToId = if (json.has("replyToId") && !json.isNull("replyToId")) json.getString("replyToId") else null,
                    replyToName = if (json.has("replyToName") && !json.isNull("replyToName")) json.getString("replyToName") else null,
                    replyToContent = rawReplyContent?.let { EncryptionHelper.decrypt(it) },
                    reactions = reactions
                )
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }
    }
}
