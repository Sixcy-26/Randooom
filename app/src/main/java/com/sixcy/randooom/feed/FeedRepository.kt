package com.sixcy.randooom.feed

import com.sixcy.randooom.nostr.NostrNativeClient
import com.sixcy.randooom.nostr.NostrSignerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import kotlin.math.max

class FeedRepository(
    private val client: NostrNativeClient,
    private val signer: NostrSignerManager
) {
    data class PageResult(val posts: List<FeedPost>, val oldestCreatedAt: Long?)

    private data class ActiveSub(val subId: String, val listener: NostrNativeClient.Listener)

    private val activeSubs = mutableMapOf<String, ActiveSub>()

    private fun newSubId(prefix: String): String = "feed_${prefix}_${UUID.randomUUID().toString().take(8)}"

    internal fun buildFriendsFeedFilter(authors: List<String>, limit: Int, until: Long? = null): JSONObject {
        return JSONObject().apply {
            put("kinds", org.json.JSONArray().put(1))
            put("authors", org.json.JSONArray().also { arr -> authors.forEach { arr.put(it) } })
            put("#t", org.json.JSONArray().put(FeedProtocol.TAG_FEED))
            put("limit", limit)
            if (until != null) put("until", until)
        }
    }

    suspend fun fetchPublicPosts(limit: Int = 40, until: Long? = null): List<FeedPost> = withContext(Dispatchers.IO) {
        val filter = FeedProtocol.buildPublicFeedFilter(limit = limit, until = until)
        val events = runCatching { client.queryEvents(filter.toString(), 8000L) }.getOrDefault(emptyList())
        val my = myPubkey()
        events.mapNotNull { FeedProtocol.parsePost(it, my) }
    }

    suspend fun fetchFriendsPosts(authors: List<String>, limit: Int = 40, until: Long? = null): List<FeedPost> = withContext(Dispatchers.IO) {
        val my = myPubkey()
        val cleanAuthors = authors.map { FeedProtocol.normalizePubkey(it) }.filter { FeedProtocol.isValidPubkey(it) }.distinct()
        if (cleanAuthors.isEmpty()) return@withContext emptyList()
        val chunks = cleanAuthors.chunked(100)
        val all = mutableListOf<FeedPost>()
        for (chunk in chunks) {
            val filter = FeedProtocol.buildFriendsFeedFilter(authors = chunk, limit = limit, until = until)
            val events = runCatching { client.queryEvents(filter.toString(), 8000L) }.getOrDefault(emptyList())
            all += events.mapNotNull { FeedProtocol.parsePost(it, my) }
        }
        all
    }

    suspend fun fetchReplies(rootEventId: String, limit: Int = 200): List<FeedReply> = withContext(Dispatchers.IO) {
        val filter = JSONObject().apply {
            put("kinds", org.json.JSONArray().put(1))
            put("#e", org.json.JSONArray().put(rootEventId))
            put("limit", limit)
        }
        val events = runCatching { client.queryEvents(filter.toString(), 8000L) }.getOrDefault(emptyList())
        val my = myPubkey()
        val replies = events.mapNotNull { ev ->
            val reply = FeedProtocol.parseReply(ev, my) ?: return@mapNotNull null
            if (reply.rootId.lowercase() != rootEventId.lowercase()) return@mapNotNull null
            reply
        }.distinctBy { it.id.lowercase() }

        val deletedReplyIds = mutableSetOf<String>()
        val replyIds = replies.map { it.id.lowercase() }
        if (replyIds.isNotEmpty()) {
            for (chunk in replyIds.chunked(50)) {
                val delFilter = JSONObject().apply {
                    put("kinds", org.json.JSONArray().put(5))
                    put("#e", org.json.JSONArray().also { arr -> chunk.forEach { arr.put(it) } })
                    put("limit", 200)
                }
                val dels = runCatching { client.queryEvents(delFilter.toString(), 8000L) }.getOrDefault(emptyList())
                dels.forEach { delEv ->
                    val del = FeedProtocol.parseDelete(delEv) ?: return@forEach
                    val (deleter, target) = del
                    val reply = replies.firstOrNull { it.id.lowercase() == target.lowercase() } ?: return@forEach
                    if (FeedProtocol.canApplyDelete(reply.pubkey, deleter)) {
                        deletedReplyIds.add(target.lowercase())
                    }
                }
            }
        }

        replies
            .filterNot { deletedReplyIds.contains(it.id.lowercase()) }
            .sortedBy { it.createdAt }
    }

    suspend fun fetchInteractions(targetEventIds: List<String>, blockedPubkeys: Set<String> = emptySet()): InteractionBatch = withContext(Dispatchers.IO) {
        val ids = targetEventIds.map { it.trim().lowercase() }.filter { FeedProtocol.isValidEventId(it) }.distinct().take(40)
        if (ids.isEmpty()) return@withContext InteractionBatch(emptyMap(), emptyMap(), emptySet(), emptyMap())
        val filter = JSONObject().apply {
            put("kinds", org.json.JSONArray().put(1).put(5).put(7))
            put("#e", org.json.JSONArray().also { arr -> ids.forEach { arr.put(it) } })
            put("limit", 300)
        }
        val events = runCatching { client.queryEvents(filter.toString(), 8000L) }.getOrDefault(emptyList()).toMutableList()
        val likeIds = events.mapNotNull { ev -> if (ev.optInt("kind", -1) == 7) FeedProtocol.parseLikeEvent(ev)?.id else null }.distinct().take(100)
        if (likeIds.isNotEmpty()) {
            for (chunk in likeIds.chunked(50)) {
                val delFilter = JSONObject().apply {
                    put("kinds", org.json.JSONArray().put(5))
                    put("#e", org.json.JSONArray().also { arr -> chunk.forEach { arr.put(it) } })
                    put("limit", 200)
                }
                val dels = runCatching { client.queryEvents(delFilter.toString(), 8000L) }.getOrDefault(emptyList())
                events.addAll(dels)
            }
        }
        parseInteractions(events, ids.toSet(), myPubkey(), blockedPubkeys)
    }

    fun parseInteractions(events: List<JSONObject>, targetIds: Set<String>): InteractionBatch {
        return parseInteractions(events, targetIds, myPubkey(), emptySet())
    }

    companion object {
        fun parseInteractions(
            events: List<JSONObject>,
            targetIds: Set<String>,
            myPubkey: String,
            blockedPubkeys: Set<String> = emptySet()
        ): InteractionBatch {
            val my = FeedProtocol.normalizePubkey(myPubkey)
            val blocked = blockedPubkeys.map { FeedProtocol.normalizePubkey(it) }.toSet()
            val likes = mutableListOf<FeedProtocol.LikeEvent>()
            val parsedDeletes = mutableListOf<Pair<String, String>>() // deleterPubkey -> targetId
            val repliesById = mutableMapOf<String, FeedReply>()

            for (ev in events) {
                when (ev.optInt("kind", -1)) {
                    7 -> FeedProtocol.parseLikeEvent(ev)?.let { likes += it }
                    5 -> FeedProtocol.parseDelete(ev)?.let { parsedDeletes += it }
                    1 -> {
                        val reply = FeedProtocol.parseReply(ev, my) ?: continue
                        if (reply.rootId !in targetIds) continue
                        if (blocked.contains(reply.pubkey.lowercase())) continue
                        repliesById[reply.id.lowercase()] = reply
                    }
                }
            }

            // Deletes that target like events are valid only when delete pubkey == like pubkey.
            val deletedLikeIds = mutableSetOf<String>()
            val likesById = likes.associateBy { it.id.lowercase() }
            for ((deleter, targetId) in parsedDeletes) {
                val like = likesById[targetId.lowercase()] ?: continue
                if (FeedProtocol.canApplyDelete(like.pubkey, deleter)) {
                    deletedLikeIds.add(targetId.lowercase())
                }
            }

            // Deletes that target replies are valid only when delete pubkey == reply pubkey.
            val deletedReplyIds = mutableSetOf<String>()
            for ((deleter, targetId) in parsedDeletes) {
                val reply = repliesById[targetId.lowercase()] ?: continue
                if (FeedProtocol.canApplyDelete(reply.pubkey, deleter)) {
                    deletedReplyIds.add(targetId.lowercase())
                }
            }

            val activeLikes = likes.filterNot { deletedLikeIds.contains(it.id.lowercase()) }
            val likeCount = mutableMapOf<String, MutableSet<String>>() // targetId -> liker pubkeys
            val myLikeEvent = mutableMapOf<String, Pair<String, Long>>() // targetId -> (likeEventId, createdAt)

            for (like in activeLikes) {
                likeCount.getOrPut(like.targetEventId) { mutableSetOf() }.add(like.pubkey)
                if (like.pubkey == my) {
                    val prev = myLikeEvent[like.targetEventId]
                    if (prev == null || like.createdAt >= prev.second) {
                        myLikeEvent[like.targetEventId] = like.id to like.createdAt
                    }
                }
            }

            val replyCounts = mutableMapOf<String, Int>()
            for (reply in repliesById.values) {
                if (deletedReplyIds.contains(reply.id.lowercase())) continue
                replyCounts[reply.rootId] = (replyCounts[reply.rootId] ?: 0) + 1
            }

            return InteractionBatch(
                likeCounts = likeCount.mapValues { it.value.size },
                likedByMe = likeCount.mapValues { it.value.contains(my) },
                deletedTargets = parsedDeletes.map { it.second.lowercase() }.toSet(),
                myLikeEventByTarget = myLikeEvent.mapValues { it.value.first },
                deletePairs = parsedDeletes,
                replyCounts = replyCounts
            )
        }
    }

    data class InteractionBatch(
        val likeCounts: Map<String, Int>,
        val likedByMe: Map<String, Boolean>,
        val deletedTargets: Set<String>,
        val myLikeEventByTarget: Map<String, String>,
        val deletePairs: List<Pair<String, String>> = emptyList(), // deleterPubkey -> targetId
        val replyCounts: Map<String, Int> = emptyMap()
    )

    fun startPublicSubscription(onEvent: (JSONObject) -> Unit): String {
        val key = "public"
        stopSubscription(key)
        val subId = newSubId("pub")
        val listener = object : NostrNativeClient.Listener {
            override fun onEvent(relay: String, eventJson: JSONObject) {
                val kind = eventJson.optInt("kind", -1)
                if (kind == 1 || kind == 5 || kind == 7) onEvent(eventJson)
            }
            override fun onRelayState(relay: String, connected: Boolean) {}
        }
        client.addListener(listener)
        val filter = FeedProtocol.buildPublicFeedFilter(limit = 40)
        client.subscribe(subId, filter.toString())
        activeSubs[key] = ActiveSub(subId, listener)
        return subId
    }

    fun startFriendsSubscription(authors: List<String>, onEvent: (JSONObject) -> Unit): String {
        val key = "friends"
        stopSubscription(key)
        val cleanAuthors = authors.map { FeedProtocol.normalizePubkey(it) }.filter { FeedProtocol.isValidPubkey(it) }.distinct()
        val subId = newSubId("fr")
        val listener = object : NostrNativeClient.Listener {
            override fun onEvent(relay: String, eventJson: JSONObject) {
                val kind = eventJson.optInt("kind", -1)
                if (kind == 1 || kind == 5 || kind == 7) onEvent(eventJson)
            }
            override fun onRelayState(relay: String, connected: Boolean) {}
        }
        client.addListener(listener)
        if (cleanAuthors.isEmpty()) {
            activeSubs[key] = ActiveSub(subId, listener)
            return subId
        }
        val chunks = cleanAuthors.chunked(100)
        chunks.forEachIndexed { idx, chunk ->
            val sid = if (idx == 0) subId else "${subId}_$idx"
            val filter = FeedProtocol.buildFriendsFeedFilter(authors = chunk, limit = 40)
            client.subscribe(sid, filter.toString())
            if (idx > 0) activeSubs["friends_$idx"] = ActiveSub(sid, object : NostrNativeClient.Listener {
                override fun onEvent(relay: String, eventJson: JSONObject) {}
                override fun onRelayState(relay: String, connected: Boolean) {}
            })
        }
        activeSubs[key] = ActiveSub(subId, listener)
        return subId
    }

    fun stopSubscription(key: String) {
        val sub = activeSubs.remove(key) ?: return
        runCatching { client.unsubscribe(sub.subId) }
        runCatching { client.removeListener(sub.listener) }
        // remove extra friend chunks
        if (key == "friends") {
            val extraKeys = activeSubs.keys.filter { it.startsWith("friends_") }.toList()
            extraKeys.forEach { k ->
                val s = activeSubs.remove(k) ?: return@forEach
                runCatching { client.unsubscribe(s.subId) }
                runCatching { client.removeListener(s.listener) }
            }
        }
    }

    fun stopAll() {
        activeSubs.keys.toList().forEach { stopSubscription(it) }
    }

    suspend fun publishPost(content: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = content.trim()
            val clean = if (FeedProtocol.isImageContent(raw)) raw else FeedProtocol.sanitizeText(raw)
            require(FeedProtocol.isValidPostContent(clean)) { "Konten postingan tidak valid." }
            val ev = signer.signEvent(kind = 1, content = clean, tags = FeedProtocol.buildPostTags())
            val results = client.publishAndAwaitOk(ev, 8000L)
            val ok = results.values.any { it.accepted }
            if (!ok && results.isNotEmpty()) {
                val msg = results.values.firstOrNull()?.message?.takeIf { it.isNotBlank() } ?: "Relay tidak menerima postingan."
                error(msg)
            }
            ev
        }
    }

    suspend fun publishReply(rootEventId: String, rootAuthorPubkey: String, text: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = FeedProtocol.sanitizeText(text)
            require(FeedProtocol.isValidPostText(clean)) { "Balasan harus 1-500 karakter." }
            require(FeedProtocol.isValidEventId(rootEventId)) { "Postingan tidak valid." }
            require(FeedProtocol.isValidPubkey(rootAuthorPubkey)) { "Penulis tidak valid." }
            val ev = signer.signEvent(kind = 1, content = clean, tags = FeedProtocol.buildReplyTags(rootEventId, rootAuthorPubkey))
            val results = client.publishAndAwaitOk(ev, 8000L)
            val ok = results.values.any { it.accepted }
            if (!ok && results.isNotEmpty()) error(results.values.firstOrNull()?.message?.takeIf { it.isNotBlank() } ?: "Relay tidak menerima balasan.")
            ev
        }
    }

    suspend fun publishLike(targetEventId: String, targetPubkey: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            require(FeedProtocol.isValidEventId(targetEventId)) { "Target tidak valid." }
            require(FeedProtocol.isValidPubkey(targetPubkey)) { "Target tidak valid." }
            val ev = signer.signEvent(kind = 7, content = "+", tags = FeedProtocol.buildLikeTags(targetEventId, targetPubkey))
            val results = client.publishAndAwaitOk(ev, 8000L)
            val ok = results.values.any { it.accepted }
            if (!ok && results.isNotEmpty()) error(results.values.firstOrNull()?.message?.takeIf { it.isNotBlank() } ?: "Relay tidak menerima suka.")
            ev
        }
    }

    suspend fun publishDelete(targetEventId: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            require(FeedProtocol.isValidEventId(targetEventId)) { "Target tidak valid." }
            val ev = signer.signEvent(kind = 5, content = "Dihapus oleh pengguna", tags = FeedProtocol.buildDeleteTags(targetEventId))
            val results = client.publishAndAwaitOk(ev, 8000L)
            val ok = results.values.any { it.accepted }
            if (!ok && results.isNotEmpty()) error(results.values.firstOrNull()?.message?.takeIf { it.isNotBlank() } ?: "Relay tidak menerima permintaan hapus.")
            ev
        }
    }

    suspend fun publishReport(targetEventId: String, targetPubkey: String, reasonCode: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            require(FeedProtocol.isValidEventId(targetEventId)) { "Target tidak valid." }
            require(FeedProtocol.isValidPubkey(targetPubkey)) { "Target tidak valid." }
            val ev = signer.signEvent(kind = 1984, content = "", tags = FeedProtocol.buildReportTags(targetEventId, targetPubkey, reasonCode))
            val results = client.publishAndAwaitOk(ev, 8000L)
            val ok = results.values.any { it.accepted }
            if (!ok && results.isNotEmpty()) error(results.values.firstOrNull()?.message?.takeIf { it.isNotBlank() } ?: "Relay tidak menerima laporan.")
            ev
        }
    }

    private fun myPubkey(): String = runCatching { signer.pubKeyHex().trim().lowercase() }.getOrDefault("")
}
