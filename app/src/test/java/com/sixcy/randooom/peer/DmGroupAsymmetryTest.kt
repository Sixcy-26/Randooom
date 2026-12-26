package com.sixcy.randooom.peer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class DmGroupAsymmetryTest {

    private fun fakeDmKey(myPub: String, peerPub: String): ByteArray {
        val sorted = listOf(myPub.trim().lowercase(), peerPub.trim().lowercase()).sorted()
        val info = ("test-dm|" + sorted[0] + "|" + sorted[1]).toByteArray(Charsets.UTF_8)
        return EncryptionHelper.hkdfSha256("shared".toByteArray(Charsets.UTF_8), info, 32, "salt".toByteArray(Charsets.UTF_8))
    }

    @Test
    fun dm_aliceToBob_and_bobToAlice_roundTrip_wireJson_twoAccounts() {
        val alice = "a".repeat(64)
        val bob = "b".repeat(64)

        // Alice -> Bob (wire)
        val a2bCipher = EncryptionHelper.encryptV3Gcm(
            "halo bob",
            fakeDmKey(alice, bob),
            EncryptionHelper.aadForDm(alice, bob)
        )
        val a2bWire = PeerMessage(type = "private", senderId = alice, senderName = "Alice", targetId = bob, content = a2bCipher)
            .toWireJson(encryptFn = { it }) // already encrypted content

        val bobDecryptFn: (String) -> String = { c ->
            EncryptionHelper.decryptV3Gcm(c, fakeDmKey(bob, alice), EncryptionHelper.aadForDm(alice, bob))
        }
        val bobReceived = PeerMessage.parseJson(a2bWire, decryptFn = bobDecryptFn)
        requireNotNull(bobReceived)
        assertEquals("halo bob", bobReceived.content)

        // Bob -> Alice (reverse direction)
        val b2aCipher = EncryptionHelper.encryptV3Gcm(
            "halo alice",
            fakeDmKey(bob, alice),
            EncryptionHelper.aadForDm(bob, alice)
        )
        val b2aWire = PeerMessage(type = "private", senderId = bob, senderName = "Bob", targetId = alice, content = b2aCipher)
            .toWireJson(encryptFn = { it })

        val aliceDecryptFn: (String) -> String = { c ->
            EncryptionHelper.decryptV3Gcm(c, fakeDmKey(alice, bob), EncryptionHelper.aadForDm(bob, alice))
        }
        val aliceReceived = PeerMessage.parseJson(b2aWire, decryptFn = aliceDecryptFn)
        requireNotNull(aliceReceived)
        assertEquals("halo alice", aliceReceived.content)
    }

    @Test
    fun dm_selfEcho_outgoingEvent_canBeDecryptedBySender() {
        val alice = "a".repeat(64)
        val bob = "b".repeat(64)
        val cipher = EncryptionHelper.encryptV3Gcm("pesan sendiri", fakeDmKey(alice, bob), EncryptionHelper.aadForDm(alice, bob))
        val wire = PeerMessage(type = "private", senderId = alice, senderName = "Alice", targetId = bob, content = cipher)
            .toWireJson(encryptFn = { it })
        val dec: (String) -> String = { c -> EncryptionHelper.decryptV3Gcm(c, fakeDmKey(alice, bob), EncryptionHelper.aadForDm(alice, bob)) }
        val parsed = PeerMessage.parseJson(wire, decryptFn = dec)
        requireNotNull(parsed)
        assertEquals("pesan sendiri", parsed.content)
    }

    @Test
    fun dm_mixedCaseIds_stillRoundTrip() {
        val alice = "A".repeat(64)
        val bob = "B".repeat(64)
        val cipher = EncryptionHelper.encryptV3Gcm("mixed case", fakeDmKey(alice, bob), EncryptionHelper.aadForDm(alice.lowercase(), bob.lowercase()))
        val wire = JSONObject()
            .put("id", "m1")
            .put("type", "private")
            .put("senderId", alice)
            .put("senderName", "Alice")
            .put("targetId", bob)
            .put("content", cipher)
            .toString()
        val dec: (String) -> String = { c -> EncryptionHelper.decryptV3Gcm(c, fakeDmKey(bob, alice), EncryptionHelper.aadForDm(alice.lowercase(), bob.lowercase())) }
        val parsed = PeerMessage.parseJson(wire, decryptFn = dec)
        requireNotNull(parsed)
        assertEquals("mixed case", parsed.content)
    }

    @Test
    fun group_sharedKey_aliceAndBob_bothDirections_and_missingKeyPreservesCiphertext() {
        val groupId = "group-123"
        val version = 1
        val key = ByteArray(32) { (it + 5).toByte() }
        val alicePub = "a".repeat(64)
        val bobPub = "b".repeat(64)

        fun enc(sender: String, plain: String): String =
            EncryptionHelper.encryptV3Gcm(plain, key, EncryptionHelper.aadForGroup(groupId, version, sender))

        fun dec(cipher: String, sender: String): String =
            EncryptionHelper.decryptV3Gcm(cipher, key, EncryptionHelper.aadForGroup(groupId, version, sender))

        val a2bCipher = enc(alicePub, "pesan grup alice")
        val a2bWire = PeerMessage(type = "group", senderId = alicePub, senderName = "Alice", groupId = groupId, content = a2bCipher)
            .toWireJson(encryptFn = { it })
        val bobGot = PeerMessage.parseJson(a2bWire, decryptFn = { c -> dec(c, alicePub) })
        requireNotNull(bobGot)
        assertEquals("pesan grup alice", bobGot.content)

        val b2aCipher = enc(bobPub, "balasan grup bob")
        val b2aWire = PeerMessage(type = "group", senderId = bobPub, senderName = "Bob", groupId = groupId, content = b2aCipher)
            .toWireJson(encryptFn = { it })
        val aliceGot = PeerMessage.parseJson(b2aWire, decryptFn = { c -> dec(c, bobPub) })
        requireNotNull(aliceGot)
        assertEquals("balasan grup bob", aliceGot.content)

        val wrongFn: (String) -> String = { _ -> throw IllegalStateException("no key") }
        val missing = PeerMessage.parseJson(a2bWire, decryptFn = wrongFn)
        requireNotNull(missing)
        assertEquals(EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER, missing.content)
        val saved = missing.toJson()
        assertEquals(a2bCipher, JSONObject(saved).optString("content"))
    }
}
