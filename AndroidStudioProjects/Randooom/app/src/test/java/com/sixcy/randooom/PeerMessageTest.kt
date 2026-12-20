package com.sixcy.randooom

import com.sixcy.randooom.peer.ChatGroup
import com.sixcy.randooom.peer.PeerMessage
import com.sixcy.randooom.peer.PeerUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class PeerMessageTest {

    @Test
    fun testGroupMessageToJsonAndParse() {
        val originalMsg = PeerMessage(
            id = "msg_123",
            type = "group",
            senderId = "peer_user_1",
            senderName = "Budi",
            content = "Halo Semuanya!"
        )

        val jsonStr = originalMsg.toJson()
        val parsedMsg = PeerMessage.parseJson(jsonStr)

        assertNotNull(parsedMsg)
        assertEquals("msg_123", parsedMsg?.id)
        assertEquals("group", parsedMsg?.type)
        assertEquals("peer_user_1", parsedMsg?.senderId)
        assertEquals("Budi", parsedMsg?.senderName)
        assertEquals("Halo Semuanya!", parsedMsg?.content)
    }

    @Test
    fun testGroupMessageKeepsGroupIdAfterJsonRoundTrip() {
        val originalMsg = PeerMessage(
            id = "msg_group_1",
            type = "group",
            groupId = "group_abc",
            senderId = "budi_s",
            senderName = "Budi",
            content = "Halo grup!"
        )

        val parsed = PeerMessage.parseJson(originalMsg.toJson())

        assertNotNull(parsed)
        assertEquals("group_abc", parsed?.groupId)
        assertEquals("Halo grup!", parsed?.content)
    }

    @Test
    fun testPrivateMessageToJsonAndParse() {
        val originalMsg = PeerMessage(
            id = "msg_456",
            type = "private",
            senderId = "peer_user_1",
            senderName = "Budi",
            targetId = "peer_user_2",
            content = "Pesan rahasia P2P"
        )

        val jsonStr = originalMsg.toJson()
        val parsedMsg = PeerMessage.parseJson(jsonStr)

        assertNotNull(parsedMsg)
        assertEquals("private", parsedMsg?.type)
        assertEquals("peer_user_2", parsedMsg?.targetId)
        assertEquals("Pesan rahasia P2P", parsedMsg?.content)
    }

    @Test
    fun testPeerUserCreation() {
        val user = PeerUser(id = "siti_12", username = "siti_12", fullName = "Siti Rahma", isOnline = true, isFriend = false)
        val friendUser = user.copy(isFriend = true)

        assertEquals(true, friendUser.isFriend)
        assertEquals("Siti Rahma", friendUser.fullName)
        assertEquals("siti_12", friendUser.username)
    }

    @Test
    fun testChatIdIsDeterministic() {
        val id1 = PeerMessage.chatIdFor("budi_s", "andi_a")
        val id2 = PeerMessage.chatIdFor("ANDI_A", " budi_s ")
        assertEquals("andi_a__budi_s", id1)
        assertEquals(id1, id2)
    }

    @Test
    fun testChatGroupJsonAndMapRoundTrip() {
        val group = ChatGroup(
            id = "group_xyz",
            name = "Tim Randooom",
            memberIds = listOf("budi_s", "siti_12"),
            createdBy = "budi_s",
            createdAt = 1700000000000L
        )

        val fromJson = ChatGroup.fromJson(group.toJson())
        val fromMap = ChatGroup.fromMap(group.toMap())

        assertEquals(group.id, fromJson?.id)
        assertEquals(group.name, fromJson?.name)
        assertEquals(group.memberIds, fromJson?.memberIds)
        assertEquals(group.id, fromMap?.id)
        assertEquals(group.memberIds, fromMap?.memberIds)
        assertEquals(group.createdBy, fromMap?.createdBy)
    }

    @Test
    fun testMapRoundTrip() {
        val originalMsg = PeerMessage(
            id = "msg_map_1",
            type = "private",
            senderId = "budi_s",
            senderName = "Budi",
            targetId = "siti_12",
            content = "Halo online!",
            timestamp = 1700000000000L,
            msgStatus = "delivered",
            isTyping = false
        )

        val map = originalMsg.toMap()
        val parsed = PeerMessage.fromMap(map)

        assertEquals(originalMsg.id, parsed.id)
        assertEquals(originalMsg.type, parsed.type)
        assertEquals(originalMsg.senderId, parsed.senderId)
        assertEquals(originalMsg.senderName, parsed.senderName)
        assertEquals(originalMsg.targetId, parsed.targetId)
        assertEquals(originalMsg.content, parsed.content)
        assertEquals(originalMsg.timestamp, parsed.timestamp)
        assertEquals(originalMsg.msgStatus, parsed.msgStatus)
        assertEquals(originalMsg.isTyping, parsed.isTyping)
    }
}
