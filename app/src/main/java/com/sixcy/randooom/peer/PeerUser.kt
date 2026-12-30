package com.sixcy.randooom.peer

data class PeerUser(
    val id: String, // Unique username used as Peer ID / PubKey hex
    val username: String,
    val fullName: String,
    val statusMessage: String = "Available (Ready for P2P)",
    // User dianggap offline sampai ada presence/heartbeat nyata dari relay.
    val isOnline: Boolean = false,
    val presenceState: String = "offline", // "online_foreground", "online_background", "offline"
    val lastHeartbeatTimestamp: Long = 0L,
    val isFriend: Boolean = false,
    val photoBase64: String? = null,
    val profileCreatedAt: Long = 0L // Nostr kind 0 created_at (seconds)
) {
    val name: String get() = fullName

    /**
     * Memetakan status online user ini menjadi [OnlineStatusState] (OFFLINE, ONLINE_BACKGROUND, ONLINE_FOREGROUND).
     */
    fun resolveOnlineState(
        isRelayConnected: Boolean = true,
        now: Long = System.currentTimeMillis()
    ): OnlineStatusState {
        if (!isRelayConnected || !isOnline || presenceState == "offline") {
            return OnlineStatusState.OFFLINE
        }
        if (lastHeartbeatTimestamp > 0L && (now - lastHeartbeatTimestamp) > OnlineStatusState.TTL_MS) {
            return OnlineStatusState.OFFLINE
        }
        return OnlineStatusState.fromString(presenceState)
    }

    /**
     * Resolves WebRTC presence independently from Nostr presence.
     * WebRTC is considered online only when a real WebRTC session/call connection is active
     * (reported by peer heartbeat) and the heartbeat is still within TTL.
     */

}
