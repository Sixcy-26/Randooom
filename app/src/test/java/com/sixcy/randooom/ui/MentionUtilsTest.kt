package com.sixcy.randooom.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MentionUtilsTest {

    private val alice = MentionCandidate(
        pubkey = "a".repeat(64),
        displayName = "Aly Beyy",
        username = "aly"
    )
    private val bob = MentionCandidate(
        pubkey = "b".repeat(64),
        displayName = "Budi",
        username = ""
    )

    @Test
    fun containsAiChatMention_matchesCaseInsensitiveAndWordBoundaries() {
        assertTrue(containsAiChatMention("@randooomAI halo"))
        assertTrue(containsAiChatMention("tanya @randooomai dong"))
        assertTrue(containsAiChatMention("tes @RANDOOOMAI"))
        assertFalse(containsAiChatMention("email@randooomai.com"))
        assertFalse(containsAiChatMention("@randooomAIbot"))
        assertFalse(containsAiChatMention("halo @aly"))
    }

    @Test
    fun filterMentionSuggestions_includesAiFirstAndMatchesNames() {
        val all = filterMentionSuggestions("", listOf(alice, bob), includeAi = true)
        assertEquals(AI_CHAT_SENDER_ID, all.first().pubkey)
        assertEquals(3, all.size)

        val aiOnly = filterMentionSuggestions("rand", listOf(alice, bob), includeAi = true)
        assertEquals(listOf(AI_CHAT_SENDER_ID), aiOnly.map { it.pubkey })

        val alyMatch = filterMentionSuggestions("aly_b", listOf(alice, bob), includeAi = true)
        assertEquals(listOf(alice.pubkey), alyMatch.map { it.pubkey })
    }

    @Test
    fun applyMentionCompletion_completesAiAndFriendTokens() {
        assertEquals("halo @randooomAI ", applyMentionCompletion("halo @ra", AI_MENTION_CANDIDATE))
        assertEquals("hai @aly ", applyMentionCompletion("hai @al", alice))
        assertEquals("hai @Budi ", applyMentionCompletion("hai @bu", bob))
    }

    @Test
    fun extractMentionPubkeys_supportsUsernameAndCompactName() {
        val hits = extractMentionPubkeys("halo @aly dan @budi serta @randooomAI", listOf(alice, bob))
        assertEquals(listOf(alice.pubkey, bob.pubkey), hits)
    }
}
