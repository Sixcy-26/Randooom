package com.sixcy.randooom.peer

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    val peerId: String = "",
    val peerName: String = "",
    val isVideo: Boolean = false,
    val status: String = "idle", // outgoing, incoming, connecting, connected, ended
    val offerSdp: String? = null
)

data class GroupCallUiState(
    val groupId: String = "",
    val groupName: String = "",
    val isVideo: Boolean = false,
    val status: String = "active",
    val participants: Map<String, String> = emptyMap(),
    val speakingPeerIds: Set<String> = emptySet()
)

class PeerViewModel(application: Application) : AndroidViewModel(application) {

    private companion object {
        // Tipe pesan yang termasuk kanal chat global (bukan DM/grup custom).
        val GLOBAL_CHAT_MESSAGE_TYPES = setOf("group", "image", "video", "ping", "reaction", "file", "audio")
    }

    private val nostrClient = NostrNativeClient()
    private val nostrSigner by lazy { NostrSignerManager(getApplication()) }
    val webRtcManager by lazy {
        com.sixcy.randooom.webrtc.NativeWebRtcCallManager(
            getApplication(),
            onLocalSdp = { type, sdp, targetId, video ->
                val payload = JSONObject().apply { put("sdp", sdp); put("type", type); put("video", video) }.toString()
                val msg = PeerMessage(type = if (type=="offer") "call_offer" else "call_answer", senderId = _currentUser.value?.id.orEmpty(), senderName = _currentUser.value?.fullName.orEmpty(), targetId = targetId, content = payload)
                publishViaNostr(msg)
            },
            onIce = { candidate, targetId ->
                val msg = PeerMessage(type = "call_ice", senderId = _currentUser.value?.id.orEmpty(), senderName = _currentUser.value?.fullName.orEmpty(), targetId = targetId, content = candidate)
                publishViaNostr(msg)
            },
            onState = { state -> if (state.contains("connected")) _activeCall.update { it?.copy(status = "connected") } else if (state.contains("failed") || state.contains("closed")) { nativeWebRtcClose() } }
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

    private val _privateMessages = MutableStateFlow<Map<String, List<PeerMessage>>>(emptyMap())
    val privateMessages: StateFlow<Map<String, List<PeerMessage>>> = _privateMessages.asStateFlow()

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
            val secret = when {
                !msg.targetId.isNullOrBlank() -> EncryptionHelper.secretForPeers(msg.senderId, msg.targetId)
                !msg.groupId.isNullOrBlank() && msg.groupId != PeerMessage.GLOBAL_GROUP_ID -> EncryptionHelper.secretForGroup(msg.groupId)
                else -> EncryptionHelper.DEFAULT_SECRET
            }
            val tag = if (isGlobalChatMessage(msg)) globalChatTag() else NostrSignerManager.APP_TAG
            val event = nostrSigner.signAppMessage(msg.toWireJson(secret), msg.timestamp / 1000L, tag)
            val eventId = event.optString("id", "").takeIf { it.isNotBlank() }
            nostrClient.publish(event)
            eventId
        } catch (e: Exception) {
            Log.w("PeerViewModel", "publishViaNostr failed: ${e.message}")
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

    private fun processIncomingNostrProfile(pubkey: String, content: String) {
        val cleanPubkey = pubkey.trim().lowercase()
        if (cleanPubkey.isEmpty()) return
        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val isFromSelf = cleanPubkey == myId
        val obj = runCatching { JSONObject(content) }.getOrNull() ?: return
        
        val username = obj.optString("name", cleanPubkey.take(8)).trim().lowercase()
        val fullName = obj.optString("display_name", obj.optString("name", cleanPubkey.take(8)))
        val statusMessage = obj.optString("about", "Online (Nostr)")
        val photoBase64 = obj.optString("picture", "").ifBlank { null }
        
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
        
        val user = PeerUser(
            id = cleanPubkey,
            username = username,
            fullName = fullName,
            statusMessage = statusMessage,
            isOnline = true,
            isFriend = cachedFriendIds.contains(cleanPubkey),
            photoBase64 = photoBase64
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
                    val kind = eventJson.optInt("kind", 1)
                    val pubkey = eventJson.optString("pubkey", "")
                    val content = eventJson.optString("content", "")
                    if (!hasAcceptedAppTag(eventJson)) return

                    when (kind) {
                        0 -> processIncomingNostrProfile(pubkey, content)
                        3 -> processIncomingNostrContactList(pubkey, eventJson.optJSONArray("tags"))
                        40 -> processIncomingNostrGroup(pubkey, content)
                        1 -> {
                            val msg = PeerMessage.parseJson(content) ?: return
                            // Tolak pesan chat global lama (tag lama) agar tidak masuk ke ruang global baru.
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
                    broadcastProfilePresence(online = true)
                    publishNostrContactList()
                }
            }
        })
        nostrClient.connect()
        val appTag = NostrSignerManager.APP_TAG
        val globalTag = globalChatTag()
        nostrClient.subscribe("$appTag-app", """{"kinds":[0,1,3,40],"#t":["$appTag","$globalTag"],"limit":200}""")
        nostrClient.subscribe("$appTag-${user.id}", """{"kinds":[0,1,3,40],"#p":["${user.id}"],"limit":200}""")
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
        val arr = JSONArray(); reqs.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun loadFriendRequests(userId: String): List<String> {
        val key = "friend_reqs_${userId.trim().lowercase()}"
        val jsonStr = prefs.getString(key, null) ?: return emptyList()
        return try { val arr = JSONArray(jsonStr); (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() } } catch (e: Exception) { emptyList() }
    }

    private fun loadSession() {
        val savedId = prefs.getString("current_user_id", null)?.trim().orEmpty()
        val isFirebaseFlag = prefs.getBoolean("is_firebase_account", false) || prefs.contains("firebase_uid")
        val isInvalidNostrHex = savedId.isNotEmpty() && (!Regex("^[0-9a-f]{64}$").matches(savedId.lowercase()))

        if (isFirebaseFlag || isInvalidNostrHex) {
            _isLegacyFirebaseAccount.value = true
            return
        }

        if (savedId.isEmpty()) {
            saveSession(null)
            return
        }
        val cached = _registeredAccounts.value.find { it.id == savedId }
        val user = cached ?: PeerUser(id = savedId, username = prefs.getString("current_username", "") ?: "", fullName = prefs.getString("current_fullname", "") ?: savedId.take(8), statusMessage = "Online (Nostr)", isOnline = true)
        cachedFriendIds = loadFriendsCache(savedId)
        _friendRequests.value = loadFriendRequests(savedId)
        _currentUser.value = user.copy(isOnline = true)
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
                val arr = root.getJSONArray(groupId)
                val list = mutableListOf<PeerMessage>()
                for (i in 0 until arr.length()) { PeerMessage.parseJson(arr.getString(i))?.let { list.add(it) } }
                map[groupId] = list
            }
            _groupChatMessages.value = map
        } catch (_: Exception) { /* ignore */ }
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
                _groupMessages.value = list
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
                    map[friendId] = list
                }
                _privateMessages.value = map
            } catch (_: Exception) { /* ignore */ }
        }
        val archived = prefs.getStringSet("archived_private_chats", emptySet()) ?: emptySet()
        _archivedPrivateChats.value = archived.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        val blocked = prefs.getStringSet("blocked_user_ids", emptySet()) ?: emptySet()
        _blockedUserIds.value = blocked.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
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
            prefs.edit()
                .putString("private_messages", privateObj.toString())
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
        val user = _currentUser.value ?: return
        val profile = JSONObject().apply {
            put("username", user.username)
            put("fullName", user.fullName)
            put("statusMessage", if (online) user.statusMessage else "Offline")
            put("isOnline", online)
            put("photoBase64", user.photoBase64 ?: "")
        }
        val msg = PeerMessage(
            type = "profile",
            senderId = user.id,
            senderName = user.fullName,
            senderUsername = user.username,
            content = profile.toString()
        )
        publishViaNostr(msg)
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
        val pubKey = try { nostrSigner.pubKeyHex() } catch (e: Exception) { onResult(false, "Gagal memuat kunci Nostr: ${e.message}"); return }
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
        if (online) { initPeerEngineIfReady(); connectToOnlinePeers() }
        broadcastProfilePresence(online)
    }

    fun logoutUser() {
        broadcastProfilePresence(false)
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

    fun sendFriendRequest(targetPeerId: String, onResult: (Boolean, String?) -> Unit) {
        val user = _currentUser.value ?: return
        val cleanTarget = targetPeerId.trim().lowercase()
        if (cleanTarget.isEmpty() || cleanTarget == user.id.lowercase()) { onResult(false, "Tidak dapat menambah diri sendiri."); return }
        if (cachedFriendIds.contains(cleanTarget)) { onResult(false, "Sudah menjadi teman."); return }
        val msg = PeerMessage(type = "friend_request", senderId = user.id, senderName = user.fullName, senderUsername = user.username, targetId = cleanTarget, content = user.username)
        publishViaNostr(msg)
        onResult(true, "Permintaan pertemanan terkirim!")
    }

    fun acceptFriendRequest(senderId: String, onResult: (Boolean, String?) -> Unit) {
        val user = _currentUser.value ?: return
        val cleanSender = senderId.trim().lowercase()
        if (cleanSender.isEmpty()) return
        cachedFriendIds = cachedFriendIds + cleanSender
        saveFriendsCache(user.id, cachedFriendIds)
        publishNostrContactList()
        _friendRequests.update { it - cleanSender }
        saveFriendRequests(user.id, _friendRequests.value)
        mergePeersAndFriends()
        connectToPeer(cleanSender)
        val msg = PeerMessage(type = "friend_accept", senderId = user.id, senderName = user.fullName, senderUsername = user.username, targetId = cleanSender, content = "accepted")
        publishViaNostr(msg)
        onResult(true, null)
    }

    fun rejectFriendRequest(senderId: String, onResult: (Boolean, String?) -> Unit) {
        val user = _currentUser.value ?: return
        val cleanSender = senderId.trim().lowercase()
        if (cleanSender.isEmpty()) return
        _friendRequests.update { it - cleanSender }
        saveFriendRequests(user.id, _friendRequests.value)
        val msg = PeerMessage(type = "friend_reject", senderId = user.id, senderName = user.fullName, senderUsername = user.username, targetId = cleanSender, content = "rejected")
        publishViaNostr(msg)
        onResult(true, null)
    }

    fun connectToPeer(peerId: String) {
        val cleanId = peerId.trim().lowercase()
        if (cleanId.isEmpty() || cleanId == _currentUser.value?.id?.lowercase()) return
        _connectedPeerIds.update { it + cleanId }
        mergePeersAndFriends()
    }

    private fun flushPendingPrivateMessages(peerId: String) { if (peerId.isBlank()) return }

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
        _groupMessages.update { current -> if (current.any { it.id == msg.id }) current else current + msg }
        saveChatHistory()
        val eventId = publishViaNostr(msg)
        if (!eventId.isNullOrBlank()) {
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
        val toAdd = friendIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != me && !group.memberIds.contains(it) }.distinct()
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
        _groupChatMessages.update { current -> val list = current[cleanGroupId] ?: emptyList(); if (list.any { it.id == msg.id }) current else current + (cleanGroupId to (list + msg)) }
        saveGroupChatHistory()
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

        _privateMessages.update { currentMap ->
            val list = currentMap[cleanTarget] ?: emptyList()
            if (list.any { it.id == msg.id }) currentMap else currentMap + (cleanTarget to (list + msg))
        }
        saveChatHistory()

        val eventId = publishViaNostr(msg)
        if (!eventId.isNullOrBlank()) {
            _privateMessages.update { currentMap ->
                val list = currentMap[cleanTarget] ?: return@update currentMap
                currentMap + (cleanTarget to list.map { if (it.id == msg.id) it.copy(nostrEventId = eventId) else it })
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

        _privateMessages.update { currentMap ->
            val list = currentMap[cleanTarget] ?: emptyList()
            if (list.any { it.id == msg.id }) currentMap else currentMap + (cleanTarget to (list + msg))
        }
        saveChatHistory()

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

    fun startCall(targetPeerId: String, video: Boolean) {
        val cleanTarget = targetPeerId.trim().lowercase()
        if (cleanTarget.isEmpty()) return
        if (_activeCall.value != null) return
        val name = _peers.value.firstOrNull { it.id == cleanTarget }?.fullName ?: cleanTarget
        _activeCall.value = CallUiState(peerId = cleanTarget, peerName = name, isVideo = video, status = "outgoing")
        Log.i("PeerViewModel", "Start call to=$cleanTarget video=$video")
        com.sixcy.randooom.telecom.TelecomHelper.placeOutgoingCall(getApplication(), name)
        webRtcManager.startCall(cleanTarget, video)
    }

    fun acceptIncomingCall() {
        val call = _activeCall.value ?: return
        com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
        _activeCall.value = call.copy(status = "connecting")
        val offerSdp = call.offerSdp ?: return
        runCatching { com.sixcy.randooom.telecom.RandooomConnectionService.currentConnection?.setActive() }
        webRtcManager.acceptOffer(call.peerId, offerSdp, call.isVideo)
    }

    fun rejectIncomingCall() {
        val call = _activeCall.value ?: return
        com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
        val msg = PeerMessage(type = "call_reject", senderId = _currentUser.value?.id.orEmpty(), senderName = _currentUser.value?.fullName.orEmpty(), targetId = call.peerId, content = "rejected")
        publishViaNostr(msg)
        runCatching { webRtcManager.close() }
        runCatching { com.sixcy.randooom.telecom.TelecomHelper.endConnection() }
        _activeCall.value = null
    }

    fun endCall() {
        val call = _activeCall.value
        com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
        if (call != null) {
            val msg = PeerMessage(type = "call_end", senderId = _currentUser.value?.id.orEmpty(), senderName = _currentUser.value?.fullName.orEmpty(), targetId = call.peerId, content = "")
            publishViaNostr(msg)
        }
        runCatching { webRtcManager.close() }
        runCatching { com.sixcy.randooom.telecom.TelecomHelper.endConnection() }
        _activeCall.value = null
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

    fun clearPrivateChat(friendId: String) {
        val clean = friendId.trim().lowercase()
        val ids = (_privateMessages.value[clean] ?: emptyList()).mapNotNull { it.nostrEventId ?: it.id.takeIf { id -> id.isNotBlank() } }
        deleteHistoryEventsFromRelays(ids)
        _privateMessages.update { current ->
            val updated = current.toMutableMap()
            updated[clean] = emptyList()
            updated
        }
        _archivedPrivateChats.update { it - clean }
        saveChatHistory()
    }

    fun archivePrivateChat(friendId: String) {
        val clean = friendId.trim().lowercase()
        if (clean.isEmpty()) return
        _archivedPrivateChats.update { it + clean }
        saveChatHistory()
    }

    fun unarchivePrivateChat(friendId: String) {
        val clean = friendId.trim().lowercase()
        _archivedPrivateChats.update { it - clean }
        saveChatHistory()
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
            "friend_request" -> {
                if (isFromSelf) return
                val target = msg.targetId?.trim()?.lowercase().orEmpty()
                if (target.isNotEmpty() && target != myId) return
                if (cachedFriendIds.contains(senderId)) return
                val updated = (_friendRequests.value + senderId).distinct()
                if (updated != _friendRequests.value) {
                    _friendRequests.value = updated
                    val me = _currentUser.value?.id ?: return
                    saveFriendRequests(me, updated)
                    com.sixcy.randooom.notif.ChatNotifications.showFriendRequestNotification(getApplication(), senderId)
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
                val g = ChatGroup.fromMap(mapOf(
                    "id" to p.optString("groupId", msg.groupId ?: ""),
                    "name" to p.optString("name", "Grup"),
                    "memberIds" to (0 until (p.optJSONArray("memberIds")?.length() ?: 0)).map { i -> p.optJSONArray("memberIds")!!.optString(i) },
                    "adminIds" to (0 until (p.optJSONArray("adminIds")?.length() ?: 0)).map { i -> p.optJSONArray("adminIds")!!.optString(i) },
                    "createdBy" to p.optString("createdBy", senderId),
                    "createdAt" to p.optLong("createdAt", System.currentTimeMillis())
                )) ?: return
                if (g.memberIds.contains(myId)) {
                    _chatGroups.update { list -> val exists = list.any { it.id == g.id }; if (exists) list.map { if (it.id == g.id) g else it } else list + g }
                    saveChatGroups()
                }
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
                val payload = runCatching { JSONObject(msg.content) }.getOrNull()
                val sdp = payload?.optString("sdp").orEmpty()
                val isVideo = payload?.optBoolean("video", false) ?: false
                val name = _peers.value.firstOrNull { it.id == senderId }?.fullName ?: senderId
                Log.i("PeerViewModel", "Incoming call_offer from=$senderId video=$isVideo sdp=${sdp.length}")
                _activeCall.value = CallUiState(peerId = senderId, peerName = name, isVideo = isVideo, status = "incoming", offerSdp = sdp)
                com.sixcy.randooom.telecom.TelecomHelper.addIncomingCall(getApplication(), name, isVideo)
            }
            "call_answer" -> {
                if (isFromSelf) return
                val payload = runCatching { JSONObject(msg.content) }.getOrNull()
                val sdp = payload?.optString("sdp").orEmpty()
                if (sdp.isNotBlank()) {
                    webRtcManager.setRemoteAnswer(sdp)
                    _activeCall.update { it?.copy(status = "connected") }
                    runCatching { com.sixcy.randooom.telecom.RandooomConnectionService.currentConnection?.setActive() }
                }
            }
            "call_ice" -> {
                if (isFromSelf) return
                val cand = runCatching { JSONObject(msg.content) }.getOrNull()
                val c = cand?.optString("candidate").orEmpty().ifBlank { msg.content }
                if (c.isNotBlank()) webRtcManager.addIce(c, cand?.optString("sdpMid","0") ?: "0", cand?.optInt("sdpMLineIndex",0) ?: 0)
            }
            "call_reject", "call_end" -> {
                if (isFromSelf) return
                runCatching { webRtcManager.close() }
                runCatching { com.sixcy.randooom.telecom.TelecomHelper.endConnection() }
                _activeCall.value = null
            }
            "group_call_join" -> {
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
                        val isNew = _groupMessages.value.none { it.id == msg.id }
                        _groupMessages.update { current ->
                            if (current.any { it.id == msg.id }) current else current + msg
                        }
                        if (isNew) notifyIncoming(msg, isGroup = true, groupName = "Randooom", notifType = "global")
                        if (isNew) saveChatHistory()
                    } else {
                        val isNew = (_groupChatMessages.value[gid] ?: emptyList()).none { it.id == msg.id }
                        _groupChatMessages.update { current ->
                            val list = current[gid] ?: emptyList()
                            if (list.any { it.id == msg.id }) current else current + (gid to (list + msg))
                        }
                        if (isNew) {
                            val gName = _chatGroups.value.firstOrNull { it.id == gid }?.name ?: "Grup"
                            notifyIncoming(msg, isGroup = true, groupName = gName)
                            saveGroupChatHistory()
                        }
                    }
                } else {
                    // private image/video/ping
                    val friendId = senderId
                    if (friendId.isEmpty()) return
                    val incoming = if (msg.type == "ping") msg.copy(msgStatus = "delivered") else msg
                    val isNew = (_privateMessages.value[friendId] ?: emptyList()).none { it.id == incoming.id }
                    _privateMessages.update { map ->
                        val list = map[friendId] ?: emptyList()
                        if (list.any { it.id == incoming.id }) map else map + (friendId to (list + incoming))
                    }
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
                val friendId = senderId
                if (friendId.isEmpty()) return
                val isNew = (_privateMessages.value[friendId] ?: emptyList()).none { it.id == msg.id }
                _privateMessages.update { map ->
                    val list = map[friendId] ?: emptyList()
                    if (list.any { it.id == msg.id }) map else map + (friendId to (list + msg))
                }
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








