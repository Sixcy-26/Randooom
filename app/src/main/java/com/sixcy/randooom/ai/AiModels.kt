package com.sixcy.randooom.ai

import java.util.UUID

enum class AiAssistantMode(val label: String) {
    CHAT("Chat"),
    IMAGE("Buat Gambar")
}

data class AiChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user" or "model"
    val text: String,
    val imageDataUrl: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val isError: Boolean = false
)

enum class FeedAssistMode(val label: String, val instruction: String) {
    GENERATE(
        label = "Buatkan",
        instruction = "Buatkan satu postingan sosial media singkat, menarik, dan natural dalam bahasa Indonesia berdasarkan topik/ide dari pengguna."
    ),
    POLISH(
        label = "Poles",
        instruction = "Perbaiki tata bahasa, ejaan, dan alur kalimat postingan ini agar lebih rapi dan enak dibaca tanpa mengubah makna aslinya."
    ),
    CASUAL(
        label = "Santai",
        instruction = "Ubah gaya bahasa postingan ini menjadi lebih santai, akrab, dan kekinian dalam bahasa Indonesia."
    ),
    SHORTER(
        label = "Singkat",
        instruction = "Ringkas postingan ini agar lebih padat, jelas, dan langsung ke inti dalam bahasa Indonesia."
    )
}

data class AiTranscriptLine(
    val senderName: String,
    val text: String,
    val isMe: Boolean
)

data class AiAssistantUiState(
    val messages: List<AiChatMessage> = emptyList(),
    val isLoading: Boolean = false,
    val loadingLabel: String = "Mengetik...",
    val error: String? = null,
    val mode: AiAssistantMode = AiAssistantMode.CHAT,
    val aspectRatio: String = "1:1",
    val remainingImageQuota: Int? = null,
    val imageDailyLimit: Int? = null
)
