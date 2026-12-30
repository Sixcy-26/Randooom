package com.sixcy.randooom.peer

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import com.sixcy.randooom.nostr.NostrNativeClient
import com.sixcy.randooom.nostr.NostrSignerManager
import com.sixcy.randooom.backend.BackendConfig
import com.sixcy.randooom.backend.BackendMisconfiguredException
import com.sixcy.randooom.backend.RandooomBackend
import com.sixcy.randooom.backend.PresenceSocketClient
import com.sixcy.randooom.backend.RandomRoomSocketClient
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Nostr-based identity + directory + chat.
 * - Identity is a local Nostr keypair (pubkey hex).
 * - Profile/presence/friends/groups are exchanged via signed Nostr app messages.
 * - Chat/signaling uses Nostr relays; calls use native WebRTC.
 */
data class CallUiState(
    val callId: String = "",
    val peerId: String = "",
    val peerName: String = "",
    val isVideo: Boolean = false,
    val direction: String = "outgoing", // outgoing | incoming
    val status: String = "idle", // idle,outgoing,incoming,connecting,connected,reconnecting,ended,failed
    val offerSdp: String? = null,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val isCameraOn: Boolean = true,
    val isFrontCamera: Boolean = true,
    val errorMessage: String? = null,
    val startedAt: Long = 0L,
    val connectedAt: Long = 0L
)

data class GroupCallUiState(
    val callId: String = "",
    val groupId: String = "",
    val groupName: String = "",
    val isVideo: Boolean = false,
    val status: String = "active", // ringing, connecting, connected, ended, failed
    val participants: Map<String, String> = emptyMap(),
    val speakingPeerIds: Set<String> = emptySet(),
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false
)

data class ChatThreadMetadata(
    val isPinned: Boolean = false,
    val pinnedAt: Long = 0L,
    val isArchived: Boolean = false,
    val archivedAt: Long = 0L,
    val clearedBeforeTimestamp: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("isPinned", isPinned)
        put("pinnedAt", pinnedAt)
        put("isArchived", isArchived)
        put("archivedAt", archivedAt)
        put("clearedBeforeTimestamp", clearedBeforeTimestamp)
    }

    companion object {
        fun fromJson(jsonStr: String): ChatThreadMetadata {
            val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return ChatThreadMetadata()
            return ChatThreadMetadata(
                isPinned = obj.optBoolean("isPinned", false),
                pinnedAt = obj.optLong("pinnedAt", 0L),
                isArchived = obj.optBoolean("isArchived", false),
                archivedAt = obj.optLong("archivedAt", 0L),
                clearedBeforeTimestamp = obj.optLong("clearedBeforeTimestamp", 0L)
            )
        }
    }
}

class PeerViewModel(application: Application) : AndroidViewModel(application) {

    private var privateMessageExpiryMs: Long = 0L
    data class RandomMatchingPreferences(val language: String = "any", val topic: String = "any")
    private val _randomMatchingPreferences = MutableStateFlow(RandomMatchingPreferences())
    val randomMatchingPreferences: StateFlow<RandomMatchingPreferences> = _randomMatchingPreferences.asStateFlow()

    fun setRandomMatchingPreferences(language: String, topic: String) {
        _randomMatchingPreferences.value = RandomMatchingPreferences(language.trim().ifBlank { "any" }, topic.trim().ifBlank { "any" })
    }

    fun setPrivateMessageExpiry(durationMs: Long) {
        privateMessageExpiryMs = durationMs.coerceAtLeast(0L)
    }

    private companion object {
        // Tipe pesan yang termasuk kanal chat global (bukan DM/grup custom).
        val GLOBAL_CHAT_MESSAGE_TYPES = setOf("group", "image", "video", "ping", "reaction", "file", "audio")
    }

    private val nostrClient = NostrNativeClient()
    private val backend by lazy { RandooomBackend(signerProvider = { nostrSigner }, firebaseTokenProvider = { runCatching { val task = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.getIdToken(false) ?: return@runCatching null; com.google.android.gms.tasks.Tasks.await(task).token }.getOrNull() }) }
    private val presenceSocketClient by lazy {
        PresenceSocketClient(
            backend = backend,
            onPresence = { pubkey, state, lastSeen ->
                val now = if (lastSeen > 0) lastSeen else System.currentTimeMillis()
                val online = state != "offline"
                _peers.update { list ->
                    list.map { u ->
                        if (u.id.equals(pubkey, true)) {
                            u.copy(
                                isOnline = online,
                                presenceState = state,
                                lastHeartbeatTimestamp = now
                            )
                        } else u
                    }
                }
                mergePeersAndFriends()
            },
            onTyping = { _, _, _, _ ->
                // Typing bridge can be wired to existing typing state holders when needed.
            },
            onCallState = { event -> handleBackendCallStateEvent(event) }
        )
    }
    data class RandomRoomUiState(
        val phase: String = "idle", // idle|searching|joining|connected|kicked|banned|error
        val roomId: String? = null,
        val members: List<String> = emptyList(),
        val myRole: String = "member",
        val messages: List<PeerMessage> = emptyList(),
        val typingUsers: Map<String, Long> = emptyMap(), // pubkey -> lastSeenMs
        val statusText: String = "",
        val bannedRoomIds: Set<String> = emptySet()
    )

    private val _randomRoomUiState = MutableStateFlow(RandomRoomUiState())
    val randomRoomUiState: StateFlow<RandomRoomUiState> = _randomRoomUiState.asStateFlow()
    private var randomRoomLastSeq: Long = 0L
    private var randomRoomLastSentAt: Long = 0L
    private var randomRoomRecentMessages = ArrayDeque<String>()

    private val randomRoomSocketClient by lazy {
        RandomRoomSocketClient(backend = backend) { roomId, event ->
            handleBackendRoomEvent(roomId, event)
        }
    }

    fun startRandomMatchmaking() {
        val banned = _randomRoomUiState.value.bannedRoomIds
        _randomRoomUiState.update { it.copy(phase = "searching", statusText = "Mencari grup...", roomId = null, messages = emptyList(), members = emptyList(), typingUsers = emptyMap()) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                  val prefs = _randomMatchingPreferences.value
                  val res = backend.joinRandomMatchmaking(org.json.JSONObject().apply {
                      put("language", prefs.language)
                      put("topic", prefs.topic)
                  })
                val status = res.optString("status")
                val roomId = res.optString("roomId", "").ifBlank { null }
                if (status == "matched" && roomId != null) {
                    if (banned.contains(roomId)) {
                        _randomRoomUiState.update { it.copy(phase = "banned", roomId = roomId, statusText = "Kamu diblokir dari room ini.") }
                        return@launch
                    }
                    randomRoomLastSeq = 0L
                    _randomRoomUiState.update { it.copy(phase = "joining", roomId = roomId, statusText = "Menghubungkan ke room...", messages = emptyList()) }
                    withContext(Dispatchers.Main) {
                        runCatching { com.sixcy.randooom.notif.ChatNotifications.onEnterChatRoom(getApplication(), "group", roomId) }
                    }
                    randomRoomSocketClient.joinRoom(roomId, 0L)
                } else {
                    _randomRoomUiState.update { it.copy(phase = "searching", statusText = "Belum ada match. Tekan Cari Grup lagi.") }
                }
            } catch (e: Exception) {
                _randomRoomUiState.update { it.copy(phase = "error", statusText = e.message ?: "Gagal matchmaking") }
            }
        }
    }

    fun leaveRandomRoom() {
        val roomId = _randomRoomUiState.value.roomId
        if (roomId != null) {
            runCatching { randomRoomSocketClient.leaveRoom(roomId) }
            runCatching { com.sixcy.randooom.notif.ChatNotifications.onLeaveChatRoom(getApplication(), "group", roomId) }
        }
        _randomRoomUiState.update { RandomRoomUiState(bannedRoomIds = it.bannedRoomIds) }
        randomRoomLastSeq = 0L
    }

    fun sendRandomRoomMessage(text: String) {
        val state = _randomRoomUiState.value
        val roomId = state.roomId ?: return
        if (state.phase == "kicked" || state.phase == "banned") return
        val me = _currentUser.value ?: return
        val clean = text.trim()
        if (clean.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - randomRoomLastSentAt < 900L) return
        val normalized = clean.lowercase()
        while (randomRoomRecentMessages.size > 8) randomRoomRecentMessages.removeFirst()
        if (randomRoomRecentMessages.count { it == normalized } >= 3) return
        randomRoomLastSentAt = now
        randomRoomRecentMessages.addLast(normalized)
        val clientMsgId = java.util.UUID.randomUUID().toString()
        val local = PeerMessage(
            id = clientMsgId,
            type = "group",
            senderId = me.id,
            senderName = me.fullName,
            senderUsername = me.username,
            groupId = roomId,
            content = clean,
            timestamp = System.currentTimeMillis()
        )
        _randomRoomUiState.update { s ->
            if (s.messages.any { it.id == clientMsgId }) s else s.copy(messages = (s.messages + local).takeLast(500))
        }
        randomRoomSocketClient.sendMessage(roomId, clientMsgId, clean)
    }

    fun reportAndBlockRandomRoomMember(userId: String, reason: String = "other") {
        val clean = userId.trim().lowercase()
        if (clean.isEmpty() || clean == activeAccountId().lowercase()) return
        blockUser(clean)
        _randomRoomUiState.update { state -> state.copy(members = state.members.filterNot { it.equals(clean, true) }) }
        Log.i("PeerViewModel", "Random room member reported and blocked: $clean reason=$reason")
    }

    fun sendRandomRoomTyping(isTyping: Boolean) {
        val roomId = _randomRoomUiState.value.roomId ?: return
        randomRoomSocketClient.sendTyping(roomId, isTyping)
    }

    fun reactRandomRoomMessage(seq: Long, emoji: String) {
        val roomId = _randomRoomUiState.value.roomId ?: return
        if (seq <= 0L) return
        randomRoomSocketClient.sendReaction(roomId, seq, emoji)
    }

    fun deleteRandomRoomMessage(seq: Long, clientMsgId: String?) {
        val roomId = _randomRoomUiState.value.roomId ?: return
        randomRoomSocketClient.deleteMessage(roomId, seq = seq, clientMsgId = clientMsgId)
        // optimistic local mark
        _randomRoomUiState.update { s ->
            s.copy(messages = s.messages.map { m ->
                val seqPart = m.id.substringBefore('|', "").toLongOrNull() ?: -1L
                val cidPart = m.id.substringAfter('|', m.id)
                val sameBySeq = seq > 0L && (seqPart == seq || m.id == "seq-$seq")
                val sameByCid = !clientMsgId.isNullOrBlank() && (m.id == clientMsgId || cidPart == clientMsgId)
                if (sameBySeq || sameByCid) m.copy(isDeleted = true, content = "") else m
            })
        }
    }

    fun kickRandomRoomMember(pubkey: String) {
        val roomId = _randomRoomUiState.value.roomId ?: return
        randomRoomSocketClient.kick(roomId, pubkey)
    }

    fun banRandomRoomMember(pubkey: String) {
        val roomId = _randomRoomUiState.value.roomId ?: return
        randomRoomSocketClient.ban(roomId, pubkey)
    }
    // WebRTC presence mesh removed: backend PresenceSocketClient is the source of truth.
    private val nostrSigner by lazy { NostrSignerManager(getApplication()) }
    private val groupKeyManager by lazy { GroupKeyManager(getApplication()) }
    private var callTimeoutJob: Job? = null
    private var iceRestartJob: Job? = null
    private val processedCallEventIds = java.util.Collections.synchronizedSet(java.util.LinkedHashSet<String>())
    private val CALL_TAG = "RandooomCall"
    private val CALL_RING_TIMEOUT_MS = 45_000L
    private val CALL_RECONNECT_GRACE_MS = 8_000L

    // Legacy WebRTC managers removed; calls use LiveKitCallManager + backend CallSessionDO.
    private fun nativeWebRtcClose() { runCatching { liveKitCallManager.disconnect() }; _activeCall.value = null }
    private var nostrStarted = false
    private var nostrListener: NostrNativeClient.Listener? = null
    private val prefs: SharedPreferences =
        application.getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)

    // ===== Session / account isolation =====
    private val sessionEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var sessionStartedAtMs: Long = System.currentTimeMillis()

    private fun bumpSessionEpoch(reason: String): Long {
        val v = sessionEpoch.incrementAndGet()
        Log.i("SESSION_ISO", "[SESSION_ISO] bumpSessionEpoch=$v reason=$reason active=${_currentUser.value?.id?.take(8)}")
        return v
    }
    private fun isStaleSession(epoch: Long, pubkey: String? = null): Boolean {
        val current = sessionEpoch.get()
        val active = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val pk = pubkey?.trim()?.lowercase().orEmpty()
        val stale = epoch != current || (pk.isNotEmpty() && active.isNotEmpty() && pk != active)
        if (stale) Log.w("SESSION_ISO", "[SESSION_ISO] stale_epoch_drop epoch=$epoch current=$current pk=${pk.take(8)} active=${active.take(8)}")
        return stale
    }
    private fun activeAccountId(): String = _currentUser.value?.id?.trim()?.lowercase().orEmpty().ifBlank { prefs.getString("current_user_id", null)?.trim()?.lowercase().orEmpty() }
    private fun normalizePubkeyHex(raw: String): String {
        val clean = raw.trim()
        if (clean.isEmpty()) return ""
        val lower = clean.lowercase()
        if (Regex("^[0-9a-f]{64}$").matches(lower)) return lower
        if (lower.startsWith("npub1")) {
            val decoded = runCatching {
                val (hrp, bytes) = com.sixcy.randooom.nostr.Nip19.decode(clean)
                if (hrp == "npub") com.sixcy.randooom.nostr.Nip19.bytesToHex(bytes).lowercase() else ""
            }.getOrDefault("")
            if (Regex("^[0-9a-f]{64}$").matches(decoded)) return decoded
        }
        return lower
    }
    private fun isHexPubkey64(value: String): Boolean = Regex("^[0-9a-f]{64}$").matches(value.trim().lowercase())
    private fun isValidPubkey64(value: String): Boolean = isHexPubkey64(value)
    private fun isPlaceholderProfileName(value: String?, pubkeyHex: String): Boolean {
        val v = value?.trim().orEmpty()
        if (v.isBlank()) return true
        val pk = pubkeyHex.trim().lowercase()
        val lower = v.lowercase()
        if (lower == pk) return true
        if (lower == pk.take(8) || lower == pk.take(10) || lower == pk.take(12)) return true
        if (lower.startsWith("npub1")) return true
        return false
    }
    private fun cleanProfileText(value: String?): String = value?.trim().orEmpty()
    private fun pickProfileDisplayName(obj: org.json.JSONObject, nip05: String, pubkeyHex: String): String {
        val candidates = listOf(
            cleanProfileText(obj.optString("display_name", "")),
            cleanProfileText(obj.optString("displayName", "")),
            cleanProfileText(obj.optString("name", "")),
            cleanProfileText(obj.optString("username", "")),
            cleanProfileText(nip05.substringBefore("@").takeIf { nip05.contains("@") } ?: "")
        )
        return candidates.firstOrNull { it.isNotBlank() && !isPlaceholderProfileName(it, pubkeyHex) }.orEmpty()
    }
    private fun pickProfileUsername(obj: org.json.JSONObject, nip05: String, pubkeyHex: String): String {
        val rawCandidates = listOf(
            cleanProfileText(obj.optString("name", "")),
            cleanProfileText(obj.optString("username", "")),
            cleanProfileText(nip05.substringBefore("@").takeIf { nip05.contains("@") } ?: "")
        )
        val chosen = rawCandidates.firstOrNull { it.isNotBlank() && !isPlaceholderProfileName(it, pubkeyHex) }.orEmpty()
        return chosen.removePrefix("@").trim().lowercase()
    }
    fun resolveProfileName(pubkey: String): String {
        val pk = normalizePubkeyHex(pubkey)
        val me = _currentUser.value
        if (me != null && normalizePubkeyHex(me.id) == pk) return me.fullName.ifBlank { me.username.ifBlank { shortNpub(pk) } }
        val p = _peers.value.firstOrNull { normalizePubkeyHex(it.id) == pk } ?: cachedRemoteUsers.firstOrNull { normalizePubkeyHex(it.id) == pk }
        val name = p?.fullName?.takeIf { !isPlaceholderProfileName(it, pk) }
            ?: p?.username?.takeIf { !isPlaceholderProfileName(it, pk) }
        return name ?: shortNpub(pk)
    }
    fun resolveProfileUsername(pubkey: String): String {
        val pk = normalizePubkeyHex(pubkey)
        val me = _currentUser.value
        if (me != null && normalizePubkeyHex(me.id) == pk) return me.username
        val p = _peers.value.firstOrNull { normalizePubkeyHex(it.id) == pk } ?: cachedRemoteUsers.firstOrNull { normalizePubkeyHex(it.id) == pk }
        return p?.username?.takeIf { !isPlaceholderProfileName(it, pk) }.orEmpty()
    }
    fun resolveProfilePhoto(pubkey: String): String? {
        val pk = normalizePubkeyHex(pubkey)
        val me = _currentUser.value
        if (me != null && normalizePubkeyHex(me.id) == pk) return me.photoBase64
        return (_peers.value.firstOrNull { normalizePubkeyHex(it.id) == pk } ?: cachedRemoteUsers.firstOrNull { normalizePubkeyHex(it.id) == pk })?.photoBase64
    }

    // --- Feed adapters (minimal, read-only) ---
    fun feedNostrClient(): com.sixcy.randooom.nostr.NostrNativeClient = nostrClient
    fun feedSigner(): com.sixcy.randooom.nostr.NostrSignerManager = nostrSigner
    fun feedOwnPubkey(): String = normalizePubkeyHex(_currentUser.value?.id.orEmpty()).ifBlank { runCatching { nostrSigner.pubKeyHex() }.getOrDefault("") }
    fun feedFriendPubkeys(): Set<String> = cachedFriendIds.map { normalizePubkeyHex(it) }.filter { it.isNotBlank() }.toSet()
    fun feedActiveFirebaseUid(): String = prefs.getString("firebase_active_uid", null)?.trim().orEmpty()
    fun feedBackend(): RandooomBackend = backend
    private fun shortNpub(pubkeyHex: String): String {
        val pk = normalizePubkeyHex(pubkeyHex)
        val short = pk.take(6).ifBlank { "baru" }
        return "Pengguna-" + short
    }
    private fun logProfileDiag(pubkey: String, source: String, status: String, hasName: Boolean, hasUsername: Boolean, hasPicture: Boolean) {
        Log.i("NostrProfile", "pubkey=${normalizePubkeyHex(pubkey).take(8)} source=$source status=$status hasName=$hasName hasUsername=$hasUsername hasPicture=$hasPicture")
    }

    private val profileFetchInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val profileLastFetchMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun shouldFetchProfile(pubkeyHex: String): Boolean {
        val pk = normalizePubkeyHex(pubkeyHex)
        if (!isHexPubkey64(pk)) return false
        val existing = cachedRemoteUsers.firstOrNull { normalizePubkeyHex(it.id) == pk }
        val hasName = existing?.fullName?.let { !isPlaceholderProfileName(it, pk) } == true
        val hasPic = !existing?.photoBase64.isNullOrBlank()
        if (hasName && hasPic) return false
        val last = profileLastFetchMs[pk] ?: 0L
        return System.currentTimeMillis() - last > 60_000L
    }
    private fun requestKind0Profiles(pubkeys: Collection<String>) {
        if (!nostrClient.hasConnectedRelay()) return
        val targets = pubkeys.map { normalizePubkeyHex(it) }
            .filter { isHexPubkey64(it) && shouldFetchProfile(it) && profileFetchInFlight.add(it) }
            .distinct()
        if (targets.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!nostrClient.hasConnectedRelay()) return@launch
                val now = System.currentTimeMillis()
                targets.forEach { profileLastFetchMs[it] = now }
                logProfileDiag(targets.first(), "relay", "request_sent_batch_n=${targets.size}", false, false, false)
                val authors = org.json.JSONArray()
                targets.forEach { authors.put(it) }
                val filter = org.json.JSONObject().put("kinds", org.json.JSONArray().put(0)).put("authors", authors).put("limit", targets.size.coerceAtLeast(1))
                val events = runCatching { nostrClient.queryEvents(filter.toString(), 8000L) }.getOrDefault(emptyList())
                for (ev in events) {
                    val pk = normalizePubkeyHex(ev.optString("pubkey", ""))
                    val content = ev.optString("content", "")
                    val createdAt = ev.optLong("created_at", 0L)
                    if (isHexPubkey64(pk)) processIncomingNostrProfile(pk, content, createdAt, source = "relay")
                }
            } catch (e: Exception) {
                Log.w("NostrProfile", "batch kind0 fetch failed: ${e.message}")
            } finally {
                targets.forEach { profileFetchInFlight.remove(it) }
            }
        }
    }
    private fun acctKey(base: String, pubkey: String = activeAccountId()): String {
        val pk = pubkey.trim().lowercase()
        return if (isValidPubkey64(pk)) "acct_${pk}_$base" else base
    }
    private fun legacyMigrateAccountDataIfNeeded(pubkey: String) {
        val pk = pubkey.trim().lowercase()
        if (!isValidPubkey64(pk)) return
        val marker = "acct_${pk}_migrated_legacy_v1"
        if (prefs.getBoolean(marker, false)) return
        val activeBefore = prefs.getString("current_user_id", null)?.trim()?.lowercase().orEmpty()
        if (activeBefore.isNotEmpty() && activeBefore != pk) { prefs.edit().putBoolean(marker, true).apply(); return }
        val editor = prefs.edit()
        fun copyString(key: String) { val scoped = acctKey(key, pk); if (!prefs.contains(scoped) && prefs.contains(key)) prefs.getString(key, null)?.let { editor.putString(scoped, it) } }
        fun copyLong(key: String) { val scoped = acctKey(key, pk); if (!prefs.contains(scoped) && prefs.contains(key)) editor.putLong(scoped, prefs.getLong(key, 0L)) }
        fun copyStringSet(key: String) { val scoped = acctKey(key, pk); if (!prefs.contains(scoped) && prefs.contains(key)) editor.putStringSet(scoped, prefs.getStringSet(key, emptySet())) }
        listOf("group_messages","private_messages","group_chat_messages","chat_groups","chat_metadata_json","current_username","current_fullname","current_status","current_photo_base64").forEach { copyString(it) }
        listOf("account_created_at","chat_relay_cutoff_ms","notif_session_cutoff_ms").forEach { copyLong(it) }
        listOf("archived_private_chats","blocked_user_ids").forEach { copyStringSet(it) }
        editor.putBoolean(marker, true).apply()
        Log.i("SESSION_ISO", "[SESSION_ISO] migrated_legacy_to=${pk.take(8)}")
    }
    private fun resetInMemoryStateForAccountSwitch() {
        lastPublishedPresenceState = null
        _groupMessages.value = emptyList()
        _privateMessages.value = emptyMap()
        _groupChatMessages.value = emptyMap()
        _chatGroups.value = emptyList()
        _peers.value = emptyList()
        _friendRequests.value = emptyList()
        typingCleanupJobs.values.forEach { it.cancel() }
        typingCleanupJobs.clear()
        _typingStatus.value = emptyMap()
        cachedRemoteUsers = emptyList()
        cachedFriendIds = emptySet()
        // Random room (isolated) reset
        randomRoomLastSeq = 0L
        _randomRoomUiState.value = RandomRoomUiState()
        Log.i("SESSION_ISO", "[SESSION_ISO] reset_in_memory done")
    }

    private var cachedRemoteUsers: List<PeerUser> = emptyList()
    private var cachedFriendIds: Set<String> = emptySet()
    private var isFirstFriendRequestSync = true

    private val _isCreatingBackup = MutableStateFlow(false)
    val isCreatingBackup: StateFlow<Boolean> = _isCreatingBackup

    private val _isRestoringBackup = MutableStateFlow(false)
    val isRestoringBackup: StateFlow<Boolean> = _isRestoringBackup

    private val _isDeletingEvents = MutableStateFlow(false)
    val isDeletingEvents: StateFlow<Boolean> = _isDeletingEvents.asStateFlow()

    private val _currentUser = MutableStateFlow<PeerUser?>(null)
    val currentUser: StateFlow<PeerUser?> = _currentUser.asStateFlow()

    private val _isP2pReady = MutableStateFlow(false)
    val isP2pReady: StateFlow<Boolean> = _isP2pReady.asStateFlow()

    private val _nostrRelayCount = MutableStateFlow(0)
    val nostrRelayCount: StateFlow<Int> = _nostrRelayCount.asStateFlow()

    private val _isLegacyFirebaseAccount = MutableStateFlow(false)
    val isLegacyFirebaseAccount: StateFlow<Boolean> = _isLegacyFirebaseAccount.asStateFlow()

    private val _isOnlineConnected = MutableStateFlow(false)
    val isOnlineConnected: StateFlow<Boolean> = _isOnlineConnected.asStateFlow()

    private val _isAppForeground = MutableStateFlow(true)
    val isAppForeground: StateFlow<Boolean> = _isAppForeground.asStateFlow()

    val currentUserOnlineState: StateFlow<OnlineStatusState> = combine(
        _isOnlineConnected,
        _isAppForeground,
        _currentUser
    ) { isConnected, isForeground, user ->
        OnlineStatusHelper.resolveStatus(
            isRelayConnected = isConnected,
            isAppForeground = isForeground,
            isUserOnlineFlag = user?.isOnline ?: false,
            presenceState = if (isForeground) "online_foreground" else "online_background"
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OnlineStatusState.OFFLINE)

    @Volatile private var presenceHeartbeatJob: Job? = null
    @Volatile private var lastPublishedPresenceState: String? = null
    @Volatile private var lastPresencePublishTime: Long = 0L
    @Volatile private var isLoggingOut: Boolean = false

    private val processedEventIds = java.util.Collections.synchronizedSet(HashSet<String>())
    private val deletedGroupIds = java.util.Collections.synchronizedSet(HashSet<String>())

    fun resolvePubkeyHex(input: String): String? {
        val clean = input.trim().lowercase()
        if (clean.isEmpty()) return null
        if (clean.startsWith("npub1")) {
            return runCatching {
                val (hrp, bytes) = com.sixcy.randooom.nostr.Nip19.decode(clean)
                if (hrp == "npub") com.sixcy.randooom.nostr.Nip19.bytesToHex(bytes) else null
            }.getOrNull()
        }
        if (clean.matches(Regex("^[0-9a-f]{64}$"))) {
            return clean
        }
        val uname = clean.removePrefix("@")
        val match = cachedRemoteUsers.find { 
            it.username.equals(uname, true) || it.id.equals(clean, true) || it.fullName.equals(uname, true)
        }
        return match?.id?.takeIf { it.matches(Regex("^[0-9a-f]{64}$")) }
    }

    private val _connectedPeerIds = MutableStateFlow<Set<String>>(emptySet())
    val connectedPeerIds: StateFlow<Set<String>> = _connectedPeerIds.asStateFlow()

    private val _onlineError = MutableStateFlow<String?>(null)
    val onlineError: StateFlow<String?> = _onlineError.asStateFlow()

    private val _callError = MutableStateFlow<String?>(null)
    val callError: StateFlow<String?> = _callError.asStateFlow()

    private val _callHistory = MutableStateFlow<List<CallHistoryEntry>>(emptyList())
    val callHistory: StateFlow<List<CallHistoryEntry>> = _callHistory.asStateFlow()

    private val _friendRequests = MutableStateFlow<List<String>>(emptyList())
    val friendRequests: StateFlow<List<String>> = _friendRequests.asStateFlow()

    private val _activeCall = MutableStateFlow<CallUiState?>(null)
    val activeCall: StateFlow<CallUiState?> = _activeCall.asStateFlow()

    private val _groupCall = MutableStateFlow<GroupCallUiState?>(null)
    val groupCall: StateFlow<GroupCallUiState?> = _groupCall.asStateFlow()

    private val _groupMessages = MutableStateFlow<List<PeerMessage>>(emptyList())
    val groupMessages: StateFlow<List<PeerMessage>> = _groupMessages.asStateFlow()

    val filteredGroupMessages: StateFlow<List<PeerMessage>> = combine(_groupMessages, _currentUser) { msgs, user ->
        if (user == null) return@combine emptyList()
        var createdAt = prefs.getLong(acctKey("account_created_at"), 0L)
        if (createdAt <= 0L) {
            createdAt = System.currentTimeMillis()
            prefs.edit().putLong(acctKey("account_created_at"), createdAt).apply()
        }
        msgs.filter { it.timestamp >= createdAt }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _chatGroups = MutableStateFlow<List<ChatGroup>>(emptyList())
    val chatGroups: StateFlow<List<ChatGroup>> = _chatGroups.asStateFlow()

    private val _groupChatMessages = MutableStateFlow<Map<String, List<PeerMessage>>>(emptyMap())
    val groupChatMessages: StateFlow<Map<String, List<PeerMessage>>> = _groupChatMessages.asStateFlow()

    private val _chatMetadata = MutableStateFlow<Map<String, ChatThreadMetadata>>(emptyMap())
    val chatMetadata: StateFlow<Map<String, ChatThreadMetadata>> = _chatMetadata.asStateFlow()

    private val _privateMessages = MutableStateFlow<Map<String, List<PeerMessage>>>(emptyMap())
    val privateMessages: StateFlow<Map<String, List<PeerMessage>>> = _privateMessages.asStateFlow()

    val filteredPrivateMessages: StateFlow<Map<String, List<PeerMessage>>> = combine(_privateMessages, _chatMetadata) { msgsMap, metaMap ->
        val result = mutableMapOf<String, List<PeerMessage>>()
        for ((friendId, list) in msgsMap) {
            val meta = metaMap[friendId] ?: ChatThreadMetadata()
            val filtered = list.filter { it.timestamp > meta.clearedBeforeTimestamp }
            if (filtered.isNotEmpty()) {
                result[friendId] = filtered
            }
        }
        result
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    private val _archivedPrivateChats = MutableStateFlow<Set<String>>(emptySet())
    val archivedPrivateChats: StateFlow<Set<String>> = _archivedPrivateChats.asStateFlow()

    private val _blockedUserIds = MutableStateFlow<Set<String>>(emptySet())
    val blockedUserIds: StateFlow<Set<String>> = _blockedUserIds.asStateFlow()

    private val _typingStatus = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val typingStatus: StateFlow<Map<String, Boolean>> = _typingStatus.asStateFlow()
    private val typingCleanupJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    private val _registeredAccounts = MutableStateFlow<List<PeerUser>>(emptyList())

    private val _peers = MutableStateFlow<List<PeerUser>>(emptyList())
    val peers: StateFlow<List<PeerUser>> = combine(_peers, _nostrRelayCount) { list, relayCount ->
        if (relayCount <= 0) {
            list.map { it.copy(isOnline = false) }
        } else {
            list
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        prefs.edit().remove("last_backup_payload").apply() // cleanup legacy sensitive payload
        val resetV2Done = prefs.getBoolean("chat_v2_eventid_reset_done", false)
        if (!resetV2Done) {
            prefs.edit()
                .remove("group_messages")
                .remove("private_messages")
                .remove("group_chat_messages")
                .remove("archived_private_chats")
                .putLong(acctKey("chat_relay_cutoff_ms"), System.currentTimeMillis())
                .putBoolean("chat_v2_eventid_reset_done", true)
                .apply()
        } else if (!prefs.contains("chat_relay_cutoff_ms")) {
            prefs.edit().putLong("chat_relay_cutoff_ms", System.currentTimeMillis()).apply()
        }

        // Migrasi v3: ganti namespace/relay Nostr baru, buang data server lama agar tidak masuk lagi.
        val resetV3Done = prefs.getBoolean("nostr_v3_namespace_reset_done", false)
        if (!resetV3Done) {
            val editor = prefs.edit()
            editor.remove("group_messages")
            editor.remove("private_messages")
            editor.remove("group_chat_messages")
            editor.remove("archived_private_chats")
            editor.remove("chat_groups")
            editor.remove("registered_accounts")
            // Hapus cache teman/request lama yang berasal dari jaringan Nostr lama
            prefs.all.keys
                .filter { it.startsWith("friends_") || it.startsWith("friend_reqs_") }
                .forEach { editor.remove(it) }
            editor.putLong(acctKey("chat_relay_cutoff_ms"), System.currentTimeMillis())
            editor.putBoolean("nostr_v3_namespace_reset_done", true)
            editor.apply()
        }

        // Migrasi kanal chat global baru (debug/release dipisah): bersihkan hanya riwayat global lokal lama.
        val globalTagResetKey = "global_chat_tag_reset_${com.sixcy.randooom.BuildConfig.GLOBAL_CHAT_TAG}"
        val globalTagResetDone = prefs.getBoolean(globalTagResetKey, false)
        if (!globalTagResetDone) {
            prefs.edit()
                .remove(acctKey("group_messages"))
                .putBoolean(globalTagResetKey, true)
                .apply()
        }
        loadRegisteredAccounts()
        loadChatHistory()
        restoreChatFromFirebase()
        loadChatGroups()
        loadGroupChatHistory()
        loadSession()
    }

    fun clearOnlineError() { _onlineError.value = null }
    fun clearCallError() { _callError.value = null }

    private fun globalChatTag(): String = com.sixcy.randooom.BuildConfig.GLOBAL_CHAT_TAG

    private fun isGlobalChatMessage(msg: PeerMessage): Boolean {
        val gid = msg.groupId?.trim().orEmpty()
        val target = msg.targetId?.trim().orEmpty()
        val isGlobalRoom = PeerMessage.isGlobalGroupId(gid)
        return target.isEmpty() && isGlobalRoom && msg.type in GLOBAL_CHAT_MESSAGE_TYPES
    }

    private fun hasAcceptedAppTag(eventJson: JSONObject): Boolean {
        val tags = eventJson.optJSONArray("tags") ?: return false
        for (i in 0 until tags.length()) {
            val tag = tags.optJSONArray(i) ?: continue
            if (tag.optString(0) == "t") {
                val value = tag.optString(1)
                if (value == NostrSignerManager.APP_TAG || value == globalChatTag()) return true
            }
        }
        return false
    }

    private fun hasGlobalChatTag(eventJson: JSONObject): Boolean {
        val tags = eventJson.optJSONArray("tags") ?: return false
        for (i in 0 until tags.length()) {
            val tag = tags.optJSONArray(i) ?: continue
            if (tag.optString(0) == "t" && tag.optString(1) == globalChatTag()) return true
        }
        return false
    }

    private fun publishViaNostr(msg: PeerMessage): String? {
        return try {
            val event = buildSignedAppEvent(msg) ?: return null
            val eventId = event.optString("id", "").takeIf { it.isNotBlank() }
            nostrClient.publish(event)
            eventId
        } catch (e: Exception) {
            Log.w("PeerViewModel", "publishViaNostr failed: ${e.message}", e)
            null
        }
    }

    private fun messageEncryptFn(msg: PeerMessage): ((String) -> String)? {
        val myPub = normalizePubkeyHex(_currentUser.value?.id.orEmpty()).ifBlank { runCatching { nostrSigner.pubKeyHex() }.getOrDefault("") }
        val target = normalizePubkeyHex(msg.targetId.orEmpty())
        val groupId = msg.groupId?.trim().orEmpty()
        return when {
            target.isNotBlank() && target != myPub -> {
                val priv = runCatching { nostrSigner.privKeyHex() }.getOrNull()
                    ?: throw IllegalStateException("Kunci privat tidak tersedia")
                ; { plain -> EncryptionHelper.encryptDm(plain, priv, myPub, target) }
            }
            groupId.isNotBlank() && !PeerMessage.isGlobalGroupId(groupId) -> {
                val gk = groupKeyManager.getOrCreate(groupId, myPub)
                val aad = EncryptionHelper.aadForGroup(groupId, gk.version, myPub)
                val keyCopy = gk.key.copyOf()
                ; { plain -> EncryptionHelper.encryptV3Gcm(plain, keyCopy, aad) }
            }
            else -> null // global/plain
        }
    }

    private fun messageDecryptFn(msg: PeerMessage): ((String) -> String)? {
        val myPub = normalizePubkeyHex(_currentUser.value?.id.orEmpty()).ifBlank { runCatching { nostrSigner.pubKeyHex() }.getOrDefault("") }
        val sender = normalizePubkeyHex(msg.senderId)
        val target = normalizePubkeyHex(msg.targetId.orEmpty())
        val groupId = msg.groupId?.trim().orEmpty()
        return when {
            target.isNotBlank() && (sender == myPub || target == myPub) -> {
                val peer = if (sender == myPub) target else sender
                val priv = runCatching { nostrSigner.privKeyHex() }.getOrNull() ?: return null
                ; { cipher ->
                    if (cipher.startsWith(EncryptionHelper.V3_GCM_PREFIX)) {
                        runCatching { EncryptionHelper.decryptDm(cipher, priv, myPub, peer, sender, target) }
                            .getOrElse {
                                runCatching { EncryptionHelper.decryptAuto(cipher, EncryptionHelper.secretForPeers(myPub, peer)) }
                                    .getOrElse { EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER }
                            }
                    } else {
                        EncryptionHelper.decryptAuto(cipher, EncryptionHelper.secretForPeers(myPub, peer))
                    }
                }
            }
            groupId.isNotBlank() && !PeerMessage.isGlobalGroupId(groupId) -> {
                val gk = groupKeyManager.load(groupId, myPub)
                val legacy = { c: String -> EncryptionHelper.decryptAuto(c, EncryptionHelper.secretForGroup(groupId)) }
                if (gk == null) return legacy
                val keyCopy = gk.key.copyOf()
                ; { cipher ->
                    when {
                        cipher.startsWith(EncryptionHelper.V3_GCM_PREFIX) -> runCatching { EncryptionHelper.decryptV3Gcm(cipher, keyCopy, EncryptionHelper.aadForGroup(groupId, gk.version, sender.ifBlank { myPub })) }
                            .recoverCatching { EncryptionHelper.decryptV3Gcm(cipher, keyCopy, EncryptionHelper.aadForGroup(groupId, gk.version, myPub)) }
                            .getOrElse { EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER }
                        else -> legacy(cipher)
                    }
                }
            }
            else -> null
        }
    }

    private suspend fun publishViaNostrAwaitAck(msg: PeerMessage): Map<String, com.sixcy.randooom.nostr.RelayOkResult> {
        return try {
            val encFn = try { messageEncryptFn(msg) } catch (e: Exception) {
                Log.w(CALL_TAG, "encrypt_failed type=${msg.type}: ${e.message}")
                return emptyMap() // fail closed
            }
            val wireJsonPlain = msg.toWireJson(encryptFn = encFn)
            val contentPlain = msg.content.orEmpty()
            val containsLocalPath = contentPlain.contains("/data/user/") || contentPlain.contains("filesDir") || contentPlain.contains("file://") || contentPlain.contains("\\Randooom\\") ||
                wireJsonPlain.contains("/data/user/") || wireJsonPlain.contains("filesDir") || wireJsonPlain.contains("file://") || wireJsonPlain.contains("\\Randooom\\")
            val event = buildSignedAppEvent(msg, prebuiltWireJson = wireJsonPlain) ?: return emptyMap()
            val eventId = event.optString("id", "")
            val eventBytes = event.toString().toByteArray(Charsets.UTF_8).size
            if (msg.type == "image" || msg.type == "video") {
                Log.i("MEDIA_UPLOAD", "[MEDIA_UPLOAD] publish_event type=${msg.type} id=${msg.id.take(12)} eventBytes=$eventBytes containsLocalPath=$containsLocalPath")
            }
            Log.i(CALL_TAG, "Publishing signal eventId=${eventId.take(12)} type=${msg.type} to=${msg.targetId?.take(8)} bytes=$eventBytes localPathLeak=$containsLocalPath")
            nostrClient.publishAndAwaitOk(event, timeoutMs = 8000L)
        } catch (e: Exception) {
            Log.w(CALL_TAG, "publishViaNostrAwaitAck failed type=${msg.type}: ${e.message}", e)
            emptyMap()
        }
    }

    private fun buildSignedAppEvent(msg: PeerMessage, prebuiltWireJson: String? = null): org.json.JSONObject? {
        return try {
            val isGlobal = isGlobalChatMessage(msg)
            val tag = if (isGlobal) globalChatTag() else NostrSignerManager.APP_TAG
            val targetPubKey = msg.targetId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val groupId = msg.groupId?.trim().orEmpty()
            val subtypeTag = when {
                msg.type == "reaction" -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_REACTION
                msg.type == "typing" -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_TYPING
                msg.type == "group_key" || msg.type == "group_key_request" -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_GROUP_KEY
                msg.type.startsWith("group_") -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_GROUP
                msg.type.startsWith("call_") || msg.type == "call_invite" -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_CALL
                msg.type.startsWith("friend_") -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_FRIEND
                msg.type == "profile" || msg.type == "presence" -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_PROFILE
                isGlobal -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_GLOBAL
                !targetPubKey.isNullOrBlank() -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_DM
                groupId.isNotBlank() && !PeerMessage.isGlobalGroupId(groupId) -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_GROUP
                else -> com.sixcy.randooom.nostr.RandooomProtocol.TAG_DM
            }
            val extraTags = mutableListOf(arrayOf("t", subtypeTag))
            if (msg.type == "image" || msg.type == "video" || msg.type == "file" || msg.type == "audio") {
                extraTags.add(arrayOf("t", com.sixcy.randooom.nostr.RandooomProtocol.TAG_MEDIA))
            }
            val wireJson = prebuiltWireJson ?: run {
                val encFn = try { messageEncryptFn(msg) } catch (_: Exception) { return null } // fail closed
                msg.toWireJson(encryptFn = encFn)
            }
            nostrSigner.signAppMessage(wireJson, msg.timestamp / 1000L, tag, targetPubKey, msg.mentions, extraTags)
        } catch (e: Exception) {
            Log.w("PeerViewModel", "buildSignedAppEvent failed type=${msg.type}: ${e.message}", e)
            null
        }
    }

    private fun publishViaNostrTracked(msg: PeerMessage): PeerMessage {
        val eventId = publishViaNostr(msg)
        return if (eventId != null) msg.copy(nostrEventId = eventId) else msg
    }

    private fun publishNostrProfileMetadata(online: Boolean = true) {
        val user = _currentUser.value ?: return
        try {
            val metaEvent = nostrSigner.signMetadataEvent(
                name = user.username,
                displayName = user.fullName,
                about = if (online) user.statusMessage else "Offline",
                picture = user.photoBase64
            )
            nostrClient.publish(metaEvent)
        } catch (e: Exception) {
            Log.w("PeerViewModel", "publishNostrProfileMetadata failed: ${e.message}")
        }
    }

    private fun publishNostrContactList() {
        val user = _currentUser.value ?: return
        try {
            val contactEvent = nostrSigner.signContactListEvent(cachedFriendIds)
            nostrClient.publish(contactEvent)
        } catch (e: Exception) {
            Log.w("PeerViewModel", "publishNostrContactList failed: ${e.message}")
        }
    }

    private fun updatePresenceWatchedPeers() {
        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        if (myId.isEmpty()) return
        val peers = (_peers.value.map { it.id } + _connectedPeerIds.value + cachedRemoteUsers.filter { it.isOnline }.map { it.id })
            .map { it.trim().lowercase() }
            .filter { it.length == 64 && it != myId }
            .toSet()
        runCatching { presenceSocketClient.setWatchedPubkeys(peers) }
    }

    private fun ensurePresenceStarted(reason: String) {
        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        if (myId.isEmpty()) return
        // Backend WS is the source of truth for presence (legacy mesh presence removed).
        updatePresenceWatchedPeers()
        ensureBackendPresenceStarted(reason)
        Log.i("Presence", "ensurePresenceStarted reason=$reason peers=${_connectedPeerIds.value.size}")
    }

    private fun ensureBackendPresenceStarted(reason: String) {
        val me = _currentUser.value ?: return
        val state = if (_isAppForeground.value) "online_foreground" else "online_background"
        runCatching { presenceSocketClient.connectOwner(state) }
        runCatching { registerFcmTokenIfPossible() }
        Log.i("PresenceSocket", "ensureBackendPresenceStarted reason=$reason user=${me.id.take(8)} state=$state")
    }

    private fun registerFcmTokenIfPossible(oldPubkey: String? = null) {
        val me = _currentUser.value ?: return
        runCatching {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                if (token.isNullOrBlank()) return@addOnSuccessListener
                getApplication<Application>().getSharedPreferences("randooom_fcm", Context.MODE_PRIVATE)
                    .edit().putString("fcm_token", token).apply()
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching { backend.registerFcmToken(token, oldPubkey = oldPubkey) }
                        .onFailure { Log.w("FCM", "registerFcmToken failed: ${it.message}") }
                }
            }
        }.onFailure { Log.w("FCM", "FCM token fetch unavailable: ${it.message}") }
    }

    private fun randomRoomDisplayName(pubkey: String): Pair<String, String> {
        val clean = normalizePubkey(pubkey)
        val name = resolveProfileName(clean)
        val uname = resolveProfileUsername(clean)
        return name to uname
    }

    private fun randomRoomMessageFromJson(m: JSONObject, roomId: String): PeerMessage {
        val sender = normalizePubkey(m.optString("senderPubkey", ""))
        val (name, uname) = randomRoomDisplayName(sender)
        val deletedAt = if (m.isNull("deletedAt")) 0L else m.optLong("deletedAt", 0L)
        val isDeleted = deletedAt > 0L
        val seq = m.optLong("seq", 0L)
        val clientMsgId = m.optString("clientMsgId", "").ifBlank { "seq-$seq" }
        val reactionsObj = m.optJSONObject("reactions") ?: JSONObject()
        val reactions = mutableMapOf<String, String>()
        reactionsObj.keys().forEach { k -> reactions[normalizePubkey(k)] = reactionsObj.optString(k, "") }
        return PeerMessage(
            id = "$seq|$clientMsgId", // encode seq for reaction/delete
            type = "group",
            senderId = sender,
            senderName = name,
            senderUsername = uname,
            groupId = roomId,
            content = if (isDeleted) "" else m.optString("body", ""),
            timestamp = m.optLong("createdAt", System.currentTimeMillis()),
            replyToId = m.optString("replyTo", "").ifBlank { null },
            isDeleted = isDeleted,
            reactions = reactions
        )
    }

    private fun handleBackendRoomEvent(roomId: String, event: JSONObject) {
        val type = event.optString("type")
        val myId = normalizePubkey(_currentUser.value?.id.orEmpty())
        fun bumpSeq(seq: Long) { if (seq > randomRoomLastSeq) randomRoomLastSeq = seq }
        when (type) {
            "room_snapshot" -> {
                val membersArr = event.optJSONArray("members")
                val members = mutableListOf<String>()
                var myRole = "member"
                if (membersArr != null) {
                    for (i in 0 until membersArr.length()) {
                        val o = membersArr.optJSONObject(i) ?: continue
                        val pk = normalizePubkey(o.optString("pubkey", ""))
                        if (pk.isBlank() || o.optBoolean("banned", false)) continue
                        members += pk
                        if (pk == myId) myRole = o.optString("role", "member")
                    }
                }
                _randomRoomUiState.update { s -> if (s.roomId != roomId) s else s.copy(phase = "connected", members = members, myRole = myRole, statusText = "Terhubung") }
            }
            "sync_result" -> {
                val arr = event.optJSONArray("messages") ?: JSONArray()
                val incoming = mutableListOf<PeerMessage>()
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    bumpSeq(m.optLong("seq", 0L))
                    incoming += randomRoomMessageFromJson(m, roomId)
                }
                _randomRoomUiState.update { s ->
                    if (s.roomId != roomId) return@update s
                    val byKey = LinkedHashMap<String, PeerMessage>()
                    fun keyOf(msg: PeerMessage): String {
                        val seqPart = msg.id.substringBefore('|', "")
                        val cidPart = msg.id.substringAfter('|', msg.id)
                        val seqNum = seqPart.toLongOrNull() ?: 0L
                        return when {
                            seqNum > 0L -> "seq:$seqNum"
                            cidPart.isNotBlank() -> "cid:$cidPart"
                            else -> "id:${msg.id}"
                        }
                    }
                    s.messages.forEach { byKey[keyOf(it)] = it } // existing
                    incoming.forEach { msg ->
                        val seqPart = msg.id.substringBefore('|', "")
                        val cidPart = msg.id.substringAfter('|', msg.id)
                        val seqNum = seqPart.toLongOrNull() ?: 0L
                        if (seqNum > 0L && cidPart.isNotBlank()) {
                            // replace optimistic local message (keyed by cid) when server echo/sync arrives
                            byKey.remove("cid:$cidPart")
                        }
                        byKey[keyOf(msg)] = msg
                    }
                    val merged = byKey.values.sortedBy { it.timestamp }.takeLast(500)
                    s.copy(phase = "connected", messages = merged, statusText = "Terhubung")
                }
            }
            "message" -> {
                val m = event.optJSONObject("message") ?: return
                bumpSeq(m.optLong("seq", 0L))
                val msg = randomRoomMessageFromJson(m, roomId)
                val cid = msg.id.substringAfter('|', msg.id)
                _randomRoomUiState.update { s ->
                    if (s.roomId != roomId) return@update s
                    val exists = s.messages.any { it.id == msg.id || it.id.substringAfter('|', it.id) == cid }
                    if (exists) {
                        s.copy(phase = "connected", statusText = "Terhubung", messages = s.messages.map { if (it.id == msg.id || it.id.substringAfter('|', it.id) == cid) msg else it })
                    } else {
                        s.copy(phase = "connected", statusText = "Terhubung", messages = (s.messages + msg).takeLast(500))
                    }
                }
            }
            "typing" -> {
                val pk = normalizePubkey(event.optString("pubkey", ""))
                val isTyping = event.optBoolean("isTyping", false)
                if (pk.isBlank() || pk == myId) return
                _randomRoomUiState.update { s ->
                    if (s.roomId != roomId) return@update s
                    val next = s.typingUsers.toMutableMap()
                    if (isTyping) next[pk] = System.currentTimeMillis() else next.remove(pk)
                    s.copy(typingUsers = next)
                }
            }
            "reaction" -> {
                val seq = event.optLong("seq", 0L)
                val reactionsObj = event.optJSONObject("reactions") ?: JSONObject()
                val reactions = mutableMapOf<String, String>()
                reactionsObj.keys().forEach { k -> reactions[normalizePubkey(k)] = reactionsObj.optString(k, "") }
                _randomRoomUiState.update { s ->
                    if (s.roomId != roomId) return@update s
                    s.copy(messages = s.messages.map { msg ->
                        val seqId = msg.id.substringBefore("|").toLongOrNull() ?: -1L
                        if (seqId == seq) msg.copy(reactions = reactions) else msg
                    })
                }
            }
            "message_deleted" -> {
                val seq = event.optLong("seq", 0L)
                _randomRoomUiState.update { s ->
                    if (s.roomId != roomId) return@update s
                    s.copy(messages = s.messages.map { msg ->
                        val seqId = msg.id.substringBefore("|").toLongOrNull() ?: -1L
                        if (seqId == seq) msg.copy(isDeleted = true, content = "") else msg
                    })
                }
            }
            "member_presence" -> {
                // lightweight: update members list on join/leave hints when possible
                val pk = normalizePubkey(event.optString("pubkey", ""))
                val st = event.optString("state", "")
                _randomRoomUiState.update { s ->
                    if (s.roomId != roomId || pk.isBlank()) return@update s
                    val set = s.members.toMutableSet()
                    if (st == "joined") set += pk else if (st == "left") { /* keep as member; presence only */ }
                    s.copy(members = set.toList())
                }
            }
            "member_kicked", "member_banned" -> {
                val target = normalizePubkey(event.optString("targetPubkey", ""))
                if (target == myId) {
                    val banned = type == "member_banned" || event.optBoolean("permanent", false) && type.contains("banned")
                    val phase = if (type == "member_banned") "banned" else "kicked"
                    runCatching { randomRoomSocketClient.leaveRoom(roomId) }
                    runCatching { com.sixcy.randooom.notif.ChatNotifications.onLeaveChatRoom(getApplication(), "group", roomId) }
                    _randomRoomUiState.update { s -> s.copy(phase = phase, statusText = if (phase == "banned") "Kamu di-ban dari room ini." else "Kamu dikeluarkan dari room ini.", bannedRoomIds = if (phase == "banned") s.bannedRoomIds + roomId else s.bannedRoomIds) }
                } else {
                    _randomRoomUiState.update { s -> if (s.roomId != roomId) s else s.copy(members = s.members.filterNot { it == target }) }
                }
            }
            "kicked", "banned" -> {
                val phase = if (type == "banned") "banned" else "kicked"
                runCatching { randomRoomSocketClient.leaveRoom(roomId) }
                runCatching { com.sixcy.randooom.notif.ChatNotifications.onLeaveChatRoom(getApplication(), "group", roomId) }
                _randomRoomUiState.update { s -> s.copy(phase = phase, statusText = if (phase == "banned") "Kamu di-ban dari room ini." else "Kamu dikeluarkan dari room ini.", bannedRoomIds = if (phase == "banned") s.bannedRoomIds + roomId else s.bannedRoomIds) }
            }
            "error" -> {
                val err = event.optString("error", "error")
                if (err == "not_member_or_banned" || err == "banned") {
                    runCatching { randomRoomSocketClient.leaveRoom(roomId) }
                    _randomRoomUiState.update { s -> s.copy(phase = "banned", statusText = "Akses room ditolak (banned / bukan member).", bannedRoomIds = s.bannedRoomIds + roomId) }
                }
            }
        }
    }

    private fun publishNostrGroupMetadata(group: ChatGroup) {
        try {
            val groupEvent = nostrSigner.signGroupEvent(
                groupId = group.id,
                groupJson = group.toJson(),
                memberPubkeys = group.memberIds
            )
            nostrClient.publish(groupEvent)
        } catch (e: Exception) {
            Log.w("PeerViewModel", "publishNostrGroupMetadata failed: ${e.message}")
        }
    }

    fun setAppForeground(foreground: Boolean) {
        _isAppForeground.value = foreground
        val hasActiveCall = _activeCall.value != null || _groupCall.value != null
        if (foreground) {
            runCatching { presenceSocketClient.connectOwner("online_foreground") }
            runCatching { ensureBackendPresenceStarted("foreground") }
        } else {
            if (hasActiveCall) {
                // Keep signaling/socket alive while call is active/ringing; just downgrade presence.
                runCatching { presenceSocketClient.updateOwnerState("online_background") }
            } else {
                // Hemat kuota DO + status offline cepat akurat: putus WS saat background.
                runCatching { presenceSocketClient.disconnectOwner(sendOffline = true) }
            }
        }
        publishPresenceStatus(force = true)
    }

    fun publishPresenceStatus(force: Boolean = false) {
        if (isLoggingOut) return
        val user = _currentUser.value ?: return
        val isRelayConnected = _isOnlineConnected.value
        val now = System.currentTimeMillis()

        val presenceState = when {
            !user.isOnline -> "offline"
            _isAppForeground.value -> "online_foreground"
            else -> "online_background"
        }

        if (!force && lastPublishedPresenceState == presenceState && (now - lastPresencePublishTime) < 5000L) {
            return
        }

        lastPublishedPresenceState = presenceState
        lastPresencePublishTime = now

        // 1. Kirim event NIP-38 (kind 30315)
        try {
            if (isRelayConnected) {
                val presenceEvent = nostrSigner.signPresenceEvent(
                    presenceState = presenceState,
                    statusMessage = if (presenceState != "offline") user.statusMessage else "Offline"
                )
                nostrClient.markDiagnosticEvent(presenceEvent.optString("id"), "presence_$presenceState")
                nostrClient.publish(presenceEvent)
            }
        } catch (e: Exception) {
            Log.w("PeerViewModel", "publishPresence error: ${e.message}")
        }

        // 2. Kirim pesan presence/profile (kind 1) untuk kompatibilitas broad
        try {
            val payload = JSONObject().apply {
                put("username", user.username)
                put("fullName", user.fullName)
                put("statusMessage", if (presenceState != "offline") user.statusMessage else "Offline")
                put("isOnline", presenceState != "offline")
                put("presence", presenceState)
                put("timestamp", now)
                put("photoBase64", user.photoBase64 ?: "")
            }
            val msg = PeerMessage(
                type = "presence",
                senderId = user.id,
                senderName = user.fullName,
                senderUsername = user.username,
                content = payload.toString()
            )
            publishViaNostr(msg)
        } catch (e: Exception) {
            Log.w("PeerViewModel", "publishPresenceMessage error: ${e.message}")
        }
    }


    private fun startPresenceHeartbeatLoop() {
        if (presenceHeartbeatJob?.isActive == true) return
        val capturedEpoch = sessionEpoch.get()
        val capturedPubkey = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        presenceHeartbeatJob = viewModelScope.launch(Dispatchers.IO) {
            Log.i("PRESENCE_LOGOUT", "[PRESENCE_LOGOUT] heartbeat_loop_start epoch=$capturedEpoch pk=${capturedPubkey.take(8)}")
            while (isActive) {
                delay(30_000L) // Heartbeat 30 detik
                if (isStaleSession(capturedEpoch, capturedPubkey)) {
                    Log.i("PRESENCE_LOGOUT", "[PRESENCE_LOGOUT] heartbeat_loop_stop_stale epoch=$capturedEpoch pk=${capturedPubkey.take(8)}")
                    break
                }
                if (_currentUser.value != null && _isOnlineConnected.value) {
                    publishPresenceStatus(force = false)
                }
                // Evaluasi TTL remote users (2.5 menit / 150 detik)
                val now = System.currentTimeMillis()
                var modified = false
                cachedRemoteUsers = cachedRemoteUsers.map { u ->
                    if (u.isOnline && u.lastHeartbeatTimestamp > 0L && (now - u.lastHeartbeatTimestamp) > OnlineStatusState.TTL_MS) {
                        modified = true
                        u.copy(isOnline = false, presenceState = "offline")
                    } else {
                        u
                    }
                }
                if (modified) {
                    withContext(Dispatchers.Main) {
                        mergePeersAndFriends()
                    }
                }
            }
        }
    }

    private fun processIncomingNostrPresence(pubkey: String, content: String, createdAtSec: Long) {
        val cleanPubkey = pubkey.trim().lowercase()
        if (cleanPubkey.isEmpty()) return
        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        if (cleanPubkey == myId) return

        val obj = runCatching { JSONObject(content) }.getOrNull()
        val presenceState = obj?.optString("presence", "online_foreground") ?: "online_foreground"
        val statusMessage = obj?.optString("statusMessage", "Online (Nostr)") ?: "Online (Nostr)"
        val rawTs = obj?.optLong("timestamp", 0L)?.takeIf { it > 0L } ?: (createdAtSec * 1000L)
        val now = System.currentTimeMillis()
        val ts = when {
            rawTs > now + 120_000L -> now // clamp clock skew (>120s)
            rawTs <= 0L -> createdAtSec * 1000L
            else -> rawTs
        }
        val isOnline = presenceState != "offline"

        val existing = cachedRemoteUsers.find { it.id.equals(cleanPubkey, true) }
        val prevNostrTs = existing?.lastHeartbeatTimestamp ?: 0L
        if (ts < prevNostrTs && prevNostrTs > 0L) {
            Log.i("PRESENCE_LOGOUT", "[PRESENCE_LOGOUT] ignore_stale_nostr_presence from=${cleanPubkey.take(8)} ts=$ts prev=$prevNostrTs")
            return
        }

        val updated = (existing ?: PeerUser(
            id = cleanPubkey,
            username = "",
            fullName = ""
        )).copy(
            presenceState = presenceState,
            lastHeartbeatTimestamp = ts,
            statusMessage = statusMessage,
            isOnline = isOnline,
            isFriend = cachedFriendIds.contains(cleanPubkey)
        )

        cachedRemoteUsers = cachedRemoteUsers.filterNot { it.id.equals(cleanPubkey, true) } + updated
        if (isOnline) {
            _connectedPeerIds.update { it + cleanPubkey }
        } else {
            _connectedPeerIds.update { it - cleanPubkey }
            typingCleanupJobs.remove(cleanPubkey)?.cancel()
            _typingStatus.update { map -> map + (cleanPubkey to false) }
        }
        mergePeersAndFriends()
        if (shouldFetchProfile(cleanPubkey)) requestKind0Profiles(listOf(cleanPubkey))

    }

    private fun processIncomingNostrProfile(pubkey: String, content: String, createdAt: Long = 0L, source: String = "relay") {
        val cleanPubkey = normalizePubkeyHex(pubkey)
        if (!isHexPubkey64(cleanPubkey)) return
        val myId = normalizePubkeyHex(_currentUser.value?.id.orEmpty())
        val isFromSelf = cleanPubkey == myId
        val obj = runCatching { JSONObject(content) }.getOrNull()
        if (obj == null) {
            logProfileDiag(cleanPubkey, source, "parse_error", false, false, false)
            return
        }

        val nip05 = cleanProfileText(obj.optString("nip05", ""))
        val nameCandidate = pickProfileDisplayName(obj, nip05, cleanPubkey)
        val usernameCandidate = pickProfileUsername(obj, nip05, cleanPubkey)
        val about = cleanProfileText(obj.optString("about", ""))
        val picture = cleanProfileText(obj.optString("picture", "")).ifBlank { null }
        val statusMessage = about.ifBlank { "Online (Nostr)" }

        val hasName = nameCandidate.isNotBlank()
        val hasUsername = usernameCandidate.isNotBlank()
        val hasPicture = !picture.isNullOrBlank()
        logProfileDiag(cleanPubkey, source, if (hasName || hasUsername || hasPicture) "found" else "empty_fields", hasName, hasUsername, hasPicture)

        if (isFromSelf) {
            _currentUser.update { current ->
                current?.copy(
                    username = usernameCandidate.ifBlank { current.username },
                    fullName = nameCandidate.ifBlank { current.fullName },
                    statusMessage = about.ifBlank { current.statusMessage },
                    photoBase64 = picture ?: current.photoBase64,
                    profileCreatedAt = maxOf(current.profileCreatedAt, createdAt)
                ) ?: current
            }
            // keep local prefs in sync only when we actually have values
            val p = prefs.edit()
            if (usernameCandidate.isNotBlank()) p.putString(acctKey("current_username", cleanPubkey), usernameCandidate)
            if (nameCandidate.isNotBlank()) p.putString(acctKey("current_fullname", cleanPubkey), nameCandidate)
            p.apply()
            mergePeersAndFriends()
            return
        }

        val existing = cachedRemoteUsers.find { normalizePubkeyHex(it.id) == cleanPubkey }
        val existingCreatedAt = existing?.profileCreatedAt ?: 0L
        if (createdAt > 0L && existingCreatedAt > 0L && createdAt < existingCreatedAt) {
            logProfileDiag(cleanPubkey, source, "stale_ignored", hasName, hasUsername, hasPicture)
            return
        }

        val mergedName = nameCandidate.ifBlank { existing?.fullName?.takeIf { !isPlaceholderProfileName(it, cleanPubkey) }.orEmpty() }
        val mergedUsername = usernameCandidate.ifBlank { existing?.username?.takeIf { !isPlaceholderProfileName(it, cleanPubkey) }.orEmpty() }
        val mergedPhoto = picture ?: existing?.photoBase64
        val mergedStatus = about.ifBlank { existing?.statusMessage ?: "Online (Nostr)" }

        val merged = (existing ?: PeerUser(
            id = cleanPubkey,
            username = "",
            fullName = "",
            statusMessage = mergedStatus,
            isOnline = false,
            presenceState = "offline",
            lastHeartbeatTimestamp = 0L,
            isFriend = cachedFriendIds.contains(cleanPubkey),
            photoBase64 = mergedPhoto
        )).copy(
            id = cleanPubkey,
            username = mergedUsername,
            fullName = mergedName,
            statusMessage = mergedStatus,
            isFriend = cachedFriendIds.contains(cleanPubkey),
            photoBase64 = mergedPhoto,
            profileCreatedAt = maxOf(existingCreatedAt, createdAt)
        )

        cachedRemoteUsers = cachedRemoteUsers.filterNot { normalizePubkeyHex(it.id) == cleanPubkey } + merged
        mergePeersAndFriends()
    }

    private fun processIncomingNostrContactList(pubkey: String, tagsArr: JSONArray?) {
        val cleanPubkey = pubkey.trim().lowercase()
        if (cleanPubkey.isEmpty()) return
        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        if (cleanPubkey != myId || tagsArr == null) return
        
        val friendPubkeys = mutableSetOf<String>()
        for (i in 0 until tagsArr.length()) {
            val tag = tagsArr.optJSONArray(i) ?: continue
            if (tag.optString(0) == "p") {
                val pHex = tag.optString(1).trim().lowercase()
                if (pHex.isNotEmpty() && pHex != myId) {
                    friendPubkeys.add(pHex)
                }
            }
        }
        if (friendPubkeys.isNotEmpty()) {
            cachedFriendIds = cachedFriendIds + friendPubkeys
            saveFriendsCache(myId, cachedFriendIds)
            mergePeersAndFriends()
        }
    }

    private fun processIncomingNostrGroup(pubkey: String, content: String) {
        val cleanPubkey = pubkey.trim().lowercase()
        if (cleanPubkey.isEmpty()) return
        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val g = ChatGroup.fromJson(content) ?: return
        if (myId.isNotEmpty()) {
            if (deletedGroupIds.contains(g.id)) {
                // Tombstone: grup yang sudah dihapus tidak boleh dihidupkan lagi
                // oleh event metadata grup yang datang belakangan dari relay.
                _chatGroups.update { list -> list.filterNot { it.id == g.id } }
                saveChatGroups()
            } else if (g.memberIds.contains(myId)) {
                _chatGroups.update { list ->
                    val exists = list.any { it.id == g.id }
                    if (exists) list.map { if (it.id == g.id) g else it } else list + g
                }
                saveChatGroups()
            } else {
                _chatGroups.update { list -> list.filterNot { it.id == g.id } }
                saveChatGroups()
            }
        }
    }

    private fun ensureNostrStarted() {
        if (nostrStarted) return
        val user = _currentUser.value ?: return
        nostrStarted = true
        nostrListener?.let { runCatching { nostrClient.removeListener(it) } }
        val listener = object : NostrNativeClient.Listener {
            override fun onEvent(relay: String, eventJson: JSONObject) {
                try {
                    val eventId = eventJson.optString("id", "")
                    if (eventId.isNotEmpty() && !processedEventIds.add(eventId)) {
                        return // duplicate event ignored
                    }
                    val kind = eventJson.optInt("kind", 1)
                    val pubkey = eventJson.optString("pubkey", "").trim().lowercase()
                    val createdAt = eventJson.optLong("created_at", 0L)
                    val content = eventJson.optString("content", "")
                    if (!hasAcceptedAppTag(eventJson)) return

                    Log.d("PeerViewModel", "Diagnostic Event received: kind=$kind pubkey=$pubkey id=$eventId relay=$relay")

                    when (kind) {
                        0 -> processIncomingNostrProfile(pubkey, content, createdAt)
                        3 -> processIncomingNostrContactList(pubkey, eventJson.optJSONArray("tags"))
                        40 -> processIncomingNostrGroup(pubkey, content)
                        30315 -> processIncomingNostrPresence(pubkey, content, createdAt)
                        1 -> {
                            val raw = runCatching { org.json.JSONObject(content) }.getOrNull()
                            val decFn = messageDecryptFn(PeerMessage(type = raw?.optString("type","group").orEmpty(), senderId = raw?.optString("senderId","").orEmpty(), senderName = "", targetId = raw?.optString("targetId","").orEmpty().ifBlank { null }, groupId = raw?.optString("groupId","").orEmpty().ifBlank { null }, content = ""))
                            val msg = PeerMessage.parseJson(content, decryptFn = decFn) ?: return
                            if (isGlobalChatMessage(msg) && !hasGlobalChatTag(eventJson)) return
                            processIncomingMessage(msg)
                        }
                    }
                } catch (e: Exception) {
                    Log.w("PeerViewModel", "Nostr event parse error: ${e.message}")
                }
            }
            override fun onRelayState(relay: String, connected: Boolean) {
                Log.i("PeerViewModel", "Nostr relay $relay connected=$connected")
                val count = nostrClient.connectedCount()
                _nostrRelayCount.value = count
                val hasRelay = count > 0
                val wasReady = _isP2pReady.value
                _isP2pReady.value = hasRelay
                _isOnlineConnected.value = hasRelay
                if (hasRelay && !wasReady) {
                    if (_currentUser.value == null) {
                        Log.i("SESSION_ISO", "[SESSION_ISO] ignore_relay_ready_no_active_session relay=$relay")
                        return
                    }
                    Log.i("Presence", "relay_ready relay=$relay connectedCount=$count -> republish presence")
                    connectToOnlinePeers()
                    publishPresenceStatus(force = true)
                    publishNostrContactList()
                    startPresenceHeartbeatLoop()
                }
            }
        }
        nostrListener = listener
        nostrClient.addListener(listener)
        nostrClient.connect()
        val appTag = NostrSignerManager.APP_TAG
        val globalTag = globalChatTag()
        val since = (System.currentTimeMillis() / 1000L) - (10 * 60) // 10 min skew tolerance
        nostrClient.subscribe("$appTag-app", """{"kinds":[0,1,3,40,30315],"#t":["$appTag","$globalTag"],"since":$since,"limit":200}""")
        nostrClient.subscribe("$appTag-${user.id}", """{"kinds":[0,1,3,40,30315],"#p":["${user.id}"],"since":$since,"limit":200}""")
        startPresenceHeartbeatLoop()
    }

    private fun initPeerEngineIfReady() {
        val user = _currentUser.value ?: return
        ensureNostrStarted()
    }

    private fun connectToOnlinePeers() {
        runCatching { updatePresenceWatchedPeers() }
        if (!_isP2pReady.value) return
        val myId = normalizePubkeyHex(_currentUser.value?.id.orEmpty())
        val onlineIds = cachedRemoteUsers
            .filter { normalizePubkeyHex(it.id) != myId && it.isOnline }
            .map { normalizePubkeyHex(it.id) }
            .toSet()
        if (onlineIds.isNotEmpty()) {
            _connectedPeerIds.update { it + onlineIds }
            mergePeersAndFriends()
        }
        // Fetch missing kind 0 profiles (dedup/cooldown).
        requestKind0Profiles((cachedFriendIds + cachedRemoteUsers.map { it.id } + _peers.value.map { it.id }).filter { it.isNotBlank() })
    }

    private fun loadRegisteredAccounts() {
        val jsonStr = prefs.getString("registered_accounts", null) ?: return
        try {
            val arr = JSONArray(jsonStr)
            val list = mutableListOf<PeerUser>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    PeerUser(
                        id = obj.optString("id"),
                        username = obj.optString("username"),
                        fullName = obj.optString("fullName"),
                        statusMessage = obj.optString("statusMessage", "Online (Nostr)"),
                        isOnline = obj.optBoolean("isOnline", false),
                        isFriend = obj.optBoolean("isFriend", false),
                        photoBase64 = obj.optString("photoBase64", "").ifBlank { null }
                    )
                )
            }
            _registeredAccounts.value = list
        } catch (_: Exception) { /* ignore */ }
    }

    private fun saveRegisteredAccounts(list: List<PeerUser>) {
        try {
            val arr = JSONArray()
            for (u in list) {
                val obj = JSONObject().apply {
                    put("id", u.id)
                    put("username", u.username)
                    put("fullName", u.fullName)
                    put("statusMessage", u.statusMessage)
                    put("isOnline", u.isOnline)
                    put("isFriend", u.isFriend)
                    if (!u.photoBase64.isNullOrBlank()) put("photoBase64", u.photoBase64)
                }
                arr.put(obj)
            }
            prefs.edit().putString("registered_accounts", arr.toString()).apply()
        } catch (_: Exception) { /* ignore */ }
    }

    private fun cacheAccount(user: PeerUser) {
        val updated = _registeredAccounts.value
            .filterNot { it.id == user.id && user.id.isNotBlank() } + user
        _registeredAccounts.value = updated
        saveRegisteredAccounts(updated)
    }

    private fun saveFriendsCache(userId: String, friends: Set<String>) {
        val cleanUserId = userId.trim().lowercase()
        val cleanFriends = friends.map { normalizePubkeyHex(it) }
            .filter { it.isNotBlank() && it != cleanUserId }
            .toSet()
        val key = "friends_$cleanUserId"
        val arr = JSONArray(); cleanFriends.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
        backupFriendsToFirebase(cleanUserId, cleanFriends)
    }

    private fun backupFriendsToFirebase(pubkey: String, friends: Set<String>) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                FirebaseFirestore.getInstance()
                    .collection("users").document(uid)
                    .collection("backups").document("friends")
                    .set(mapOf(
                        "pubkey" to pubkey,
                        "friendPubkeys" to friends.toList(),
                        "updatedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
                    )).await()
            }.onFailure { Log.w("FRIENDS_BACKUP", "Gagal backup daftar teman: ${it.message}") }
        }
    }

    private fun restoreFriendsFromFirebase(pubkey: String) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val data = FirebaseFirestore.getInstance()
                    .collection("users").document(uid)
                    .collection("backups").document("friends")
                    .get().await().data ?: return@runCatching
                val backupPubkey = data["pubkey"] as? String ?: return@runCatching
                if (!backupPubkey.equals(pubkey, ignoreCase = true)) return@runCatching
                val remote = (data["friendPubkeys"] as? List<*>)?.mapNotNull { it as? String }
                    ?.map { normalizePubkeyHex(it) }?.filter { it.isNotBlank() && it != pubkey }?.toSet()
                    ?: emptySet()
                if (remote.isEmpty()) return@runCatching
                cachedFriendIds = cachedFriendIds + remote
                saveFriendsCache(pubkey, cachedFriendIds)
                withContext(Dispatchers.Main) { mergePeersAndFriends() }
            }.onFailure { Log.w("FRIENDS_BACKUP", "Gagal restore daftar teman: ${it.message}") }
        }
    }

    private fun loadFriendsCache(userId: String): Set<String> {
        val key = "friends_${userId.trim().lowercase()}"
        val jsonStr = prefs.getString(key, null) ?: return emptySet()
        return try {
            val arr = JSONArray(jsonStr)
            buildSet { for (i in 0 until arr.length()) arr.optString(i).trim().lowercase().takeIf { it.isNotEmpty() }?.let { add(it) } }
        } catch (e: Exception) { emptySet() }
    }

    private fun saveFriendRequests(userId: String, reqs: List<String>) {
        val key = "friend_reqs_${userId.trim().lowercase()}"
        val clean = reqs.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        val arr = JSONArray(); clean.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun loadFriendRequests(userId: String): List<String> {
        val key = "friend_reqs_${userId.trim().lowercase()}"
        val jsonStr = prefs.getString(key, null) ?: return emptyList()
        return try {
            val arr = JSONArray(jsonStr)
            (0 until arr.length()).map { arr.optString(it).trim().lowercase() }.filter { it.isNotBlank() }.distinct()
        } catch (e: Exception) { emptyList() }
    }

    private fun loadSession() {
        val savedId = prefs.getString("current_user_id", null)?.trim()?.lowercase().orEmpty()
        val isFirebaseFlag = prefs.getBoolean("is_firebase_account", false) || prefs.contains("firebase_uid")
        val isInvalidNostrHex = savedId.isNotEmpty() && (!Regex("^[0-9a-f]{64}$").matches(savedId))

        if (isFirebaseFlag || isInvalidNostrHex) {
            _isLegacyFirebaseAccount.value = true
            return
        }

        if (savedId.isEmpty()) {
            saveSession(null)
            return
        }
        legacyMigrateAccountDataIfNeeded(savedId)
        resetInMemoryStateForAccountSwitch()
        com.sixcy.randooom.notif.ChatNotifications.setActiveAccount(savedId)
        val cached = _registeredAccounts.value.find { it.id.equals(savedId, true) }
        val scopedPhoto = prefs.getString(acctKey("current_photo_base64", savedId), null) ?: cached?.photoBase64
        val user = (cached ?: PeerUser(
            id = savedId,
            username = prefs.getString(acctKey("current_username", savedId), "") ?: "",
            fullName = prefs.getString(acctKey("current_fullname", savedId), "") ?: savedId.take(8),
            statusMessage = prefs.getString(acctKey("current_status", savedId), "Online (Nostr)") ?: "Online (Nostr)",
            isOnline = true,
            photoBase64 = scopedPhoto
        )).copy(id = savedId, isOnline = true, photoBase64 = scopedPhoto)
        cachedFriendIds = loadFriendsCache(savedId)
        restoreFriendsFromFirebase(savedId)
        _friendRequests.value = loadFriendRequests(savedId)
        _currentUser.value = user
        loadChatHistory()
        restoreChatFromFirebase()
        runCatching { loadGroupChatHistory() }
        mergePeersAndFriends()
        filterGroupsForCurrentUser()
        sessionStartedAtMs = System.currentTimeMillis()
        prefs.edit().putLong(acctKey("notif_session_cutoff_ms", savedId), System.currentTimeMillis() - 15_000L).apply()
        bumpSessionEpoch("load_session")
        startDirectoryListeners(savedId)
        setOnlineStatus(true)
        Log.i("SESSION_ISO", "[SESSION_ISO] load_session_done pubkey=" + savedId.take(8) + " epoch=" + sessionEpoch.get())
    }

    fun clearAllApplicationDataAndReset(onDone: () -> Unit) {
        viewModelScope.launch {
            try {
                broadcastProfilePresence(false)
                runCatching { nostrSigner.clearKeys() }
                prefs.edit().clear().commit()
                runCatching { getApplication<android.app.Application>().cacheDir?.deleteRecursively() }
                runCatching { getApplication<android.app.Application>().filesDir?.deleteRecursively() }

                _isP2pReady.value = false
                _connectedPeerIds.value = emptySet()
                _currentUser.value = null
                _isLegacyFirebaseAccount.value = false
                _isOnlineConnected.value = false
                _typingStatus.value = emptyMap()
                _registeredAccounts.value = emptyList()
                _peers.value = emptyList()
                _chatGroups.value = emptyList()
                _groupMessages.value = emptyList()
                _groupChatMessages.value = emptyMap()
                _privateMessages.value = emptyMap()
                cachedRemoteUsers = emptyList()
                cachedFriendIds = emptySet()
            } catch (_: Exception) {
            } finally {
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onDone()
                }
            }
        }
    }

    private fun saveSession(userId: String?) {
        prefs.edit().putString("current_user_id", userId).apply()
    }

    private fun loadChatGroups() {
        // Restore tombstone group ids (grup yang sudah dihapus).
        try {
            val tombStr = prefs.getString(acctKey("deleted_group_ids"), null)
            if (tombStr != null) {
                val arr = JSONArray(tombStr)
                for (i in 0 until arr.length()) {
                    val id = arr.getString(i)
                    if (id.isNotBlank()) deletedGroupIds.add(id)
                }
            }
        } catch (_: Exception) { /* ignore */ }
        val jsonStr = prefs.getString(acctKey("chat_groups"), null) ?: return
        try {
            val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
            val arr = JSONArray(jsonStr)
            val list = (0 until arr.length()).mapNotNull { ChatGroup.fromJson(arr.getString(it)) }
            val visible = if (myId.isNotEmpty()) list.filter { it.memberIds.contains(myId) } else list
            _chatGroups.value = visible.filter { !deletedGroupIds.contains(it.id) }
        } catch (_: Exception) { /* ignore */ }
    }

    private fun addDeletedGroupId(groupId: String) {
        if (groupId.isBlank()) return
        deletedGroupIds.add(groupId)
        try {
            val arr = JSONArray()
            deletedGroupIds.forEach { arr.put(it) }
            prefs.edit().putString(acctKey("deleted_group_ids"), arr.toString()).apply()
        } catch (_: Exception) { /* ignore */ }
    }

    private fun filterGroupsForCurrentUser() {
        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        if (myId.isEmpty()) return
        val current = _chatGroups.value
        val filtered = current.filter { it.memberIds.contains(myId) }
        if (filtered.size != current.size) {
            _chatGroups.value = filtered
            saveChatGroups()
        }
    }

    private fun saveChatGroups() {
        try {
            val arr = JSONArray(); _chatGroups.value.forEach { arr.put(it.toJson()) }
            prefs.edit().putString(acctKey("chat_groups"), arr.toString()).apply()
        } catch (_: Exception) { /* ignore */ }
    }

    private fun loadGroupChatHistory() {
        val jsonStr = prefs.getString(acctKey("group_chat_messages"), null) ?: return
        try {
            val root = JSONObject(jsonStr)
            val map = mutableMapOf<String, List<PeerMessage>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val groupId = keys.next()
                val arr = root.optJSONArray(groupId) ?: continue
                val raw = (0 until arr.length()).mapNotNull { PeerMessage.parseJson(arr.getString(it)) }
                val deduped = raw.fold(mutableListOf<PeerMessage>()) { acc, msg ->
                    val (merged, _) = mergeGroupMessages(acc, msg)
                    acc.clear(); acc.addAll(merged); acc
                }
                if (deduped.isNotEmpty()) map[groupId] = deduped
            }
            _groupChatMessages.value = map
        } catch (e: Exception) {
            Log.w("PeerViewModel", "loadGroupChatHistory failed: ${e.message}")
        }
    }

    private fun saveGroupChatHistory() {
        try {
            val root = JSONObject()
            _groupChatMessages.value.forEach { (groupId, list) ->
                val arr = JSONArray(); list.takeLast(300).forEach { arr.put(it.toJson()) }; root.put(groupId, arr)
            }
            prefs.edit().putString(acctKey("group_chat_messages"), root.toString()).apply()
        } catch (_: Exception) { /* ignore */ }
    }

    private fun loadChatHistory() {
        val groupJson = prefs.getString(acctKey("group_messages"), null)
        if (groupJson != null) {
            try {
                val arr = JSONArray(groupJson)
                val list = mutableListOf<PeerMessage>()
                for (i in 0 until arr.length()) { PeerMessage.parseJson(arr.getString(i))?.let { list.add(it) } }
                _groupMessages.value = list.distinctBy { it.id }
            } catch (_: Exception) { /* ignore */ }
        }
        val privateJson = prefs.getString(acctKey("private_messages"), null)
        if (privateJson != null) {
            try {
                val obj = JSONObject(privateJson)
                val map = mutableMapOf<String, List<PeerMessage>>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val friendId = keys.next()
                    val arr = obj.getJSONArray(friendId)
                    val list = mutableListOf<PeerMessage>()
                    for (i in 0 until arr.length()) { PeerMessage.parseJson(arr.getString(i))?.let { list.add(it) } }
                    map[friendId] = list.distinctBy { it.id }
                }
                _privateMessages.value = map
            } catch (_: Exception) { /* ignore */ }
        }
        val archived = prefs.getStringSet(acctKey("archived_private_chats"), emptySet()) ?: emptySet()
        _archivedPrivateChats.value = archived.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        val blocked = prefs.getStringSet(acctKey("blocked_user_ids"), emptySet()) ?: emptySet()
        _blockedUserIds.value = blocked.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()

        val metaJson = prefs.getString(acctKey("chat_metadata_json"), null)
        if (metaJson != null) {
            try {
                val obj = JSONObject(metaJson)
                val map = mutableMapOf<String, ChatThreadMetadata>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    map[k] = ChatThreadMetadata.fromJson(obj.getString(k))
                }
                _chatMetadata.value = map
            } catch (_: Exception) { /* ignore */ }
        }
    }

    private fun saveChatHistory() {
        try {
            val groupArr = JSONArray()
            for (msg in _groupMessages.value.takeLast(300)) { groupArr.put(msg.toJson()) }
            prefs.edit().putString(acctKey("group_messages"), groupArr.toString()).apply()
            val privateObj = JSONObject()
            for ((friendId, list) in _privateMessages.value) {
                val arr = JSONArray(); for (msg in list.takeLast(300)) { arr.put(msg.toJson()) }; privateObj.put(friendId, arr)
            }
            val metaObj = JSONObject()
            for ((friendId, meta) in _chatMetadata.value) {
                metaObj.put(friendId, meta.toJson())
            }
            prefs.edit()
                .putString(acctKey("private_messages"), privateObj.toString())
                .putString(acctKey("chat_metadata_json"), metaObj.toString())
                .putStringSet(acctKey("archived_private_chats"), _archivedPrivateChats.value)
                .putStringSet(acctKey("blocked_user_ids"), _blockedUserIds.value)
                .apply()
            backupChatToFirebase(groupArr.toString(), privateObj.toString(), metaObj.toString())
        } catch (_: Exception) { /* ignore */ }
    }

    private fun backupChatToFirebase(groupMessages: String, privateMessages: String, metadata: String) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                FirebaseFirestore.getInstance().collection("users").document(uid)
                    .collection("backups").document("chat")
                    .set(mapOf(
                        "groupMessages" to groupMessages,
                        "privateMessages" to privateMessages,
                        "metadata" to metadata,
                        "updatedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
                    )).await()
            }.onFailure { Log.w("CHAT_BACKUP", "Gagal backup chat: ${it.message}") }
        }
    }

    private fun restoreChatFromFirebase() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val data = FirebaseFirestore.getInstance().collection("users").document(uid)
                    .collection("backups").document("chat").get().await().data ?: return@runCatching
                val group = data["groupMessages"] as? String
                val private = data["privateMessages"] as? String
                if (group.isNullOrBlank() || private.isNullOrBlank()) return@runCatching
                if (_groupMessages.value.isEmpty()) {
                    val arr = JSONArray(group)
                    _groupMessages.value = (0 until arr.length()).mapNotNull { PeerMessage.parseJson(arr.getString(it)) }.distinctBy { it.id }
                }
                if (_privateMessages.value.isEmpty()) {
                    val obj = JSONObject(private)
                    val restored = mutableMapOf<String, List<PeerMessage>>()
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val arr = obj.getJSONArray(key)
                        restored[key] = (0 until arr.length()).mapNotNull { PeerMessage.parseJson(arr.getString(it)) }.distinctBy { it.id }
                    }
                    _privateMessages.value = restored
                }
                withContext(Dispatchers.Main) { saveChatHistory() }
            }.onFailure { Log.w("CHAT_BACKUP", "Gagal restore chat: ${it.message}") }
        }
    }

    private fun mergePeersAndFriends() {
        val myId = _currentUser.value?.id?.trim()?.lowercase()
        val activeIds = _connectedPeerIds.value
        val blocked = _blockedUserIds.value
        val byId = LinkedHashMap<String, PeerUser>()
        for (u in cachedRemoteUsers) {
            val uid = normalizePubkeyHex(u.id)
            if (uid.isEmpty() || uid == myId || uid in blocked) continue
            val safeName = u.fullName.takeIf { !isPlaceholderProfileName(it, uid) }.orEmpty().ifBlank { shortNpub(uid) }
            val safeUser = u.username.takeIf { !isPlaceholderProfileName(it, uid) }.orEmpty()
            byId[uid] = u.copy(
                id = uid,
                fullName = safeName,
                username = safeUser,
                isFriend = cachedFriendIds.contains(uid),
                isOnline = u.isOnline
            )
        }
        for (existing in _peers.value) {
            val eid = existing.id.trim().lowercase()
            if (eid.isEmpty() || eid == myId || eid in blocked || byId.containsKey(eid)) continue
            if (activeIds.contains(eid) || cachedFriendIds.contains(eid)) {
                byId[eid] = existing.copy(id = eid, isFriend = cachedFriendIds.contains(eid))
            }
        }
        for (friendId in cachedFriendIds) {
            val fid = normalizePubkeyHex(friendId)
            if (fid.isEmpty() || fid == myId || fid in blocked || byId.containsKey(fid)) continue
            byId[fid] = PeerUser(id = fid, username = "", fullName = shortNpub(fid), statusMessage = "Memuat profil...", isOnline = false, isFriend = true)
        }
        val merged = byId.values.sortedWith(
            compareByDescending<PeerUser> { activeIds.contains(normalizePubkeyHex(it.id)) }
                .thenByDescending { it.isFriend }
                .thenByDescending { it.isOnline }
                .thenBy { (it.fullName.ifBlank { it.username }).lowercase() }
        )
        _peers.value = merged
        // Batch request missing kind 0 profiles (dedup/cooldown inside).
        requestKind0Profiles(merged.map { it.id })
    }

    private fun startDirectoryListeners(userId: String) {
        // Nostr-only: no server listeners. Presence comes from profile messages.
        // Request peers to announce themselves.
        broadcastProfilePresence(online = true)
    }

    private fun stopDirectoryListeners() { /* no-op for Nostr */ }

    private fun broadcastProfilePresence(online: Boolean) {
        publishNostrProfileMetadata(online)
        publishPresenceStatus(force = true)
    }

    fun isUsernameAvailable(username: String): Boolean {
        val clean = username.trim().lowercase()
        if (clean.isEmpty()) return false
        val takenInRemote = cachedRemoteUsers.any { it.username.equals(clean, ignoreCase = true) && it.id != _currentUser.value?.id }
        val takenInCurrent = _currentUser.value?.username?.equals(clean, ignoreCase = true) == true
        return !(takenInRemote || takenInCurrent)
    }

    fun getNostrPublicKey(): String = runCatching { nostrSigner.npub() }.getOrDefault("")
    fun getNostrSecretKey(): String = runCatching { nostrSigner.nsec().orEmpty() }.getOrDefault("")

    suspend fun createEncryptedNsecBackup(password: String): String {
        if (!_isCreatingBackup.compareAndSet(false, true)) error("Proses cadangan sedang berjalan.")
        try {
            val privHex = nostrSigner.privKeyHex().orEmpty()
            require(privHex.isNotBlank()) { "Kunci akun belum tersedia." }
            require(password.length >= 8) { "Password akun minimal 8 karakter." }
            val logN = com.sixcy.randooom.nostr.KeyEncryption.recommendedLogN(getApplication())
            val ncrypt = com.sixcy.randooom.nostr.KeyEncryption.encryptPrivKeyHexToNip49(privHex, password.toCharArray(), logN)
            val user = _currentUser.value
            val backup = com.sixcy.randooom.nostr.NostrBackupFile(
                pubkeyHex = nostrSigner.pubKeyHex(),
                npub = nostrSigner.npub(),
                ncryptsec = ncrypt,
                displayName = user?.fullName ?: user?.username.orEmpty()
            )
            val json = backup.toJson()
            prefs.edit()
                .remove("last_backup_payload")
                .putLong("last_backup_at", System.currentTimeMillis())
                .putString("last_backup_filename", com.sixcy.randooom.nostr.NostrBackupFile.defaultFileName(backup.displayName, backup.pubkeyHex))
                .putBoolean("needs_rebackup", false)
                .apply()
            return json
        } finally {
            _isCreatingBackup.value = false
        }
    }

    fun getBackupFileName(): String {
        val user = _currentUser.value
        val name = user?.fullName ?: user?.username ?: "akun"
        val pub = runCatching { nostrSigner.pubKeyHex() }.getOrDefault("000000")
        return com.sixcy.randooom.nostr.NostrBackupFile.defaultFileName(name, pub)
    }

    fun parseBackupPreview(payload: String): Pair<String, String>? {
        return runCatching {
            val f = com.sixcy.randooom.nostr.NostrBackupFile.parse(payload.trim())
            (f.displayName.ifBlank { "Akun Randooom" }) to com.sixcy.randooom.nostr.NostrBackupFile.shortTag(f.pubkeyHex)
        }.getOrNull()
    }

    fun restoreFromEncryptedNsec(payload: String, password: String, fullName: String, username: String, onResult: (Boolean, String?) -> Unit) {
        if (!_isRestoringBackup.compareAndSet(false, true)) {
            onResult(false, "Pemulihan sedang diproses. Tunggu sebentar.")
            return
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val passwordChars = password.toCharArray()
            var privBytes: ByteArray? = null
            try {
                val trimmed = payload.trim()
                val backup = runCatching { com.sixcy.randooom.nostr.NostrBackupFile.parse(trimmed) }.getOrNull()
                val ncrypt = backup?.ncryptsec ?: trimmed
                val hex = com.sixcy.randooom.nostr.KeyEncryption.decryptToPrivKeyHex(ncrypt, passwordChars, getApplication())
                privBytes = com.sixcy.randooom.nostr.Nip19.hexToBytes(hex)
                val kp = com.vitorpamplona.quartz.nip01Core.crypto.KeyPair(privBytes, ByteArray(0), true)
                val derivedPub = com.sixcy.randooom.nostr.Nip19.bytesToHex(kp.pubKey)
                if (backup != null) {
                    require(derivedPub.equals(backup.pubkeyHex, ignoreCase = true)) { "File cadangan rusak atau isinya tidak cocok." }
                }
                val name = fullName.trim().ifBlank { backup?.displayName?.ifBlank { "Pengguna Randooom" } ?: "Pengguna Randooom" }
                val user = username.trim().lowercase().ifBlank { "user_${derivedPub.take(6)}" }
                require(name.isNotBlank()) { "Nama tampilan tidak valid." }
                require(user.length >= 3) { "Username tidak valid." }
                nostrSigner.importPrivateKeyHex(hex)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    createOrLoginProfile(name, user, onResult)
                }
            } catch (_: OutOfMemoryError) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onResult(false, "Memori perangkat sedang penuh. Tutup aplikasi lain lalu coba lagi.")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                val friendly = when {
                    msg.contains("Memori perangkat", true) -> msg
                    msg.contains("tidak cocok", true) || msg.contains("rusak", true) || msg.contains("membutuhkan memori", true) -> msg
                    msg.contains("dikenali", true) || msg.contains("tidak valid", true) || msg.contains("belum didukung", true) -> "File cadangan tidak valid."
                    msg.contains("Password salah", true) -> "Password salah. Pastikan huruf besar dan kecil sudah sesuai."
                    else -> "Password salah. Pastikan huruf besar dan kecil sudah sesuai."
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onResult(false, friendly) }
            } finally {
                passwordChars.fill('\u0000')
                privBytes?.fill(0)
                _isRestoringBackup.value = false
            }
        }
    }

    /**
     * Dipanggil setelah login Firebase berhasil.
     * - Mengikat sesi lokal ke UID Firebase (penyimpanan Nostr lokal per UID).
     * - Membuat/memuat identitas Nostr lokal secara otomatis (tanpa menampilkan kunci ke user).
     * - Memuat profil lokal & menghubungkan presence/chat.
     */
    fun nostrSignerSwitchAccount(firebaseUid: String) {
        nostrSigner.switchAccount(firebaseUid)
    }

    fun generateNostrKeyMaterial(): Pair<String, String> = nostrSigner.generateKeyMaterial()

    fun getLocalNpubOrEmpty(): String = runCatching { nostrSigner.npub() }.getOrDefault("")
    fun getLocalNsecOrNull(): String? = runCatching { nostrSigner.nsec() }.getOrNull()

    fun importNsecOrHexForUid(firebaseUid: String, nsecOrHex: String): String =
        nostrSigner.importNsecOrHexForUid(firebaseUid, nsecOrHex)

    suspend fun bindFirebaseSessionAwait(firebaseUid: String, displayName: String, email: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            withContext(Dispatchers.Main) { bindFirebaseSession(firebaseUid, displayName, email) }
            val uid = firebaseUid.trim()
            val npub = runCatching { nostrSigner.npub() }.getOrDefault("")
            if (uid.isNotBlank() && npub.isNotBlank()) {
                runCatching { backend.registerFirebaseBinding(uid = uid, npub = npub, displayName = displayName, email = email) }.getOrThrow()
            }
        }
    }

    fun bindFirebaseSession(firebaseUid: String, displayName: String, email: String) {
        val uid = firebaseUid.trim()
        if (uid.isBlank()) return
        val previousUid = prefs.getString("firebase_active_uid", null)
        if (previousUid != null && previousUid != uid) {
            // Ganti akun Firebase: bersihkan state in-memory akun sebelumnya.
            resetInMemoryStateForAccountSwitch()
        }
        prefs.edit().putString("firebase_active_uid", uid).apply()
        runCatching { nostrSigner.switchAccount(uid) }

        val pubkeyHex = runCatching { nostrSigner.pubKeyHex() }.getOrDefault("")
        if (pubkeyHex.isBlank()) {
            android.util.Log.w("AUTH_GATE", "bindFirebaseSession: kunci lokal belum siap; menunggu gate")
            return
        }

        val existing = _currentUser.value
        if (existing != null && existing.id.equals(pubkeyHex, true)) {
            // Sudah sesi yang sama.
            val fbName = displayName.trim()
            if (fbName.isNotBlank() && existing.fullName.isBlank()) {
                updateFullName(fbName)
            } else {
                // pastikan profil tetap terpublikasi
                broadcastProfilePresence(true)
            }
            restoreFriendsFromFirebase(existing.id)
            return
        }

        val acctName = prefs.getString(acctKey("current_fullname", pubkeyHex), null)?.trim().orEmpty()
        val acctStatus = prefs.getString(acctKey("current_status", pubkeyHex), null)?.trim().orEmpty()
        val acctPhoto = prefs.getString(acctKey("current_photo_base64", pubkeyHex), null)
        val name = when {
            acctName.isNotBlank() -> acctName
            displayName.isNotBlank() -> displayName.trim()
            email.isNotBlank() -> email.substringBefore('@')
            else -> "Pengguna Randooom 2.0"
        }
        val username = prefs.getString(acctKey("current_username", pubkeyHex), null)?.trim().orEmpty()
            .ifBlank { pubkeyHex.take(8) }

        val user = PeerUser(
            id = pubkeyHex,
            username = username,
            fullName = name,
            statusMessage = acctStatus,
            isOnline = true,
            photoBase64 = acctPhoto
        )
        _currentUser.value = user
        cacheAccount(user)
        prefs.edit()
            .putString("current_user_id", pubkeyHex)
            .putString(acctKey("current_fullname", pubkeyHex), name)
            .putString(acctKey("current_username", pubkeyHex), username)
            .apply()

        _friendRequests.value = loadFriendRequests(pubkeyHex)
        loadChatHistory()
        restoreChatFromFirebase()
        loadChatGroups()
        loadGroupChatHistory()
        initPeerEngineIfReady()
        connectToOnlinePeers()
        broadcastProfilePresence(true)

        // Best-effort: catat binding uid<->npub ke backend (tanpa nsec)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { backend.registerFirebaseBinding(uid = uid, npub = nostrSigner.npub(), displayName = name, email = email) }
        }
    }

    fun getFirebaseActiveUid(): String? = prefs.getString("firebase_active_uid", null)

    fun hasLocalNostrKeyForUid(firebaseUid: String): Boolean {
        return runCatching { nostrSigner.hasLocalKeyForUid(firebaseUid) }.getOrDefault(false)
    }

    fun isRestoreDecisionDone(firebaseUid: String): Boolean {
        return prefs.getBoolean("restore_decision_done_$firebaseUid", false)
    }

    fun markRestoreDecisionDone(firebaseUid: String) {
        prefs.edit().putBoolean("restore_decision_done_$firebaseUid", true).apply()
    }

    suspend fun restoreAccountFromDrivePayload(
        firebaseUid: String,
        passphrase: CharArray,
        rawPayload: String,
        email: String,
        displayName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = firebaseUid.trim()
            require(uid.isNotBlank()) { "Sesi akun tidak valid." }
            val decrypted = com.sixcy.randooom.backup.BackupEncryptionV2.decryptBackup(passphrase, rawPayload)
            val ncryptsec = decrypted.optString("ncryptsec", "").trim()
            require(ncryptsec.isNotBlank()) { "File cadangan tidak berisi kunci akun yang valid." }

            // Dekripsi ncryptsec (NIP-49) dengan kata sandi yang sama.
            val privHex = com.sixcy.randooom.nostr.KeyEncryption.decryptToPrivKeyHex(ncryptsec, passphrase, getApplication())
            require(privHex.isNotBlank()) { "Kunci akun tidak valid." }

            // Validasi/import atomik ke namespace UID Firebase.
            nostrSigner.importPrivateKeyHexForUid(uid, privHex)

            // Tentukan pubkey hasil impor.
            // switchAccount akan memuat kunci yang sudah tersimpan (tidak membuat baru).
            nostrSigner.switchAccount(uid)
            val pubkeyHex = nostrSigner.pubKeyHex().trim().lowercase()
            require(pubkeyHex.isNotBlank()) { "Gagal memuat akun hasil pemulihan." }

            // Terapkan snapshot profil/chat ke prefs lokal untuk pubkey ini.
            val restoreResult = com.sixcy.randooom.backup.BackupRestoreManager.restoreFromPayload(
                getApplication(), rawPayload, passphrase, pubkeyHex
            )
            if (!restoreResult.success) error(restoreResult.message)

            // Simpan kata sandi cadangan terenkripsi lokal (Keystore) untuk auto-backup perangkat ini.
            runCatching {
                com.sixcy.randooom.backup.BackupEncryptionV2.saveSecureLocal(getApplication(), pubkeyHex, "autobackup_pass", String(passphrase))
            }

            // Simpan metadata/status lokal.
            getApplication<Application>().getSharedPreferences(com.sixcy.randooom.backup.BackupSnapshotBuilder.PREFS_BACKUP, Context.MODE_PRIVATE).edit()
                .putBoolean(com.sixcy.randooom.backup.BackupSnapshotBuilder.KEY_CONNECTED, true)
                .putString(com.sixcy.randooom.backup.BackupSnapshotBuilder.KEY_STATUS, com.sixcy.randooom.backup.DriveBackupStatus.SUCCESS.name)
                .putLong(com.sixcy.randooom.backup.BackupSnapshotBuilder.KEY_LAST_TIME, System.currentTimeMillis())
                .remove(com.sixcy.randooom.backup.BackupSnapshotBuilder.KEY_LAST_ERROR)
                .apply()
            prefs.edit().putString("firebase_active_uid", uid).apply()
            markRestoreDecisionDone(uid)

            // Bind sesi lokal + backend.
            withContext(Dispatchers.Main) {
                bindFirebaseSession(uid, displayName, email)
            }

            runCatching {
                com.sixcy.randooom.backup.DriveBackupWorker.schedule(getApplication(), pubkeyHex)
            }

            pubkeyHex
        }
    }

    fun createOrLoginProfile(fullName: String, username: String, onResult: (Boolean, String?) -> Unit) {
        val cleanFullName = fullName.trim()
        val cleanUsername = username.trim().lowercase()
        if (cleanFullName.isEmpty() || cleanUsername.isEmpty()) { onResult(false, "Nama dan username wajib diisi."); return }
        if (cleanUsername.length < 3 || !cleanUsername.matches(Regex("^[a-z0-9_]+$"))) { onResult(false, "Username minimal 3 karakter (huruf kecil, angka, atau garis bawah)."); return }
        val pubKey = try { nostrSigner.pubKeyHex().trim().lowercase() } catch (e: Exception) { onResult(false, "Gagal memuat kunci Nostr: ${e.message}"); return }
        val user = PeerUser(
            id = pubKey,
            username = cleanUsername,
            fullName = cleanFullName,
            statusMessage = "Online (Nostr)",
            isOnline = true,
            photoBase64 = prefs.getString(acctKey("current_photo_base64", pubKey), null)
        )
        val previous = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val oldFcmToken = runCatching {
            getApplication<Application>().getSharedPreferences("randooom_fcm", Context.MODE_PRIVATE).getString("fcm_token", null)
        }.getOrNull()
        if (previous.isNotEmpty() && previous != pubKey) {
            // Account switch: stop old sockets/calls, delete old token binding, then clear in-memory state.
            runCatching { com.sixcy.randooom.notif.CallForegroundService.stop(getApplication()) }
            runCatching { presenceSocketClient.disconnectOwner(sendOffline = true) }
            runCatching { presenceSocketClient.closeAll() }
            runCatching { randomRoomSocketClient.closeAll() }
            // backend presence WS is source of truth
            runCatching { /* legacy group call removed */ }
            runCatching { liveKitCallManager.disconnect() }
            if (!oldFcmToken.isNullOrBlank()) {
                runCatching { kotlinx.coroutines.runBlocking(Dispatchers.IO) { backend.deleteFcmToken(oldFcmToken) } }
            }
            bumpSessionEpoch("account_switch")
            resetInMemoryStateForAccountSwitch()
            runCatching { com.sixcy.randooom.notif.ChatNotifications.clearAllUnread(getApplication()) }
        } else {
            resetInMemoryStateForAccountSwitch()
        }
        legacyMigrateAccountDataIfNeeded(pubKey)
        com.sixcy.randooom.notif.ChatNotifications.setActiveAccount(pubKey)
        cacheAccount(user)
        cachedFriendIds = loadFriendsCache(pubKey)
        restoreFriendsFromFirebase(pubKey)
        _friendRequests.value = loadFriendRequests(pubKey)
        _currentUser.value = user
        val existingCreated = prefs.getLong(acctKey("account_created_at", pubKey), 0L)
        if (existingCreated <= 0L) {
            prefs.edit().putLong(acctKey("account_created_at", pubKey), System.currentTimeMillis()).apply()
        }
        prefs.edit().putString("current_user_id", pubKey).putString(acctKey("current_username", pubKey), cleanUsername).putString(acctKey("current_fullname", pubKey), cleanFullName).apply()
        saveSession(pubKey)
        loadChatHistory()
        restoreChatFromFirebase()
        runCatching { loadGroupChatHistory() }
        mergePeersAndFriends()
        filterGroupsForCurrentUser()
        sessionStartedAtMs = System.currentTimeMillis()
        prefs.edit().putLong(acctKey("notif_session_cutoff_ms", pubKey), System.currentTimeMillis() - 15_000L).apply()
        bumpSessionEpoch("account_login")
        initPeerEngineIfReady()
        ensureBackendPresenceStarted("login")
        registerFcmTokenIfPossible(oldPubkey = previous.takeIf { it.isNotBlank() && it != pubKey })
        broadcastProfilePresence(true)
        Log.i("SESSION_ISO", "[SESSION_ISO] login_done pubkey=" + pubKey.take(8) + " epoch=" + sessionEpoch.get())
        onResult(true, null)
    }

    // Legacy helper names
    fun registerUser(fullName: String, username: String, email: String, password: String, onResult: (Boolean, String?) -> Unit) = createOrLoginProfile(fullName, username, onResult)

    fun setOnlineStatus(online: Boolean) {
        val user = _currentUser.value ?: return
        val visibleOnline = online && prefs.getBoolean("privacy_show_online", true)
        _currentUser.value = user.copy(isOnline = visibleOnline)
        if (visibleOnline) {
            initPeerEngineIfReady()
            connectToOnlinePeers()
            startPresenceHeartbeatLoop()
        }
        publishPresenceStatus(force = true)
    }

    fun logoutUser() {
        isLoggingOut = true
        try {
        val oldUser = _currentUser.value
        val oldPubkey = oldUser?.id?.trim()?.lowercase().orEmpty()
        val capturedEpoch = bumpSessionEpoch("logout")
        Log.i("PRESENCE_LOGOUT", "[PRESENCE_LOGOUT] start old=${oldPubkey.take(8)} epoch=$capturedEpoch")

        // 1) Tandai offline secara sinkron dengan kunci akun lama SEBELUM koneksi diputus.
        val signedOfflineEvent = if (oldUser != null) {
            runCatching {
                nostrSigner.signPresenceEvent(
                    presenceState = "offline",
                    statusMessage = "Offline"
                )
            }.onFailure {
                Log.w("PRESENCE_LOGOUT", "[PRESENCE_LOGOUT] offline_sign_failed old=${oldPubkey.take(8)} err=${it.message}")
            }.getOrNull()
        } else null
        if (signedOfflineEvent != null) {
            nostrClient.markDiagnosticEvent(signedOfflineEvent.optString("id"), "logout_offline_old=${oldPubkey.take(8)}")
            val waitLatch = java.util.concurrent.CountDownLatch(1)
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val res = runCatching { nostrClient.publishAndAwaitOk(signedOfflineEvent, timeoutMs = 1800L) }.getOrNull()
                    val okCount = res?.values?.count { it.accepted } ?: 0
                    val total = res?.size ?: 0
                    Log.i("PRESENCE_LOGOUT", "[PRESENCE_LOGOUT] nostr_offline old=${oldPubkey.take(8)} ok=$okCount/$total relays=${res?.keys?.joinToString(",") { it.substringAfterLast('/') } ?: "-"}")
                    kotlinx.coroutines.delay(1200)
                } finally {
                    waitLatch.countDown()
                }
            }
            runCatching { waitLatch.await(2200, java.util.concurrent.TimeUnit.MILLISECONDS) }
        } else {
            Log.w("PRESENCE_LOGOUT", "[PRESENCE_LOGOUT] skip_signed_offline old=${oldPubkey.take(8)} hasUser=${oldUser != null}")
        }

        // 2) Stop active calls first (LiveKit/legacy) before tearing down network/auth.
        runCatching { /* legacy group call removed */ }
        runCatching { liveKitCallManager.disconnect() }
        runCatching { com.sixcy.randooom.notif.CallForegroundService.stop(getApplication()) }
        runCatching { com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication()) }

        // 2b0) Stop auto-backup for old account and clear local backup secret/UI state.
        if (oldPubkey.isNotBlank()) {
            runCatching { com.sixcy.randooom.backup.DriveBackupWorker.cancel(getApplication(), oldPubkey) }
            runCatching { com.sixcy.randooom.backup.BackupEncryptionV2.removeSecureLocal(getApplication(), oldPubkey, "autobackup_pass") }
            runCatching {
                getApplication<Application>().getSharedPreferences(com.sixcy.randooom.backup.BackupSnapshotBuilder.PREFS_BACKUP, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(com.sixcy.randooom.backup.BackupSnapshotBuilder.KEY_AUTO_ENABLED, false)
                    .putString(com.sixcy.randooom.backup.BackupSnapshotBuilder.KEY_STATUS, com.sixcy.randooom.backup.DriveBackupStatus.IDLE.name)
                    .remove(com.sixcy.randooom.backup.BackupSnapshotBuilder.KEY_LAST_ERROR)
                    .apply()
            }
        }

        if (oldPubkey.isNotBlank()) {
            runCatching { groupKeyManager.clearForAccount(oldPubkey) }
            runCatching { MediaStorageHelper.clearDecryptedTempForAccount(getApplication(), oldPubkey) }
        }

        // 2b) Delete FCM token on backend using OLD account NIP-98 auth (before key clear).
        val fcmToken = runCatching {
            getApplication<Application>().getSharedPreferences("randooom_fcm", Context.MODE_PRIVATE).getString("fcm_token", null)
        }.getOrNull()
        if (!fcmToken.isNullOrBlank()) {
            runCatching { kotlinx.coroutines.runBlocking(Dispatchers.IO) { backend.deleteFcmToken(fcmToken) } }
                .onFailure { Log.w("PRESENCE_LOGOUT", "[PRESENCE_LOGOUT] deleteFcmToken failed old=${oldPubkey.take(8)} err=${it.message}") }
        }

        // 2c) Stop all old session jobs/timers/subscriptions/calls/DCs and close sockets.
        presenceHeartbeatJob?.cancel(); presenceHeartbeatJob = null
        stopDirectoryListeners()
        runCatching { presenceSocketClient.disconnectOwner(sendOffline = true) }
        runCatching { presenceSocketClient.closeAll() }
        runCatching { randomRoomSocketClient.closeAll() }
        // backend presence WS is source of truth
        nostrListener?.let { runCatching { nostrClient.removeListener(it) } }
        nostrListener = null
        nostrStarted = false
        runCatching { nostrClient.close(clearQueues = true) }
        Log.i("PRESENCE_LOGOUT", "[PRESENCE_LOGOUT] stopped listeners+heartbeat+nostr+calls+webrtc+backend old=${oldPubkey.take(8)}")

        // 3) Clear only the active session. Keep the Nostr identity so the same
        // account gets the same pubkey and can read its persisted friends cache
        // after signing in again. Full reset still clears keys in
        // clearAllApplicationDataAndReset().
        prefs.edit()
            .remove("current_user_id")
            .putLong(acctKey("notif_session_cutoff_ms", oldPubkey), System.currentTimeMillis())
            .apply()
        runCatching { com.sixcy.randooom.notif.ChatNotifications.clearAllUnread(getApplication()) }
        com.sixcy.randooom.notif.ChatNotifications.setActiveAccount(null)
        saveSession(null)
        resetInMemoryStateForAccountSwitch()
        _isP2pReady.value = false
        _isOnlineConnected.value = false
        _connectedPeerIds.value = emptySet()
        _currentUser.value = null

        // 4) Ensure no stale heartbeat can resurrect old presence
        bumpSessionEpoch("logout_cleanup")
        Log.i("PRESENCE_LOGOUT", "[PRESENCE_LOGOUT] done old=${oldPubkey.take(8)} newEpoch=${sessionEpoch.get()}")
        } finally {
            isLoggingOut = false
        }
    }

    fun updateStatusMessage(newStatus: String) {
        val user = _currentUser.value ?: return
        val cleanStatus = newStatus.trim()
        val updated = user.copy(statusMessage = cleanStatus)
        _currentUser.value = updated
        cacheAccount(updated)
        prefs.edit().putString(acctKey("current_status"), cleanStatus).apply()
        broadcastProfilePresence(true)
    }

    fun updateFullName(fullName: String) {
        val user = _currentUser.value ?: return
        val cleanName = fullName.trim()
        if (cleanName.isEmpty()) return
        val updated = user.copy(fullName = cleanName)
        _currentUser.value = updated
        cacheAccount(updated)
        prefs.edit().putString(acctKey("current_fullname"), cleanName).apply()
        broadcastProfilePresence(true)

        // Sinkronkan nama ke Firebase Auth & backend binding (best-effort).
        runCatching {
            val fbUser = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
            if (fbUser != null) {
                val req = com.google.firebase.auth.UserProfileChangeRequest.Builder().setDisplayName(cleanName).build()
                fbUser.updateProfile(req)
            }
        }
        val uid = getFirebaseActiveUid()
        if (!uid.isNullOrBlank()) {
            val email = runCatching { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.email.orEmpty() }.getOrDefault("")
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { backend.registerFirebaseBinding(uid = uid, npub = nostrSigner.npub(), displayName = cleanName, email = email) }
            }
        }
    }

    fun updateProfilePhoto(photoBase64: String) {
        val user = _currentUser.value ?: return
        val updated = user.copy(photoBase64 = photoBase64)
        _currentUser.value = updated
        cacheAccount(updated)
        broadcastProfilePresence(true)
    }

    fun addFriend(targetInput: String, onResult: (Boolean, String?) -> Unit) {
        val user = _currentUser.value ?: return
        val resolvedPubkey = resolvePubkeyHex(targetInput)
        if (resolvedPubkey == null) {
            Log.w("PeerViewModel", "addFriend failed: unable to resolve target input '$targetInput'")
            onResult(false, "User '$targetInput' tidak ditemukan. Masukkan npub, pubkey hex 64-karakter, atau username yang valid.")
            return
        }
        val cleanTarget = resolvedPubkey.trim().lowercase()
        if (cleanTarget == user.id.lowercase()) {
            onResult(false, "Tidak dapat menambah diri sendiri.")
            return
        }
        if (cachedFriendIds.contains(cleanTarget)) {
            onResult(false, "Sudah menjadi teman.")
            return
        }

        Log.i("PeerViewModel", "Adding friend: input='$targetInput' resolvedPubkey='$cleanTarget'")

        cachedFriendIds = cachedFriendIds + cleanTarget
        saveFriendsCache(user.id, cachedFriendIds)
        publishNostrContactList()
        _friendRequests.update { it - cleanTarget }
        saveFriendRequests(user.id, _friendRequests.value)
        mergePeersAndFriends()
        connectToPeer(cleanTarget)

        val msg = PeerMessage(
            type = "friend_add",
            senderId = user.id,
            senderName = user.fullName,
            senderUsername = user.username,
            targetId = cleanTarget,
            content = "added"
        )
        publishViaNostr(msg)
        onResult(true, "Berhasil ditambahkan sebagai teman.")
    }


    fun connectToPeer(peerId: String) {
        val cleanId = peerId.trim().lowercase()
        if (cleanId.isEmpty() || cleanId == _currentUser.value?.id?.lowercase()) return
        _connectedPeerIds.update { it + cleanId }
        mergePeersAndFriends()
    }

    private fun flushPendingPrivateMessages(peerId: String) { if (peerId.isBlank()) return }

    private fun addPrivateMessage(friendId: String, msg: PeerMessage): Boolean {
        val key = friendId.trim().lowercase()
        while (true) {
            val cur = _privateMessages.value
            val list = cur[key] ?: emptyList()
            if (list.any { it.id == msg.id }) return false
            val next = cur + (key to (list + msg))
            if (_privateMessages.compareAndSet(cur, next)) return true
        }
    }

    private fun addGlobalGroupMessage(msg: PeerMessage): Boolean {
        while (true) {
            val cur = _groupMessages.value
            if (cur.any { it.id == msg.id }) return false
            if (_groupMessages.compareAndSet(cur, cur + msg)) return true
        }
    }

    private fun canonicalMsgKey(msg: PeerMessage): String {
        val nid = msg.nostrEventId?.trim()?.lowercase().orEmpty()
        if (nid.isNotEmpty()) return "n:$nid"
        return "m:" + msg.id.trim()
    }

    private fun sortMessagesDeterministic(list: List<PeerMessage>): List<PeerMessage> {
        return list.sortedWith(compareBy<PeerMessage> { it.timestamp }.thenBy { (it.nostrEventId ?: it.id).lowercase() })
    }

    private fun mergeGroupMessages(existing: List<PeerMessage>, incoming: PeerMessage): Pair<List<PeerMessage>, Boolean> {
        val inKey = canonicalMsgKey(incoming)
        val idx = existing.indexOfFirst { canonicalMsgKey(it) == inKey || it.id == incoming.id || (!it.nostrEventId.isNullOrBlank() && it.nostrEventId == incoming.nostrEventId) }
        return if (idx >= 0) {
            val old = existing[idx]
            val merged = old.copy(
                msgStatus = when {
                    incoming.msgStatus == "read" -> "read"
                    incoming.msgStatus == "delivered" && old.msgStatus != "read" -> "delivered"
                    else -> old.msgStatus
                },
                nostrEventId = old.nostrEventId ?: incoming.nostrEventId,
                reactions = if (incoming.reactions.isNotEmpty()) incoming.reactions else old.reactions,
                content = old.content.ifBlank { incoming.content }
            )
            val mutable = existing.toMutableList()
            mutable[idx] = merged
            sortMessagesDeterministic(mutable) to false
        } else {
            sortMessagesDeterministic(existing + incoming) to true
        }
    }

    private fun addGroupChatMessage(groupId: String, msg: PeerMessage): Boolean {
        val key = groupId.trim()
        if (key.isEmpty()) return false
        while (true) {
            val cur = _groupChatMessages.value
            val list = cur[key] ?: emptyList()
            val (merged, isNew) = mergeGroupMessages(list, msg)
            val next = cur + (key to merged)
            if (_groupChatMessages.compareAndSet(cur, next)) return isNew
        }
    }

    fun sendGroupMessage(text: String, replyToId: String? = null, replyToName: String? = null, replyToContent: String? = null): Boolean {
        return sendGlobalGroupMessage(type = "group", content = text.trim(), replyToId = replyToId, replyToName = replyToName, replyToContent = replyToContent)
    }

    fun sendGlobalGroupPing() { sendGlobalGroupMessage(type = "ping", content = "CUY!!") }

    fun sendGlobalGroupMedia(type: String, content: String, caption: String = "") {
        val cleanType = when (type) {
            "video" -> "video"
            "audio" -> "audio"
            else -> "image"
        }
        val cleanContent = content.trim(); if (cleanContent.isEmpty()) return
        sendGlobalGroupMessage(type = cleanType, content = cleanContent)
    }

    private fun computeMentions(content: String): List<String> {
        if (content.isBlank() || !content.contains("@")) return emptyList()
        val lower = content.lowercase()
        val me = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val out = linkedSetOf<String>()
        val candidates = (_peers.value + cachedRemoteUsers + listOfNotNull(_currentUser.value))
        for (u in candidates) {
            val pk = normalizePubkeyHex(u.id)
            if (!isHexPubkey64(pk) || pk == me) continue
            val uname = u.username.trim().removePrefix("@").lowercase()
            val nameCompact = u.fullName.trim().lowercase().replace(" ", "_")
            val nameSingle = u.fullName.trim().lowercase()
            val hit = (uname.isNotBlank() && Regex("(^|\\s)@" + Regex.escape(uname) + "(\\b|\\s|$)").containsMatchIn(lower)) ||
                (nameCompact.isNotBlank() && nameCompact.contains("_") && lower.contains("@$nameCompact")) ||
                (nameSingle.isNotBlank() && !nameSingle.contains(" ") && Regex("(^|\\s)@" + Regex.escape(nameSingle) + "(\\b|\\s|$)").containsMatchIn(lower))
            if (hit) out.add(pk)
        }
        return out.toList()
    }

    private fun sendGlobalGroupMessage(type: String, content: String, replyToId: String? = null, replyToName: String? = null, replyToContent: String? = null): Boolean {
        val user = _currentUser.value ?: return false
        val cleanContent = content.trim(); if (cleanContent.isEmpty()) return false
        val mentions = computeMentions(cleanContent)
        val msg = PeerMessage(type = type, senderId = user.id, senderName = user.fullName, senderUsername = user.username, content = cleanContent, replyToId = replyToId, replyToName = replyToName, replyToContent = replyToContent, mentions = mentions)
        if (type == "image" || type == "video") {
            runCatching { MediaStorageHelper.getOrSaveLocalMediaUri(getApplication(), msg.id, type, cleanContent) }
        }
        val added = addGlobalGroupMessage(msg)
        if (added) {
            // Simpan hanya saat list pesan berubah (penambahan valid).
            saveChatHistory()
        }
        val eventId = publishViaNostr(msg)
        if (added && !eventId.isNullOrBlank()) {
            _groupMessages.update { current -> current.map { if (it.id == msg.id) it.copy(nostrEventId = eventId) else it } }
            saveChatHistory()
        }
        return true
    }

    fun createGroup(name: String, memberIds: List<String>, onResult: (Boolean, String?) -> Unit) {
        val me = _currentUser.value?.id?.trim()?.lowercase()
        if (me.isNullOrEmpty()) { onResult(false, "Anda belum masuk."); return }
        val cleanName = name.trim().take(60)
        if (cleanName.length < 2) { onResult(false, "Nama grup minimal 2 karakter."); return }
        val members = (listOf(me) + memberIds.map { it.trim().lowercase() }).filter { it.isNotEmpty() }.distinct()
        if (members.size < 2) { onResult(false, "Pilih minimal satu teman untuk membuat grup."); return }
        val group = ChatGroup(name = cleanName, memberIds = members, createdBy = me, adminIds = listOf(me))
        _chatGroups.update { current -> if (current.any { it.id == group.id }) current else current + group }
        saveChatGroups()
        group.memberIds.forEach { connectToPeer(it) }
        val welcome = PeerMessage(type = "group", groupId = group.id, senderId = "system", senderName = "Sistem Grup", content = "Grup '${group.name}' dibuat dengan ${group.memberIds.size} anggota.")
        _groupChatMessages.update { current -> current + (group.id to ((current[group.id] ?: emptyList()) + welcome)) }
        saveGroupChatHistory()
        broadcastGroupSync(group)
        onResult(true, null)
    }

    private fun broadcastGroupSync(group: ChatGroup, extraType: String = "group_sync") {
        val user = _currentUser.value ?: return
        val payload = JSONObject().apply {
            put("groupId", group.id)
            put("name", group.name)
            put("memberIds", JSONArray(group.memberIds))
            put("adminIds", JSONArray(group.effectiveAdminIds()))
            put("createdBy", group.createdBy)
            put("createdAt", group.createdAt)
        }
        group.memberIds.filter { it != user.id.lowercase() }.forEach { memberId ->
            publishViaNostr(PeerMessage(type = extraType, senderId = user.id, senderName = user.fullName, senderUsername = user.username, targetId = memberId, groupId = group.id, content = payload.toString()))
            publishGroupKeyToMember(group.id, memberId)
        }
        publishNostrGroupMetadata(group)
    }

    private fun publishGroupKeyToMember(groupId: String, targetMemberId: String) {
        val user = _currentUser.value ?: return
        val me = normalizePubkeyHex(user.id)
        val target = normalizePubkeyHex(targetMemberId)
        if (me.isBlank() || target.isBlank() || target == me) return
        val group = _chatGroups.value.firstOrNull { it.id == groupId } ?: return
        if (!group.memberIds.map { normalizePubkeyHex(it) }.contains(me)) return
        val gk = runCatching { groupKeyManager.getOrCreate(groupId, me) }.getOrNull() ?: return
        val payload = JSONObject().apply {
            put("groupId", groupId)
            put("keyVersion", gk.version)
            put("keyB64", android.util.Base64.encodeToString(gk.key, android.util.Base64.NO_WRAP))
        }
        val msg = PeerMessage(
            type = "group_key",
            senderId = me,
            senderName = user.fullName,
            senderUsername = user.username,
            targetId = target,
            groupId = groupId,
            content = payload.toString()
        )
        publishViaNostr(msg)
        gk.key.fill(0)
    }

    private val groupKeyRequestLastMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun requestGroupKey(groupId: String) {
        val now = System.currentTimeMillis()
        val last = groupKeyRequestLastMs[groupId] ?: 0L
        if (now - last < 60_000L) return
        groupKeyRequestLastMs[groupId] = now
        val user = _currentUser.value ?: return
        val me = normalizePubkeyHex(user.id)
        val group = _chatGroups.value.firstOrNull { it.id == groupId } ?: return
        val target = group.effectiveAdminIds().firstOrNull { normalizePubkeyHex(it) != me }
            ?: group.memberIds.map { normalizePubkeyHex(it) }.firstOrNull { it != me && it.isNotBlank() }
            ?: return
        val payload = JSONObject().apply { put("groupId", groupId); put("requester", me) }
        val msg = PeerMessage(type = "group_key_request", senderId = me, senderName = user.fullName, senderUsername = user.username, targetId = target, groupId = groupId, content = payload.toString())
        publishViaNostr(msg)
    }

    private fun redecryptGroupMessagesIfPossible(groupId: String) {
        val gid = groupId.trim()
        val me = normalizePubkeyHex(_currentUser.value?.id.orEmpty())
        if (gid.isBlank() || me.isBlank()) return
        val gk = groupKeyManager.load(gid, me) ?: return
        groupKeyRequestLastMs.remove(gid) // key available; requests no longer needed
        val keyCopy = gk.key.copyOf()
        fun dec(msg: PeerMessage, raw: String): String? {
            if (!raw.startsWith(EncryptionHelper.V3_GCM_PREFIX)) return null
            val sender = normalizePubkeyHex(msg.senderId)
            val aad1 = EncryptionHelper.aadForGroup(gid, gk.version, sender.ifBlank { me })
            val aad2 = EncryptionHelper.aadForGroup(gid, gk.version, me)
            return runCatching { EncryptionHelper.decryptV3Gcm(raw, keyCopy, aad1) }
                .recoverCatching { EncryptionHelper.decryptV3Gcm(raw, keyCopy, aad2) }
                .getOrNull()
        }
        var listChanged = false
        _groupChatMessages.update { current ->
            val list = current[gid] ?: return@update current
            val updated = list.map { msg ->
                val contentPlain = if (msg.content == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER && !msg.rawEncryptedContent.isNullOrBlank()) dec(msg, msg.rawEncryptedContent) else null
                val replyPlain = if (msg.replyToContent == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER && !msg.rawEncryptedReplyContent.isNullOrBlank()) dec(msg, msg.rawEncryptedReplyContent) else null
                if (contentPlain == null && replyPlain == null) return@map msg
                listChanged = true
                msg.copy(
                    content = contentPlain ?: msg.content,
                    rawEncryptedContent = if (contentPlain != null) null else msg.rawEncryptedContent,
                    replyToContent = replyPlain ?: msg.replyToContent,
                    rawEncryptedReplyContent = if (replyPlain != null) null else msg.rawEncryptedReplyContent
                )
            }
            if (listChanged) current + (gid to updated) else current
        }
        keyCopy.fill(0)
        if (listChanged) saveGroupChatHistory()
    }

    fun inviteToGroup(groupId: String, friendIds: List<String>, onResult: (Boolean, String?) -> Unit) {
        val me = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val group = _chatGroups.value.firstOrNull { it.id == groupId } ?: run { onResult(false, "Grup tidak ditemukan."); return }
        if (!group.isAdmin(me)) { onResult(false, "Hanya admin yang bisa mengundang anggota."); return }
        val toAdd = friendIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != me && !group.memberIds.contains(it) && !group.kickedMemberIds.contains(it) }.distinct()
        if (toAdd.isEmpty()) { onResult(false, "Tidak ada teman baru untuk diundang."); return }
        val updatedGroup = group.copy(memberIds = (group.memberIds + toAdd).distinct())
        _chatGroups.update { list -> list.map { if (it.id == groupId) updatedGroup else it } }
        saveChatGroups()
        toAdd.forEach { connectToPeer(it) }
        val sys = PeerMessage(type = "group", groupId = groupId, senderId = "system", senderName = "Sistem Grup", content = "${toAdd.size} anggota baru diundang ke grup.")
        _groupChatMessages.update { current -> val msgs = current[groupId] ?: emptyList(); current + (groupId to (msgs + sys)) }
        saveGroupChatHistory()
        broadcastGroupSync(updatedGroup)
        onResult(true, null)
    }

    fun leaveGroup(groupId: String, onResult: (Boolean, String?) -> Unit) {
        val me = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val group = _chatGroups.value.firstOrNull { it.id == groupId } ?: run { onResult(false, "Grup tidak ditemukan."); return }
        if (!group.memberIds.contains(me)) { onResult(false, "Anda bukan anggota grup."); return }
        val updatedGroup = group.copy(memberIds = group.memberIds.filter { it != me }, adminIds = group.effectiveAdminIds().filter { it != me })
        broadcastGroupSync(updatedGroup, extraType = "group_leave")
        _chatGroups.update { list -> list.filterNot { it.id == groupId } }
        saveChatGroups()
        _groupChatMessages.update { it - groupId }
        saveGroupChatHistory()
        onResult(true, null)
    }

    fun deleteGroup(groupId: String, onResult: (Boolean, String?) -> Unit) {
        val me = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val group = _chatGroups.value.firstOrNull { it.id == groupId } ?: run { onResult(false, "Grup tidak ditemukan."); return }
        if (!group.isAdmin(me)) { onResult(false, "Hanya admin yang bisa menghapus grup."); return }
        // Hapus id admin dari payload broadcast supaya device lain tidak
        // meyakini metadata grup yang masih mencakup admin (re-add bug).
        val broadcastGroup = group.copy(
            memberIds = group.memberIds.filter { it != me },
            adminIds = group.effectiveAdminIds().filter { it != me }
        )
        // Tombstone: grup yang dihapus tidak boleh dihidupkan lagi oleh event
        // metadata grup dari relay (processIncomingNostrGroup).
        addDeletedGroupId(groupId)
        broadcastGroupSync(broadcastGroup, extraType = "group_delete")
        _chatGroups.update { list -> list.filterNot { it.id == groupId } }
        saveChatGroups()
        _groupChatMessages.update { it - groupId }
        saveGroupChatHistory()
        onResult(true, null)
    }

    fun kickMemberFromGroup(groupId: String, targetMemberId: String, onResult: (Boolean, String?) -> Unit) {
        val me = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val target = targetMemberId.trim().lowercase()
        val group = _chatGroups.value.firstOrNull { it.id == groupId } ?: run { onResult(false, "Grup tidak ditemukan."); return }
        if (!group.isAdmin(me)) { onResult(false, "Hanya admin yang bisa mengeluarkan anggota."); return }
        if (target.isBlank() || !Regex("^[0-9a-f]{64}$").matches(target)) { onResult(false, "ID anggota tidak valid."); return }
        if (target == me) { onResult(false, "Anda tidak bisa mengeluarkan diri sendiri."); return }
        if (!group.memberIds.contains(target)) { onResult(false, "Anggota tidak ada di grup."); return }
        if (target == group.createdBy.trim().lowercase()) { onResult(false, "Creator grup tidak bisa dikeluarkan."); return }
        if (group.isAdmin(target) && group.createdBy.trim().lowercase() != me) { onResult(false, "Hanya creator yang bisa mengeluarkan admin."); return }

        val updatedGroup = group.copy(
            memberIds = group.memberIds.filter { it != target },
            adminIds = group.effectiveAdminIds().filter { it != target },
            kickedMemberIds = (group.kickedMemberIds + target).map { it.trim().lowercase() }.distinct()
        )
        _chatGroups.update { list -> list.map { if (it.id == groupId) updatedGroup else it } }
        saveChatGroups()

        val sys = PeerMessage(type = "group", groupId = groupId, senderId = "system", senderName = "Sistem Grup", content = "Seorang anggota dikeluarkan dari grup oleh admin.")
        addGroupChatMessage(groupId, sys)
        saveGroupChatHistory()

        val payload = JSONObject().apply {
            put("groupId", group.id)
            put("name", updatedGroup.name)
            put("memberIds", JSONArray(updatedGroup.memberIds))
            put("adminIds", JSONArray(updatedGroup.effectiveAdminIds()))
            put("kickedMemberIds", JSONArray(updatedGroup.kickedMemberIds))
            put("createdBy", updatedGroup.createdBy)
            put("createdAt", updatedGroup.createdAt)
            put("action", "kick")
            put("targetId", target)
            put("kickedAt", System.currentTimeMillis())
        }.toString()

        publishViaNostr(PeerMessage(type = "group_kick", senderId = me, senderName = _currentUser.value?.fullName.orEmpty(), targetId = target, groupId = groupId, content = payload))
        broadcastGroupSync(updatedGroup, extraType = "group_sync")
        onResult(true, null)
    }

    fun sendGroupChatMessage(groupId: String, text: String, replyToId: String? = null, replyToName: String? = null, replyToContent: String? = null): Boolean {
        return sendNamedGroupMessage(groupId = groupId, type = "group", content = text.trim(), replyToId = replyToId, replyToName = replyToName, replyToContent = replyToContent)
    }
    fun sendGroupChatPing(groupId: String): Boolean { return sendNamedGroupMessage(groupId = groupId, type = "ping", content = "CUY!!") }
    fun sendGroupChatMedia(groupId: String, type: String, content: String): Boolean {
        val cleanType = if (type == "video") "video" else "image"; val cleanContent = content.trim(); if (cleanContent.isEmpty()) return false
        return sendNamedGroupMessage(groupId = groupId, type = cleanType, content = cleanContent)
    }

    private fun sendNamedGroupMessage(groupId: String, type: String, content: String, replyToId: String? = null, replyToName: String? = null, replyToContent: String? = null): Boolean {
        val user = _currentUser.value ?: return false
        val cleanGroupId = groupId.trim(); val cleanContent = content.trim()
        if (cleanGroupId.isEmpty() || cleanContent.isEmpty()) return false
        val group = _chatGroups.value.firstOrNull { it.id == cleanGroupId }
        if (group == null) {
            Log.w("PeerViewModel", "sendNamedGroupMessage: group not found id=$cleanGroupId")
            _onlineError.value = "Grup tidak ditemukan. Coba buka ulang grup."
            return false
        }
        val mentions = computeMentions(cleanContent)
        val msg = PeerMessage(type = type, groupId = cleanGroupId, senderId = user.id, senderName = user.fullName, senderUsername = user.username, content = cleanContent, replyToId = replyToId, replyToName = replyToName, replyToContent = replyToContent, mentions = mentions)
        if (type == "image" || type == "video") {
            runCatching { MediaStorageHelper.getOrSaveLocalMediaUri(getApplication(), msg.id, type, cleanContent) }
        }
        val added = addGroupChatMessage(cleanGroupId, msg)
        if (added) {
            // Simpan hanya saat list pesan berubah (penambahan valid).
            saveGroupChatHistory()
        }
        val targets = group.memberIds.filter { it.isNotBlank() && it != user.id }
        if (targets.isEmpty()) {
            Log.w("PeerViewModel", "sendNamedGroupMessage: no target members for group=$cleanGroupId")
        }
        targets.forEach { memberId -> publishViaNostr(msg.copy(targetId = memberId)) }
        // true meski dedup (message sudah ada) agar UI tetap menganggap kirim berhasil.
        return true
    }
    fun sendPrivateMessage(
        targetPeerId: String,
        text: String,
        replyToId: String? = null,
        replyToName: String? = null,
        replyToContent: String? = null
    ) {
        val user = _currentUser.value ?: return
        val cleanTarget = targetPeerId.trim().lowercase()
        val cleanText = text.trim()
        if (cleanTarget.isEmpty() || cleanText.isEmpty()) return
        if (_blockedUserIds.value.contains(cleanTarget)) return

        val mentions = computeMentions(cleanText)
        val msg = PeerMessage(
            type = "private",
            senderId = user.id,
            senderName = user.fullName,
            senderUsername = user.username,
            targetId = cleanTarget,
            content = cleanText,
            expiresAt = privateMessageExpiryMs.takeIf { it > 0L }?.let { System.currentTimeMillis() + it } ?: 0L,
            msgStatus = "sent",
            replyToId = replyToId,
            replyToName = replyToName,
            replyToContent = replyToContent,
            mentions = mentions
        )

        val added = addPrivateMessage(cleanTarget, msg)
        if (added) saveChatHistory()

        val eventId = publishViaNostr(msg)
        if (added && !eventId.isNullOrBlank()) {
            _privateMessages.update { currentMap ->
                val key = cleanTarget
                val list = currentMap[key] ?: return@update currentMap
                currentMap + (key to list.map { if (it.id == msg.id) it.copy(nostrEventId = eventId) else it })
            }
            saveChatHistory()
        }
    }

    /**
     * Answers an inline @randooomAI mention inside Global, Group, or Private chat locally.
     * Never broadcasts private/E2EE conversation history or bot replies over public Nostr relays.
     */
    fun askAiInChat(
        chatType: String, // "global" | "group" | "private"
        targetId: String,
        chatTitle: String,
        question: String,
        replyToId: String? = null,
        replyToName: String? = null,
        replyToContent: String? = null,
        onFinished: (String?) -> Unit = {}
    ) {
        val myId = _currentUser.value?.id.orEmpty()
        val recent = when (chatType) {
            "global" -> _groupMessages.value
            "group" -> _groupChatMessages.value[targetId.trim()].orEmpty()
            "private" -> _privateMessages.value[targetId.trim().lowercase()].orEmpty()
            else -> emptyList()
        }
        viewModelScope.launch {
            val res = com.sixcy.randooom.ai.GeminiClient().answerChatMention(
                chatTitle = chatTitle,
                recentMessages = recent,
                myUserId = myId,
                myUserName = _currentUser.value?.fullName.orEmpty(),
                question = question
            )
            res.onSuccess { answer ->
                val msgType = if (chatType == "private") "private" else "group"
                val aiMsg = PeerMessage(
                    type = msgType,
                    groupId = if (chatType == "group") targetId.trim() else PeerMessage.GLOBAL_GROUP_ID,
                    senderId = com.sixcy.randooom.ui.AI_CHAT_SENDER_ID,
                    senderName = "@${com.sixcy.randooom.ui.AI_MENTION_HANDLE}",
                    senderUsername = com.sixcy.randooom.ui.AI_MENTION_HANDLE,
                    targetId = if (chatType == "private") targetId.trim().lowercase() else null,
                    content = answer,
                    msgStatus = "read",
                    replyToId = replyToId,
                    replyToName = replyToName,
                    replyToContent = replyToContent?.take(80)
                )
                when (chatType) {
                    "global" -> {
                        if (addGlobalGroupMessage(aiMsg)) saveChatHistory()
                    }
                    "group" -> {
                        if (addGroupChatMessage(targetId.trim(), aiMsg)) saveGroupChatHistory()
                    }
                    "private" -> {
                        if (addPrivateMessage(targetId.trim().lowercase(), aiMsg)) saveChatHistory()
                    }
                }
                onFinished(null)
            }.onFailure { err ->
                onFinished(err.message ?: "Gagal meminta jawaban @randooomAI.")
            }
        }
    }


    private fun outgoingMediaDir(): java.io.File {
        val dir = java.io.File(getApplication<android.app.Application>().filesDir, "accounts/" + activeAccountId() + "/media_outgoing")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun persistOutgoingMediaFile(msgId: String, type: String, content: String): String? {
        return runCatching {
            val ext = when {
                type == "video" && content.startsWith("data:video/webm") -> ".webm"
                type == "video" -> ".mp4"
                type == "audio" -> ".3gp"
                content.startsWith("data:image/png") -> ".png"
                content.startsWith("data:image/webp") -> ".webp"
                else -> if (type == "video") ".mp4" else ".jpg"
            }
            val safe = msgId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(64)
            val out = java.io.File(outgoingMediaDir(), "out_" + safe + ext)
            when {
                content.startsWith("data:") -> {
                    val base64 = content.substringAfter(",", "")
                    val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                    out.writeBytes(bytes)
                }
                content.startsWith("file://") -> {
                    val src = java.io.File(android.net.Uri.parse(content).path ?: return@runCatching null)
                    if (src.exists()) src.copyTo(out, overwrite = true) else return@runCatching null
                }
                content.startsWith("content://") -> {
                    getApplication<android.app.Application>().contentResolver.openInputStream(android.net.Uri.parse(content))?.use { inp ->
                        out.outputStream().use { os -> inp.copyTo(os) }
                    } ?: return@runCatching null
                }
                content.startsWith("http://") || content.startsWith("https://") -> return@runCatching content
                java.io.File(content).isFile -> {
                    java.io.File(content).copyTo(out, overwrite = true)
                }
                else -> {
                    val bytes = android.util.Base64.decode(content, android.util.Base64.DEFAULT)
                    out.writeBytes(bytes)
                }
            }
            out.absolutePath
        }.onFailure {
            Log.w("MEDIA_UPLOAD", "[MEDIA_UPLOAD] persist_failed msg=" + msgId.take(12) + " type=" + type + " err=" + it.message)
        }.getOrNull()
    }

    private fun updateMessageById(messageId: String, transform: (PeerMessage) -> PeerMessage) {
        var changed = false
        _groupMessages.update { list -> list.map { if (it.id == messageId) { changed = true; transform(it) } else it } }
        _privateMessages.update { map ->
            var touched = false
            val out = map.mapValues { (_, list) -> list.map { if (it.id == messageId) { touched = true; changed = true; transform(it) } else it } }
            if (touched) out else map
        }
        _groupChatMessages.update { map ->
            var touched = false
            val out = map.mapValues { (_, list) -> list.map { if (it.id == messageId) { touched = true; changed = true; transform(it) } else it } }
            if (touched) out else map
        }
        if (changed) saveChatHistory()
    }

    private fun markStuckOutgoingMediaAsFailed() {
        val myId = _currentUser.value?.id ?: return
        fun fix(m: PeerMessage): PeerMessage {
            if (m.senderId != myId) return m
            return when (m.outgoingMediaState) {
                "UPLOADING" -> m.copy(outgoingMediaState = "FAILED_UPLOAD", mediaError = m.mediaError ?: "Upload terhenti. Ketuk untuk kirim ulang.")
                "SENDING_EVENT" -> m.copy(outgoingMediaState = "FAILED_SEND", mediaError = m.mediaError ?: "Pengiriman terhenti. Ketuk untuk kirim ulang.")
                else -> m
            }
        }
        _groupMessages.update { list -> list.map(::fix) }
        _privateMessages.update { map -> map.mapValues { (_, list) -> list.map(::fix) } }
        _groupChatMessages.update { map -> map.mapValues { (_, list) -> list.map(::fix) } }
        saveChatHistory()
    }

    fun retryOutgoingMedia(messageId: String) {
        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        if (myId.isEmpty()) return
        val msg = (_groupMessages.value + _privateMessages.value.values.flatten() + _groupChatMessages.value.values.flatten())
            .firstOrNull { it.id == messageId } ?: return
        if (msg.senderId.trim().lowercase() != myId) return
        if (msg.type != "image" && msg.type != "video" && msg.type != "audio") return
        val state = msg.outgoingMediaState ?: return
        if (state != "FAILED_UPLOAD" && state != "FAILED_SEND") return

        viewModelScope.launch(Dispatchers.IO) {
            val capturedEpoch = sessionEpoch.get()
            val capturedPk = myId
            Log.i("MEDIA_UPLOAD", "[MEDIA_UPLOAD] retry_start id=" + messageId.take(12) + " state=" + state + " epoch=" + capturedEpoch)
            updateMessageById(messageId) { it.copy(outgoingMediaState = "UPLOADING", mediaError = null) }

            val existingLocal = msg.localMediaPath?.takeIf { it.isNotBlank() }?.let { java.io.File(it) }?.takeIf { it.exists() && it.length() > 0 }
            val localPath = existingLocal?.absolutePath ?: persistOutgoingMediaFile(messageId, msg.type, msg.content)
            if (localPath.isNullOrBlank()) {
                updateMessageById(messageId) { it.copy(outgoingMediaState = "FAILED_UPLOAD", mediaError = "Gagal menyiapkan file lokal. Ketuk untuk kirim ulang.") }
                Log.w("MEDIA_UPLOAD", "[MEDIA_UPLOAD] retry_failed_upload id=" + messageId.take(12))
                return@launch
            }

            val uploadedUrl = msg.uploadedUrl?.takeIf { it.isNotBlank() } ?: localPath
            val reuse = msg.uploadedUrl?.isNotBlank() == true
            Log.i("MEDIA_UPLOAD", "[MEDIA_UPLOAD] retry_upload_ready id=" + messageId.take(12) + " reuseUploadedUrl=" + reuse)
            updateMessageById(messageId) { it.copy(outgoingMediaState = "SENDING_EVENT", localMediaPath = localPath, uploadedUrl = uploadedUrl, mediaError = null) }

            val toSend = msg.copy(localMediaPath = localPath, uploadedUrl = uploadedUrl, outgoingMediaState = "SENDING_EVENT", mediaError = null)
            val ok = runCatching { publishViaNostrAwaitAck(toSend) }.getOrDefault(emptyMap())
            val anyAccepted = ok.values.any { it.accepted }
            if (isStaleSession(capturedEpoch, capturedPk)) return@launch
            if (anyAccepted) {
                updateMessageById(messageId) { it.copy(outgoingMediaState = "SENT", localMediaPath = localPath, uploadedUrl = uploadedUrl, mediaError = null, msgStatus = "sent") }
                Log.i("MEDIA_UPLOAD", "[MEDIA_UPLOAD] retry_sent id=" + messageId.take(12) + " reuseUploadedUrl=" + reuse)
            } else {
                val err = ok.values.firstOrNull()?.message?.takeIf { it.isNotBlank() } ?: "Relay tidak mengonfirmasi. Ketuk untuk kirim ulang."
                updateMessageById(messageId) { it.copy(outgoingMediaState = "FAILED_SEND", localMediaPath = localPath, uploadedUrl = uploadedUrl, mediaError = err) }
                Log.w("MEDIA_UPLOAD", "[MEDIA_UPLOAD] retry_failed_send id=" + messageId.take(12) + " err=" + err)
            }
        }
    }

    private fun sendOutgoingMediaMessage(msg: PeerMessage, insertIntoState: () -> Boolean) {
        val capturedEpoch = sessionEpoch.get()
        val capturedPk = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val prepared = msg.copy(outgoingMediaState = "UPLOADING", mediaError = null)
        if (!insertIntoState()) return
        updateMessageById(prepared.id) { prepared }

        viewModelScope.launch(Dispatchers.IO) {
            Log.i("MEDIA_UPLOAD", "[MEDIA_UPLOAD] start id=" + prepared.id.take(12) + " type=" + prepared.type + " epoch=" + capturedEpoch)
            // Serialisasi riwayat dapat membawa Base64 foto yang besar. Jangan jalankan
            // di thread UI karena dapat menahan Compose selama beberapa detik.
            saveChatHistory()
            val localPath = persistOutgoingMediaFile(prepared.id, prepared.type, prepared.content)
            if (isStaleSession(capturedEpoch, capturedPk)) return@launch
            if (localPath.isNullOrBlank()) {
                updateMessageById(prepared.id) { it.copy(outgoingMediaState = "FAILED_UPLOAD", mediaError = "Gagal menyiapkan file. Ketuk untuk kirim ulang.") }
                Log.w("MEDIA_UPLOAD", "[MEDIA_UPLOAD] failed_upload id=" + prepared.id.take(12))
                return@launch
            }
            val uploadedUrl = localPath
            updateMessageById(prepared.id) { it.copy(outgoingMediaState = "SENDING_EVENT", localMediaPath = localPath, uploadedUrl = uploadedUrl, mediaError = null) }
            val toSend = prepared.copy(outgoingMediaState = "SENDING_EVENT", localMediaPath = localPath, uploadedUrl = uploadedUrl)
            val ok = runCatching { publishViaNostrAwaitAck(toSend) }.getOrDefault(emptyMap())
            val anyAccepted = ok.values.any { it.accepted }
            if (isStaleSession(capturedEpoch, capturedPk)) return@launch
            if (anyAccepted) {
                updateMessageById(prepared.id) { it.copy(outgoingMediaState = "SENT", localMediaPath = localPath, uploadedUrl = uploadedUrl, mediaError = null, msgStatus = "sent") }
                Log.i("MEDIA_UPLOAD", "[MEDIA_UPLOAD] sent id=" + prepared.id.take(12))
            } else {
                val err = ok.values.firstOrNull()?.message?.takeIf { it.isNotBlank() } ?: "Relay tidak mengonfirmasi. Ketuk untuk kirim ulang."
                updateMessageById(prepared.id) { it.copy(outgoingMediaState = "FAILED_SEND", localMediaPath = localPath, uploadedUrl = uploadedUrl, mediaError = err) }
                Log.w("MEDIA_UPLOAD", "[MEDIA_UPLOAD] failed_send id=" + prepared.id.take(12) + " err=" + err)
            }
        }
    }
    fun sendPrivateAttachment(targetPeerId: String, type: String, content: String) {
        val user = _currentUser.value ?: return
        val cleanTarget = targetPeerId.trim().lowercase()
        val cleanType = when (type.trim().lowercase()) {
            "video" -> "video"
            "audio" -> "audio"
            else -> "image"
        }
        val cleanContent = content.trim()
        if (cleanTarget.isEmpty() || cleanContent.isEmpty()) return
        val msg = PeerMessage(
            type = cleanType,
            senderId = user.id,
            senderName = user.fullName,
            senderUsername = user.username,
            targetId = cleanTarget,
            content = cleanContent,
            msgStatus = "sent",
            outgoingMediaState = "UPLOADING"
        )
        sendOutgoingMediaMessage(msg) { addPrivateMessage(cleanTarget, msg.copy(outgoingMediaState = "UPLOADING")) }
    }

    fun sendPrivateReaction(targetPeerId: String, targetMessageId: String, emoji: String) {
        val user = _currentUser.value ?: return
        val cleanTarget = targetPeerId.trim().lowercase()
        val cleanMsgId = targetMessageId.trim()
        val cleanEmoji = emoji.trim()
        if (cleanTarget.isEmpty() || cleanMsgId.isEmpty() || cleanEmoji.isEmpty()) return

        val msg = PeerMessage(
            type = "reaction",
            senderId = user.id,
            senderName = user.fullName,
            senderUsername = user.username,
            targetId = cleanTarget,
            content = cleanEmoji,
            replyToId = cleanMsgId
        )
        applyPrivateReaction(cleanTarget, cleanMsgId, user.id, cleanEmoji)
        // Kirim via Nostr (relay pubsub)
        if (_isP2pReady.value) {
            publishViaNostr(msg)
        } else {
            // coba publish tetap; client akan queue bila relay belum siap
            publishViaNostr(msg)
        }
    }

    private fun applyPrivateReaction(friendId: String, messageId: String, userId: String, emoji: String) {
        val cleanEmoji = emoji.trim().ifEmpty { return }
        _privateMessages.update { map ->
            val list = map[friendId] ?: return@update map
            val updated = list.map { m ->
                if (m.id == messageId) {
                    val existing = m.reactions[userId]?.trim().orEmpty()
                    val next = if (existing == cleanEmoji) m.reactions - userId else m.reactions + (userId to cleanEmoji)
                    m.copy(reactions = next)
                } else m
            }
            map + (friendId to updated)
        }
        saveChatHistory()
    }

    private fun applyGroupReaction(groupId: String?, messageId: String, userId: String, emoji: String) {
        val cleanEmoji = emoji.trim().ifEmpty { return }
        fun toggled(current: Map<String, String>): Map<String, String> {
            val existing = current[userId]?.trim().orEmpty()
            return if (existing == cleanEmoji) current - userId else current + (userId to cleanEmoji)
        }
        if (PeerMessage.isGlobalGroupId(groupId)) {
            _groupMessages.update { list ->
                list.map { m -> if (m.id == messageId) m.copy(reactions = toggled(m.reactions)) else m }
            }
            saveChatHistory()
        } else {
            val gid = groupId?.trim().orEmpty()
            if (gid.isEmpty()) return
            _groupChatMessages.update { map ->
                val list = map[gid] ?: return@update map
                map + (gid to list.map { m -> if (m.id == messageId) m.copy(reactions = toggled(m.reactions)) else m })
            }
            saveGroupChatHistory()
        }
    }

    fun sendGlobalGroupReaction(targetMessageId: String, emoji: String) {
        val user = _currentUser.value ?: return
        val msgId = targetMessageId.trim()
        val cleanEmoji = emoji.trim()
        if (msgId.isEmpty() || cleanEmoji.isEmpty()) return
        val msg = PeerMessage(type = "reaction", senderId = user.id, senderName = user.fullName, content = cleanEmoji, replyToId = msgId)
        applyGroupReaction(PeerMessage.GLOBAL_GROUP_ID, msgId, user.id, cleanEmoji)
        // Kirim via Nostr (relay pubsub)
        publishViaNostr(msg)
    }

    fun sendGroupChatReaction(groupId: String, targetMessageId: String, emoji: String) {
        val user = _currentUser.value ?: return
        val cleanGroupId = groupId.trim()
        val msgId = targetMessageId.trim()
        val cleanEmoji = emoji.trim()
        val group = _chatGroups.value.firstOrNull { it.id == cleanGroupId } ?: return
        if (msgId.isEmpty() || cleanEmoji.isEmpty()) return
        val msg = PeerMessage(type = "reaction", groupId = cleanGroupId, senderId = user.id, senderName = user.fullName, content = cleanEmoji, replyToId = msgId)
        applyGroupReaction(cleanGroupId, msgId, user.id, cleanEmoji)
        // Fanout ke anggota grup agar delivery konsisten (sama seperti pesan grup).
        group.memberIds.filter { it.isNotBlank() && it != user.id }.forEach { memberId ->
            publishViaNostr(msg.copy(targetId = memberId))
        }
    }

    fun sendPing(targetPeerId: String) {
        val user = _currentUser.value ?: return
        val cleanTarget = targetPeerId.trim().lowercase()
        if (cleanTarget.isEmpty()) return

        val msg = PeerMessage(
            type = "ping",
            senderId = user.id,
            senderName = user.fullName,
            senderUsername = user.username,
            targetId = cleanTarget,
            content = "CUY!!",
            msgStatus = "sent"
        )

        _privateMessages.update { currentMap ->
            val list = currentMap[cleanTarget] ?: emptyList()
            if (list.any { it.id == msg.id }) currentMap else currentMap + (cleanTarget to (list + msg))
        }
        saveChatHistory()

        // Kirim via Nostr (relay pubsub)
        if (_isP2pReady.value) {
            publishViaNostr(msg)
        } else {
            // coba publish tetap; client akan queue bila relay belum siap
            publishViaNostr(msg)
        }
    }

    private fun normalizePubkey(id: String): String = normalizePubkeyHex(id)

    private fun isValidPubkey(id: String): Boolean = Regex("^[0-9a-f]{64}$").matches(normalizePubkey(id))

    private fun markCallEventProcessed(eventId: String): Boolean {
        val clean = eventId.trim()
        if (clean.isEmpty()) return true
        val added = processedCallEventIds.add(clean)
        if (processedCallEventIds.size > 4000) {
            val it = processedCallEventIds.iterator()
            var removeCount = 1000
            while (it.hasNext() && removeCount > 0) { it.next(); it.remove(); removeCount-- }
        }
        return added
    }


    private fun stopCallUiEffects() {
        runCatching { com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication()) }
        runCatching { com.sixcy.randooom.notif.CallForegroundService.stop(getApplication()) }
    }

    private fun friendlyCallError(e: Throwable, fallback: String): String {
        Log.w("CALL", "call error detail: ${e.message}", e)
        return when (e) {
            is BackendMisconfiguredException -> BackendConfig.CALL_SERVICE_NOT_READY_MESSAGE
            else -> when {
                e.message?.contains("Expected URL scheme", ignoreCase = true) == true -> BackendConfig.CALL_SERVICE_NOT_READY_MESSAGE
                e.message?.contains("Unable to resolve host", ignoreCase = true) == true -> "Koneksi internet bermasalah. Coba lagi."
                e.message?.contains("failed to connect", ignoreCase = true) == true -> "Koneksi internet bermasalah. Coba lagi."
                e.message?.contains("timeout", ignoreCase = true) == true -> "Koneksi terlalu lambat. Coba lagi."
                else -> fallback
            }
        }
    }

    private fun callHistoryFile(): java.io.File {
        val dir = java.io.File(getApplication<android.app.Application>().filesDir, "accounts/" + activeAccountId())
        if (!dir.exists()) dir.mkdirs()
        return java.io.File(dir, "call_history.json")
    }

    fun loadCallHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            val f = callHistoryFile()
            if (!f.exists()) {
                _callHistory.value = emptyList()
                return@launch
            }
            val list = runCatching {
                val arr = org.json.JSONArray(f.readText())
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            CallHistoryEntry(
                                callId = o.optString("callId"),
                                peerId = o.optString("peerId"),
                                peerName = o.optString("peerName"),
                                isVideo = o.optBoolean("isVideo", false),
                                direction = o.optString("direction", "incoming"),
                                status = o.optString("status", "missed"),
                                timestamp = o.optLong("timestamp", 0L),
                                durationSec = o.optLong("durationSec", 0L)
                            )
                        )
                    }
                }.sortedByDescending { it.timestamp }
            }.getOrElse { emptyList() }
            _callHistory.value = list
        }
    }

    private fun persistCallHistory(list: List<CallHistoryEntry>) {
        runCatching {
            val arr = org.json.JSONArray()
            list.take(200).forEach { e ->
                arr.put(org.json.JSONObject().apply {
                    put("callId", e.callId)
                    put("peerId", e.peerId)
                    put("peerName", e.peerName)
                    put("isVideo", e.isVideo)
                    put("direction", e.direction)
                    put("status", e.status)
                    put("timestamp", e.timestamp)
                    put("durationSec", e.durationSec)
                })
            }
            callHistoryFile().writeText(arr.toString())
        }
    }

    private fun recordCallHistory(entry: CallHistoryEntry) {
        if (entry.callId.isBlank()) return
        val updated = buildList {
            add(entry)
            _callHistory.value.filterNot { it.callId == entry.callId && it.timestamp == entry.timestamp }.forEach { add(it) }
        }.sortedByDescending { it.timestamp }.take(200)
        _callHistory.value = updated
        viewModelScope.launch(Dispatchers.IO) { persistCallHistory(updated) }
    }

    fun clearCallHistory() {
        _callHistory.value = emptyList()
        viewModelScope.launch(Dispatchers.IO) { runCatching { callHistoryFile().delete() } }
    }

    private fun finishCall(status: String = "ended", error: String? = null) {
        stopCallUiEffects()
        runCatching { liveKitCallManager.disconnect() }
        runCatching { com.sixcy.randooom.telecom.TelecomHelper.endConnection() }
        val call = _activeCall.value
        val callId = call?.callId.orEmpty()

        if (call != null && callId.isNotBlank()) {
            val durationSec = if (call.connectedAt > 0L) {
                ((System.currentTimeMillis() - call.connectedAt) / 1000L).coerceAtLeast(0L)
            } else 0L
            val histStatus = when {
                status == "failed" -> "failed"
                call.connectedAt > 0L -> "completed"
                error == "Panggilan ditolak." -> "rejected"
                error == "Panggilan tak terjawab." -> "missed"
                error == "Panggilan dibatalkan." -> "cancelled"
                error == "Sedang sibuk." -> "missed"
                call.direction == "incoming" && (call.status == "incoming" || call.status == "connecting" || call.status == "ringing") -> "missed"
                call.direction == "outgoing" && (call.status == "outgoing" || call.status == "ringing" || call.status == "connecting") -> "cancelled"
                else -> "cancelled"
            }
            val peerName = call.peerName.ifBlank {
                _peers.value.firstOrNull { it.id == call.peerId }?.fullName
                    ?: _peers.value.firstOrNull { it.id == call.peerId }?.username
                    ?: call.peerId.take(10)
            }
            recordCallHistory(
                CallHistoryEntry(
                    callId = callId,
                    peerId = call.peerId,
                    peerName = peerName,
                    isVideo = call.isVideo,
                    direction = call.direction,
                    status = histStatus,
                    timestamp = System.currentTimeMillis(),
                    durationSec = durationSec
                )
            )
        }

        if (callId.isNotBlank()) {
            _groupCall.update { cur -> if (cur?.callId == callId) null else cur }
        } else {
            _groupCall.value = null
        }
        if (error != null) {
            _activeCall.value = call?.copy(status = status, errorMessage = error) ?: CallUiState(status = status, errorMessage = error)
            viewModelScope.launch {
                delay(2200)
                val cur = _activeCall.value
                if (cur != null && (cur.status == "ended" || cur.status == "failed")) _activeCall.value = null
            }
        } else {
            _activeCall.value = null
        }
    }

    private fun handleBackendCallStateEvent(event: org.json.JSONObject) {
        val call = event.optJSONObject("call") ?: return
        val callId = call.optString("callId", "")
        if (callId.isBlank()) return
        val state = call.optString("state", "")
        val mode = call.optString("mode", "voice")
        val kind = call.optString("kind", "direct")
        val caller = normalizePubkey(call.optString("callerPubkey", ""))
        val calleeList = mutableListOf<String>()
        val arr = call.optJSONArray("calleePubkeys")
        if (arr != null) for (i in 0 until arr.length()) calleeList += normalizePubkey(arr.optString(i, ""))
        val me = normalizePubkey(_currentUser.value?.id.orEmpty())
        val isParticipant = me == caller || calleeList.contains(me)
        if (!isParticipant) return
        val isCaller = me == caller

        viewModelScope.launch(Dispatchers.Main.immediate) {
            val cur = _activeCall.value
            when (state) {
                "RINGING" -> {
                    if (cur == null && !isCaller) {
                        val (name, _) = randomRoomDisplayName(caller)
                        _activeCall.value = CallUiState(
                            callId = callId,
                            peerId = caller,
                            peerName = name,
                            isVideo = mode == "video",
                            direction = "incoming",
                            status = "incoming",
                            isSpeakerOn = mode == "video",
                            isCameraOn = mode == "video"
                        )
                    } else if (cur?.callId == callId && isCaller && cur.status == "outgoing") {
                        _activeCall.update { it?.copy(status = "ringing") }
                    }
                }
                "ACCEPTED" -> {
                    if (cur?.callId == callId) {
                        stopCallUiEffects()
                        _activeCall.update { it?.copy(status = "connecting", isVideo = (mode == "video"), isSpeakerOn = (mode == "video") || (it.isSpeakerOn), isCameraOn = mode == "video") }
                        // Lazy join for both sides once ACCEPTED (idempotent connect is guarded below)
                        if (liveKitCallManager.currentRoom() == null) {
                            viewModelScope.launch(Dispatchers.IO) {
                                runCatching {
                                    liveKitCallManager.connect(
                                        callId = callId,
                                        scopeType = "call",
                                        video = mode == "video",
                                        onConnected = {
                                            viewModelScope.launch(Dispatchers.IO) { runCatching { backend.callAction(callId, "ACTIVE") } }
                                            _activeCall.update { it?.copy(status = "connected", connectedAt = System.currentTimeMillis()) ?: it }
                                        },
                                        onError = { e -> finishCall("failed", friendlyCallError(e, "Gagal terhubung ke panggilan. Coba lagi.")) }
                                    )
                                }.onFailure { e -> finishCall("failed", friendlyCallError(e, "Gagal terhubung ke panggilan. Coba lagi.")) }
                            }
                        }
                    }
                }
                "ACTIVE" -> {
                    if (cur?.callId == callId) {
                        _activeCall.update { it?.copy(status = "connected", connectedAt = it.connectedAt ?: System.currentTimeMillis(), isVideo = (mode == "video") || (it.isVideo)) }
                    }
                }
                "REJECTED", "CANCELLED", "MISSED", "BUSY", "ENDED" -> {
                    if (cur?.callId == callId || (cur == null && !isCaller)) {
                        stopCallUiEffects()
                        if (cur?.callId == callId) {
                            val msg = when (state) {
                                "REJECTED" -> "Panggilan ditolak."
                                "MISSED" -> "Panggilan tak terjawab."
                                "BUSY" -> "Sedang sibuk."
                                "CANCELLED" -> "Panggilan dibatalkan."
                                else -> null
                            }
                            finishCall("ended", msg)
                        } else {
                            // incoming canceled before local UI attached
                            runCatching { com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication()) }
                            if (!isCaller) {
                                val peerId = caller
                                val peerName = _peers.value.firstOrNull { it.id == peerId }?.fullName
                                    ?: _peers.value.firstOrNull { it.id == peerId }?.username
                                    ?: peerId.take(10)
                                val histStatus = when (state) {
                                    "REJECTED" -> "rejected"
                                    "MISSED", "BUSY" -> "missed"
                                    "CANCELLED" -> "missed"
                                    else -> "missed"
                                }
                                recordCallHistory(
                                    CallHistoryEntry(
                                        callId = callId,
                                        peerId = peerId,
                                        peerName = peerName,
                                        isVideo = mode == "video",
                                        direction = "incoming",
                                        status = histStatus,
                                        timestamp = System.currentTimeMillis(),
                                        durationSec = 0L
                                    )
                                )
                            }
                        }
                    }
                }
            }
            // Upgrade video event
            val upgrade = event.optString("event", "")
            if (upgrade == "UPGRADE_VIDEO" && _activeCall.value?.callId == callId) {
                _activeCall.update { it?.copy(isVideo = true, isSpeakerOn = true) }
                runCatching { liveKitCallManager.setSpeakerphone(true, isVideoCall = true) }
                // Try to enable local camera if permission is already granted; otherwise remote video still shows.
                val hasCam = androidx.core.content.ContextCompat.checkSelfPermission(getApplication(), android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (hasCam) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching { liveKitCallManager.setCameraEnabled(true) }
                        runCatching { com.sixcy.randooom.notif.CallForegroundService.start(getApplication(), callId, "video", "Video call aktif", "Terhubung ke LiveKit") }
                    }
                    _activeCall.update { it?.copy(isCameraOn = true) }
                }
            }
        }
    }

    fun startCall(targetPeerId: String, video: Boolean) {
        val cleanTarget = normalizePubkey(targetPeerId)
        if (cleanTarget.isEmpty() || !isValidPubkey(cleanTarget)) {
            Log.w("CALL", "startCall rejected invalid target=${cleanTarget.take(8)}")
            return
        }
        val current = _activeCall.value
        if (current != null && current.status !in listOf("ended", "failed")) return
        val name = _peers.value.firstOrNull { it.id == cleanTarget }?.fullName ?: cleanTarget.take(8)
        val callId = java.util.UUID.randomUUID().toString()
        _activeCall.value = CallUiState(
            callId = callId,
            peerId = cleanTarget,
            peerName = name,
            isVideo = video,
            status = "outgoing",
            isSpeakerOn = video,
            isCameraOn = video,
            startedAt = System.currentTimeMillis()
        )
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Backend initiates call and sends FCM to callee. Do NOT join LiveKit while RINGING.
                backend.initiateCall(callId = callId, calleePubkeys = listOf(cleanTarget), mode = if (video) "video" else "voice", kind = "direct")
                _activeCall.update { it?.copy(status = "ringing") }
            } catch (e: Exception) {
                Log.w("CALL", "initiate call failed: ${e.message}", e)
                finishCall("failed", friendlyCallError(e, "Gagal memulai panggilan. Coba lagi."))
            }
        }
    }

    val liveKitCallManager by lazy { com.sixcy.randooom.webrtc.LiveKitCallManager(getApplication(), backend) }

    fun acceptIncomingCallFromBackend(callId: String, mode: String, kind: String, callerName: String, callerPubkey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                runCatching { backend.callAction(callId, "ACCEPT") } // lazy join only after ACCEPTED
                if (kind == "group") {
                    val group = _chatGroups.value.firstOrNull { g -> g.memberIds.contains(callerPubkey.trim().lowercase()) }
                    if (group != null) {
                        _groupCall.value = GroupCallUiState(
                            callId = callId,
                            groupId = group.id,
                            groupName = group.name,
                            isVideo = mode == "video",
                            status = "connecting",
                            participants = mapOf(((_currentUser.value?.id).orEmpty()) to (_currentUser.value?.fullName ?: "Saya")),
                            isSpeakerOn = mode == "video"
                        )
                    }
                }
                _activeCall.update { prev ->
                    (prev ?: com.sixcy.randooom.peer.CallUiState()).copy(
                        callId = callId,
                        peerId = callerPubkey,
                        peerName = if (kind == "group") (callerName.ifBlank { "Panggilan grup" }) else callerName.ifBlank { callerPubkey.take(10) },
                        isVideo = mode == "video",
                        direction = prev?.direction ?: "incoming",
                        status = "connecting",
                        isSpeakerOn = mode == "video",
                        isCameraOn = mode == "video",
                        startedAt = if ((prev?.startedAt ?: 0L) > 0L) prev!!.startedAt else System.currentTimeMillis()
                    )
                }
                liveKitCallManager.connect(
                    callId = callId,
                    scopeType = "call",
                    video = mode == "video",
                    onConnected = {
                        viewModelScope.launch(Dispatchers.IO) { runCatching { backend.callAction(callId, "ACTIVE") } }
                        _activeCall.update { it?.copy(status = "connected", connectedAt = System.currentTimeMillis()) ?: it }
                        _groupCall.update { cur -> if (cur?.callId == callId) cur.copy(status = "connected") else cur }
                    },
                    onError = { e ->
                        _groupCall.update { cur -> if (cur?.callId == callId) null else cur }
                        finishCall("failed", friendlyCallError(e, "Gagal terhubung ke panggilan. Coba lagi."))
                    }
                )
            } catch (e: Exception) {
                _groupCall.update { cur -> if (cur?.callId == callId) null else cur }
                finishCall("failed", friendlyCallError(e, "Gagal menerima panggilan. Coba lagi."))
            }
        }
    }

    fun rejectIncomingCallFromBackend(callId: String) {
        viewModelScope.launch(Dispatchers.IO) { runCatching { backend.callAction(callId, "REJECT") } }
        finishCall("ended")
    }

    fun acceptIncomingCall() {
        val call = _activeCall.value ?: return
        if (call.status != "incoming") return
        stopCallUiEffects()
        acceptIncomingCallFromBackend(call.callId, if (call.isVideo) "video" else "voice", "direct", call.peerName, call.peerId)
    }

    fun rejectIncomingCall() {
        val call = _activeCall.value ?: return
        if (call.status != "incoming") return
        rejectIncomingCallFromBackend(call.callId)
    }

    fun endCall() {
        val call = _activeCall.value ?: return
        val action = when (call.status) {
            "outgoing", "ringing", "incoming" -> "CANCEL"
            else -> "END"
        }
        viewModelScope.launch(Dispatchers.IO) { runCatching { backend.callAction(call.callId, action) } }
        finishCall("ended")
    }

    fun dismissCallOverlay() { if (_activeCall.value?.status in listOf("ended", "failed", null)) _activeCall.value = null }
    fun reconnectCall() {
        val call = _activeCall.value ?: return
        if (call.callId.isBlank()) return
        acceptIncomingCallFromBackend(call.callId, if (call.isVideo) "video" else "voice", "direct", call.peerName, call.peerId)
    }

    fun toggleCallMute() {
        val call = _activeCall.value ?: return
        val next = !call.isMuted
        viewModelScope.launch { runCatching { liveKitCallManager.setMicrophoneEnabled(!next) } }
        _activeCall.update { it?.copy(isMuted = next) }
    }

    fun toggleCallSpeaker() {
        val call = _activeCall.value ?: return
        val next = !call.isSpeakerOn
        liveKitCallManager.setSpeakerphone(next, isVideoCall = _activeCall.value?.isVideo == true)
        _activeCall.update { it?.copy(isSpeakerOn = next) }
    }

    fun toggleCallCamera() {
        val call = _activeCall.value ?: return
        val next = !call.isCameraOn
        viewModelScope.launch { runCatching { liveKitCallManager.setCameraEnabled(next) } }
        _activeCall.update { it?.copy(isCameraOn = next) }
    }

    fun switchCallCamera() {
        val call = _activeCall.value ?: return
        if (!call.isVideo) return
        viewModelScope.launch { runCatching { liveKitCallManager.switchCamera() } }
        _activeCall.update { it?.copy(isFrontCamera = !(it.isFrontCamera)) }
    }

    fun upgradeCallToVideo() {
        val call = _activeCall.value ?: return
        if (call.isVideo) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { backend.callAction(call.callId, "UPGRADE_VIDEO") }
            runCatching { liveKitCallManager.setCameraEnabled(true) }
            runCatching { liveKitCallManager.setSpeakerphone(true, isVideoCall = true) }
            _activeCall.update { it?.copy(isVideo = true, isCameraOn = true, isSpeakerOn = true) }
            runCatching { com.sixcy.randooom.notif.CallForegroundService.start(getApplication(), call.callId, "video", "Video call aktif", "Terhubung ke LiveKit") }
        }
    }

    fun startGroupCall(groupId: String, video: Boolean) {
        val group = _chatGroups.value.firstOrNull { it.id == groupId } ?: return
        val myId = _currentUser.value?.id ?: return
        if (_groupCall.value != null || _activeCall.value != null) {
            _onlineError.value = "Sudah ada panggilan aktif."
            return
        }
        val callId = java.util.UUID.randomUUID().toString()
        val members = group.memberIds.filter { it.isNotBlank() && !it.equals(myId, true) }
        if (members.isEmpty()) {
            _onlineError.value = "Tidak ada anggota lain untuk dipanggil."
            return
        }
        _groupCall.value = GroupCallUiState(
            callId = callId,
            groupId = groupId,
            groupName = group.name,
            isVideo = video,
            status = "connecting",
            participants = mapOf(myId to (_currentUser.value?.fullName ?: myId)),
            isSpeakerOn = video
        )
        // Reuse activeCall overlay so mute/speaker/camera controls work.
        _activeCall.value = CallUiState(
            callId = callId,
            peerId = groupId,
            peerName = "Grup: ${group.name}",
            isVideo = video,
            status = "connecting",
            isSpeakerOn = video,
            isCameraOn = video,
            startedAt = System.currentTimeMillis()
        )
        viewModelScope.launch(Dispatchers.IO) {
            try {
                backend.initiateCall(callId = callId, calleePubkeys = members, mode = if (video) "video" else "voice", kind = "group")
                // Host joins the room immediately so the group call is usable.
                liveKitCallManager.connect(
                    callId = callId,
                    scopeType = "call",
                    video = video,
                    onConnected = {
                        viewModelScope.launch(Dispatchers.IO) { runCatching { backend.callAction(callId, "ACTIVE") } }
                        _groupCall.update { it?.copy(status = "connected") }
                        _activeCall.update { it?.copy(status = "connected", connectedAt = System.currentTimeMillis()) ?: it }
                    },
                    onError = { e ->
                        Log.w("CALL", "group connect failed: ${e.message}", e)
                        viewModelScope.launch(Dispatchers.IO) { runCatching { backend.callAction(callId, "END") } }
                        _groupCall.value = null
                        finishCall("failed", friendlyCallError(e, "Gagal memulai panggilan grup."))
                    }
                )
            } catch (e: Exception) {
                Log.w("CALL", "group initiate failed: ${e.message}", e)
                _groupCall.value = null
                finishCall("failed", friendlyCallError(e, "Gagal memulai panggilan grup."))
            }
        }
    }

    fun leaveGroupCall() {
        val call = _groupCall.value ?: return
        val action = when (call.status) {
            "ringing", "connecting" -> "CANCEL"
            else -> "END"
        }
        if (call.callId.isNotBlank()) {
            viewModelScope.launch(Dispatchers.IO) { runCatching { backend.callAction(call.callId, action) } }
        }
        runCatching { liveKitCallManager.disconnect() }
        stopCallUiEffects()
        _groupCall.value = null
    }

    fun handleWebRtcState(state: String) { /* legacy no-op: LiveKit/backend state machine used */ }
    fun handleWebRtcError(message: String) { finishCall("failed", message) }

    fun sendTypingStatus(targetPeerId: String, isTyping: Boolean) {
        val user = _currentUser.value ?: return
        val cleanTarget = targetPeerId.trim().lowercase()
        if (cleanTarget.isEmpty()) return

        val msg = PeerMessage(
            type = "typing",
            senderId = user.id,
            senderName = user.fullName,
            targetId = cleanTarget,
            content = "",
            isTyping = isTyping
        )
        publishViaNostr(msg)
    }

    fun markMessagesAsRead(friendId: String) {
        val user = _currentUser.value ?: return
        val cleanFriendId = friendId.trim().lowercase()
        if (cleanFriendId.isEmpty()) return

        var changed = false
        _privateMessages.update { current ->
            val key = current.keys.firstOrNull { it.equals(cleanFriendId, ignoreCase = true) } ?: cleanFriendId
            val list = current[key] ?: return@update current
            val newList = list.map { msg ->
                if (msg.senderId.equals(cleanFriendId, ignoreCase = true) && msg.msgStatus != "read") {
                    changed = true
                    msg.copy(msgStatus = "read")
                } else msg
            }
            if (!changed) current else current + (key to newList)
        }
        if (changed) saveChatHistory()

        val receiptMsg = PeerMessage(
            type = "receipt",
            senderId = user.id,
            senderName = user.fullName,
            targetId = cleanFriendId,
            content = "",
            msgStatus = "read"
        )
        publishViaNostr(receiptMsg)
    }

    fun markGroupMessagesAsRead(groupId: String) {
        val user = _currentUser.value ?: return
        val list = _groupChatMessages.value[groupId] ?: return
        var updated = false
        val newList = list.map { msg ->
            if (msg.senderId != user.id && msg.msgStatus != "read") {
                updated = true
                msg.copy(msgStatus = "read")
            } else {
                msg
            }
        }
        if (updated) {
            _groupChatMessages.update { map ->
                map + (groupId to newList)
            }
            saveGroupChatHistory()
        }
    }

    fun exportChatBackup(): String {
        return try {
            val rootObj = JSONObject()
            val groupArr = JSONArray()
            for (msg in _groupMessages.value) {
                groupArr.put(msg.toJson())
            }
            rootObj.put("group_messages", groupArr)

            val groupsArr = JSONArray()
            for (group in _chatGroups.value) {
                groupsArr.put(group.toJson())
            }
            rootObj.put("chat_groups", groupsArr)

            val groupChatObj = JSONObject()
            for ((groupId, list) in _groupChatMessages.value) {
                val arr = JSONArray()
                for (msg in list) {
                    arr.put(msg.toJson())
                }
                groupChatObj.put(groupId, arr)
            }
            rootObj.put("group_chat_messages", groupChatObj)

            val privateObj = JSONObject()
            for ((friendId, list) in _privateMessages.value) {
                val arr = JSONArray()
                for (msg in list) {
                    arr.put(msg.toJson())
                }
                privateObj.put(friendId, arr)
            }
            rootObj.put("private_messages", privateObj)
            rootObj.put("backup_timestamp", System.currentTimeMillis())

            rootObj.toString()
        } catch (e: Exception) {
            "{}"
        }
    }

    fun restoreChatBackup(jsonStr: String): Boolean {
        return try {
            val rootObj = JSONObject(jsonStr)
            if (rootObj.has("group_messages")) {
                val groupArr = rootObj.getJSONArray("group_messages")
                val list = mutableListOf<PeerMessage>()
                for (i in 0 until groupArr.length()) {
                    PeerMessage.parseJson(groupArr.getString(i))?.let { list.add(it) }
                }
                _groupMessages.value = list
            }

            if (rootObj.has("chat_groups")) {
                val groupsArr = rootObj.getJSONArray("chat_groups")
                val groups = mutableListOf<ChatGroup>()
                for (i in 0 until groupsArr.length()) {
                    ChatGroup.fromJson(groupsArr.getString(i))?.let { groups.add(it) }
                }
                _chatGroups.value = groups.filter { !deletedGroupIds.contains(it.id) }
                saveChatGroups()
            }

            if (rootObj.has("group_chat_messages")) {
                val groupChatObj = rootObj.getJSONObject("group_chat_messages")
                val map = mutableMapOf<String, List<PeerMessage>>()
                val groupKeys = groupChatObj.keys()
                while (groupKeys.hasNext()) {
                    val groupId = groupKeys.next()
                    // Grup yang sudah dihapus (tombstone) tidak boleh dihidupkan lagi.
                    if (deletedGroupIds.contains(groupId)) continue
                    val arr = groupChatObj.getJSONArray(groupId)
                    val list = mutableListOf<PeerMessage>()
                    for (i in 0 until arr.length()) {
                        PeerMessage.parseJson(arr.getString(i))?.let { list.add(it) }
                    }
                    map[groupId] = list
                }
                _groupChatMessages.value = map
            }

            if (rootObj.has("private_messages")) {
                val privateObj = rootObj.getJSONObject("private_messages")
                val map = mutableMapOf<String, List<PeerMessage>>()
                val keys = privateObj.keys()
                while (keys.hasNext()) {
                    val friendId = keys.next()
                    val arr = privateObj.getJSONArray(friendId)
                    val list = mutableListOf<PeerMessage>()
                    for (i in 0 until arr.length()) {
                        PeerMessage.parseJson(arr.getString(i))?.let { list.add(it) }
                    }
                    map[friendId] = list
                }
                _privateMessages.value = map
            }

            saveChatHistory()
            saveGroupChatHistory()
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun deleteHistoryEventsFromRelays(eventIds: List<String>) {
        if (eventIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { requestDeleteEvents(eventIds = eventIds, reason = "Pengguna menghapus riwayat chat") }
        }
    }

    suspend fun requestDeleteEvents(
        eventIds: List<String> = emptyList(),
        addressableCoords: List<String> = emptyList(),
        kinds: List<Int> = emptyList(),
        reason: String = ""
    ): com.sixcy.randooom.nostr.NostrDeletionResult {
        if (!_isDeletingEvents.compareAndSet(false, true)) {
            return com.sixcy.randooom.nostr.NostrDeletionResult(
                sentEvents = 0, successRelays = 0, failedRelays = 0, timeoutRelays = 0,
                relayResults = emptyList(),
                message = "Permintaan penghapusan sedang diproses. Tunggu sebentar."
            )
        }
        return try {
            withContext(Dispatchers.IO) {
                val normalizedIds = eventIds.mapNotNull { com.sixcy.randooom.nostr.NostrEventDeletion.normalizeEventId(it) }
                    .distinct()
                val normalizedCoords = addressableCoords.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                val safeKinds = kinds.filter { it != 5 }.distinct()

                // Jangan mengirim permintaan hapus untuk sesama event penghapusan (kind 5).
                // Untuk ID event biasa yang tidak menyimpan kind, pemanggil memastikan ID berasal dari event milik sendiri.
                if (normalizedIds.isEmpty() && normalizedCoords.isEmpty() && safeKinds.isEmpty()) {
                    return@withContext com.sixcy.randooom.nostr.NostrDeletionResult(
                        sentEvents = 0, successRelays = 0, failedRelays = 0, timeoutRelays = 0,
                        relayResults = emptyList(),
                        message = "Tidak ada data yang bisa diminta untuk dihapus."
                    )
                }

                com.sixcy.randooom.nostr.NostrEventDeletion.requestDeletion(
                    client = nostrClient,
                    signer = nostrSigner,
                    eventIds = normalizedIds,
                    addressableCoords = normalizedCoords,
                    kinds = safeKinds,
                    reason = reason,
                    timeoutMs = 8000L
                )
            }
        } catch (_: OutOfMemoryError) {
            com.sixcy.randooom.nostr.NostrDeletionResult(
                sentEvents = 0, successRelays = 0, failedRelays = 0, timeoutRelays = 0,
                relayResults = emptyList(),
                message = "Memori perangkat penuh. Coba lagi setelah menutup aplikasi lain."
            )
        } catch (e: Exception) {
            Log.w("PeerViewModel", "requestDeleteEvents failed: ${e.message}")
            com.sixcy.randooom.nostr.NostrDeletionResult(
                sentEvents = 0, successRelays = 0, failedRelays = 0, timeoutRelays = 0,
                relayResults = emptyList(),
                message = "Gagal mengirim permintaan penghapusan. Coba lagi."
            )
        } finally {
            _isDeletingEvents.value = false
        }
    }

    suspend fun countMyRelayEvents(targetKinds: Set<Int>? = null): Int {
        return withContext(Dispatchers.IO) {
            val myPubkey = runCatching { nostrSigner.pubKeyHex().trim().lowercase() }.getOrDefault("")
            if (!Regex("^[0-9a-f]{64}$").matches(myPubkey)) return@withContext 0
            val kindsFilter = targetKinds?.filter { it != 5 }?.distinct()?.sorted()
            val filter = org.json.JSONObject().apply {
                put("authors", org.json.JSONArray().put(myPubkey))
                if (!kindsFilter.isNullOrEmpty()) {
                    put("kinds", org.json.JSONArray().apply { kindsFilter.forEach { put(it) } })
                }
                put("limit", 500)
            }
            val events = runCatching { nostrClient.queryEvents(filter.toString(), 8000L) }.getOrDefault(emptyList())
            events.count { ev ->
                val author = ev.optString("pubkey", "").trim().lowercase()
                val kind = ev.optInt("kind", -1)
                author == myPubkey && kind != 5 && com.sixcy.randooom.nostr.NostrEventDeletion.normalizeEventId(ev.optString("id", "")) != null
            }
        }
    }

    suspend fun requestDeleteMyRelayEvents(
        targetKinds: Set<Int>? = null,
        onPreviewCount: suspend (Int) -> Boolean = { true }
    ): com.sixcy.randooom.nostr.NostrDeletionResult {
        if (!_isDeletingEvents.compareAndSet(false, true)) {
            return com.sixcy.randooom.nostr.NostrDeletionResult(
                sentEvents = 0, successRelays = 0, failedRelays = 0, timeoutRelays = 0,
                relayResults = emptyList(),
                message = "Permintaan penghapusan sedang diproses. Tunggu sebentar."
            )
        }
        return try {
            withContext(Dispatchers.IO) {
                val myPubkey = runCatching { nostrSigner.pubKeyHex().trim().lowercase() }.getOrDefault("")
                if (!Regex("^[0-9a-f]{64}$").matches(myPubkey)) {
                    return@withContext com.sixcy.randooom.nostr.NostrDeletionResult(
                        sentEvents = 0, successRelays = 0, failedRelays = 0, timeoutRelays = 0,
                        relayResults = emptyList(),
                        message = "Kunci akun tidak valid. Coba masuk ulang."
                    )
                }

                val kindsFilter = targetKinds?.filter { it != 5 }?.distinct()?.sorted()
                val filter = org.json.JSONObject().apply {
                    put("authors", org.json.JSONArray().put(myPubkey))
                    if (!kindsFilter.isNullOrEmpty()) {
                        put("kinds", org.json.JSONArray().apply { kindsFilter.forEach { put(it) } })
                    }
                    put("limit", 500)
                }
                val events = runCatching { nostrClient.queryEvents(filter.toString(), 8000L) }.getOrDefault(emptyList())
                val ownEvents = events.filter { ev ->
                    val author = ev.optString("pubkey", "").trim().lowercase()
                    val kind = ev.optInt("kind", -1)
                    author == myPubkey && kind != 5
                }
                val ids = ownEvents.mapNotNull { ev -> com.sixcy.randooom.nostr.NostrEventDeletion.normalizeEventId(ev.optString("id", "")) }.distinct()

                if (ids.isEmpty()) {
                    return@withContext com.sixcy.randooom.nostr.NostrDeletionResult(
                        sentEvents = 0, successRelays = 0, failedRelays = 0, timeoutRelays = 0,
                        relayResults = emptyList(),
                        message = "Tidak ada data milik Anda yang ditemukan di server."
                    )
                }

                val confirmed = runCatching { onPreviewCount(ids.size) }.getOrDefault(false)
                if (!confirmed) {
                    return@withContext com.sixcy.randooom.nostr.NostrDeletionResult(
                        sentEvents = 0, successRelays = 0, failedRelays = 0, timeoutRelays = 0,
                        relayResults = emptyList(),
                        message = "Permintaan penghapusan dibatalkan."
                    )
                }

                com.sixcy.randooom.nostr.NostrEventDeletion.requestDeletion(
                    client = nostrClient,
                    signer = nostrSigner,
                    eventIds = ids,
                    addressableCoords = emptyList(),
                    kinds = kindsFilter ?: emptyList(),
                    reason = "Pengguna meminta penghapusan data miliknya",
                    timeoutMs = 8000L
                )
            }
        } catch (_: OutOfMemoryError) {
            com.sixcy.randooom.nostr.NostrDeletionResult(
                sentEvents = 0, successRelays = 0, failedRelays = 0, timeoutRelays = 0,
                relayResults = emptyList(),
                message = "Memori perangkat penuh. Coba lagi setelah menutup aplikasi lain."
            )
        } catch (e: Exception) {
            Log.w("PeerViewModel", "requestDeleteMyRelayEvents failed: ${e.message}")
            com.sixcy.randooom.nostr.NostrDeletionResult(
                sentEvents = 0, successRelays = 0, failedRelays = 0, timeoutRelays = 0,
                relayResults = emptyList(),
                message = "Gagal memeriksa atau menghapus data di server. Coba lagi."
            )
        } finally {
            _isDeletingEvents.value = false
        }
    }

    fun clearGlobalChat() {
        val ids = _groupMessages.value.mapNotNull { it.nostrEventId ?: it.id.takeIf { id -> id.isNotBlank() } }
        deleteHistoryEventsFromRelays(ids)
        _groupMessages.value = emptyList()
        saveChatHistory()
    }

    fun clearGroupChat(groupId: String) {
        val ids = (_groupChatMessages.value[groupId] ?: emptyList()).mapNotNull { it.nostrEventId ?: it.id.takeIf { id -> id.isNotBlank() } }
        deleteHistoryEventsFromRelays(ids)
        _groupChatMessages.update { current ->
            val updated = current.toMutableMap()
            updated[groupId] = emptyList()
            updated
        }
        saveGroupChatHistory()
    }

    fun pinPrivateChat(friendId: String, pin: Boolean) {
        val clean = friendId.trim().lowercase()
        if (clean.isEmpty()) return
        _chatMetadata.update { current ->
            val existing = current[clean] ?: ChatThreadMetadata()
            val updatedMeta = existing.copy(
                isPinned = pin,
                pinnedAt = if (pin) System.currentTimeMillis() else 0L,
                isArchived = if (pin) false else existing.isArchived
            )
            current + (clean to updatedMeta)
        }
        saveChatHistory()
    }

    fun clearPrivateChat(friendId: String) {
        val clean = friendId.trim().lowercase()
        val ids = (_privateMessages.value[clean] ?: emptyList()).mapNotNull { it.nostrEventId ?: it.id.takeIf { id -> id.isNotBlank() } }
        deleteHistoryEventsFromRelays(ids)
        val now = System.currentTimeMillis()
        _chatMetadata.update { current ->
            val existing = current[clean] ?: ChatThreadMetadata()
            current + (clean to existing.copy(
                clearedBeforeTimestamp = now,
                isPinned = false,
                pinnedAt = 0L,
                isArchived = false,
                archivedAt = 0L
            ))
        }
        _privateMessages.update { current ->
            val updated = current.toMutableMap()
            updated[clean] = emptyList()
            updated
        }
        _archivedPrivateChats.update { it - clean }
        saveChatHistory()
    }

    fun archivePrivateChat(friendId: String, archive: Boolean = true) {
        val clean = friendId.trim().lowercase()
        if (clean.isEmpty()) return
        _chatMetadata.update { current ->
            val existing = current[clean] ?: ChatThreadMetadata()
            val updatedMeta = existing.copy(
                isArchived = archive,
                archivedAt = if (archive) System.currentTimeMillis() else 0L,
                isPinned = if (archive) false else existing.isPinned,
                pinnedAt = if (archive) 0L else existing.pinnedAt
            )
            current + (clean to updatedMeta)
        }
        _archivedPrivateChats.update { set -> if (archive) set + clean else set - clean }
        saveChatHistory()
    }

    fun archivePrivateChat(friendId: String) {
        archivePrivateChat(friendId, true)
    }

    fun unarchivePrivateChat(friendId: String) {
        archivePrivateChat(friendId, false)
    }

    fun deleteFriend(friendId: String, alsoClearChat: Boolean, onResult: (Boolean, String?) -> Unit) {
        val user = _currentUser.value
        val cleanTarget = friendId.trim().lowercase()
        if (cleanTarget.isEmpty()) {
            onResult(false, "ID teman tidak valid.")
            return
        }
        if (!cachedFriendIds.contains(cleanTarget)) {
            onResult(false, "Teman tidak ditemukan dalam daftar.")
            return
        }

        cachedFriendIds = cachedFriendIds - cleanTarget
        if (user != null) {
            saveFriendsCache(user.id, cachedFriendIds)
            publishNostrContactList()
        }
        _connectedPeerIds.update { it - cleanTarget }

        if (alsoClearChat) {
            clearPrivateChat(cleanTarget)
        }

        mergePeersAndFriends()
        onResult(true, "Teman berhasil dihapus.")
    }

    fun blockUser(userId: String) {
        val clean = userId.trim().lowercase()
        if (clean.isEmpty()) return
        _blockedUserIds.update { it + clean }
        _friendRequests.update { it.filterNot { id -> id.equals(clean, true) } }
        _connectedPeerIds.update { it - clean }
        mergePeersAndFriends()
        saveChatHistory()
    }

    fun unblockUser(userId: String) {
        val clean = userId.trim().lowercase()
        if (clean.isEmpty()) return
        _blockedUserIds.update { it - clean }
        saveChatHistory()
        mergePeersAndFriends()
    }

    fun isUserBlocked(userId: String): Boolean = _blockedUserIds.value.contains(userId.trim().lowercase())

    fun clearAllChats() {
        val allIds = mutableListOf<String>()
        allIds.addAll(_groupMessages.value.map { it.id })
        _groupChatMessages.value.values.forEach { list -> allIds.addAll(list.map { it.id }) }
        _privateMessages.value.values.forEach { list -> allIds.addAll(list.map { it.id }) }
        deleteHistoryEventsFromRelays(allIds)

        _groupMessages.value = emptyList()
        _groupChatMessages.value = emptyMap()
        _privateMessages.value = emptyMap()
        saveChatHistory()
        saveGroupChatHistory()
    }



    private fun notifyIncoming(msg: PeerMessage, isGroup: Boolean, groupName: String? = null, notifType: String? = null) {
        val myId = _currentUser.value?.id ?: return
        if (msg.senderId == myId || msg.senderId == "system") return
        val notifCutoffMs = prefs.getLong(acctKey("notif_session_cutoff_ms"), 0L)
        if (notifCutoffMs > 0L && msg.timestamp > 0L && msg.timestamp < notifCutoffMs) {
            android.util.Log.i("NOTIF_TRACE", "[NOTIF_TRACE] suppressed=old_history type=${notifType ?: if (isGroup) "group" else "private"} msgTs=${msg.timestamp} cutoff=$notifCutoffMs id=${msg.id.take(12)}")
            return
        }
        val myNorm = normalizePubkeyHex(myId)
        val mentionedMe = myNorm.isNotBlank() && msg.mentions.any { normalizePubkeyHex(it) == myNorm }
        val title = if (isGroup) (groupName ?: "Randooom") else msg.senderName
        val isPing = msg.type == "ping" || msg.content == "CUY!!"
        val type = notifType ?: if (isGroup) "group" else "private"
        val body = when {
            mentionedMe && isGroup -> "${msg.senderName} menyebut Anda di ${groupName ?: "chat"}: ${msg.content}"
            mentionedMe && !isGroup -> "${msg.senderName} menyebut Anda: ${msg.content}"
            msg.type == "image" -> "${msg.senderName}: mengirim foto"
            msg.type == "video" -> "${msg.senderName}: mengirim video"
            msg.type == "ping" -> msg.content
            else -> if (isGroup) "${msg.senderName}: ${msg.content}" else msg.content
        }
        val chatId = if (isGroup) (msg.groupId?.takeIf { !PeerMessage.isGlobalGroupId(it) } ?: PeerMessage.GLOBAL_GROUP_ID) else msg.senderId.trim().lowercase()
        com.sixcy.randooom.notif.ChatNotifications.showMessageNotification(
            getApplication(),
            key = if (isGroup) "group_${msg.groupId ?: "global"}_${msg.id}" else "dm_${msg.senderId}_${msg.id}",
            title = title,
            body = body,
            type = type,
            isPing = isPing,
            chatId = chatId
        )
    }

    private fun processIncomingMessage(msg: PeerMessage) {
        val cutoff = prefs.getLong("chat_relay_cutoff_ms", 0L)
        if (cutoff > 0L && msg.timestamp < cutoff && msg.type in listOf("group", "private", "image", "video", "ping", "file", "audio")) {
            return
        }

        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val senderId = msg.senderId.trim().lowercase()
        val isFromSelf = senderId.isNotEmpty() && senderId == myId
        if (!isFromSelf && senderId.isNotEmpty() && _blockedUserIds.value.contains(senderId)) {
            return
        }

        if (!isFromSelf && senderId.isNotEmpty() && senderId != "system" && _isP2pReady.value) {
            _connectedPeerIds.update { it + senderId }
        }
        if (!isFromSelf && senderId.isNotEmpty() && msg.type in listOf("private", "group", "image", "video", "file", "audio", "ping")) {
            typingCleanupJobs.remove(senderId)?.cancel()
            if (_typingStatus.value[senderId] == true) _typingStatus.update { map -> map + (senderId to false) }
        }

        when (msg.type) {
            "profile" -> {
                if (isFromSelf) return
                val p = runCatching { JSONObject(msg.content) }.getOrNull() ?: return
                val pk = normalizePubkeyHex(senderId)
                if (!isHexPubkey64(pk)) return
                val existing = cachedRemoteUsers.find { normalizePubkeyHex(it.id) == pk }
                val incomingName = cleanProfileText(p.optString("fullName", "")).ifBlank { cleanProfileText(msg.senderName) }
                val incomingUsername = cleanProfileText(p.optString("username", "")).ifBlank { cleanProfileText(msg.senderUsername) }.removePrefix("@").lowercase()
                val incomingPhoto = p.optString("photoBase64", "").ifBlank { null }
                val mergedName = when {
                    incomingName.isNotBlank() && !isPlaceholderProfileName(incomingName, pk) -> incomingName
                    else -> existing?.fullName?.takeIf { !isPlaceholderProfileName(it, pk) }.orEmpty()
                }
                val mergedUsername = when {
                    incomingUsername.isNotBlank() && !isPlaceholderProfileName(incomingUsername, pk) -> incomingUsername
                    else -> existing?.username?.takeIf { !isPlaceholderProfileName(it, pk) }.orEmpty()
                }
                val mergedPhoto = incomingPhoto ?: existing?.photoBase64
                val mergedStatus = p.optString("statusMessage", existing?.statusMessage ?: "Online (Nostr)")
                val user = (existing ?: PeerUser(id = pk, username = "", fullName = "")).copy(
                    id = pk,
                    username = mergedUsername,
                    fullName = mergedName,
                    statusMessage = mergedStatus,
                    isOnline = p.optBoolean("isOnline", existing?.isOnline ?: false),
                    isFriend = cachedFriendIds.contains(pk),
                    photoBase64 = mergedPhoto
                )
                cachedRemoteUsers = cachedRemoteUsers.filterNot { normalizePubkeyHex(it.id) == pk } + user
                if (!p.optBoolean("isOnline", false)) _connectedPeerIds.update { it - pk }
                mergePeersAndFriends()
                // ensure we also fetch authoritative kind 0 profile
                requestKind0Profiles(listOf(pk))
            }
            "friend_request", "friend_add" -> {
                if (isFromSelf) return
                val target = msg.targetId?.trim()?.lowercase().orEmpty()
                if (target.isNotEmpty() && target != myId) return
                if (senderId.isBlank()) return
                val me = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
                if (me.isEmpty()) return

                val wasFriend = cachedFriendIds.contains(senderId)
                val hadRequest = _friendRequests.value.contains(senderId)

                if (!wasFriend) {
                    cachedFriendIds = cachedFriendIds + senderId
                    saveFriendsCache(me, cachedFriendIds)
                    publishNostrContactList()
                    mergePeersAndFriends()
                    connectToPeer(senderId)
                }
                if (hadRequest) {
                    _friendRequests.update { it - senderId }
                    saveFriendRequests(me, _friendRequests.value)
                }
            }
            "friend_accept" -> {
                if (isFromSelf) return
                val target = msg.targetId?.trim()?.lowercase().orEmpty()
                if (target.isNotEmpty() && target != myId) return
                val me = _currentUser.value?.id ?: return
                if (!cachedFriendIds.contains(senderId)) {
                    cachedFriendIds = cachedFriendIds + senderId
                    saveFriendsCache(me, cachedFriendIds)
                    mergePeersAndFriends()
                }
                _friendRequests.update { it - senderId }
                saveFriendRequests(me, _friendRequests.value)
                connectToPeer(senderId)
            }
            "friend_reject" -> {
                if (isFromSelf) return
                val target = msg.targetId?.trim()?.lowercase().orEmpty()
                if (target.isNotEmpty() && target != myId) return
            }
            "group_sync" -> {
                if (isFromSelf) return
                val target = msg.targetId?.trim()?.lowercase().orEmpty()
                if (target.isNotEmpty() && target != myId) return
                val p = runCatching { JSONObject(msg.content) }.getOrNull() ?: return
                val kicked = (0 until (p.optJSONArray("kickedMemberIds")?.length() ?: 0)).map { i -> p.optJSONArray("kickedMemberIds")!!.optString(i).trim().lowercase() }.filter { it.isNotBlank() }
                val g = ChatGroup.fromMap(mapOf(
                    "id" to p.optString("groupId", msg.groupId ?: ""),
                    "name" to p.optString("name", "Grup"),
                    "memberIds" to (0 until (p.optJSONArray("memberIds")?.length() ?: 0)).map { i -> p.optJSONArray("memberIds")!!.optString(i) },
                    "adminIds" to (0 until (p.optJSONArray("adminIds")?.length() ?: 0)).map { i -> p.optJSONArray("adminIds")!!.optString(i) },
                    "createdBy" to p.optString("createdBy", senderId),
                    "createdAt" to p.optLong("createdAt", System.currentTimeMillis()),
                    "kickedMemberIds" to kicked
                )) ?: return
                val existing = _chatGroups.value.firstOrNull { it.id == g.id }
                val senderIsKnownAdmin = existing?.isAdmin(senderId) == true || g.isAdmin(senderId) || senderId == g.createdBy.trim().lowercase()
                if (!senderIsKnownAdmin && existing != null) {
                    Log.w("PeerViewModel", "Ignored group_sync from non-admin sender=${senderId.take(8)} group=${g.id}")
                    return
                }
                val mergedKicked = (g.kickedMemberIds + (existing?.kickedMemberIds ?: emptyList())).map { it.trim().lowercase() }.distinct()
                val merged = g.copy(kickedMemberIds = mergedKicked, memberIds = g.memberIds.filter { !mergedKicked.contains(it.trim().lowercase()) })
                if (merged.memberIds.contains(myId) && !merged.kickedMemberIds.contains(myId)) {
                    _chatGroups.update { list -> val exists = list.any { it.id == merged.id }; if (exists) list.map { if (it.id == merged.id) merged else it } else list + merged }
                    saveChatGroups()
                } else {
                    _chatGroups.update { list -> list.filterNot { it.id == merged.id } }
                    saveChatGroups()
                }
            }
            "group_kick" -> {
                if (isFromSelf) return
                val target = msg.targetId?.trim()?.lowercase().orEmpty()
                if (target.isNotEmpty() && target != myId) return
                val gid = (msg.groupId ?: runCatching { JSONObject(msg.content).optString("groupId") }.getOrDefault("")).trim()
                val group = _chatGroups.value.firstOrNull { it.id == gid } ?: return
                if (!group.isAdmin(senderId)) {
                    Log.w("PeerViewModel", "Ignored forged group_kick from non-admin sender=${senderId.take(8)} group=$gid")
                    return
                }
                val p = runCatching { JSONObject(msg.content) }.getOrNull()
                val kickedTarget = p?.optString("targetId")?.trim()?.lowercase().orEmpty().ifBlank { myId }
                if (kickedTarget != myId) {
                    if (group.isAdmin(senderId)) {
                        val updated = group.copy(
                            memberIds = group.memberIds.filter { it != kickedTarget },
                            adminIds = group.effectiveAdminIds().filter { it != kickedTarget },
                            kickedMemberIds = (group.kickedMemberIds + kickedTarget).distinct()
                        )
                        _chatGroups.update { list -> list.map { if (it.id == gid) updated else it } }
                        saveChatGroups()
                    }
                    return
                }
                _chatGroups.update { list -> list.filterNot { it.id == gid } }
                saveChatGroups()
                _groupChatMessages.update { it - gid }
                saveGroupChatHistory()
                Log.i("PeerViewModel", "Kicked from group $gid by ${senderId.take(8)}")
            }
            "group_leave" -> {
                if (isFromSelf) return
                val gid = msg.groupId ?: return
                val group = _chatGroups.value.firstOrNull { it.id == gid } ?: return
                val updated = group.copy(memberIds = group.memberIds.filter { it != senderId }, adminIds = group.effectiveAdminIds().filter { it != senderId })
                _chatGroups.update { list -> list.map { if (it.id == gid) updated else it } }
                saveChatGroups()
            }
            "group_key" -> {
                if (isFromSelf) return
                val target = msg.targetId?.trim()?.lowercase().orEmpty()
                if (target.isNotEmpty() && target != myId) return
                val p = runCatching { JSONObject(msg.content) }.getOrNull() ?: return
                val gid = p.optString("groupId", msg.groupId.orEmpty()).trim()
                val version = p.optInt("keyVersion", 1)
                val keyB64 = p.optString("keyB64", "")
                if (gid.isBlank() || keyB64.isBlank()) return
                val group = _chatGroups.value.firstOrNull { it.id == gid }
                if (group != null && (group.kickedMemberIds.contains(normalizePubkeyHex(senderId)) || !group.memberIds.map { normalizePubkeyHex(it) }.contains(normalizePubkeyHex(senderId))) && senderId != "system") {
                    Log.w("GROUP_KEY", "ignore key from non-member group=$gid")
                    return
                }
                val keyBytes = runCatching { android.util.Base64.decode(keyB64, android.util.Base64.NO_WRAP) }.getOrNull() ?: return
                if (keyBytes.size != 32) return
                val me = normalizePubkeyHex(myId)
                runCatching { groupKeyManager.importKey(gid, me, keyBytes, version) }
                keyBytes.fill(0)
                Log.i("GROUP_KEY", "imported group key group=$gid version=$version from=${senderId.take(8)}")
                redecryptGroupMessagesIfPossible(gid)
            }
            "group_key_request" -> {
                if (isFromSelf) return
                val target = msg.targetId?.trim()?.lowercase().orEmpty()
                if (target.isNotEmpty() && target != myId) return
                val p = runCatching { JSONObject(msg.content) }.getOrNull() ?: return
                val gid = p.optString("groupId", msg.groupId.orEmpty()).trim()
                if (gid.isBlank()) return
                val group = _chatGroups.value.firstOrNull { it.id == gid } ?: return
                if (!group.memberIds.map { normalizePubkeyHex(it) }.contains(normalizePubkeyHex(senderId))) return
                if (group.kickedMemberIds.contains(normalizePubkeyHex(senderId))) return
                // Any existing member with a key can answer (simple recovery).
                publishGroupKeyToMember(gid, senderId)
            }
            "group_delete" -> {
                if (isFromSelf) return
                val gid = msg.groupId ?: return
                addDeletedGroupId(gid)
                _chatGroups.update { list -> list.filterNot { it.id == gid } }
                saveChatGroups()
                _groupChatMessages.update { it - gid }
                saveGroupChatHistory()
            }
            "reaction" -> {
                if (isFromSelf) {
                    return
                }
                val targetMsgId = msg.replyToId ?: return
                val isGroupReaction = msg.targetId.isNullOrEmpty()
                if (isGroupReaction) {
                    applyGroupReaction(msg.groupId, targetMsgId, msg.senderId, msg.content)
                } else {
                    val friendId = senderId
                    if (friendId.isEmpty()) return
                    applyPrivateReaction(friendId, targetMsgId, msg.senderId, msg.content)
                }
            }
            "group", "image", "video", "ping" -> {
                if (isFromSelf) {
                    return
                }
                if (msg.type == "image" || msg.type == "video") {
                    runCatching { MediaStorageHelper.getOrSaveLocalMediaUri(getApplication(), msg.id, msg.type, msg.content) }
                }
                val gid = msg.groupId
                val isGlobalGroup = PeerMessage.isGlobalGroupId(gid) && msg.targetId.isNullOrEmpty()
                val isNamedGroup = !PeerMessage.isGlobalGroupId(gid)
                val isGroupMsg = isGlobalGroup || isNamedGroup
                if (isGroupMsg) {
                    // Grup yang sudah dihapus (tombstone): abaikan semua pesan
                    // dan metadata sisanya agar grup tidak dihidupkan lagi.
                    if (!PeerMessage.isGlobalGroupId(gid) && deletedGroupIds.contains(gid.orEmpty())) {
                        return
                    }
                    if (PeerMessage.isGlobalGroupId(gid)) {
                        val isNew = addGlobalGroupMessage(msg)
                        if (isNew) {
                            notifyIncoming(msg, isGroup = true, groupName = "Randooom", notifType = "global")
                            saveChatHistory()
                        }
                        // Auto-receipt dibatasi: tidak untuk Randoom Chat Global
                        // (hanya DM 1-on-1 dan grup privat/named group).
                    } else {
                        val target = msg.targetId?.trim()?.lowercase().orEmpty()
                        if (target.isNotEmpty() && target != myId) return
                        var group = _chatGroups.value.firstOrNull { it.id == gid }
                        if (group == null) {
                            Log.w("PeerViewModel", "Group msg for unknown group=$gid from=${senderId.take(8)}; creating placeholder")
                            val placeholder = ChatGroup(
                                id = gid.orEmpty(),
                                name = "Grup",
                                memberIds = listOfNotNull(myId.takeIf { it.isNotBlank() }, senderId.takeIf { it.isNotBlank() && it != "system" }).distinct(),
                                createdBy = senderId
                            )
                            _chatGroups.update { list -> if (list.any { it.id == placeholder.id }) list else list + placeholder }
                            saveChatGroups()
                            group = placeholder
                            runCatching { requestGroupKey(gid.orEmpty()) }
                        }
                        if (group != null && !group.memberIds.contains(senderId) && senderId != "system") {
                            // Member list may be stale (missed group_sync). Accept targeted message and heal local membership.
                            val healed = group.copy(memberIds = (group.memberIds + senderId).distinct())
                            _chatGroups.update { list -> list.map { if (it.id == healed.id) healed else it } }
                            saveChatGroups()
                            group = healed
                        }
                        if (group != null && group.kickedMemberIds.contains(senderId)) {
                            Log.w("PeerViewModel", "Ignored group msg from kicked sender=${senderId.take(8)} group=$gid")
                            return
                        }
                        if (msg.content == EncryptionHelper.DECRYPT_FAIL_PLACEHOLDER && !msg.rawEncryptedContent.isNullOrBlank()) {
                            val hasKey = groupKeyManager.load(gid.orEmpty(), normalizePubkeyHex(myId)) != null
                            if (!hasKey) {
                                Log.w("GROUP_KEY", "missing group key on receive group=$gid from=${senderId.take(8)}")
                                requestGroupKey(gid.orEmpty())
                            }
                        }
                        val isNew = addGroupChatMessage(gid.orEmpty(), msg)
                        if (isNew) {
                            val gName = group?.name?.ifBlank { "Grup" } ?: "Grup"
                            notifyIncoming(msg, isGroup = true, groupName = gName)
                            saveGroupChatHistory()
                        }
                        if (isNew && msg.senderId.isNotEmpty() && msg.senderId != myId) {
                            // ACK ke pengirim agar status checkmark tidak stuck.
                            val receipt = PeerMessage(type = "receipt", senderId = myId, senderName = "", targetId = msg.senderId, content = msg.id, msgStatus = "delivered")
                            publishViaNostr(receipt)
                        }
                    }
                } else {
                    // private image/video/ping
                    val target = msg.targetId?.trim()?.lowercase().orEmpty()
                    if (target.isNotEmpty() && target != myId) return
                    val friendId = senderId
                    if (friendId.isEmpty()) return
                    val incoming = if (msg.type == "ping") msg.copy(msgStatus = "delivered") else msg
                    val isNew = addPrivateMessage(friendId, incoming)
                    if (isNew) {
                        notifyIncoming(incoming, isGroup = false)
                        saveChatHistory()
                        // Kirim receipt via Nostr
                        val receipt = PeerMessage(type = "receipt", senderId = myId, senderName = "", targetId = friendId, content = msg.id, msgStatus = "delivered")
                        publishViaNostr(receipt)
                    }
                }
            }
            "private" -> {
                if (isFromSelf) {
                    return
                }
                val target = msg.targetId?.trim()?.lowercase().orEmpty()
                if (target.isNotEmpty() && target != myId) return
                val friendId = senderId
                if (friendId.isEmpty()) return
                val isNew = addPrivateMessage(friendId, msg)
                if (isNew) {
                    notifyIncoming(msg, isGroup = false)
                    saveChatHistory()
                    val receipt = PeerMessage(
                        type = "receipt",
                        senderId = myId,
                        senderName = "",
                        targetId = friendId,
                        content = msg.id,
                        msgStatus = "delivered"
                    )
                    publishViaNostr(receipt)
                }
            }
            "typing" -> {
                if (isFromSelf) {
                    return
                }
                val friendId = senderId
                if (friendId.isEmpty()) return
                val ageMs = kotlin.math.abs(System.currentTimeMillis() - msg.timestamp)
                if (msg.timestamp <= 0L || ageMs > 10_000L) {
                    Log.d("TYPING", "[TYPING] ignore_stale from=${friendId.take(8)} ageMs=$ageMs ts=${msg.timestamp}")
                    return
                }
                typingCleanupJobs.remove(friendId)?.cancel()
                if (msg.isTyping) {
                    _typingStatus.update { map -> map + (friendId to true) }
                    typingCleanupJobs[friendId] = viewModelScope.launch {
                        delay(6000L)
                        _typingStatus.update { map -> map + (friendId to false) }
                        typingCleanupJobs.remove(friendId)
                    }
                } else {
                    _typingStatus.update { map -> map + (friendId to false) }
                }
            }
            "receipt" -> {
                val friendId = senderId
                if (friendId.isEmpty()) return
                val newStatus = msg.msgStatus
                val targetMsgId = msg.content

                _privateMessages.update { map ->
                    val list = map[friendId] ?: return@update map
                    val updated = list.map { m ->
                        if (m.senderId != myId) {
                            m
                        } else if (newStatus == "read") {
                            m.copy(msgStatus = "read")
                        } else if (targetMsgId.isNotEmpty() && m.id == targetMsgId && m.msgStatus == "sent") {
                            m.copy(msgStatus = "delivered")
                        } else {
                            m
                        }
                    }
                    map + (friendId to updated)
                }
                // Receipt juga bisa menargetkan pesan grup (msgStatus update untuk pesan grup).
                // Hanya mutasi jika pesan target benar-benar ada di store pesan grup,
                // supaya receipt global (legacy) tidak memanipulasi pesan global.
                if (targetMsgId.isNotEmpty()) {
                    val groupMessages = _groupMessages.value + _groupChatMessages.value.values.flatten()
                    if (groupMessages.any { it.id == targetMsgId }) {
                        updateMessageById(targetMsgId) { m ->
                            when {
                                newStatus == "read" -> m.copy(msgStatus = "read")
                                m.msgStatus == "sent" -> m.copy(msgStatus = "delivered")
                                else -> m
                            }
                        }
                    }
                }
                saveChatHistory()
            }
        }
    }


    fun checkGitHubUpdate(onResult: (hasUpdate: Boolean, latestVersion: String, message: String, downloadUrl: String) -> Unit) {
        viewModelScope.launch {
            val currentVersion = com.sixcy.randooom.BuildConfig.VERSION_NAME
            val info = AppUpdateChecker.checkForGitHubUpdate(currentVersion)
            val msg = if (info.hasUpdate) {
                "Versi baru v${info.latestVersion} tersedia!\n\nCatatan Rilis:\n${info.releaseNotes}"
            } else {
                "Aplikasi Anda sudah menggunakan versi terbaru (v$currentVersion)."
            }
            onResult(info.hasUpdate, info.latestVersion, msg, info.downloadUrl)
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopDirectoryListeners()
    }
}











