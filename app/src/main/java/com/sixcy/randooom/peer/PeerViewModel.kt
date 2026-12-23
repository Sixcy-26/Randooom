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
    val groupId: String = "",
    val groupName: String = "",
    val isVideo: Boolean = false,
    val status: String = "active",
    val participants: Map<String, String> = emptyMap(),
    val speakingPeerIds: Set<String> = emptySet()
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

    private companion object {
        // Tipe pesan yang termasuk kanal chat global (bukan DM/grup custom).
        val GLOBAL_CHAT_MESSAGE_TYPES = setOf("group", "image", "video", "ping", "reaction", "file", "audio")
    }

    private val nostrClient = NostrNativeClient()
    private val nostrSigner by lazy { NostrSignerManager(getApplication()) }
    private var callTimeoutJob: Job? = null
    private var iceRestartJob: Job? = null
    private var callConnectedAt: Long = 0L
    private var iceRestartAttemptedForCallId: String? = null
    private val processedCallEventIds = java.util.Collections.synchronizedSet(java.util.LinkedHashSet<String>())
    private val CALL_TAG = "RandooomCall"
    private val CALL_RING_TIMEOUT_MS = 45_000L
    private val CALL_OFFER_MAX_AGE_MS = 60_000L
    private val CALL_RECONNECT_GRACE_MS = 8_000L

    val webRtcManager by lazy {
        com.sixcy.randooom.webrtc.NativeWebRtcCallManager(
            getApplication(),
            onLocalSdp = { type, sdp, targetId, callId, video ->
                val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
                val payload = JSONObject().apply {
                    put("sdp", sdp)
                    put("type", type)
                    put("video", video)
                    put("callId", callId)
                }.toString()
                val msg = PeerMessage(
                    type = if (type == "offer") "call_offer" else "call_answer",
                    senderId = myId,
                    senderName = _currentUser.value?.fullName.orEmpty(),
                    targetId = targetId,
                    content = payload
                )
                Log.i(CALL_TAG, "Local SDP type=$type callId=$callId target=${targetId.take(8)} video=$video len=${sdp.length}")
                publishCallSignal(msg, callId, "sdp-$type")
            },
            onIce = { candidate, targetId, callId ->
                val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
                val msg = PeerMessage(
                    type = "call_ice",
                    senderId = myId,
                    senderName = _currentUser.value?.fullName.orEmpty(),
                    targetId = targetId,
                    content = candidate
                )
                publishCallSignal(msg, callId, "ice")
            },
            onState = { state -> handleWebRtcState(state) },
            onError = { message -> handleWebRtcError(message) }
        )
    }

    val groupCallManager by lazy {
        com.sixcy.randooom.webrtc.GroupCallManager(
            getApplication(),
            onLocalSdp = { type, sdp, targetId, groupId, video ->
                val payload = JSONObject().apply { put("sdp", sdp); put("type", type); put("video", video); put("groupId", groupId) }.toString()
                val msg = PeerMessage(type = if (type == "offer") "group_call_offer" else "group_call_answer", senderId = _currentUser.value?.id.orEmpty(), senderName = _currentUser.value?.fullName.orEmpty(), targetId = targetId, groupId = groupId, content = payload)
                publishViaNostr(msg)
            },
            onIce = { candidate, targetId, groupId ->
                val payload = runCatching { JSONObject(candidate).apply { put("groupId", groupId) }.toString() }.getOrDefault(candidate)
                val msg = PeerMessage(type = "group_call_ice", senderId = _currentUser.value?.id.orEmpty(), senderName = _currentUser.value?.fullName.orEmpty(), targetId = targetId, groupId = groupId, content = payload)
                publishViaNostr(msg)
            },
            onSpeaking = { speaking ->
                val gc = _groupCall.value ?: return@GroupCallManager
                val me = _currentUser.value?.id.orEmpty()
                val msg = PeerMessage(type = "group_call_speaking", senderId = me, senderName = _currentUser.value?.fullName.orEmpty(), groupId = gc.groupId, content = if (speaking) "1" else "0")
                publishViaNostr(msg)
                _groupCall.update { it?.copy(speakingPeerIds = if (speaking) it.speakingPeerIds + me else it.speakingPeerIds - me) }
            }
        )
    }
    private fun nativeWebRtcClose() { runCatching { webRtcManager.close() }; _activeCall.value = null }
    private var nostrStarted = false
    private val prefs: SharedPreferences =
        application.getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)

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

    private val processedEventIds = java.util.Collections.synchronizedSet(HashSet<String>())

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
        var createdAt = prefs.getLong("account_created_at", 0L)
        if (createdAt <= 0L) {
            createdAt = System.currentTimeMillis()
            prefs.edit().putLong("account_created_at", createdAt).apply()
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
                .putLong("chat_relay_cutoff_ms", System.currentTimeMillis())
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
            editor.putLong("chat_relay_cutoff_ms", System.currentTimeMillis())
            editor.putBoolean("nostr_v3_namespace_reset_done", true)
            editor.apply()
        }

        // Migrasi kanal chat global baru (debug/release dipisah): bersihkan hanya riwayat global lokal lama.
        val globalTagResetKey = "global_chat_tag_reset_${com.sixcy.randooom.BuildConfig.GLOBAL_CHAT_TAG}"
        val globalTagResetDone = prefs.getBoolean(globalTagResetKey, false)
        if (!globalTagResetDone) {
            prefs.edit()
                .remove("group_messages")
                .putBoolean(globalTagResetKey, true)
                .apply()
        }
        loadRegisteredAccounts()
        loadChatHistory()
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
        val isGlobalRoom = gid.isEmpty() || gid == PeerMessage.GLOBAL_GROUP_ID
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

    private suspend fun publishViaNostrAwaitAck(msg: PeerMessage): Map<String, com.sixcy.randooom.nostr.RelayOkResult> {
        return try {
            val event = buildSignedAppEvent(msg) ?: return emptyMap()
            val eventId = event.optString("id", "")
            Log.i(CALL_TAG, "Publishing signal eventId=${eventId.take(12)} type=${msg.type} to=${msg.targetId?.take(8)}")
            nostrClient.publishAndAwaitOk(event, timeoutMs = 8000L)
        } catch (e: Exception) {
            Log.w(CALL_TAG, "publishViaNostrAwaitAck failed type=${msg.type}: ${e.message}", e)
            emptyMap()
        }
    }

    private fun buildSignedAppEvent(msg: PeerMessage): org.json.JSONObject? {
        return try {
            val secret = when {
                !msg.targetId.isNullOrBlank() -> EncryptionHelper.secretForPeers(msg.senderId, msg.targetId)
                !msg.groupId.isNullOrBlank() && msg.groupId != PeerMessage.GLOBAL_GROUP_ID -> EncryptionHelper.secretForGroup(msg.groupId)
                else -> EncryptionHelper.DEFAULT_SECRET
            }
            val tag = if (isGlobalChatMessage(msg)) globalChatTag() else NostrSignerManager.APP_TAG
            val targetPubKey = msg.targetId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            nostrSigner.signAppMessage(msg.toWireJson(secret), msg.timestamp / 1000L, tag, targetPubKey)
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
        publishPresenceStatus(force = true)
    }

    fun publishPresenceStatus(force: Boolean = false) {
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
                    statusMessage = user.statusMessage
                )
                nostrClient.publish(presenceEvent)
            }
        } catch (e: Exception) {
            Log.w("PeerViewModel", "publishPresenceEvent (kind 30315) error: ${e.message}")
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
        presenceHeartbeatJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(30_000L) // Heartbeat 30 detik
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
        val ts = obj?.optLong("timestamp", 0L)?.takeIf { it > 0L } ?: (createdAtSec * 1000L)
        val isOnline = presenceState != "offline"

        val existing = cachedRemoteUsers.find { it.id.equals(cleanPubkey, true) }
        val updated = (existing ?: PeerUser(
            id = cleanPubkey,
            username = cleanPubkey.take(8),
            fullName = cleanPubkey.take(8)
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
        }
        mergePeersAndFriends()
    }

    private fun processIncomingNostrProfile(pubkey: String, content: String, createdAt: Long = 0L) {
        val cleanPubkey = pubkey.trim().lowercase()
        if (!Regex("^[0-9a-f]{64}$").matches(cleanPubkey)) return
        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val isFromSelf = cleanPubkey == myId
        val obj = runCatching { JSONObject(content) }.getOrNull() ?: return
        
        val username = obj.optString("name", cleanPubkey.take(8)).trim().lowercase()
        val fullName = obj.optString("display_name", obj.optString("name", cleanPubkey.take(8)))
        val statusMessage = obj.optString("about", "Online (Nostr)")
        val photoBase64 = obj.optString("picture", "").ifBlank { null }
        val pState = obj.optString("presence", "online_foreground")

        Log.d("PeerViewModel", "Profile resolved: pubkey=$cleanPubkey username=$username created_at=$createdAt")

        if (isFromSelf) {
            _currentUser.update { current ->
                current?.copy(
                    username = username.ifBlank { current?.username ?: "" },
                    fullName = fullName.ifBlank { current?.fullName ?: "" },
                    statusMessage = statusMessage,
                    photoBase64 = photoBase64 ?: current?.photoBase64
                )
            }
            return
        }
        
        val existing = cachedRemoteUsers.find { it.id.equals(cleanPubkey, true) }
        if (existing != null && createdAt > 0L && existing.lastHeartbeatTimestamp > 0L && (createdAt * 1000L) < existing.lastHeartbeatTimestamp) {
            return // older event, skip
        }
        
        val user = PeerUser(
            id = cleanPubkey,
            username = username,
            fullName = fullName,
            statusMessage = statusMessage,
            isOnline = pState != "offline",
            presenceState = pState,
            lastHeartbeatTimestamp = if (createdAt > 0L) createdAt * 1000L else System.currentTimeMillis(),
            isFriend = cachedFriendIds.contains(cleanPubkey),
            photoBase64 = photoBase64 ?: existing?.photoBase64
        )
        
        cachedRemoteUsers = cachedRemoteUsers.filterNot { it.id.equals(cleanPubkey, true) } + user
        _connectedPeerIds.update { it + cleanPubkey }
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
            if (g.memberIds.contains(myId)) {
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
        nostrClient.addListener(object : NostrNativeClient.Listener {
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
                            val msg = PeerMessage.parseJson(content) ?: return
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
                    connectToOnlinePeers()
                    publishPresenceStatus(force = true)
                    publishNostrContactList()
                    startPresenceHeartbeatLoop()
                }
            }
        })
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
        if (!_isP2pReady.value) return
        val myId = _currentUser.value?.id ?: return
        val onlineIds = cachedRemoteUsers
            .filter { it.id != myId && it.isOnline }
            .map { it.id }
            .toSet()
        if (onlineIds.isNotEmpty()) {
            _connectedPeerIds.update { it + onlineIds }
            mergePeersAndFriends()
        }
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
        val key = "friends_${userId.trim().lowercase()}"
        val arr = JSONArray(); friends.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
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
        val cached = _registeredAccounts.value.find { it.id.equals(savedId, true) }
        val user = (cached ?: PeerUser(
            id = savedId,
            username = prefs.getString("current_username", "") ?: "",
            fullName = prefs.getString("current_fullname", "") ?: savedId.take(8),
            statusMessage = "Online (Nostr)",
            isOnline = true
        )).copy(id = savedId, isOnline = true)
        cachedFriendIds = loadFriendsCache(savedId)
        _friendRequests.value = loadFriendRequests(savedId)
        _currentUser.value = user
        mergePeersAndFriends()
        filterGroupsForCurrentUser()
        startDirectoryListeners(savedId)
        setOnlineStatus(true)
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
        val jsonStr = prefs.getString("chat_groups", null) ?: return
        try {
            val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
            val arr = JSONArray(jsonStr)
            val list = (0 until arr.length()).mapNotNull { ChatGroup.fromJson(arr.getString(it)) }
            _chatGroups.value = if (myId.isNotEmpty()) list.filter { it.memberIds.contains(myId) } else list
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
            prefs.edit().putString("chat_groups", arr.toString()).apply()
        } catch (_: Exception) { /* ignore */ }
    }

    private fun loadGroupChatHistory() {
        val jsonStr = prefs.getString("group_chat_messages", null) ?: return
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
            prefs.edit().putString("group_chat_messages", root.toString()).apply()
        } catch (_: Exception) { /* ignore */ }
    }

    private fun loadChatHistory() {
        val groupJson = prefs.getString("group_messages", null)
        if (groupJson != null) {
            try {
                val arr = JSONArray(groupJson)
                val list = mutableListOf<PeerMessage>()
                for (i in 0 until arr.length()) { PeerMessage.parseJson(arr.getString(i))?.let { list.add(it) } }
                _groupMessages.value = list.distinctBy { it.id }
            } catch (_: Exception) { /* ignore */ }
        }
        val privateJson = prefs.getString("private_messages", null)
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
        val archived = prefs.getStringSet("archived_private_chats", emptySet()) ?: emptySet()
        _archivedPrivateChats.value = archived.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        val blocked = prefs.getStringSet("blocked_user_ids", emptySet()) ?: emptySet()
        _blockedUserIds.value = blocked.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()

        val metaJson = prefs.getString("chat_metadata_json", null)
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
            prefs.edit().putString("group_messages", groupArr.toString()).apply()
            val privateObj = JSONObject()
            for ((friendId, list) in _privateMessages.value) {
                val arr = JSONArray(); for (msg in list.takeLast(300)) { arr.put(msg.toJson()) }; privateObj.put(friendId, arr)
            }
            val metaObj = JSONObject()
            for ((friendId, meta) in _chatMetadata.value) {
                metaObj.put(friendId, meta.toJson())
            }
            prefs.edit()
                .putString("private_messages", privateObj.toString())
                .putString("chat_metadata_json", metaObj.toString())
                .putStringSet("archived_private_chats", _archivedPrivateChats.value)
                .putStringSet("blocked_user_ids", _blockedUserIds.value)
                .apply()
        } catch (_: Exception) { /* ignore */ }
    }

    private fun mergePeersAndFriends() {
        val myId = _currentUser.value?.id?.trim()?.lowercase()
        val activeIds = _connectedPeerIds.value
        val blocked = _blockedUserIds.value
        val byId = LinkedHashMap<String, PeerUser>()
        for (u in cachedRemoteUsers) {
            val uid = u.id.trim().lowercase()
            if (uid.isEmpty() || uid == myId || uid in blocked) continue
            byId[uid] = u.copy(id = uid, isFriend = cachedFriendIds.contains(uid), isOnline = u.isOnline || activeIds.contains(uid))
        }
        for (existing in _peers.value) {
            val eid = existing.id.trim().lowercase()
            if (eid.isEmpty() || eid == myId || eid in blocked || byId.containsKey(eid)) continue
            if (activeIds.contains(eid) || cachedFriendIds.contains(eid)) {
                byId[eid] = existing.copy(id = eid, isFriend = cachedFriendIds.contains(eid), isOnline = activeIds.contains(eid))
            }
        }
        for (friendId in cachedFriendIds) {
            val fid = friendId.trim().lowercase()
            if (fid.isEmpty() || fid == myId || fid in blocked || byId.containsKey(fid)) continue
            byId[fid] = PeerUser(id = fid, username = fid.take(8), fullName = fid.take(8), statusMessage = "Memuat profil...", isOnline = activeIds.contains(fid), isFriend = true)
        }
        _peers.value = byId.values.sortedWith(
            compareByDescending<PeerUser> { activeIds.contains(it.id) }
                .thenByDescending { it.isFriend }
                .thenByDescending { it.isOnline }
                .thenBy { it.fullName.lowercase() }
        )
    }

    private fun startDirectoryListeners(userId: String) {
        // Nostr-only: no server listeners. Presence comes from profile messages.
        // Request peers to announce themselves.
        broadcastProfilePresence(online = true)
    }

    private fun stopDirectoryListeners() { /* no-op for Nostr */ }

    private fun broadcastProfilePresence(online: Boolean) {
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
            photoBase64 = _currentUser.value?.photoBase64
        )
        cacheAccount(user)
        cachedFriendIds = loadFriendsCache(pubKey)
        _friendRequests.value = loadFriendRequests(pubKey)
        _currentUser.value = user
        val existingCreated = prefs.getLong("account_created_at", 0L)
        if (existingCreated <= 0L) {
            prefs.edit().putLong("account_created_at", System.currentTimeMillis()).apply()
        }
        prefs.edit().putString("current_username", cleanUsername).putString("current_fullname", cleanFullName).apply()
        saveSession(pubKey)
        mergePeersAndFriends()
        filterGroupsForCurrentUser()
        initPeerEngineIfReady()
        broadcastProfilePresence(true)
        onResult(true, null)
    }

    // Legacy helper names
    fun registerUser(fullName: String, username: String, email: String, password: String, onResult: (Boolean, String?) -> Unit) = createOrLoginProfile(fullName, username, onResult)

    fun setOnlineStatus(online: Boolean) {
        val user = _currentUser.value ?: return
        _currentUser.value = user.copy(isOnline = online)
        if (online) {
            initPeerEngineIfReady()
            connectToOnlinePeers()
            startPresenceHeartbeatLoop()
        }
        publishPresenceStatus(force = true)
    }

    fun logoutUser() {
        runCatching {
            val user = _currentUser.value
            if (user != null) {
                val offlineEvent = nostrSigner.signPresenceEvent("offline", "Offline")
                nostrClient.publish(offlineEvent)
            }
        }
        publishPresenceStatus(force = true)
        presenceHeartbeatJob?.cancel()
        presenceHeartbeatJob = null
        runCatching { nostrSigner.clearKeys() }
        prefs.edit().remove("account_created_at").apply()
        stopDirectoryListeners()
        _isP2pReady.value = false
        _connectedPeerIds.value = emptySet()
        _currentUser.value = null
        _isOnlineConnected.value = false
        _typingStatus.value = emptyMap()
        cachedRemoteUsers = emptyList()
        cachedFriendIds = emptySet()
        _peers.value = emptyList()
        saveSession(null)
    }

    fun updateStatusMessage(newStatus: String) {
        val user = _currentUser.value ?: return
        val cleanStatus = newStatus.trim()
        val updated = user.copy(statusMessage = cleanStatus)
        _currentUser.value = updated
        cacheAccount(updated)
        prefs.edit().putString("current_status", cleanStatus).apply()
        broadcastProfilePresence(true)
    }

    fun updateFullName(fullName: String) {
        val user = _currentUser.value ?: return
        val cleanName = fullName.trim()
        if (cleanName.isEmpty()) return
        val updated = user.copy(fullName = cleanName)
        _currentUser.value = updated
        cacheAccount(updated)
        prefs.edit().putString("current_fullname", cleanName).apply()
        broadcastProfilePresence(true)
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
        return "m:${'$'}{msg.id.trim()}"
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

    fun sendGroupMessage(text: String, replyToId: String? = null, replyToName: String? = null, replyToContent: String? = null) {
        sendGlobalGroupMessage(type = "group", content = text.trim(), replyToId = replyToId, replyToName = replyToName, replyToContent = replyToContent)
    }

    fun sendGlobalGroupPing() { sendGlobalGroupMessage(type = "ping", content = "CUY!!") }

    fun sendGlobalGroupMedia(type: String, content: String, caption: String = "") {
        val cleanType = if (type == "video") "video" else "image"
        val cleanContent = content.trim(); if (cleanContent.isEmpty()) return
        sendGlobalGroupMessage(type = cleanType, content = cleanContent)
    }

    private fun sendGlobalGroupMessage(type: String, content: String, replyToId: String? = null, replyToName: String? = null, replyToContent: String? = null) {
        val user = _currentUser.value ?: return
        val cleanContent = content.trim(); if (cleanContent.isEmpty()) return
        val msg = PeerMessage(type = type, senderId = user.id, senderName = user.fullName, senderUsername = user.username, content = cleanContent, replyToId = replyToId, replyToName = replyToName, replyToContent = replyToContent)
        if (type == "image" || type == "video") {
            runCatching { MediaStorageHelper.getOrSaveLocalMediaUri(getApplication(), msg.id, type, cleanContent) }
        }
        val added = addGlobalGroupMessage(msg)
        if (added) saveChatHistory()
        val eventId = publishViaNostr(msg)
        if (added && !eventId.isNullOrBlank()) {
            _groupMessages.update { current -> current.map { if (it.id == msg.id) it.copy(nostrEventId = eventId) else it } }
            saveChatHistory()
        }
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
        }
        publishNostrGroupMetadata(group)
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
        broadcastGroupSync(group, extraType = "group_delete")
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

    fun sendGroupChatMessage(groupId: String, text: String, replyToId: String? = null, replyToName: String? = null, replyToContent: String? = null) {
        sendNamedGroupMessage(groupId = groupId, type = "group", content = text.trim(), replyToId = replyToId, replyToName = replyToName, replyToContent = replyToContent)
    }
    fun sendGroupChatPing(groupId: String) { sendNamedGroupMessage(groupId = groupId, type = "ping", content = "CUY!!") }
    fun sendGroupChatMedia(groupId: String, type: String, content: String) {
        val cleanType = if (type == "video") "video" else "image"; val cleanContent = content.trim(); if (cleanContent.isEmpty()) return
        sendNamedGroupMessage(groupId = groupId, type = cleanType, content = cleanContent)
    }

    private fun sendNamedGroupMessage(groupId: String, type: String, content: String, replyToId: String? = null, replyToName: String? = null, replyToContent: String? = null) {
        val user = _currentUser.value ?: return
        val cleanGroupId = groupId.trim(); val cleanContent = content.trim()
        if (cleanGroupId.isEmpty() || cleanContent.isEmpty()) return
        val group = _chatGroups.value.firstOrNull { it.id == cleanGroupId } ?: return
        val msg = PeerMessage(type = type, groupId = cleanGroupId, senderId = user.id, senderName = user.fullName, senderUsername = user.username, content = cleanContent, replyToId = replyToId, replyToName = replyToName, replyToContent = replyToContent)
        if (type == "image" || type == "video") {
            runCatching { MediaStorageHelper.getOrSaveLocalMediaUri(getApplication(), msg.id, type, cleanContent) }
        }
        val added = addGroupChatMessage(cleanGroupId, msg)
        if (added) saveGroupChatHistory()
        group.memberIds.filter { it != user.id }.forEach { memberId -> publishViaNostr(msg.copy(targetId = memberId)) }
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

        val msg = PeerMessage(
            type = "private",
            senderId = user.id,
            senderName = user.fullName,
            senderUsername = user.username,
            targetId = cleanTarget,
            content = cleanText,
            msgStatus = "sent",
            replyToId = replyToId,
            replyToName = replyToName,
            replyToContent = replyToContent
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

    fun sendPrivateAttachment(targetPeerId: String, type: String, content: String) {
        val user = _currentUser.value ?: return
        val cleanTarget = targetPeerId.trim().lowercase()
        val cleanType = if (type == "video") "video" else "image"
        val cleanContent = content.trim()
        if (cleanTarget.isEmpty() || cleanContent.isEmpty()) return

        val msg = PeerMessage(
            type = cleanType,
            senderId = user.id,
            senderName = user.fullName,
            senderUsername = user.username,
            targetId = cleanTarget,
            content = cleanContent,
            msgStatus = "sent"
        )

        runCatching {
            MediaStorageHelper.getOrSaveLocalMediaUri(getApplication(), msg.id, cleanType, cleanContent)
        }

        val added = addPrivateMessage(cleanTarget, msg)
        if (added) saveChatHistory()

        // Kirim via Nostr (relay pubsub)
        publishViaNostr(msg)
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
        _privateMessages.update { map ->
            val list = map[friendId] ?: return@update map
            val updated = list.map { m ->
                if (m.id == messageId) m.copy(reactions = m.reactions + (userId to emoji)) else m
            }
            map + (friendId to updated)
        }
        saveChatHistory()
    }

    private fun applyGroupReaction(groupId: String?, messageId: String, userId: String, emoji: String) {
        if (groupId.isNullOrEmpty() || groupId == PeerMessage.GLOBAL_GROUP_ID) {
            _groupMessages.update { list ->
                list.map { m -> if (m.id == messageId) m.copy(reactions = m.reactions + (userId to emoji)) else m }
            }
            saveChatHistory()
        } else {
            _groupChatMessages.update { map ->
                val list = map[groupId] ?: return@update map
                map + (groupId to list.map { m -> if (m.id == messageId) m.copy(reactions = m.reactions + (userId to emoji)) else m })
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
        // Kirim via Nostr (relay pubsub)
        publishViaNostr(msg)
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

    private fun normalizePubkey(id: String): String = id.trim().lowercase()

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

    private fun publishCallSignal(msg: PeerMessage, callId: String, reason: String) {
        viewModelScope.launch {
            val result = publishViaNostrAwaitAck(msg)
            val okCount = result.values.count { it.accepted }
            val failCount = result.values.size - okCount
            Log.i(CALL_TAG, "Signal sent reason=$reason type=${msg.type} callId=$callId to=${msg.targetId?.take(8)} ok=$okCount fail=$failCount")
            result.forEach { (relay, r) ->
                Log.i(CALL_TAG, "Relay ACK callId=$callId type=${msg.type} relay=$relay accepted=${r.accepted} timeout=${r.timeout} sendFailed=${r.sendFailed} msg=${r.message}")
            }
            if (okCount == 0) {
                Log.w(CALL_TAG, "No relay accepted signal reason=$reason type=${msg.type} callId=$callId")
            }
        }
    }

    private fun scheduleCallTimeout(callId: String, status: String, timeoutMs: Long = CALL_RING_TIMEOUT_MS) {
        callTimeoutJob?.cancel()
        callTimeoutJob = viewModelScope.launch {
            delay(timeoutMs)
            val call = _activeCall.value ?: return@launch
            if (call.callId != callId || call.status != status) return@launch
            Log.w(CALL_TAG, "Call timeout status=$status callId=$callId peer=${call.peerId.take(8)}")
            val myId = _currentUser.value?.id.orEmpty()
            val type = if (status == "outgoing") "call_cancel" else "call_reject"
            publishCallSignal(
                PeerMessage(type = type, senderId = myId, senderName = _currentUser.value?.fullName.orEmpty(), targetId = call.peerId,
                    content = JSONObject().apply { put("callId", callId); put("reason", "timeout") }.toString()),
                callId, "timeout-$status"
            )
            finishCall("ended", "Panggilan tidak dijawab.")
        }
    }

    private fun cancelCallTimeout() {
        callTimeoutJob?.cancel()
        callTimeoutJob = null
    }

    private fun scheduleIceRestart(callId: String) {
        if (iceRestartAttemptedForCallId == callId) {
            Log.w(CALL_TAG, "ICE restart already attempted callId=$callId")
            finishCall("failed", "Koneksi panggilan gagal. Coba lagi.")
            return
        }
        val call = _activeCall.value ?: return
        if (call.callId != callId) return
        iceRestartAttemptedForCallId = callId
        _activeCall.update { it?.copy(status = "reconnecting", errorMessage = null) }
        Log.i(CALL_TAG, "Scheduling ICE restart callId=$callId")
        iceRestartJob?.cancel()
        iceRestartJob = viewModelScope.launch {
            delay(1500)
            val cur = _activeCall.value ?: return@launch
            if (cur.callId != callId) return@launch
            webRtcManager.restartIce { err ->
                if (err != null) {
                    Log.w(CALL_TAG, "ICE restart failed callId=$callId err=$err")
                    finishCall("failed", "Koneksi panggilan gagal: $err")
                } else {
                    Log.i(CALL_TAG, "ICE restart offer sent callId=$callId")
                }
            }
        }
    }

    private fun handleWebRtcState(state: String) {
        val call = _activeCall.value ?: return
        Log.i(CALL_TAG, "WebRTC state=$state callId=${call.callId} status=${call.status}")
        when (state) {
            "checking" -> _activeCall.update { it?.copy(status = "connecting", errorMessage = null) }
            "connected", "completed" -> {
                cancelCallTimeout()
                iceRestartJob?.cancel()
                if (callConnectedAt == 0L) callConnectedAt = System.currentTimeMillis()
                _activeCall.update { it?.copy(status = "connected", errorMessage = null, connectedAt = if (it.connectedAt == 0L) System.currentTimeMillis() else it.connectedAt) }
                runCatching { com.sixcy.randooom.telecom.RandooomConnectionService.currentConnection?.setActive() }
            }
            "disconnected" -> {
                val cur = _activeCall.value ?: return
                if (cur.status == "connected" || cur.status == "connecting") {
                    _activeCall.update { it?.copy(status = "reconnecting") }
                    iceRestartJob?.cancel()
                    iceRestartJob = viewModelScope.launch {
                        delay(CALL_RECONNECT_GRACE_MS)
                        val latest = _activeCall.value ?: return@launch
                        if (latest.callId == cur.callId && latest.status == "reconnecting") {
                            scheduleIceRestart(cur.callId)
                        }
                    }
                }
            }
            "failed" -> {
                val cur = _activeCall.value ?: return
                if (cur.status == "ended" || cur.status == "failed") return
                scheduleIceRestart(cur.callId)
            }
            "closed" -> { /* explicit cleanup handled elsewhere */ }
        }
    }

    private fun handleWebRtcError(message: String) {
        val call = _activeCall.value ?: return
        Log.w(CALL_TAG, "WebRTC error callId=${call.callId}: $message")
        _activeCall.update { it?.copy(errorMessage = message) }
    }

    fun toggleCallMute() {
        val call = _activeCall.value ?: return
        val next = !call.isMuted
        webRtcManager.setMuted(next)
        _activeCall.update { it?.copy(isMuted = next) }
    }

    fun toggleCallSpeaker() {
        val call = _activeCall.value ?: return
        val next = !call.isSpeakerOn
        webRtcManager.setSpeakerphone(next)
        _activeCall.update { it?.copy(isSpeakerOn = next) }
    }

    fun toggleCallCamera() {
        val call = _activeCall.value ?: return
        val next = !call.isCameraOn
        webRtcManager.setVideoEnabled(next)
        _activeCall.update { it?.copy(isCameraOn = next) }
    }

    fun switchCallCamera() {
        val call = _activeCall.value ?: return
        if (!call.isVideo) return
        webRtcManager.switchCamera { front -> _activeCall.update { it?.copy(isFrontCamera = front) } }
    }

    private fun finishCall(status: String = "ended", error: String? = null) {
        cancelCallTimeout()
        iceRestartJob?.cancel()
        iceRestartJob = null
        callConnectedAt = 0L
        com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
        runCatching { webRtcManager.close() }
        runCatching { com.sixcy.randooom.telecom.TelecomHelper.endConnection() }
        val call = _activeCall.value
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

    fun startCall(targetPeerId: String, video: Boolean) {
        val cleanTarget = normalizePubkey(targetPeerId)
        if (cleanTarget.isEmpty() || !isValidPubkey(cleanTarget)) {
            Log.w(CALL_TAG, "startCall rejected: invalid target=${cleanTarget.take(8)}")
            return
        }
        val current = _activeCall.value
        if (current != null && current.status !in listOf("ended", "failed")) {
            Log.w(CALL_TAG, "startCall ignored: already in call status=${current.status} callId=${current.callId}")
            return
        }
        val name = _peers.value.firstOrNull { it.id == cleanTarget }?.fullName ?: cleanTarget.take(8)
        val callId = UUID.randomUUID().toString()
        iceRestartAttemptedForCallId = null
        callConnectedAt = 0L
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
        Log.i(CALL_TAG, "Start call callId=$callId to=${cleanTarget.take(8)} video=$video")
        com.sixcy.randooom.telecom.TelecomHelper.placeOutgoingCall(getApplication(), name)
        scheduleCallTimeout(callId, "outgoing")
        webRtcManager.startCall(cleanTarget, callId, video)
    }

    fun acceptIncomingCall() {
        val call = _activeCall.value ?: return
        if (call.status != "incoming") {
            Log.w(CALL_TAG, "acceptIncomingCall ignored status=${call.status} callId=${call.callId}")
            return
        }
        com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
        cancelCallTimeout()
        _activeCall.value = call.copy(status = "connecting", isSpeakerOn = call.isVideo, errorMessage = null)
        val offerSdp = call.offerSdp ?: run {
            finishCall("failed", "Penawaran panggilan tidak valid.")
            return
        }
        runCatching { com.sixcy.randooom.telecom.RandooomConnectionService.currentConnection?.setActive() }
        Log.i(CALL_TAG, "Accept call callId=${call.callId} from=${call.peerId.take(8)} video=${call.isVideo}")
        webRtcManager.acceptOffer(call.peerId, call.callId, offerSdp, call.isVideo)
    }

    fun rejectIncomingCall() {
        val call = _activeCall.value ?: return
        if (call.status != "incoming") return
        Log.i(CALL_TAG, "Reject call callId=${call.callId} from=${call.peerId.take(8)}")
        val myId = _currentUser.value?.id.orEmpty()
        publishCallSignal(
            PeerMessage(type = "call_reject", senderId = myId, senderName = _currentUser.value?.fullName.orEmpty(), targetId = call.peerId,
                content = JSONObject().apply { put("callId", call.callId); put("reason", "rejected") }.toString()),
            call.callId, "reject"
        )
        finishCall("ended")
    }

    fun endCall() {
        val call = _activeCall.value ?: return
        Log.i(CALL_TAG, "End call callId=${call.callId} status=${call.status} peer=${call.peerId.take(8)}")
        val myId = _currentUser.value?.id.orEmpty()
        val type = when (call.status) {
            "outgoing", "incoming" -> "call_cancel"
            else -> "call_end"
        }
        publishCallSignal(
            PeerMessage(type = type, senderId = myId, senderName = _currentUser.value?.fullName.orEmpty(), targetId = call.peerId,
                content = JSONObject().apply { put("callId", call.callId); put("reason", "ended") }.toString()),
            call.callId, "end-$type"
        )
        finishCall("ended")
    }

    fun startGroupCall(groupId: String, video: Boolean) {
        val group = _chatGroups.value.firstOrNull { it.id == groupId } ?: return
        val myId = _currentUser.value?.id ?: return
        if (_groupCall.value != null) return
        _groupCall.value = GroupCallUiState(groupId = groupId, groupName = group.name, isVideo = video, status = "active", participants = mapOf(myId to (_currentUser.value?.fullName ?: myId)))
        groupCallManager.start(groupId, video)
        val msg = PeerMessage(type = "group_call_join", senderId = myId, senderName = _currentUser.value?.fullName.orEmpty(), groupId = groupId, content = if (video) "video" else "audio")
        publishViaNostr(msg)
    }

    fun leaveGroupCall() {
        val call = _groupCall.value ?: return
        val myId = _currentUser.value?.id ?: return
        publishViaNostr(PeerMessage(type = "group_call_leave", senderId = myId, senderName = _currentUser.value?.fullName.orEmpty(), groupId = call.groupId, content = ""))
        runCatching { groupCallManager.close() }
        _groupCall.value = null
    }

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
                _chatGroups.value = groups
                saveChatGroups()
            }

            if (rootObj.has("group_chat_messages")) {
                val groupChatObj = rootObj.getJSONObject("group_chat_messages")
                val map = mutableMapOf<String, List<PeerMessage>>()
                val groupKeys = groupChatObj.keys()
                while (groupKeys.hasNext()) {
                    val groupId = groupKeys.next()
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
        val title = if (isGroup) (groupName ?: "Randooom") else msg.senderName
        val isPing = msg.type == "ping" || msg.content == "CUY!!"
        val type = notifType ?: if (isGroup) "group" else "private"

        // Chat global: tanpa tray/notifikasi suara. Hanya getar untuk ping CUY!!.
        if (type == "global") {
            if (isPing &&
                !com.sixcy.randooom.notif.ChatNotifications.isMuted(getApplication(), type) &&
                com.sixcy.randooom.notif.ChatNotifications.isVibrationEnabled(getApplication(), type)
            ) {
                com.sixcy.randooom.notif.ChatNotifications.vibrateDevice(
                    getApplication(),
                    longArrayOf(0, 200, 100, 200, 100, 400)
                )
            }
            return
        }

        if (isPing && com.sixcy.randooom.notif.ChatNotifications.isAppInForeground &&
            com.sixcy.randooom.notif.ChatNotifications.activeChatType != type
        ) {
            if (!com.sixcy.randooom.notif.ChatNotifications.isMuted(getApplication(), type) &&
                com.sixcy.randooom.notif.ChatNotifications.isVibrationEnabled(getApplication(), type)
            ) {
                com.sixcy.randooom.notif.ChatNotifications.vibrateDevice(getApplication(), longArrayOf(0, 200, 100, 200, 100, 400))
            }
        }
        val body = when (msg.type) {
            "image" -> "${msg.senderName}: mengirim foto"
            "video" -> "${msg.senderName}: mengirim video"
            "ping" -> msg.content
            else -> if (isGroup) "${msg.senderName}: ${msg.content}" else msg.content
        }
        val chatId = if (isGroup) (msg.groupId ?: PeerMessage.GLOBAL_GROUP_ID) else msg.senderId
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

        when (msg.type) {
            "profile" -> {
                if (isFromSelf) return
                val p = runCatching { JSONObject(msg.content) }.getOrNull() ?: return
                val user = PeerUser(
                    id = senderId,
                    username = p.optString("username", msg.senderUsername.ifBlank { senderId.take(8) }).trim().lowercase(),
                    fullName = p.optString("fullName", msg.senderName.ifBlank { senderId.take(8) }),
                    statusMessage = p.optString("statusMessage", "Online (Nostr)"),
                    isOnline = p.optBoolean("isOnline", true),
                    isFriend = cachedFriendIds.contains(senderId),
                    photoBase64 = p.optString("photoBase64", "").ifBlank { null }
                )
                cachedRemoteUsers = cachedRemoteUsers.filterNot { it.id.equals(senderId, true) } + user
                if (p.optBoolean("isOnline", true)) _connectedPeerIds.update { it + senderId } else _connectedPeerIds.update { it - senderId }
                mergePeersAndFriends()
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
            "group_delete" -> {
                if (isFromSelf) return
                val gid = msg.groupId ?: return
                _chatGroups.update { list -> list.filterNot { it.id == gid } }
                saveChatGroups()
                _groupChatMessages.update { it - gid }
                saveGroupChatHistory()
            }
            "call_offer" -> {
                if (isFromSelf) return
                val age = System.currentTimeMillis() - msg.timestamp
                if (age > CALL_OFFER_MAX_AGE_MS) {
                    Log.w(CALL_TAG, "Ignored stale call_offer from={senderId.take(8)} ageMs=age eventId={msg.nostrEventId?.take(12)}")
                    return
                }
                val payload = runCatching { JSONObject(msg.content) }.getOrNull()
                if (payload == null) {
                    Log.w(CALL_TAG, "Ignored call_offer with invalid payload from={senderId.take(8)}")
                    return
                }
                val sdp = payload.optString("sdp").orEmpty()
                val isVideo = payload.optBoolean("video", false)
                val incomingCallId = payload.optString("callId").trim().ifBlank { msg.id }
                if (sdp.isBlank()) {
                    Log.w(CALL_TAG, "Ignored call_offer without SDP callId=incomingCallId from={senderId.take(8)}")
                    return
                }
                if (!markCallEventProcessed(msg.nostrEventId ?: msg.id)) {
                    Log.i(CALL_TAG, "Duplicate call_offer ignored callId=incomingCallId eventId={msg.nostrEventId?.take(12)}")
                    return
                }
                val currentCall = _activeCall.value
                val myPubkey = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
                val name = _peers.value.firstOrNull { it.id == senderId }?.fullName ?: senderId.take(8)
                Log.i(CALL_TAG, "Incoming call_offer callId=incomingCallId from={senderId.take(8)} video=isVideo ageMs=age sdpLen={sdp.length}")

                if (currentCall != null && currentCall.status == "outgoing") {
                    // Glare: both sides calling. Deterministic tie-breaker on normalized pubkeys.
                    if (myPubkey.isNotEmpty() && myPubkey < senderId) {
                        Log.i(CALL_TAG, "Glare: polite peer yielding outgoing callId={currentCall.callId} to incoming=incomingCallId from={senderId.take(8)}")
                        publishCallSignal(
                            PeerMessage(type = "call_cancel", senderId = myPubkey, senderName = _currentUser.value?.fullName.orEmpty(), targetId = currentCall.peerId,
                                content = JSONObject().apply { put("callId", currentCall.callId); put("reason", "glare-yield") }.toString()),
                            currentCall.callId, "glare-yield"
                        )
                        runCatching { webRtcManager.close() }
                        runCatching { com.sixcy.randooom.telecom.TelecomHelper.endConnection() }
                        cancelCallTimeout()
                    } else {
                        Log.i(CALL_TAG, "Glare: impolite peer ignoring incoming offer callId=incomingCallId from={senderId.take(8)} (keeping outgoing={currentCall.callId})")
                        publishCallSignal(
                            PeerMessage(type = "call_busy", senderId = myPubkey, senderName = _currentUser.value?.fullName.orEmpty(), targetId = senderId,
                                content = JSONObject().apply { put("callId", incomingCallId); put("reason", "glare") }.toString()),
                            incomingCallId, "glare-busy"
                        )
                        return
                    }
                } else if (currentCall != null && currentCall.status in listOf("incoming", "connecting", "connected", "reconnecting")) {
                    Log.i(CALL_TAG, "Busy: rejecting incoming callId=incomingCallId from={senderId.take(8)} activeCallId={currentCall.callId}")
                    publishCallSignal(
                        PeerMessage(type = "call_busy", senderId = myPubkey, senderName = _currentUser.value?.fullName.orEmpty(), targetId = senderId,
                            content = JSONObject().apply { put("callId", incomingCallId); put("reason", "busy") }.toString()),
                        incomingCallId, "busy"
                    )
                    return
                }

                iceRestartAttemptedForCallId = null
                callConnectedAt = 0L
                _activeCall.value = CallUiState(peerId = senderId, peerName = name, isVideo = isVideo, status = "incoming", offerSdp = sdp, callId = incomingCallId, isSpeakerOn = isVideo, isCameraOn = isVideo, startedAt = System.currentTimeMillis())
                com.sixcy.randooom.telecom.TelecomHelper.addIncomingCall(getApplication(), name, isVideo)
                scheduleCallTimeout(incomingCallId, "incoming")
            }
            "call_answer" -> {
                if (isFromSelf) return
                if (!markCallEventProcessed(msg.nostrEventId ?: (msg.id + ":ans"))) return
                val payload = runCatching { JSONObject(msg.content) }.getOrNull()
                if (payload == null) {
                    Log.w(CALL_TAG, "Ignored call_answer invalid payload from={senderId.take(8)}")
                    return
                }
                val answerCallId = payload.optString("callId").trim()
                val sdp = payload.optString("sdp").orEmpty()
                val currentCall = _activeCall.value
                if (currentCall == null) {
                    Log.w(CALL_TAG, "Ignored call_answer no active call from={senderId.take(8)} callId=answerCallId")
                    return
                }
                if (answerCallId.isNotBlank() && currentCall.callId.isNotBlank() && answerCallId != currentCall.callId) {
                    Log.w(CALL_TAG, "Ignored call_answer callId mismatch current={currentCall.callId} got=answerCallId")
                    return
                }
                if (currentCall.peerId != senderId) {
                    Log.w(CALL_TAG, "Ignored call_answer from unexpected peer={senderId.take(8)} expected={currentCall.peerId.take(8)}")
                    return
                }
                if (sdp.isBlank()) {
                    Log.w(CALL_TAG, "Ignored call_answer empty sdp callId={currentCall.callId}")
                    return
                }
                Log.i(CALL_TAG, "Received call_answer callId={currentCall.callId} from={senderId.take(8)} sdpLen={sdp.length}")
                cancelCallTimeout()
                webRtcManager.setRemoteAnswer(sdp, currentCall.callId)
                _activeCall.update { it?.copy(status = "connecting", errorMessage = null) }
                runCatching { com.sixcy.randooom.telecom.RandooomConnectionService.currentConnection?.setActive() }
            }
            "call_ice" -> {
                if (isFromSelf) return
                if (!markCallEventProcessed(msg.nostrEventId ?: (msg.id + ":ice"))) return
                val cand = runCatching { JSONObject(msg.content) }.getOrNull()
                if (cand == null) {
                    Log.w(CALL_TAG, "Ignored call_ice invalid payload from={senderId.take(8)}")
                    return
                }
                val iceCallId = cand.optString("callId").trim()
                val currentCall = _activeCall.value
                if (currentCall == null) {
                    Log.w(CALL_TAG, "Ignored call_ice no active call from={senderId.take(8)} callId=iceCallId")
                    return
                }
                if (iceCallId.isNotBlank() && currentCall.callId.isNotBlank() && iceCallId != currentCall.callId) {
                    Log.w(CALL_TAG, "Ignored call_ice callId mismatch current={currentCall.callId} got=iceCallId")
                    return
                }
                if (currentCall.peerId != senderId) {
                    Log.w(CALL_TAG, "Ignored call_ice from unexpected peer={senderId.take(8)}")
                    return
                }
                val c = cand.optString("candidate").orEmpty().ifBlank { msg.content }
                if (c.isNotBlank()) {
                    webRtcManager.addIce(c, cand.optString("sdpMid", "0"), cand.optInt("sdpMLineIndex", 0), currentCall.callId)
                }
            }
            "call_reject", "call_end", "call_cancel", "call_busy" -> {
                if (isFromSelf) return
                if (!markCallEventProcessed(msg.nostrEventId ?: (msg.id + ":" + msg.type))) return
                val payload = runCatching { JSONObject(msg.content) }.getOrNull()
                val signalCallId = payload?.optString("callId")?.trim().orEmpty()
                val reason = payload?.optString("reason")?.trim().orEmpty().ifBlank { msg.content.trim() }
                val currentCall = _activeCall.value
                if (currentCall == null) {
                    Log.i(CALL_TAG, "Ignored {msg.type} no active call from={senderId.take(8)} callId=signalCallId")
                    com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
                    return
                }
                if (signalCallId.isNotBlank() && currentCall.callId.isNotBlank() && signalCallId != currentCall.callId) {
                    Log.w(CALL_TAG, "Ignored {msg.type} callId mismatch current={currentCall.callId} got=signalCallId")
                    return
                }
                if (currentCall.peerId != senderId) {
                    Log.w(CALL_TAG, "Ignored {msg.type} from unexpected peer={senderId.take(8)} expected={currentCall.peerId.take(8)}")
                    return
                }
                Log.i(CALL_TAG, "Received {msg.type} callId={currentCall.callId} from={senderId.take(8)} reason=reason")
                val msgText = when {
                    msg.type == "call_busy" || reason == "busy" -> "Pengguna sedang sibuk."
                    msg.type == "call_reject" && reason == "rejected" -> "Panggilan ditolak."
                    reason == "timeout" -> "Panggilan tidak dijawab."
                    else -> null
                }
                finishCall("ended", msgText)
            }            "group_call_join" -> {
                if (isFromSelf) return
                val gid = msg.groupId ?: return
                val active = _groupCall.value
                if (active != null && active.groupId == gid) {
                    val name = msg.senderName.ifBlank { senderId }
                    _groupCall.update { it?.copy(participants = it.participants + (senderId to name)) }
                    // Existing participant creates offer to the joiner
                    runCatching { groupCallManager.createOfferTo(senderId) }
                }
            }
            "group_call_offer" -> {
                if (isFromSelf) return
                val gid = msg.groupId ?: return
                val active = _groupCall.value ?: return
                if (active.groupId != gid) return
                val payload = runCatching { JSONObject(msg.content) }.getOrNull() ?: return
                val sdp = payload.optString("sdp")
                if (sdp.isNotBlank()) {
                    val name = msg.senderName.ifBlank { senderId }
                    _groupCall.update { it?.copy(participants = it.participants + (senderId to name)) }
                    runCatching { groupCallManager.handleOffer(senderId, sdp) }
                }
            }
            "group_call_answer" -> {
                if (isFromSelf) return
                val gid = msg.groupId ?: return
                val active = _groupCall.value ?: return
                if (active.groupId != gid) return
                val payload = runCatching { JSONObject(msg.content) }.getOrNull() ?: return
                val sdp = payload.optString("sdp")
                if (sdp.isNotBlank()) runCatching { groupCallManager.handleAnswer(senderId, sdp) }
            }
            "group_call_ice" -> {
                if (isFromSelf) return
                val gid = msg.groupId ?: return
                val active = _groupCall.value ?: return
                if (active.groupId != gid) return
                val cand = runCatching { JSONObject(msg.content) }.getOrNull() ?: return
                val c = cand.optString("candidate")
                if (c.isNotBlank()) runCatching { groupCallManager.addIce(senderId, c, cand.optString("sdpMid","0"), cand.optInt("sdpMLineIndex",0)) }
            }
            "group_call_leave" -> {
                if (isFromSelf) return
                val gid = msg.groupId ?: return
                val active = _groupCall.value ?: return
                if (active.groupId != gid) return
                runCatching { groupCallManager.removePeer(senderId) }
                _groupCall.update { it?.copy(participants = it.participants - senderId, speakingPeerIds = it.speakingPeerIds - senderId) }
            }
            "group_call_speaking" -> {
                if (isFromSelf) return
                val gid = msg.groupId ?: return
                val active = _groupCall.value ?: return
                if (active.groupId != gid) return
                val speaking = msg.content == "1"
                _groupCall.update { it?.copy(speakingPeerIds = if (speaking) it.speakingPeerIds + senderId else it.speakingPeerIds - senderId) }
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
                val isGlobalGroup = (gid.isNullOrEmpty() || gid == PeerMessage.GLOBAL_GROUP_ID) && msg.targetId.isNullOrEmpty()
                val isNamedGroup = !gid.isNullOrEmpty() && gid != PeerMessage.GLOBAL_GROUP_ID
                val isGroupMsg = isGlobalGroup || isNamedGroup
                if (isGroupMsg) {
                    if (gid.isNullOrEmpty() || gid == PeerMessage.GLOBAL_GROUP_ID) {
                        val isNew = addGlobalGroupMessage(msg)
                        if (isNew) {
                            notifyIncoming(msg, isGroup = true, groupName = "Randooom", notifType = "global")
                            saveChatHistory()
                        }
                    } else {
                        val target = msg.targetId?.trim()?.lowercase().orEmpty()
                        if (target.isNotEmpty() && target != myId) return
                        val group = _chatGroups.value.firstOrNull { it.id == gid }
                        if (group == null) {
                            Log.w("PeerViewModel", "Ignored group msg for unknown group=$gid from=${senderId.take(8)}")
                            return
                        }
                        if (!group.memberIds.contains(senderId) && senderId != "system") {
                            Log.w("PeerViewModel", "Ignored group msg from non-member sender=${senderId.take(8)} group=$gid")
                            return
                        }
                        if (group.kickedMemberIds.contains(senderId)) {
                            Log.w("PeerViewModel", "Ignored group msg from kicked sender=${senderId.take(8)} group=$gid")
                            return
                        }
                        val isNew = addGroupChatMessage(gid, msg)
                        if (isNew) {
                            val gName = group.name.ifBlank { "Grup" }
                            notifyIncoming(msg, isGroup = true, groupName = gName)
                            saveGroupChatHistory()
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
                _typingStatus.update { map ->
                    map + (friendId to msg.isTyping)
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








