package com.sixcy.randooom.feed

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedProtocolTest {

    private val acceptAll = FeedEventVerifier { true }

    @After
    fun tearDown() {
        FeedProtocol.eventVerifier = QuartzFeedEventVerifier
    }

    private fun hex(ch: Char): String = ch.toString().repeat(64)

    private fun postTags(): JSONArray = JSONArray()
        .put(JSONArray().put("t").put(FeedProtocol.TAG_FEED))
        .put(JSONArray().put("client").put(FeedProtocol.TAG_CLIENT))

    private fun replyTags(rootId: String = hex('a'), rootAuthor: String = hex('b')): JSONArray = JSONArray()
        .put(JSONArray().put("e").put(rootId).put("").put("root"))
        .put(JSONArray().put("p").put(rootAuthor))
        .put(JSONArray().put("client").put(FeedProtocol.TAG_CLIENT))

    private fun event(
        id: String = hex('a'),
        pubkey: String = hex('b'),
        kind: Int = 1,
        createdAt: Long = 1_700_000_000L,
        content: String = "Halo dunia",
        tags: JSONArray = JSONArray(),
        sig: String = hex('c')
    ): JSONObject = JSONObject().apply {
        put("id", id)
        put("pubkey", pubkey)
        put("kind", kind)
        put("created_at", createdAt)
        put("content", content)
        put("tags", tags)
        put("sig", sig)
    }

    @Test
    fun `post utama valid diparse dan balasan dibedakan`() {
        val post = FeedProtocol.parsePost(event(tags = postTags(), content = "Postingan publik"), myPubkey = hex('c'), nowSec = 1_700_000_100L, verifier = acceptAll)
        assertNotNull(post)
        assertEquals("Postingan publik", post!!.content)
        assertEquals(hex('b'), post.pubkey)
        assertFalse(post.isMine)

        val reply = FeedProtocol.parseReply(event(id = hex('d'), tags = replyTags(), content = "Balasan"), myPubkey = hex('b'), nowSec = 1_700_000_100L, verifier = acceptAll)
        assertNotNull(reply)
        assertEquals(hex('a'), reply!!.rootId)
        assertTrue(reply.isMine)

        assertNull(FeedProtocol.parsePost(event(tags = replyTags(), content = "Balasan"), myPubkey = hex('c'), nowSec = 1_700_000_100L, verifier = acceptAll))
        assertNull(FeedProtocol.parseReply(event(tags = postTags(), content = "Postingan publik"), myPubkey = hex('c'), nowSec = 1_700_000_100L, verifier = acceptAll))
    }

    @Test
    fun `teks kosong atau lebih dari 500 ditolak`() {
        assertFalse(FeedProtocol.isValidPostText(""))
        assertFalse(FeedProtocol.isValidPostText("   "))
        assertFalse(FeedProtocol.isValidPostText("a".repeat(501)))
        assertTrue(FeedProtocol.isValidPostText("a".repeat(500)))

        val tooLong = event(tags = postTags(), content = "x".repeat(501))
        assertNull(FeedProtocol.parsePost(tooLong, myPubkey = hex('c'), nowSec = 1_700_000_100L, verifier = acceptAll))
    }

    @Test
    fun `created_at jauh di masa depan ditolak`() {
        val future = event(tags = postTags(), createdAt = 1_700_000_000L + 11 * 60L)
        assertNull(FeedProtocol.parsePost(future, myPubkey = hex('c'), nowSec = 1_700_000_000L, verifier = acceptAll))
        val ok = event(tags = postTags(), createdAt = 1_700_000_000L + 9 * 60L)
        assertNotNull(FeedProtocol.parsePost(ok, myPubkey = hex('c'), nowSec = 1_700_000_000L, verifier = acceptAll))
    }

    @Test
    fun `deduplikasi berdasarkan event id dapat dilakukan dengan key unik`() {
        val a = FeedProtocol.parsePost(event(id = hex('1'), tags = postTags(), content = "A"), myPubkey = hex('c'), nowSec = 1_700_000_100L, verifier = acceptAll)!!
        val b = FeedProtocol.parsePost(event(id = hex('1'), tags = postTags(), content = "A duplikat"), myPubkey = hex('c'), nowSec = 1_700_000_100L, verifier = acceptAll)!!
        val map = linkedMapOf<String, FeedPost>()
        listOf(a, b).forEach { map[it.id] = it }
        assertEquals(1, map.size)
        assertEquals("A duplikat", map.values.first().content)
    }

    @Test
    fun `otorisasi hapus hanya untuk pubkey yang sama`() {
        val author = hex('a')
        val other = hex('b')
        assertTrue(FeedProtocol.canApplyDelete(author, author))
        assertFalse(FeedProtocol.canApplyDelete(author, other))
    }

    @Test
    fun `blokir memfilter post dan balasan`() {
        val blocked = setOf(hex('b'))
        val posts = listOf(
            FeedPost(id = hex('1'), pubkey = hex('b'), content = "x", createdAt = 1),
            FeedPost(id = hex('2'), pubkey = hex('c'), content = "y", createdAt = 2)
        )
        val replies = listOf(
            FeedReply(id = hex('3'), rootId = hex('2'), pubkey = hex('b'), content = "r1", createdAt = 1),
            FeedReply(id = hex('4'), rootId = hex('2'), pubkey = hex('c'), content = "r2", createdAt = 2)
        )
        val visiblePosts = posts.filterNot { it.pubkey in blocked }
        val visibleReplies = replies.filterNot { it.pubkey in blocked }
        assertEquals(listOf(hex('2')), visiblePosts.map { it.id })
        assertEquals(listOf(hex('4')), visibleReplies.map { it.id })
    }

    @Test
    fun `event dengan signature atau id tidak valid ditolak oleh verifier quartz`() {
        val badPost = event(tags = postTags(), content = "Halo", id = hex('a'), sig = hex('f'))
        assertNull(FeedProtocol.parsePost(badPost, myPubkey = hex('c'), nowSec = 1_700_000_100L, verifier = QuartzFeedEventVerifier))

        val badReply = event(kind = 1, id = hex('d'), tags = replyTags(), content = "Balas", sig = hex('f'))
        assertNull(FeedProtocol.parseReply(badReply, myPubkey = hex('c'), nowSec = 1_700_000_100L, verifier = QuartzFeedEventVerifier))

        val badLike = event(kind = 7, id = hex('e'), tags = JSONArray().put(JSONArray().put("e").put(hex('a'))).put(JSONArray().put("p").put(hex('b'))), content = "+", sig = "00")
        assertNull(FeedProtocol.parseLikeEvent(badLike, nowSec = 1_700_000_100L, verifier = QuartzFeedEventVerifier))

        val badDelete = event(kind = 5, id = hex('f'), tags = JSONArray().put(JSONArray().put("e").put(hex('a'))), content = "", sig = "00")
        assertNull(FeedProtocol.parseDelete(badDelete, nowSec = 1_700_000_100L, verifier = QuartzFeedEventVerifier))
    }

    @Test
    fun `event valid diterima dan delete beda pubkey tetap ditolak`() {
        val post = FeedProtocol.parsePost(event(tags = postTags(), content = "Valid"), myPubkey = hex('b'), nowSec = 1_700_000_100L, verifier = acceptAll)
        assertNotNull(post)
        assertTrue(post!!.isMine)

        val del = FeedProtocol.parseDelete(event(kind = 5, tags = JSONArray().put(JSONArray().put("e").put(hex('1'))), pubkey = hex('9')), nowSec = 1_700_000_100L, verifier = acceptAll)
        assertNotNull(del)
        assertFalse(FeedProtocol.canApplyDelete(targetAuthorPubkey = hex('b'), deleteEventPubkey = del!!.first))
    }

    @Test
    fun `filter feed teman menyertakan tag feed`() {
        val filter = FeedProtocol.buildFriendsFeedFilter(authors = listOf(hex('a'), hex('b')), limit = 40, until = 1234L)
        assertEquals(1, filter.getJSONArray("kinds").getInt(0))
        assertEquals(FeedProtocol.TAG_FEED, filter.getJSONArray("#t").getString(0))
        val authors = filter.getJSONArray("authors")
        assertEquals(hex('a'), authors.getString(0))
        assertEquals(hex('b'), authors.getString(1))
        assertEquals(1234L, filter.getLong("until"))
    }

    @Test
    fun `rekonstruksi interaksi mengabaikan like yang dihapus oleh pubkey sama`() {
        val my = "a".repeat(64)
        val other = "b".repeat(64)
        val postId = "c".repeat(64)
        val likeIdMine = "d".repeat(64)
        val likeIdOther = "e".repeat(64)

        val myLike = JSONObject().apply {
            put("id", likeIdMine); put("pubkey", my); put("kind", 7); put("created_at", 100L); put("content", "+")
            put("tags", JSONArray().put(JSONArray().put("e").put(postId)).put(JSONArray().put("p").put(other)))
            put("sig", "f".repeat(128))
        }
        val otherLike = JSONObject().apply {
            put("id", likeIdOther); put("pubkey", other); put("kind", 7); put("created_at", 101L); put("content", "+")
            put("tags", JSONArray().put(JSONArray().put("e").put(postId)).put(JSONArray().put("p").put(other)))
            put("sig", "f".repeat(128))
        }
        val deleteMyLike = JSONObject().apply {
            put("id", "1".repeat(64)); put("pubkey", my); put("kind", 5); put("created_at", 102L); put("content", "")
            put("tags", JSONArray().put(JSONArray().put("e").put(likeIdMine)))
            put("sig", "f".repeat(128))
        }
        val deleteOtherLikeByWrongPubkey = JSONObject().apply {
            put("id", "2".repeat(64)); put("pubkey", my); put("kind", 5); put("created_at", 103L); put("content", "")
            put("tags", JSONArray().put(JSONArray().put("e").put(likeIdOther)))
            put("sig", "f".repeat(128))
        }

        val prev = FeedProtocol.eventVerifier
        FeedProtocol.eventVerifier = FeedEventVerifier { true }
        try {
            val batch = FeedRepository.parseInteractions(listOf(myLike, otherLike, deleteMyLike, deleteOtherLikeByWrongPubkey), setOf(postId), my)
            assertEquals(1, batch.likeCounts[postId])
            assertEquals(false, batch.likedByMe[postId])
            assertTrue(batch.myLikeEventByTarget[postId].isNullOrBlank())
        } finally {
            FeedProtocol.eventVerifier = prev
        }
    }

    @Test
    fun `balasan dari luar aplikasi tanpa tag client ditolak`() {
        val foreignReplyTags = JSONArray()
            .put(JSONArray().put("e").put(hex('a')).put("").put("root"))
            .put(JSONArray().put("p").put(hex('b')))
        val foreign = event(id = hex('d'), pubkey = hex('9'), tags = foreignReplyTags, content = "spam dari luar", createdAt = 1_700_000_010L)
        assertNull(FeedProtocol.parseReply(foreign, myPubkey = hex('b'), nowSec = 1_700_000_100L, verifier = acceptAll))

        val prev = FeedProtocol.eventVerifier
        FeedProtocol.eventVerifier = FeedEventVerifier { true }
        try {
            val batch = FeedRepository.parseInteractions(listOf(foreign), setOf(hex('a')), hex('b'))
            assertEquals(0, batch.replyCounts[hex('a')] ?: 0)
        } finally {
            FeedProtocol.eventVerifier = prev
        }
    }

    @Test
    fun `balasan randooom valid dengan tag client dan root diterima dan dihitung`() {
        val reply = event(id = hex('d'), pubkey = hex('9'), tags = replyTags(rootId = hex('a'), rootAuthor = hex('b')), content = "balasan sah", createdAt = 1_700_000_010L)
        val parsed = FeedProtocol.parseReply(reply, myPubkey = hex('b'), nowSec = 1_700_000_100L, verifier = acceptAll)
        assertNotNull(parsed)

        val prev = FeedProtocol.eventVerifier
        FeedProtocol.eventVerifier = FeedEventVerifier { true }
        try {
            val batch = FeedRepository.parseInteractions(listOf(reply), setOf(hex('a')), hex('b'))
            assertEquals(1, batch.replyCounts[hex('a')] ?: 0)
        } finally {
            FeedProtocol.eventVerifier = prev
        }
    }

    @Test
    fun `mention atau e-tag ke post lain tidak dihitung sebagai balasan post target`() {
        val mentionTags = JSONArray()
            .put(JSONArray().put("e").put(hex('a')).put("").put("mention"))
            .put(JSONArray().put("p").put(hex('b')))
            .put(JSONArray().put("client").put(FeedProtocol.TAG_CLIENT))
        val mention = event(id = hex('d'), pubkey = hex('9'), tags = mentionTags, content = "mention saja", createdAt = 1_700_000_010L)
        assertNull(FeedProtocol.parseReply(mention, myPubkey = hex('b'), nowSec = 1_700_000_100L, verifier = acceptAll))

        val wrongRoot = event(id = hex('e'), pubkey = hex('9'), tags = replyTags(rootId = hex('f'), rootAuthor = hex('b')), content = "balasan post lain", createdAt = 1_700_000_010L)
        val parsedWrong = FeedProtocol.parseReply(wrongRoot, myPubkey = hex('b'), nowSec = 1_700_000_100L, verifier = acceptAll)
        assertNotNull(parsedWrong)
        assertEquals(hex('f'), parsedWrong!!.rootId)

        val prev = FeedProtocol.eventVerifier
        FeedProtocol.eventVerifier = FeedEventVerifier { true }
        try {
            val batch = FeedRepository.parseInteractions(listOf(mention, wrongRoot), setOf(hex('a')), hex('b'))
            assertEquals(0, batch.replyCounts[hex('a')] ?: 0)
        } finally {
            FeedProtocol.eventVerifier = prev
        }
    }

    @Test
    fun `reply duplikat terhapus dan dari pubkey diblokir tidak ikut dihitung`() {
        val postId = hex('a')
        val author = hex('b')
        val replyAuthor = "9".repeat(64)
        val blockedAuthor = "8".repeat(64)
        val replyId = "1".repeat(64)
        val blockedReplyId = "2".repeat(64)

        val reply = event(id = replyId, pubkey = replyAuthor, tags = replyTags(rootId = postId, rootAuthor = author), content = "sah", createdAt = 1_700_000_010L)
        val duplicate = event(id = replyId, pubkey = replyAuthor, tags = replyTags(rootId = postId, rootAuthor = author), content = "sah", createdAt = 1_700_000_010L)
        val blockedReply = event(id = blockedReplyId, pubkey = blockedAuthor, tags = replyTags(rootId = postId, rootAuthor = author), content = "diblokir", createdAt = 1_700_000_011L)
        val deleteReply = event(id = "3".repeat(64), kind = 5, pubkey = replyAuthor, tags = JSONArray().put(JSONArray().put("e").put(replyId)), content = "", createdAt = 1_700_000_020L)

        val prev = FeedProtocol.eventVerifier
        FeedProtocol.eventVerifier = FeedEventVerifier { true }
        try {
            val batch = FeedRepository.parseInteractions(
                events = listOf(reply, duplicate, blockedReply, deleteReply),
                targetIds = setOf(postId),
                myPubkey = author,
                blockedPubkeys = setOf(blockedAuthor)
            )
            assertEquals(0, batch.replyCounts[postId] ?: 0)
        } finally {
            FeedProtocol.eventVerifier = prev
        }
    }

    @Test
    fun `like dan delete tetap kompatibel tanpa wajib tag client`() {
        val my = "a".repeat(64)
        val postId = "c".repeat(64)
        val likeId = "d".repeat(64)
        val like = event(
            id = likeId,
            pubkey = my,
            kind = 7,
            createdAt = 1_700_000_010L,
            content = "+",
            tags = JSONArray().put(JSONArray().put("e").put(postId)).put(JSONArray().put("p").put("b".repeat(64)))
        )
        val del = event(
            id = "e".repeat(64),
            pubkey = my,
            kind = 5,
            createdAt = 1_700_000_020L,
            content = "",
            tags = JSONArray().put(JSONArray().put("e").put(likeId))
        )

        val prev = FeedProtocol.eventVerifier
        FeedProtocol.eventVerifier = FeedEventVerifier { true }
        try {
            assertNotNull(FeedProtocol.parseLikeEvent(like, nowSec = 1_700_000_100L, verifier = acceptAll))
            assertNotNull(FeedProtocol.parseDelete(del, nowSec = 1_700_000_100L, verifier = acceptAll))
            val batch = FeedRepository.parseInteractions(listOf(like, del), setOf(postId), my)
            assertEquals(0, batch.likeCounts[postId] ?: 0)
        } finally {
            FeedProtocol.eventVerifier = prev
        }
    }

    @Test
    fun `deteksi mention randooomAI case-insensitive dan batas kata`() {
        assertTrue(FeedProtocol.containsAiMention("@randooomAI apa kabar?"))
        assertTrue(FeedProtocol.containsAiMention("Halo @randooomai, jelaskan dong"))
        assertTrue(FeedProtocol.containsAiMention("coba tanya @RANDOOOMAI"))
        assertFalse(FeedProtocol.containsAiMention("email@randooomai.com"))
        assertFalse(FeedProtocol.containsAiMention("tanpa mention di sini"))
        assertFalse(FeedProtocol.containsAiMention("@randooomAIbot"))
    }

    @Test
    fun `balasan client randooom-ai diterima hanya dari pubkey resmi dan ditolak sebagai post utama`() {
        val rootId = hex('a')
        val replyToId = hex('d')
        val botPk = FeedProtocol.AI_BOT_PUBKEY
        val spoofPk = hex('9')
        val aiTags = JSONArray()
            .put(JSONArray().put("e").put(rootId).put("").put("root"))
            .put(JSONArray().put("e").put(replyToId).put("").put("reply"))
            .put(JSONArray().put("p").put(hex('b')))
            .put(JSONArray().put("client").put(FeedProtocol.TAG_CLIENT_AI))

        val aiReplyEv = event(id = hex('e'), pubkey = botPk, tags = aiTags, content = "Halo! Ini jawaban AI.")
        val parsedReply = FeedProtocol.parseReply(aiReplyEv, myPubkey = hex('b'), nowSec = 1_700_000_100L, verifier = acceptAll)
        assertNotNull(parsedReply)
        assertEquals(rootId, parsedReply!!.rootId)
        assertEquals(botPk, parsedReply.pubkey)

        // Pubkey lain yang mengaku client=randooom-ai harus ditolak
        val spoofReplyEv = event(id = hex('f'), pubkey = spoofPk, tags = aiTags, content = "Palsu")
        assertNull(FeedProtocol.parseReply(spoofReplyEv, myPubkey = hex('b'), nowSec = 1_700_000_100L, verifier = acceptAll))

        // Tidak boleh lolos sebagai post utama Feed
        val aiPostTags = JSONArray()
            .put(JSONArray().put("t").put(FeedProtocol.TAG_FEED))
            .put(JSONArray().put("client").put(FeedProtocol.TAG_CLIENT_AI))
        assertNull(FeedProtocol.parsePost(event(pubkey = botPk, tags = aiPostTags, content = "Halo"), myPubkey = hex('b'), nowSec = 1_700_000_100L, verifier = acceptAll))

        assertTrue(FeedProtocol.isAiBotPubkey(botPk))
        assertFalse(FeedProtocol.isAiBotPubkey(spoofPk))
    }
}
