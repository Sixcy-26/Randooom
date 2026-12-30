package com.sixcy.randooom.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RandooomProtocolTest {

    @Test
    fun appTag_isRandooom2Namespace() {
        assertEquals("randooom2", RandooomProtocol.APP_TAG)
        assertEquals("randooom2-global", RandooomProtocol.TAG_GLOBAL)
        assertEquals("r2:presence", RandooomProtocol.D_PRESENCE)
    }

    @Test
    fun tags_doNotUseLegacyRandooomV4() {
        val all = listOf(
            RandooomProtocol.APP_TAG,
            RandooomProtocol.TAG_GLOBAL,
            RandooomProtocol.TAG_DM,
            RandooomProtocol.TAG_GROUP,
            RandooomProtocol.TAG_GROUP_KEY,
            RandooomProtocol.TAG_PRESENCE,
            RandooomProtocol.TAG_TYPING,
            RandooomProtocol.TAG_REACTION,
            RandooomProtocol.TAG_DELETE,
            RandooomProtocol.TAG_PROFILE,
            RandooomProtocol.TAG_FRIEND,
            RandooomProtocol.TAG_MEDIA,
            RandooomProtocol.TAG_CALL,
            RandooomProtocol.D_PRESENCE
        )
        all.forEach { tag ->
            assertFalse("tag should not contain legacy v4: $tag", tag.contains("randooom-v4"))
            assertTrue("tag should be namespaced: $tag", tag.contains("randooom2") || tag.startsWith("r2:"))
        }
    }
}
