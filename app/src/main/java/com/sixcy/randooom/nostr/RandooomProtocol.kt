package com.sixcy.randooom.nostr

/**
 * Konstanta protokol Randooom 2.0.
 *
 * Semua event/filer Nostr HARUS memakai namespace ini agar tidak bercampur
 * dengan versi aplikasi lama di relay publik.
 */
object RandooomProtocol {
    const val APP_ID = "randooom-2.0"
    const val PACKAGE_NAME = "com.sixcy.randooom2"

    // Tag utama (selalu disertakan pada publish & filter subscribe)
    const val APP_TAG = "randooom2"
    const val CLIENT_TAG_VALUE = "randooom-2.0"

    // Sub-tag per tipe event
    const val TAG_GLOBAL = "randooom2-global"
    const val TAG_DM = "randooom2-dm"
    const val TAG_GROUP = "randooom2-group"
    const val TAG_GROUP_KEY = "randooom2-group-key"
    const val TAG_PRESENCE = "randooom2-presence"
    const val TAG_TYPING = "randooom2-typing"
    const val TAG_REACTION = "randooom2-reaction"
    const val TAG_DELETE = "randooom2-delete"
    const val TAG_PROFILE = "randooom2-profile"
    const val TAG_FRIEND = "randooom2-friend"
    const val TAG_MEDIA = "randooom2-media"
    const val TAG_CALL = "randooom2-call"

    // d-tag / identifier bernamespace
    const val D_PRESENCE = "r2:presence"

    // Prefix namespace lokal/wire
    const val ROOM_PREFIX = "r2:"
    const val WIRE_VERSION = "r2"

    fun subtypeTagForMessageType(type: String): String {
        return when (type) {
            "group", "image", "video", "file", "audio", "ping" -> TAG_GLOBAL // global chat message types; actual DM/group decided by context
            "private" -> TAG_DM
            "typing" -> TAG_TYPING
            "reaction" -> TAG_REACTION
            "delete" -> TAG_DELETE
            "profile" -> TAG_PROFILE
            "friend_request", "friend_accept", "friend_reject", "friend_add" -> TAG_FRIEND
            "group_key", "group_key_request" -> TAG_GROUP_KEY
            "group_sync", "group_kick", "group_leave", "group_delete" -> TAG_GROUP
            "call_invite", "call_accept", "call_reject", "call_end", "call_busy", "call_cancel" -> TAG_CALL
            else -> TAG_DM
        }
    }
}
