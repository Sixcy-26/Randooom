package com.sixcy.randooom.ai

import com.sixcy.randooom.BuildConfig
import com.sixcy.randooom.feed.FeedProtocol
import com.sixcy.randooom.peer.PeerMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class GeminiClient(
    private val apiKey: String = BuildConfig.GEMINI_API_KEY,
    val model: String = BuildConfig.GEMINI_MODEL.ifBlank { DEFAULT_MODEL },
    private val httpClient: OkHttpClient = defaultClient
) {
    fun isConfigured(): Boolean = apiKey.trim().isNotBlank()

    suspend fun chat(
        history: List<AiChatMessage>,
        systemPrompt: String = DEFAULT_SYSTEM_PROMPT
    ): Result<String> {
        val cleanHistory = history.filter { !it.isError && it.text.isNotBlank() }
        if (cleanHistory.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pesan tidak boleh kosong."))
        }
        val payload = buildChatRequestJson(
            history = cleanHistory,
            systemPrompt = systemPrompt,
            temperature = 0.7,
            maxOutputTokens = 1024
        )
        return executeGenerateContent(payload)
    }

    suspend fun summarizeMessages(
        chatTitle: String,
        messages: List<PeerMessage>,
        myUserId: String
    ): Result<String> {
        val transcript = formatTranscript(messages, myUserId)
        if (transcript.isEmpty()) {
            return Result.failure(IllegalStateException("Belum ada pesan teks yang bisa diringkas."))
        }
        val transcriptText = transcript.joinToString("\n") { "${it.senderName}: ${it.text}" }
        val prompt = buildString {
            appendLine("Ringkas percakapan \"$chatTitle\" berikut dalam bahasa Indonesia.")
            appendLine("Aturan:")
            appendLine("- Buat 3 sampai 5 poin singkat yang padat dan jelas (gunakan bullet '•').")
            appendLine("- Fokus pada topik utama, keputusan penting, atau pertanyaan yang belum terjawab.")
            appendLine("- Jangan mengarang informasi yang tidak ada di percakapan.")
            appendLine()
            appendLine("Percakapan:")
            append(transcriptText)
        }
        val payload = buildChatRequestJson(
            history = listOf(AiChatMessage(role = "user", text = prompt)),
            systemPrompt = "Kamu adalah asisten perangkum chat yang ringkas, akurat, dan objektif dalam bahasa Indonesia.",
            temperature = 0.3,
            maxOutputTokens = 512
        )
        return executeGenerateContent(payload)
    }

    suspend fun suggestReplies(
        chatTitle: String,
        messages: List<PeerMessage>,
        myUserId: String
    ): Result<List<String>> {
        val transcript = formatTranscript(messages, myUserId, maxLines = 16)
        if (transcript.isEmpty()) {
            return Result.failure(IllegalStateException("Belum ada pesan untuk membuat saran balasan."))
        }
        val transcriptText = transcript.joinToString("\n") { line ->
            val label = if (line.isMe) "Saya" else line.senderName
            "$label: ${line.text}"
        }
        val prompt = buildString {
            appendLine("Berdasarkan percakapan \"$chatTitle\" berikut, buatkan tepat 3 saran balasan singkat yang natural untuk \"Saya\" kirim berikutnya.")
            appendLine("Aturan:")
            appendLine("- Gunakan bahasa Indonesia santai & natural sesuai konteks obrolan.")
            appendLine("- Setiap balasan maksimal 12 kata.")
            appendLine("- Balas HANYA dalam format JSON array string, contoh: [\"Oke siap!\", \"Boleh banget, jam berapa?\", \"Makasih infonya ya\"]")
            appendLine()
            appendLine("Percakapan:")
            append(transcriptText)
        }
        val payload = buildChatRequestJson(
            history = listOf(AiChatMessage(role = "user", text = prompt)),
            systemPrompt = "Kamu membantu pengguna membalas chat dengan singkat dan natural. Keluarkan hanya JSON array berisi 3 string.",
            temperature = 0.8,
            maxOutputTokens = 256
        )
        return executeGenerateContent(payload).mapCatching { raw ->
            val parsed = parseSmartReplies(raw)
            if (parsed.isEmpty()) throw IOException("AI tidak menghasilkan saran balasan yang valid.")
            parsed
        }
    }

    suspend fun assistFeedPost(
        draft: String,
        mode: FeedAssistMode
    ): Result<String> {
        val trimmed = draft.trim()
        if (trimmed.isEmpty() && mode != FeedAssistMode.GENERATE) {
            return Result.failure(IllegalArgumentException("Tulis draf postingan terlebih dahulu."))
        }
        val userInput = if (trimmed.isEmpty()) {
            "Berikan satu postingan santai yang seru dan cocok untuk dibagikan di komunitas Randooom hari ini."
        } else {
            "Teks/ide pengguna:\n$trimmed"
        }
        val prompt = buildString {
            appendLine(mode.instruction)
            appendLine("Aturan:")
            appendLine("- Maksimal ${FeedProtocol.MAX_TEXT_LENGTH} karakter.")
            appendLine("- Balas HANYA teks postingan siap kirim, tanpa tanda kutip pembuka/penutup dan tanpa penjelasan tambahan.")
            appendLine()
            append(userInput)
        }
        val payload = buildChatRequestJson(
            history = listOf(AiChatMessage(role = "user", text = prompt)),
            systemPrompt = "Kamu adalah asisten penulis konten media sosial dalam bahasa Indonesia yang kreatif dan ringkas.",
            temperature = if (mode == FeedAssistMode.POLISH || mode == FeedAssistMode.SHORTER) 0.4 else 0.85,
            maxOutputTokens = 300
        )
        return executeGenerateContent(payload).map { cleanFeedCaption(it) }
    }

    suspend fun answerChatMention(
        chatTitle: String,
        recentMessages: List<PeerMessage>,
        myUserId: String,
        myUserName: String = "",
        question: String
    ): Result<String> {
        val cleanQuestion = question.replace(Regex("(?i)@randooomai\\b"), "").replace(Regex("\\s+"), " ").trim()
            .ifBlank { question.trim() }
        if (cleanQuestion.isBlank()) {
            return Result.failure(IllegalArgumentException("Tulis pertanyaan setelah @randooomAI."))
        }
        val transcript = formatTranscript(recentMessages, myUserId, maxLines = 15)
        val prompt = buildString {
            if (transcript.isNotEmpty()) {
                appendLine("Konteks singkat percakapan \"$chatTitle\" sebelumnya:")
                transcript.forEach { line ->
                    val label = if (line.isMe) "Saya" else line.senderName
                    appendLine("$label: ${line.text}")
                }
                appendLine()
            }
            appendLine("Pertanyaan terbaru dari pengguna yang memanggil @randooomAI:")
            append(cleanQuestion)
        }
        val payload = buildChatRequestJson(
            history = listOf(AiChatMessage(role = "user", text = prompt)),
            systemPrompt = "Kamu adalah @randooomAI, asisten AI ramah di dalam aplikasi chat Randooom 2.0. " +
                "Jawab dalam bahasa Indonesia yang santai, jelas, dan ringkas (ideal 1-3 kalimat agar enak dibaca di dalam ruang chat). " +
                "Orang yang sedang bertanya adalah pengguna aktif bernama '$myUserName'. " +
                "Jika menyapa penanya, gunakan nama pengguna aktif tersebut, bukan nama lawan chat '$chatTitle'. " +
                "Jangan mengarang nama atau mengambil nama dari pesan lama; jika nama pengguna aktif kosong, gunakan sapaan 'kamu'.",
            temperature = 0.7,
            maxOutputTokens = 384
        )
        return executeGenerateContent(payload)
    }

    private suspend fun executeGenerateContent(payload: JSONObject): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            return@withContext Result.failure(IllegalStateException(NOT_CONFIGURED_MESSAGE))
        }
        val cleanModel = model.trim().ifBlank { DEFAULT_MODEL }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=${apiKey.trim()}"
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        try {
            httpClient.newCall(req).execute().use { resp ->
                val bodyText = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IOException(friendlyHttpError(resp.code, bodyText)))
                }
                val text = extractResponseText(bodyText)
                if (text.isNullOrBlank()) {
                    return@withContext Result.failure(IOException(extractEmptyReason(bodyText)))
                }
                Result.success(text.trim())
            }
        } catch (e: IOException) {
            Result.failure(IOException("Gagal terhubung ke Gemini. Periksa koneksi internet kamu.", e))
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Terjadi kesalahan saat memproses respons AI: ${e.message ?: "error"}", e))
        }
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-3.1-flash-lite"
        const val NOT_CONFIGURED_MESSAGE =
            "API key Gemini belum diatur. Tambahkan GEMINI_API_KEY di local.properties lalu rebuild aplikasi."
        const val DEFAULT_SYSTEM_PROMPT =
            "Kamu adalah Randooom AI, asisten cerdas di dalam aplikasi chat Randooom 2.0. " +
                "Jawab selalu dalam bahasa Indonesia yang ramah, ringkas, jelas, dan membantu kecuali pengguna meminta bahasa lain."

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build()
        }

        private val TEXT_MESSAGE_TYPES = setOf("text", "group", "private", "chat")

        internal fun formatTranscript(
            messages: List<PeerMessage>,
            myUserId: String,
            maxLines: Int = 30
        ): List<AiTranscriptLine> {
            val myId = myUserId.trim().lowercase()
            return messages
                .asSequence()
                .filter { msg ->
                    val type = msg.type.trim().lowercase()
                    val content = msg.content.trim()
                    type in TEXT_MESSAGE_TYPES &&
                        msg.senderId != "system" &&
                        content.isNotEmpty() &&
                        !content.startsWith("[Pesan terenkripsi") &&
                        !content.startsWith("data:image/") &&
                        !content.startsWith("data:video/")
                }
                .toList()
                .takeLast(maxLines)
                .map { msg ->
                    val isMe = myId.isNotEmpty() && msg.senderId.trim().lowercase() == myId
                    val sender = if (isMe) "Saya" else msg.senderName.ifBlank { msg.senderId.take(8) }
                    AiTranscriptLine(
                        senderName = sender,
                        text = msg.content.replace("\n", " ").trim().take(280),
                        isMe = isMe
                    )
                }
        }

        internal fun buildChatRequestJson(
            history: List<AiChatMessage>,
            systemPrompt: String? = null,
            temperature: Double = 0.7,
            maxOutputTokens: Int = 1024
        ): JSONObject {
            val contents = JSONArray()
            history.forEach { msg ->
                val apiRole = if (msg.role == "model") "model" else "user"
                val parts = JSONArray().put(JSONObject().put("text", msg.text))
                contents.put(
                    JSONObject()
                        .put("role", apiRole)
                        .put("parts", parts)
                )
            }
            return JSONObject().apply {
                if (!systemPrompt.isNullOrBlank()) {
                    put(
                        "systemInstruction",
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                    )
                }
                put("contents", contents)
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", temperature)
                        .put("maxOutputTokens", maxOutputTokens)
                )
            }
        }

        internal fun extractResponseText(responseJson: String): String? {
            return runCatching {
                val root = JSONObject(responseJson)
                val candidates = root.optJSONArray("candidates") ?: return null
                if (candidates.length() == 0) return null
                val parts = candidates.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts") ?: return null
                val sb = StringBuilder()
                for (i in 0 until parts.length()) {
                    val partText = parts.optJSONObject(i)?.optString("text").orEmpty()
                    if (partText.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append("\n")
                        sb.append(partText)
                    }
                }
                sb.toString().trim().takeIf { it.isNotEmpty() }
            }.getOrNull()
        }

        internal fun extractEmptyReason(responseJson: String): String {
            val reason = runCatching {
                val root = JSONObject(responseJson)
                root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                    .ifBlank {
                        root.optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optString("finishReason")
                            .orEmpty()
                    }
            }.getOrNull().orEmpty()
            return if (reason.equals("SAFETY", ignoreCase = true)) {
                "Respons diblokir oleh filter keamanan AI. Coba ubah kalimat pertanyaanmu."
            } else {
                "AI tidak memberikan balasan. Coba lagi sebentar."
            }
        }

        internal fun parseSmartReplies(rawText: String): List<String> {
            val cleaned = rawText
                .trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            // Try strict JSON array first
            val startIdx = cleaned.indexOf('[')
            val endIdx = cleaned.lastIndexOf(']')
            if (startIdx >= 0 && endIdx > startIdx) {
                val parsedJson = runCatching {
                    val arr = JSONArray(cleaned.substring(startIdx, endIdx + 1))
                    buildList {
                        for (i in 0 until arr.length()) {
                            val item = arr.optString(i).trim()
                            if (item.isNotEmpty()) add(item.take(80))
                        }
                    }
                }.getOrNull()
                if (!parsedJson.isNullOrEmpty()) return parsedJson.take(3)
            }

            // Fallback: bulleted or numbered lines
            return cleaned.lines()
                .map { line ->
                    line.trim()
                        .replace(Regex("^([-*•]|\\d+[.)])\\s*"), "")
                        .trim('"')
                        .trim()
                }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(3)
        }

        internal fun cleanFeedCaption(rawText: String): String {
            var text = rawText.trim()
            if (text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
                text = text.substring(1, text.length - 1).trim()
            }
            return if (text.length > FeedProtocol.MAX_TEXT_LENGTH) {
                text.take(FeedProtocol.MAX_TEXT_LENGTH - 1).trimEnd() + "…"
            } else {
                text
            }
        }

        internal fun friendlyHttpError(code: Int, body: String): String {
            val apiMessage = runCatching {
                JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
            }.getOrNull().orEmpty()
            return when (code) {
                400 -> if (apiMessage.contains("API key", ignoreCase = true)) {
                    "API key Gemini tidak valid. Periksa nilai GEMINI_API_KEY di local.properties."
                } else {
                    "Permintaan ke AI tidak valid${if (apiMessage.isNotBlank()) ": $apiMessage" else "."}"
                }
                401, 403 -> "Akses Gemini ditolak. Periksa API key dan izin Gemini API."
                404 -> "Model Gemini tidak ditemukan. Periksa nilai GEMINI_MODEL di local.properties."
                429 -> "Batas pemakaian Gemini tercapai. Tunggu sebentar lalu coba lagi."
                in 500..599 -> "Server Gemini sedang sibuk ($code). Coba lagi beberapa saat."
                else -> "Permintaan AI gagal (HTTP $code)."
            }
        }
    }
}
