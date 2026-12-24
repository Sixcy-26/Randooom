package com.sixcy.randooom.peer

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Grup chat yang dibuat pengguna. Metadata disimpan di server (`groups/{id}`),
 * sedangkan id grup juga ditaruh di dokumen `users/{username}` agar tiap anggota
 * bisa menemukan dan mengikuti grup yang sama lintas perangkat.
 */
data class ChatGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val memberIds: List<String> = emptyList(),
    val createdBy: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val adminIds: List<String> = emptyList(),
    val kickedMemberIds: List<String> = emptyList()
) {
    fun effectiveAdminIds(): List<String> {
        val admins = adminIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        return if (admins.isNotEmpty()) admins else listOf(createdBy.trim().lowercase()).filter { it.isNotEmpty() }
    }

    fun isAdmin(userId: String): Boolean = effectiveAdminIds().contains(userId.trim().lowercase())

    fun toMap(): Map<String, Any> = mapOf(
        "id" to id,
        "name" to name,
        "memberIds" to memberIds,
        "createdBy" to createdBy,
        "createdAt" to createdAt,
        "adminIds" to effectiveAdminIds(),
        "kickedMemberIds" to kickedMemberIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
    )

    fun toJson(): String {
        val obj = JSONObject()
        obj.put("id", id)
        obj.put("name", name)
        obj.put("createdBy", createdBy)
        obj.put("createdAt", createdAt)
        val arr = JSONArray()
        memberIds.forEach { arr.put(it) }
        obj.put("memberIds", arr)
        val admins = JSONArray()
        effectiveAdminIds().forEach { admins.put(it) }
        obj.put("adminIds", admins)
        val kicked = JSONArray()
        kickedMemberIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().forEach { kicked.put(it) }
        obj.put("kickedMemberIds", kicked)
        return obj.toString()
    }

    companion object {
        fun fromMap(data: Map<String, Any?>?): ChatGroup? {
            if (data == null) return null
            val id = (data["id"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val name = (data["name"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val members = when (val raw = data["memberIds"]) {
                is Collection<*> -> raw.mapNotNull { it as? String }
                is Array<*> -> raw.mapNotNull { it as? String }
                else -> emptyList()
            }
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
            val admins = when (val raw = data["adminIds"]) {
                is Collection<*> -> raw.mapNotNull { it as? String }
                is Array<*> -> raw.mapNotNull { it as? String }
                else -> emptyList()
            }
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
            val kicked = when (val raw = data["kickedMemberIds"]) {
                is Collection<*> -> raw.mapNotNull { it as? String }
                is Array<*> -> raw.mapNotNull { it as? String }
                else -> emptyList()
            }
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
            return ChatGroup(
                id = id,
                name = name,
                memberIds = members,
                createdBy = (data["createdBy"] as? String) ?: "",
                createdAt = (data["createdAt"] as? Number)?.toLong()
                    ?: System.currentTimeMillis(),
                adminIds = admins,
                kickedMemberIds = kicked
            )
        }

        fun fromJson(jsonStr: String): ChatGroup? = try {
            val obj = JSONObject(jsonStr)
            val arr = obj.optJSONArray("memberIds")
            val members = (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optString(it) }
                .map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
            val adminsArr = obj.optJSONArray("adminIds")
            val admins = (0 until (adminsArr?.length() ?: 0)).mapNotNull { adminsArr?.optString(it) }
                .map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
            val kickedArr = obj.optJSONArray("kickedMemberIds")
            val kicked = (0 until (kickedArr?.length() ?: 0)).mapNotNull { kickedArr?.optString(it) }
                .map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
            val createdBy = obj.optString("createdBy").trim().lowercase()
            ChatGroup(
                id = obj.optString("id").trim(),
                name = obj.optString("name").trim(),
                memberIds = members.filter { it !in kicked },
                createdBy = createdBy,
                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                adminIds = admins.ifEmpty { listOfNotNull(createdBy.takeIf { it.isNotBlank() }) },
                kickedMemberIds = kicked
            ).takeIf { it.id.isNotBlank() && it.name.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }
}

