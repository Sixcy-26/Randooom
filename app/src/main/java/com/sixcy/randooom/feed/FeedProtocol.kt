package com.sixcy.randooom.feed

import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

fun interface FeedEventVerifier {
    fun isValid(event: JSONObject): Boolean
}

object QuartzFeedEventVerifier : FeedEventVerifier {
    override fun isValid(event: JSONObject): Boolean = FeedProtocol.verifyEventSignature(event)
}

object FeedProtocol {
    const val TAG_FEED = "randooom2-feed"
    const val TAG_CLIENT = "randooom2"
    const val TAG_CLIENT_AI = "randooom-ai"
    const val AI_BOT_HANDLE = "@randooomAI"
    // Hex pubkey resmi bot @randooomAI (cocok dengan GET /v1/ai/bot-info).
    const val AI_BOT_PUBKEY = "2aecebc3612548c7475c2209fb00636e7aad8dd7fe1529da9e9be2ee44118a84"
    @Volatile
    var runtimeAiBotPubkey: String = ""
    const val MAX_TEXT_LENGTH = 500
    const val MAX_IMAGE_DATA_URL_LENGTH = 120_000
    const val MAX_FUTURE_SKEW_SEC = 10 * 60L

    private val AI_MENTION_REGEX = Regex("(?i)(^|\\s)@randooomai(\\b|$)")

    fun containsAiMention(text: String): Boolean = AI_MENTION_REGEX.containsMatchIn(text)

    fun effectiveAiBotPubkey(): String {
        val pinned = normalizePubkey(AI_BOT_PUBKEY)
        if (isValidPubkey(pinned)) return pinned
        val runtime = normalizePubkey(runtimeAiBotPubkey)
        return if (isValidPubkey(runtime)) runtime else ""
    }

    fun isAiBotPubkey(pubkey: String?): Boolean {
        val pk = normalizePubkey(pubkey)
        val bot = effectiveAiBotPubkey()
        return bot.isNotEmpty() && pk == bot
    }

    @Volatile
    var eventVerifier: FeedEventVerifier = QuartzFeedEventVerifier

    fun verifyEventSignature(event: JSONObject): Boolean {
        return runCatching {
            val id = event.optString("id", "").trim()
            val pubkey = event.optString("pubkey", "").trim()
            val sig = event.optString("sig", "").trim()
            val createdAt = event.optLong("created_at", -1L)
            val kind = event.optInt("kind", -1)
            val content = event.optString("content", "")
            if (!isValidEventId(id) || !isValidPubkey(pubkey) || sig.isBlank() || createdAt <= 0L || kind < 0) return@runCatching false
            val tagsJson = event.optJSONArray("tags") ?: JSONArray()
            val tags = Array(tagsJson.length()) { i ->
                val t = tagsJson.optJSONArray(i) ?: JSONArray()
                Array(t.length()) { j -> t.optString(j, "") }
            }
            val ev = Event(id, pubkey, createdAt, kind, tags, content, sig)
            ev.verify()
        }.getOrDefault(false)
    }

    fun isHex64(value: String): Boolean = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

    fun normalizePubkey(value: String?): String = value?.trim()?.lowercase().orEmpty()

    fun isValidEventId(value: String?): Boolean = isHex64(normalizePubkey(value))

    fun isValidPubkey(value: String?): Boolean = isHex64(normalizePubkey(value))

    fun nowSec(): Long = System.currentTimeMillis() / 1000L

    fun isCreatedAtAcceptable(createdAtSec: Long, nowSec: Long = nowSec()): Boolean {
        if (createdAtSec <= 0L) return false
        // Reject far-future events (prevents pinning to top). Past events are allowed.
        return createdAtSec <= nowSec + MAX_FUTURE_SKEW_SEC
    }

    fun sanitizeText(input: String): String = input.trim()

    fun isValidPostText(text: String): Boolean {
        val t = sanitizeText(text)
        return t.isNotEmpty() && t.length <= MAX_TEXT_LENGTH
    }

    fun isImageContent(content: String): Boolean {
        val c = content.trim()
        return c.startsWith("data:image/") && c.contains(",") && c.length <= MAX_IMAGE_DATA_URL_LENGTH
    }

    fun isValidPostContent(content: String): Boolean {
        val c = content.trim()
        return isValidPostText(c) || isImageContent(c)
    }

    fun buildPostTags(): Array<Array<String>> = arrayOf(
        arrayOf("t", TAG_FEED),
        arrayOf("client", TAG_CLIENT)
    )

    fun buildReplyTags(rootEventId: String, rootAuthorPubkey: String): Array<Array<String>> = arrayOf(
        arrayOf("e", rootEventId, "", "root"),
        arrayOf("p", rootAuthorPubkey),
        arrayOf("client", TAG_CLIENT)
    )

    fun buildLikeTags(targetEventId: String, targetPubkey: String): Array<Array<String>> = arrayOf(
        arrayOf("e", targetEventId),
        arrayOf("p", targetPubkey),
        arrayOf("client", TAG_CLIENT)
    )

    fun buildDeleteTags(targetEventId: String): Array<Array<String>> = arrayOf(
        arrayOf("e", targetEventId),
        arrayOf("client", TAG_CLIENT)
    )

    fun buildReportTags(targetEventId: String, targetPubkey: String, reasonCode: String): Array<Array<String>> = arrayOf(
        arrayOf("e", targetEventId, reasonCode),
        arrayOf("p", targetPubkey),
        arrayOf("client", TAG_CLIENT)
    )

    fun buildPublicFeedFilter(limit: Int, until: Long? = null): JSONObject = JSONObject().apply {
        put("kinds", JSONArray().put(1))
        put("#t", JSONArray().put(TAG_FEED))
        put("limit", limit)
        if (until != null) put("until", until)
    }

    fun buildFriendsFeedFilter(authors: List<String>, limit: Int, until: Long? = null): JSONObject = JSONObject().apply {
        put("kinds", JSONArray().put(1))
        put("authors", JSONArray().also { arr -> authors.forEach { arr.put(it) } })
        put("#t", JSONArray().put(TAG_FEED))
        put("limit", limit)
        if (until != null) put("until", until)
    }

    fun hasFeedTag(event: JSONObject): Boolean = hasTagValue(event, "t", TAG_FEED)

    fun hasClientTag(event: JSONObject): Boolean = hasClientTag(event, TAG_CLIENT)

    fun hasClientTag(event: JSONObject, expectedClient: String): Boolean = hasTagValue(event, "client", expectedClient)

    fun hasTagValue(event: JSONObject, tagName: String, value: String): Boolean {
        val tags = event.optJSONArray("tags") ?: return false
        for (i in 0 until tags.length()) {
            val t = tags.optJSONArray(i) ?: continue
            if (t.optString(0) == tagName && t.optString(1) == value) return true
        }
        return false
    }

    fun firstTagValue(event: JSONObject, tagName: String): String? {
        val tags = event.optJSONArray("tags") ?: return null
        for (i in 0 until tags.length()) {
            val t = tags.optJSONArray(i) ?: continue
            if (t.optString(0) == tagName) return t.optString(1).takeIf { it.isNotBlank() }
        }
        return null
    }

    fun isRootReply(event: JSONObject): Boolean {
        val tags = event.optJSONArray("tags") ?: return false
        for (i in 0 until tags.length()) {
            val t = tags.optJSONArray(i) ?: continue
            if (t.optString(0) == "e") {
                val marker = t.optString(3).trim().lowercase()
                if (marker == "mention") continue
                if (t.optString(1).isNotBlank()) return true
            }
        }
        return false
    }

    fun rootEventId(event: JSONObject): String? {
        val tags = event.optJSONArray("tags") ?: return null
        var firstNonMentionE: String? = null
        var eCountNonMention = 0
        for (i in 0 until tags.length()) {
            val t = tags.optJSONArray(i) ?: continue
            if (t.optString(0) != "e") continue
            val id = t.optString(1).trim().lowercase()
            if (!isValidEventId(id)) continue
            val marker = t.optString(3).trim().lowercase()
            if (marker == "mention") continue
            eCountNonMention++
            if (firstNonMentionE == null) firstNonMentionE = id
            if (marker == "root") return id
        }
        // Legacy/no-marker: accept only when there is exactly one non-mention e-tag.
        return if (eCountNonMention == 1) firstNonMentionE else null
    }

    fun targetEventId(event: JSONObject): String? = firstTagValue(event, "e")?.trim()

    fun targetPubkey(event: JSONObject): String? = firstTagValue(event, "p")?.trim()?.lowercase()

    fun parsePost(event: JSONObject, myPubkey: String, nowSec: Long = nowSec(), verifier: FeedEventVerifier = eventVerifier): FeedPost? {
        if (event.optInt("kind", -1) != 1) return null
        val id = normalizePubkey(event.optString("id"))
        val pubkey = normalizePubkey(event.optString("pubkey"))
        if (!isValidEventId(id) || !isValidPubkey(pubkey)) return null
        if (!verifier.isValid(event)) return null
        val createdAt = event.optLong("created_at", 0L)
        if (!isCreatedAtAcceptable(createdAt, nowSec)) return null
        if (!hasFeedTag(event)) return null
        if (!hasClientTag(event)) return null
        if (isRootReply(event)) return null
        val raw = event.optString("content", "")
        val content = if (raw.trim().startsWith("data:image/")) raw.trim() else sanitizeText(raw)
        if (!isValidPostContent(content)) return null
        val mine = myPubkey.isNotBlank() && pubkey == normalizePubkey(myPubkey)
        return FeedPost(id = id, pubkey = pubkey, content = content, createdAt = createdAt, isMine = mine)
    }

    fun parseReply(event: JSONObject, myPubkey: String, nowSec: Long = nowSec(), verifier: FeedEventVerifier = eventVerifier): FeedReply? {
        if (event.optInt("kind", -1) != 1) return null
        val id = normalizePubkey(event.optString("id"))
        val pubkey = normalizePubkey(event.optString("pubkey"))
        if (!isValidEventId(id) || !isValidPubkey(pubkey)) return null
        if (!verifier.isValid(event)) return null
        val createdAt = event.optLong("created_at", 0L)
        if (!isCreatedAtAcceptable(createdAt, nowSec)) return null
        if (hasFeedTag(event)) return null // replies should not pollute main feed
        val isRandooomClient = hasClientTag(event, TAG_CLIENT)
        val isAiClient = hasClientTag(event, TAG_CLIENT_AI)
        if (!isRandooomClient && !isAiClient) return null
        if (isAiClient && !isRandooomClient) {
            val pinned = normalizePubkey(AI_BOT_PUBKEY)
            if (isValidPubkey(pinned) && pubkey != pinned) return null
        }
        val rootId = rootEventId(event)?.lowercase() ?: return null
        if (!isValidEventId(rootId)) return null
        val content = sanitizeText(event.optString("content", ""))
        if (!isValidPostText(content)) return null
        val mine = myPubkey.isNotBlank() && pubkey == normalizePubkey(myPubkey)
        return FeedReply(id = id, rootId = rootId, pubkey = pubkey, content = content, createdAt = createdAt, isMine = mine)
    }

    data class LikeEvent(val id: String, val targetEventId: String, val pubkey: String, val createdAt: Long)

    fun parseLikeEvent(event: JSONObject, nowSec: Long = nowSec(), verifier: FeedEventVerifier = eventVerifier): LikeEvent? {
        if (event.optInt("kind", -1) != 7) return null
        val id = normalizePubkey(event.optString("id"))
        val pubkey = normalizePubkey(event.optString("pubkey"))
        if (!isValidEventId(id) || !isValidPubkey(pubkey)) return null
        if (!verifier.isValid(event)) return null
        val createdAt = event.optLong("created_at", 0L)
        if (!isCreatedAtAcceptable(createdAt, nowSec)) return null
        val target = targetEventId(event)?.lowercase() ?: return null
        if (!isValidEventId(target)) return null
        val content = event.optString("content", "+")
        if (content.isNotBlank() && content != "+" && content != "❤️") return null
        return LikeEvent(id = id, targetEventId = target, pubkey = pubkey, createdAt = createdAt)
    }

    fun parseLike(event: JSONObject, nowSec: Long = nowSec(), verifier: FeedEventVerifier = eventVerifier): Pair<String, String>? { // targetEventId -> likerPubkey
        val like = parseLikeEvent(event, nowSec, verifier) ?: return null
        return like.targetEventId to like.pubkey
    }

    fun parseDelete(event: JSONObject, nowSec: Long = nowSec(), verifier: FeedEventVerifier = eventVerifier): Pair<String, String>? { // deleteEventPubkey -> targetEventId
        if (event.optInt("kind", -1) != 5) return null
        val pubkey = normalizePubkey(event.optString("pubkey"))
        if (!isValidPubkey(pubkey)) return null
        if (!verifier.isValid(event)) return null
        val createdAt = event.optLong("created_at", 0L)
        if (!isCreatedAtAcceptable(createdAt, nowSec)) return null
        val target = targetEventId(event)?.lowercase() ?: return null
        if (!isValidEventId(target)) return null
        return pubkey to target
    }

    fun canApplyDelete(targetAuthorPubkey: String, deleteEventPubkey: String): Boolean {
        val a = normalizePubkey(targetAuthorPubkey)
        val b = normalizePubkey(deleteEventPubkey)
        return isValidPubkey(a) && a == b
    }
}
