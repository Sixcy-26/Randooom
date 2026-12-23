package com.sixcy.randooom.peer

import androidx.compose.ui.graphics.Color

enum class OnlineStatusState(
    val colorHex: String,
    val color: Color,
    val label: String,
    val description: String
) {
    OFFLINE(
        colorHex = "#9E9E9E",
        color = Color(0xFF9E9E9E),
        label = "Offline",
        description = "Offline"
    ),
    ONLINE_BACKGROUND(
        colorHex = "#2196F3",
        color = Color(0xFF2196F3),
        label = "Online di luar aplikasi",
        description = "Online di luar aplikasi"
    ),
    ONLINE_FOREGROUND(
        colorHex = "#4CAF50",
        color = Color(0xFF4CAF50),
        label = "Online di aplikasi",
        description = "Online di aplikasi"
    );

    companion object {
        const val TTL_MS: Long = 150_000L // 2.5 menit (150 detik) TTL / timeout heartbeat

        fun fromString(value: String?): OnlineStatusState {
            return when (value?.lowercase()?.trim()) {
                "online_foreground", "foreground", "active" -> ONLINE_FOREGROUND
                "online_background", "background", "away" -> ONLINE_BACKGROUND
                "offline" -> OFFLINE
                else -> OFFLINE
            }
        }
    }
}

object OnlineStatusHelper {
    /**
     * Memetakan status koneksi, state aplikasi (foreground/background), dan timestamp heartbeat
     * menjadi 3 kondisi enum OnlineStatusState (OFFLINE, ONLINE_BACKGROUND, ONLINE_FOREGROUND).
     */
    fun resolveStatus(
        isRelayConnected: Boolean,
        isAppForeground: Boolean,
        isUserOnlineFlag: Boolean = true,
        presenceState: String? = null,
        lastHeartbeatTimestamp: Long = System.currentTimeMillis(),
        now: Long = System.currentTimeMillis()
    ): OnlineStatusState {
        if (!isRelayConnected || !isUserOnlineFlag) {
            return OnlineStatusState.OFFLINE
        }

        // Cek kedaluwarsa TTL heartbeat
        if (lastHeartbeatTimestamp > 0L && (now - lastHeartbeatTimestamp) > OnlineStatusState.TTL_MS) {
            return OnlineStatusState.OFFLINE
        }

        val rawState = presenceState?.lowercase()?.trim()
        if (rawState == "offline") {
            return OnlineStatusState.OFFLINE
        }

        if (rawState == "online_foreground") {
            return OnlineStatusState.ONLINE_FOREGROUND
        }

        if (rawState == "online_background") {
            return OnlineStatusState.ONLINE_BACKGROUND
        }

        // Fallback berdasarkan isAppForeground pengguna lokal atau default online
        return if (isAppForeground) {
            OnlineStatusState.ONLINE_FOREGROUND
        } else {
            OnlineStatusState.ONLINE_BACKGROUND
        }
    }
}
