package com.sixcy.randooom.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class FeedStoreTest {

    @Test
    fun `cache per uid terisolasi saat ganti akun`() {
        val root = createTempDirectory().toFile()
        try {
            val store = FeedStore { root }
            val postA = FeedPost(id = "a".repeat(64), pubkey = "b".repeat(64), content = "Halo A", createdAt = 100, isMine = true)
            val postB = FeedPost(id = "c".repeat(64), pubkey = "d".repeat(64), content = "Halo B", createdAt = 200, isMine = true)

            store.saveCachedPosts("uid-a", listOf(postA))
            store.saveCachedPosts("uid-b", listOf(postB))

            val loadedA = store.loadCachedPosts("uid-a")
            val loadedB = store.loadCachedPosts("uid-b")

            assertEquals(1, loadedA.size)
            assertEquals("Halo A", loadedA.first().content)
            assertEquals(1, loadedB.size)
            assertEquals("Halo B", loadedB.first().content)
            assertTrue(loadedA.none { it.content == "Halo B" })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `blocked pubkeys dan deleted ids terisolasi per uid`() {
        val root = createTempDirectory().toFile()
        try {
            val store = FeedStore { root }
            store.saveBlockedPubkeys("uid-a", setOf("b".repeat(64)))
            store.saveDeletedIds("uid-a", setOf("a".repeat(64)))

            assertEquals(setOf("b".repeat(64)), store.loadBlockedPubkeys("uid-a"))
            assertEquals(setOf("a".repeat(64)), store.loadDeletedIds("uid-a"))
            assertTrue(store.loadBlockedPubkeys("uid-b").isEmpty())
            assertTrue(store.loadDeletedIds("uid-b").isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `uid kosong tidak memakai bucket anon`() {
        assertFalse(FeedViewModel.shouldUseFeedStore(""))
        assertFalse(FeedViewModel.shouldUseFeedStore("   "))
        assertTrue(FeedViewModel.shouldUseFeedStore("uid-a"))
    }
}
