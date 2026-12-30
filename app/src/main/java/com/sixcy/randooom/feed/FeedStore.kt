package com.sixcy.randooom.feed

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class FeedStore(private val baseDirProvider: () -> File) {

    constructor(context: Context) : this({ context.filesDir })

    private fun safeUid(uid: String): String = uid.trim().ifBlank { "anon" }.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun dir(uid: String): File = File(baseDirProvider(), "feed/${safeUid(uid)}").also { if (!it.exists()) it.mkdirs() }

    private fun cacheFile(uid: String) = File(dir(uid), "feed_cache.json")
    private fun deletedFile(uid: String) = File(dir(uid), "feed_deleted_ids.json")
    private fun blockedFile(uid: String) = File(dir(uid), "feed_blocked_pubkeys.json")
    private fun reportedFile(uid: String) = File(dir(uid), "feed_reported_ids.json")
    private fun myLikesFile(uid: String) = File(dir(uid), "feed_my_likes.json")

    fun loadCachedPosts(uid: String): List<FeedPost> {
        val f = cacheFile(uid)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val pk = o.optString("pubkey")
                    if (!FeedProtocol.isValidEventId(id) || !FeedProtocol.isValidPubkey(pk)) continue
                    add(
                        FeedPost(
                            id = id.lowercase(),
                            pubkey = pk.lowercase(),
                            content = o.optString("content"),
                            createdAt = o.optLong("createdAt", 0L),
                            likeCount = o.optInt("likeCount", 0),
                            replyCount = o.optInt("replyCount", 0),
                            likedByMe = o.optBoolean("likedByMe", false),
                            isMine = o.optBoolean("isMine", false)
                        )
                    )
                }
            }
        }.getOrElse { emptyList() }
    }

    fun saveCachedPosts(uid: String, posts: List<FeedPost>) {
        runCatching {
            val arr = JSONArray()
            posts.take(200).forEach { p ->
                arr.put(JSONObject().apply {
                    put("id", p.id)
                    put("pubkey", p.pubkey)
                    put("content", p.content)
                    put("createdAt", p.createdAt)
                    put("likeCount", p.likeCount)
                    put("replyCount", p.replyCount)
                    put("likedByMe", p.likedByMe)
                    put("isMine", p.isMine)
                })
            }
            cacheFile(uid).writeText(arr.toString())
        }
    }

    fun loadDeletedIds(uid: String): MutableSet<String> = loadStringSet(deletedFile(uid))
    fun saveDeletedIds(uid: String, ids: Set<String>) = saveStringSet(deletedFile(uid), ids)

    fun loadBlockedPubkeys(uid: String): MutableSet<String> = loadStringSet(blockedFile(uid))
    fun saveBlockedPubkeys(uid: String, ids: Set<String>) = saveStringSet(blockedFile(uid), ids)

    fun loadReportedIds(uid: String): MutableSet<String> = loadStringSet(reportedFile(uid))
    fun saveReportedIds(uid: String, ids: Set<String>) = saveStringSet(reportedFile(uid), ids)

    fun loadMyLikes(uid: String): MutableMap<String, String> {
        val f = myLikesFile(uid)
        if (!f.exists()) return mutableMapOf()
        return runCatching {
            val o = JSONObject(f.readText())
            val map = mutableMapOf<String, String>()
            o.keys().forEach { k ->
                val v = o.optString(k, "")
                if (FeedProtocol.isValidEventId(k) && FeedProtocol.isValidEventId(v)) map[k.lowercase()] = v.lowercase()
            }
            map
        }.getOrElse { mutableMapOf() }
    }

    fun saveMyLikes(uid: String, map: Map<String, String>) {
        runCatching {
            val o = JSONObject()
            map.forEach { (k, v) -> o.put(k, v) }
            myLikesFile(uid).writeText(o.toString())
        }
    }

    private fun loadStringSet(file: File): MutableSet<String> {
        if (!file.exists()) return mutableSetOf()
        return runCatching {
            val arr = JSONArray(file.readText())
            val out = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "").trim().lowercase()
                if (v.isNotBlank()) out.add(v)
            }
            out
        }.getOrElse { mutableSetOf() }
    }

    private fun saveStringSet(file: File, values: Set<String>) {
        runCatching {
            val arr = JSONArray()
            values.forEach { arr.put(it) }
            file.writeText(arr.toString())
        }
    }
}
