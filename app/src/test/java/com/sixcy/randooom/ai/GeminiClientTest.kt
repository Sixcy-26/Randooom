package com.sixcy.randooom.ai

import com.sixcy.randooom.feed.FeedProtocol
import com.sixcy.randooom.peer.PeerMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiClientTest {

    @Test
    fun buildChatRequestJson_includesSystemInstructionAndRoles() {
        val history = listOf(
            AiChatMessage(role = "user", text = "Halo AI"),
            AiChatMessage(role = "model", text = "Halo juga!")
        )
        val json = GeminiClient.buildChatRequestJson(
            history = history,
            systemPrompt = "Asisten Randooom",
            temperature = 0.5,
            maxOutputTokens = 200
        )

        assertEquals(
            "Asisten Randooom",
            json.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        )
        val contents = json.getJSONArray("contents")
        assertEquals(2, contents.length())
        assertEquals("user", contents.getJSONObject(0).getString("role"))
        assertEquals("model", contents.getJSONObject(1).getString("role"))
        assertEquals(200, json.getJSONObject("generationConfig").getInt("maxOutputTokens"))
    }

    @Test
    fun extractResponseText_readsCandidateParts() {
        val raw = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      { "text": "Baris pertama" },
                      { "text": "Baris kedua" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val result = GeminiClient.extractResponseText(raw)
        assertEquals("Baris pertama\nBaris kedua", result)
    }

    @Test
    fun extractResponseText_returnsNullWhenBlocked() {
        val raw = """{ "promptFeedback": { "blockReason": "SAFETY" } }"""
        assertNull(GeminiClient.extractResponseText(raw))
        assertTrue(GeminiClient.extractEmptyReason(raw).contains("keamanan"))
    }

    @Test
    fun parseSmartReplies_parsesJsonArrayAndMarkdownFence() {
        val raw = """
            ```json
            ["Oke siap!", "Gas nanti malam", "Makasih infonya"]
            ```
        """.trimIndent()
        val replies = GeminiClient.parseSmartReplies(raw)
        assertEquals(listOf("Oke siap!", "Gas nanti malam", "Makasih infonya"), replies)
    }

    @Test
    fun parseSmartReplies_fallsBackToNumberedLines() {
        val raw = """
            1. Siap, kabari ya
            2. Boleh banget
            3. Nanti aku cek
            4. Ekstra tidak dipakai
        """.trimIndent()
        val replies = GeminiClient.parseSmartReplies(raw)
        assertEquals(listOf("Siap, kabari ya", "Boleh banget", "Nanti aku cek"), replies)
    }

    @Test
    fun cleanFeedCaption_stripsQuotesAndEnforcesMaxLength() {
        val quoted = "\"Selamat pagi teman-teman!\""
        assertEquals("Selamat pagi teman-teman!", GeminiClient.cleanFeedCaption(quoted))

        val tooLong = "a".repeat(FeedProtocol.MAX_TEXT_LENGTH + 40)
        val cleaned = GeminiClient.cleanFeedCaption(tooLong)
        assertTrue(cleaned.length <= FeedProtocol.MAX_TEXT_LENGTH)
        assertTrue(cleaned.endsWith("…"))
    }

    @Test
    fun formatTranscript_filtersSystemAndNonTextAndLimitsCount() {
        val msgs = listOf(
            PeerMessage(type = "group", senderId = "system", senderName = "System", content = "Joined"),
            PeerMessage(type = "image", senderId = "a", senderName = "Ani", content = "data:image/jpeg;base64,abc"),
            PeerMessage(type = "ping", senderId = "a", senderName = "Ani", content = "CUY!!"),
            PeerMessage(type = "reaction", senderId = "a", senderName = "Ani", content = "👍"),
            PeerMessage(type = "group", senderId = "a", senderName = "Ani", content = "Halo semua"),
            PeerMessage(type = "private", senderId = "me", senderName = "Saya", content = "Halo Ani!"),
            PeerMessage(type = "group", senderId = "b", senderName = "Budi", content = "[Pesan terenkripsi tidak dapat didekripsi]")
        )

        val transcript = GeminiClient.formatTranscript(msgs, myUserId = "ME")
        assertEquals(2, transcript.size)
        assertEquals("Ani", transcript[0].senderName)
        assertEquals(false, transcript[0].isMe)
        assertEquals("Saya", transcript[1].senderName)
        assertEquals(true, transcript[1].isMe)
        assertNotNull(GeminiClient.friendlyHttpError(429, ""))
    }
}
