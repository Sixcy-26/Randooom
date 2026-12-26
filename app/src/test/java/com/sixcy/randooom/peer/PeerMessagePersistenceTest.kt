package com.sixcy.randooom.peer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerMessagePersistenceTest {

    @Test
    fun dm_roundTrip_localJson_survivesRestart() {
        val msg = PeerMessage(
            type = "private",
            senderId = "alicepubkey000000000000000000000000000000000000000000000000000001",
            senderName = "Alice",
            targetId = "bobpubkey0000000000000000000000000000000000000000000000000000002",
            content = "halo dm rahasia",
            replyToContent = "balasan rahasia"
        )

        val json = msg.toJson() // simulate save to local JSON
        // simulate process restart: parse from stored JSON with no in-memory key/decryptFn
        val loaded = PeerMessage.parseJson(json)

        requireNotNull(loaded)
        assertEquals("halo dm rahasia", loaded.content)
        assertEquals("balasan rahasia", loaded.replyToContent)
        // ensure ciphertext was stored, not plaintext
        val raw = JSONObject(json).optString("content")
        assertTrue(raw.startsWith("enc:v3:gcm:"))
        assertNotEquals("halo dm rahasia", raw)
    }

    @Test
    fun globalChat_roundTrip_localJson_survivesRestart() {
        val msg = PeerMessage(
            type = "group",
            senderId = "alicepubkey000000000000000000000000000000000000000000000000000001",
            senderName = "Alice",
            groupId = null,
            content = "pesan global"
        )

        val json = msg.toJson()
        val loaded = PeerMessage.parseJson(json)

        requireNotNull(loaded)
        assertEquals("pesan global", loaded.content)
    }

    @Test
    fun oldLocalDmJson_encryptedWithDefaultSecret_canStillBeRead() {
        // Simulate old buggy save: DM content encrypted with DEFAULT_SECRET instead of per-peer secret.
        val sender = "alicepubkey000000000000000000000000000000000000000000000000000001"
        val target = "bobpubkey0000000000000000000000000000000000000000000000000000002"
        val oldCipher = EncryptionHelper.encrypt("pesan lama dm", EncryptionHelper.DEFAULT_SECRET)
        val oldJson = JSONObject()
            .put("id", "m1")
            .put("type", "private")
            .put("senderId", sender)
            .put("senderName", "Alice")
            .put("targetId", target)
            .put("content", oldCipher)
            .put("timestamp", 1234L)
            .toString()

        val loaded = PeerMessage.parseJson(oldJson)
        requireNotNull(loaded)
        assertEquals("pesan lama dm", loaded.content)
    }

    @Test
    fun wireDmWithDecryptFn_roundTrip_and_localReloadWithoutKey_keepsOriginalCiphertextSafe() {
        // Simulate wire payload decrypted during active session with decryptFn (v3-like path).
        val sender = "alicepubkey000000000000000000000000000000000000000000000000000001"
        val target = "bobpubkey0000000000000000000000000000000000000000000000000000002"
        val wirePlain = "dm aktif"
        val wireCipher = EncryptionHelper.encryptV3Gcm(
            wirePlain,
            EncryptionHelper.deriveKey32("dm-shared-secret", "randooom-v3-compat"),
            "aad".toByteArray(Charsets.UTF_8)
        )
        val wireJson = JSONObject()
            .put("id", "m2")
            .put("type", "private")
            .put("senderId", sender)
            .put("senderName", "Alice")
            .put("targetId", target)
            .put("content", wireCipher)
            .put("timestamp", 1234L)
            .toString()

        val decryptFn: (String) -> String = { c ->
            EncryptionHelper.decryptV3Gcm(
                c,
                EncryptionHelper.deriveKey32("dm-shared-secret", "randooom-v3-compat"),
                "aad".toByteArray(Charsets.UTF_8)
            )
        }

        val loadedWithKey = PeerMessage.parseJson(wireJson, decryptFn = decryptFn)
        requireNotNull(loadedWithKey)
        assertEquals("dm aktif", loadedWithKey.content)

        // Cold start before key ready: decryptFn unavailable, wrong local secret -> placeholder in UI,
        // but original ciphertext must be preserved if serialized again.
        val loadedNoKey = PeerMessage.parseJson(wireJson, decryptFn = null)
        requireNotNull(loadedNoKey)
        assertEquals(EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER, loadedNoKey.content)

        val savedAgain = loadedNoKey.toJson()
        val savedContent = JSONObject(savedAgain).optString("content")
        assertEquals(wireCipher, savedContent) // original ciphertext preserved (not placeholder encrypted)
    }

    @Test
    fun rawEncryptedContent_isPersistedToLocalJson_andRestored_whenDecryptFails() {
        val sender = "alicepubkey000000000000000000000000000000000000000000000000000001"
        val target = "bobpubkey0000000000000000000000000000000000000000000000000000002"
        val unknownSecret = "secret-tidak-dapat-dedukasi"
        val rawCipher = EncryptionHelper.encrypt("pesan butuh kunci", unknownSecret)
        val msg = PeerMessage(
            type = "private",
            senderId = sender,
            senderName = "Alice",
            targetId = target,
            content = EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER,
            rawEncryptedContent = rawCipher
        )
        val json = msg.toJson()
        val obj = JSONObject(json)
        // content must carry the original ciphertext, never the placeholder
        assertEquals(rawCipher, obj.getString("content"))
        assertEquals(rawCipher, obj.getString("rawEncryptedContent"))
        val loaded = PeerMessage.parseJson(json)
        requireNotNull(loaded)
        assertEquals(EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER, loaded.content)
        assertEquals(rawCipher, loaded.rawEncryptedContent)
    }

    @Test
    fun legacyJsonWithPlaceholderContent_andRawEncryptedKey_readsOriginalCiphertext() {
        val sender = "alicepubkey000000000000000000000000000000000000000000000000000001"
        val target = "bobpubkey0000000000000000000000000000000000000000000000000000002"
        val unknownSecret = "secret-tidak-dapat-dedukasi"
        val rawCipher = EncryptionHelper.encrypt("pesan lama butuh kunci", unknownSecret)
        val obj = JSONObject()
            .put("id", "m9")
            .put("type", "private")
            .put("senderId", sender)
            .put("senderName", "Alice")
            .put("targetId", target)
            .put("content", EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER)
            .put("rawEncryptedContent", rawCipher)
            .put("timestamp", 1234L)
        val loaded = PeerMessage.parseJson(obj.toString())
        requireNotNull(loaded)
        assertEquals(EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER, loaded.content)
        assertEquals(rawCipher, loaded.rawEncryptedContent)
    }
}
