package com.sixcy.randooom.peer

data class PeerUser(
    val id: String, // Unique username used as Peer ID
    val username: String,
    val fullName: String,
    val statusMessage: String = "Available (Ready for P2P)",
    val isOnline: Boolean = true,
    val isFriend: Boolean = false,
    val photoBase64: String? = null
) {
    val name: String get() = fullName
}
