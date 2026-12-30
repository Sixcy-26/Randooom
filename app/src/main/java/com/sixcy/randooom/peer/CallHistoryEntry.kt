package com.sixcy.randooom.peer

data class CallHistoryEntry(
    val callId: String = "",
    val peerId: String = "",
    val peerName: String = "",
    val isVideo: Boolean = false,
    val direction: String = "incoming", // incoming | outgoing
    val status: String = "missed", // completed | missed | rejected | cancelled | failed
    val timestamp: Long = 0L,
    val durationSec: Long = 0L
)
