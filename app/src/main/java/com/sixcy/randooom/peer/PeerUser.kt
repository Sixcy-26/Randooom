package com.sixcy.randooom.peer

data class PeerUser(
    val id: String, // Unique username used as Peer ID / PubKey hex
    val username: String,
    val fullName: String,
    val statusMessage: String = "Available (Ready for P2P)",
    val isOnline: Boolean = true,
    val presenceState: String = "online_foreground", // "online_foreground", "online_background", "offline"
    val lastHeartbeatTimestamp: Long = System.currentTimeMillis(),
    val isFriend: Boolean = false,
    val photoBase64: String? = null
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
}
