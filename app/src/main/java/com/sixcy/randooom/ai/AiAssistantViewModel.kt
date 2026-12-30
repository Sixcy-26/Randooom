package com.sixcy.randooom.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sixcy.randooom.backend.RandooomBackend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AiAssistantViewModel(
    private val geminiClient: GeminiClient = GeminiClient()
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiAssistantUiState())
    val uiState: StateFlow<AiAssistantUiState> = _uiState.asStateFlow()

    val isConfigured: Boolean
        get() = geminiClient.isConfigured()

    fun setMode(mode: AiAssistantMode) {
        _uiState.update { it.copy(mode = mode, error = null) }
    }

    fun setAspectRatio(aspectRatio: String) {
        if (aspectRatio in ASPECT_RATIOS) {
            _uiState.update { it.copy(aspectRatio = aspectRatio) }
        }
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || _uiState.value.isLoading) return

        val userMsg = AiChatMessage(role = "user", text = text)
        val updatedHistory = _uiState.value.messages + userMsg

        _uiState.update {
            it.copy(
                messages = updatedHistory,
                isLoading = true,
                loadingLabel = "Mengetik...",
                error = null
            )
        }

        viewModelScope.launch {
            val result = geminiClient.chat(updatedHistory.filter { it.imageDataUrl.isNullOrBlank() })
            result.onSuccess { reply ->
                _uiState.update {
                    it.copy(
                        messages = it.messages + AiChatMessage(role = "model", text = reply),
                        isLoading = false,
                        error = null
                    )
                }
            }.onFailure { err ->
                val message = err.message ?: "Gagal mendapatkan jawaban dari AI."
                _uiState.update {
                    it.copy(
                        messages = it.messages + AiChatMessage(
                            role = "model",
                            text = message,
                            isError = true
                        ),
                        isLoading = false,
                        error = message
                    )
                }
            }
        }
    }

    fun generateImage(rawPrompt: String, backend: RandooomBackend?) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || _uiState.value.isLoading) return

        val userMsg = AiChatMessage(role = "user", text = "Buat gambar: $prompt")
        val selectedRatio = _uiState.value.aspectRatio

        if (backend == null) {
            val message = "Layanan pembuat gambar AI belum siap. Coba masuk ulang."
            _uiState.update {
                it.copy(
                    messages = it.messages + userMsg + AiChatMessage(role = "model", text = message, isError = true),
                    error = message
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg,
                isLoading = true,
                loadingLabel = "Membuat gambar...",
                error = null
            )
        }

        viewModelScope.launch {
            val result = runCatching {
                backend.generateAiImage(prompt = prompt, aspectRatio = selectedRatio)
            }
            result.onSuccess { img ->
                _uiState.update {
                    it.copy(
                        messages = it.messages + AiChatMessage(
                            role = "model",
                            text = img.caption.ifBlank { "Gambar berhasil dibuat ($selectedRatio)." },
                            imageDataUrl = img.dataUrl
                        ),
                        isLoading = false,
                        error = null,
                        remainingImageQuota = img.remainingQuota ?: it.remainingImageQuota,
                        imageDailyLimit = img.dailyLimit ?: it.imageDailyLimit
                    )
                }
            }.onFailure { err ->
                val message = err.message ?: "Gagal membuat gambar AI. Coba lagi nanti."
                _uiState.update {
                    it.copy(
                        messages = it.messages + AiChatMessage(
                            role = "model",
                            text = message,
                            isError = true
                        ),
                        isLoading = false,
                        error = message
                    )
                }
            }
        }
    }

    fun clearConversation() {
        _uiState.update {
            AiAssistantUiState(
                mode = it.mode,
                aspectRatio = it.aspectRatio,
                remainingImageQuota = it.remainingImageQuota,
                imageDailyLimit = it.imageDailyLimit
            )
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    companion object {
        val ASPECT_RATIOS = listOf("1:1", "4:3", "3:4", "16:9", "9:16")

        val STARTER_PROMPTS = listOf(
            "Buatkan caption feed yang santai dan lucu",
            "Bantu bikin kalimat pembuka chat kenalan",
            "Kasih 5 ide topik obrolan seru di grup",
            "Jelaskan fitur Nostr dengan bahasa sederhana"
        )

        val IMAGE_STARTER_PROMPTS = listOf(
            "Kucing oranye pakai kacamata hitam di pantai saat sunset, gaya ilustrasi digital",
            "Kota Jakarta futuristik dengan lampu neon biru dan ungu saat hujan malam",
            "Cangkir kopi latte art di meja kayu dekat jendela pagi hari, foto realistis",
            "Ikon logo minimalis bergaya cyberpunk untuk grup game"
        )
    }
}
