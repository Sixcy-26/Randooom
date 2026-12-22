package com.sixcy.randooom.nostr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class NostrDeletionRelayResult(
    val relay: String,
    val accepted: Boolean,
    val category: String,
    val detail: String = ""
)

data class NostrDeletionResult(
    val sentEvents: Int,
    val successRelays: Int,
    val failedRelays: Int,
    val timeoutRelays: Int,
    val relayResults: List<NostrDeletionRelayResult>,
    val message: String
)

object NostrEventDeletion {
    private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")
    private const val MAX_TAGS_PER_EVENT = 50

    fun normalizeEventId(raw: String): String? {
        val clean = raw.trim().lowercase()
        return clean.takeIf { HEX_64_REGEX.matches(it) }
    }

    fun normalizeAddressableCoord(raw: String, activePubkeyHex: String): String? {
        val clean = raw.trim()
        val parts = clean.split(":", limit = 3)
        if (parts.size != 3) return null
        val kind = parts[0].trim().toIntOrNull() ?: return null
        if (kind == 5) return null
        val pubkey = parts[1].trim().lowercase()
        val dTag = parts[2]
        if (!HEX_64_REGEX.matches(pubkey)) return null
        if (pubkey != activePubkeyHex.trim().lowercase()) return null
        if (dTag.isBlank()) return null
        return "$kind:$pubkey:$dTag"
    }

    fun isDeletionEventKind(kind: Int?): Boolean = kind == 5

    suspend fun requestDeletion(
        client: NostrNativeClient,
        signer: NostrSignerManager,
        eventIds: List<String> = emptyList(),
        addressableCoords: List<String> = emptyList(),
        kinds: List<Int> = emptyList(),
        reason: String = "",
        timeoutMs: Long = 8000L
    ): NostrDeletionResult = withContext(Dispatchers.IO) {
        val myPubkey = runCatching { signer.pubKeyHex().trim().lowercase() }.getOrDefault("")
        if (!HEX_64_REGEX.matches(myPubkey)) {
            return@withContext NostrDeletionResult(
                sentEvents = 0,
                successRelays = 0,
                failedRelays = 0,
                timeoutRelays = 0,
                relayResults = emptyList(),
                message = "Kunci akun tidak valid. Coba masuk ulang."
            )
        }

        val validEventIds = eventIds.mapNotNull { normalizeEventId(it) }.distinct()
        val validCoords = addressableCoords.mapNotNull { normalizeAddressableCoord(it, myPubkey) }.distinct()
        val validKinds = kinds.filter { it != 5 }.distinct().sorted()

        val targets = validEventIds.map { "e" to it } + validCoords.map { "a" to it }
        if (targets.isEmpty() && validKinds.isEmpty()) {
            return@withContext NostrDeletionResult(
                sentEvents = 0,
                successRelays = 0,
                failedRelays = 0,
                timeoutRelays = 0,
                relayResults = emptyList(),
                message = "Tidak ada data yang bisa diminta untuk dihapus."
            )
        }

        val batches = mutableListOf<Pair<List<String>, List<String>>>()
        if (targets.isEmpty()) {
            batches.add(emptyList<String>() to emptyList())
        } else {
            targets.chunked(MAX_TAGS_PER_EVENT).forEach { chunk ->
                val e = chunk.filter { it.first == "e" }.map { it.second }
                val a = chunk.filter { it.first == "a" }.map { it.second }
                batches.add(e to a)
            }
        }

        val allRelayResults = mutableListOf<NostrDeletionRelayResult>()
        var sentEvents = 0
        val reasonSafe = reason.take(280)

        for ((index, pair) in batches.withIndex()) {
            val eIds = pair.first
            val aCoords = pair.second
            val kindsForEvent = if (index == 0) validKinds else emptyList()
            if (eIds.isEmpty() && aCoords.isEmpty() && kindsForEvent.isEmpty()) continue

            val event = runCatching {
                signer.signDeletionEventFull(
                    eventIds = eIds,
                    addressableCoords = aCoords,
                    kinds = kindsForEvent,
                    reason = reasonSafe,
                    createdAtSec = System.currentTimeMillis() / 1000L
                )
            }.getOrElse {
                allRelayResults.add(
                    NostrDeletionRelayResult(
                        relay = "lokal",
                        accepted = false,
                        category = "gagal_menandatangani",
                        detail = "Gagal menyiapkan permintaan penghapusan."
                    )
                )
                continue
            }

            sentEvents += 1
            val perRelay = publishAndCollect(client, event, timeoutMs)
            allRelayResults.addAll(perRelay)
        }

        summarize(sentEvents, allRelayResults)
    }

    private suspend fun publishAndCollect(
        client: NostrNativeClient,
        event: JSONObject,
        timeoutMs: Long
    ): List<NostrDeletionRelayResult> {
        val raw = runCatching { client.publishAndAwaitOk(event, timeoutMs) }.getOrElse {
            return client.relayUrls().map {
                NostrDeletionRelayResult(it, false, "gagal_kirim", "Gagal mengirim permintaan ke server.")
            }
        }
        if (raw.isEmpty()) {
            return listOf(
                NostrDeletionRelayResult("server", false, "tidak_ada_server", "Tidak ada server yang tersedia.")
            )
        }
        return raw.map { (relay, result) ->
            NostrDeletionRelayResult(
                relay = relay,
                accepted = result.accepted,
                category = categorize(result),
                detail = sanitizeDetail(result.message)
            )
        }
    }

    private fun categorize(result: RelayOkResult): String {
        if (result.accepted) return "berhasil"
        if (result.timeout) return "timeout"
        val msg = result.message.lowercase()
        return when {
            result.sendFailed && msg.contains("belum terhubung") -> "belum_terhubung"
            result.sendFailed -> "gagal_kirim"
            msg.contains("auth-required") || msg.contains("auth required") || msg.contains("restricted") -> "butuh_autentikasi"
            msg.contains("rate-limited") || msg.contains("rate limit") || msg.contains("too much") -> "terlalu_sering"
            msg.contains("blocked") || msg.contains("denied") || msg.contains("not allowed") -> "ditolak_server"
            msg.contains("timeout") -> "timeout"
            else -> "ditolak_server"
        }
    }

    private fun sanitizeDetail(message: String): String {
        val lower = message.lowercase()
        return when {
            lower.isBlank() -> ""
            lower.contains("auth-required") || lower.contains("auth required") -> "Server meminta autentikasi."
            lower.contains("rate-limited") || lower.contains("rate limit") -> "Server meminta coba lagi nanti."
            lower.contains("blocked") || lower.contains("not allowed") || lower.contains("denied") -> "Permintaan ditolak server."
            lower.contains("timeout") -> "Server tidak merespons tepat waktu."
            lower.contains("terputus") || lower.contains("gagal") -> message
            else -> "Server menolak permintaan."
        }
    }

    private fun summarize(sentEvents: Int, results: List<NostrDeletionRelayResult>): NostrDeletionResult {
        val successRelays = results.count { it.accepted }
        val timeoutRelays = results.count { it.category == "timeout" }
        val failedRelays = results.count { !it.accepted && it.category != "timeout" }

        val parts = mutableListOf<String>()
        if (sentEvents > 0) parts.add("Permintaan penghapusan dikirim ($sentEvents permintaan).")
        parts.add("Berhasil: $successRelays server.")
        if (timeoutRelays > 0) parts.add("Tidak merespons: $timeoutRelays server.")
        if (failedRelays > 0) parts.add("Gagal/ditolak: $failedRelays server.")

        val categories = results.filter { !it.accepted }.map { it.category }.distinct()
        val notes = mutableListOf<String>()
        if (categories.contains("butuh_autentikasi")) notes.add("Ada server yang meminta autentikasi.")
        if (categories.contains("terlalu_sering")) notes.add("Ada server yang membatasi permintaan, coba lagi sebentar.")
        if (categories.contains("belum_terhubung") || categories.contains("gagal_kirim")) notes.add("Ada server yang belum terhubung.")
        if (categories.contains("ditolak_server")) notes.add("Ada server yang menolak permintaan.")
        if (notes.isNotEmpty()) parts.add(notes.joinToString(" "))

        return NostrDeletionResult(
            sentEvents = sentEvents,
            successRelays = successRelays,
            failedRelays = failedRelays,
            timeoutRelays = timeoutRelays,
            relayResults = results,
            message = parts.joinToString(" ")
        )
    }
}
