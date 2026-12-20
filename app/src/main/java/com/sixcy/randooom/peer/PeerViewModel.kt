package com.sixcy.randooom.peer

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import android.util.Patterns
import android.webkit.WebView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/**
 * Hybrid Online + P2P ViewModel:
 * - Server handles online accounts, unique usernames, friends list, and presence discovery.
 * - WebRTC (WebView) handles direct P2P group chat, private chat, ping, typing, and receipts.
 */
data class CallUiState(
    val peerId: String = "",
    val peerName: String = "",
    val isVideo: Boolean = false,
    val status: String = "idle" // outgoing, incoming, connecting, connected, ended
)

class PeerViewModel(application: Application) : AndroidViewModel(application), PeerBridgeListener {

    private var webView: WebView? = null
    private val prefs: SharedPreferences =
        application.getSharedPreferences("randooom_prefs", Context.MODE_PRIVATE)
    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }
    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }

    private var usersListener: ListenerRegistration? = null
    private var currentUserListener: ListenerRegistration? = null
    private var groupsListener: ListenerRegistration? = null
    private var globalChatListener: ListenerRegistration? = null
    private var privateInboxListener: ListenerRegistration? = null
    private val groupMessageListeners = mutableMapOf<String, ListenerRegistration>()

    private var cachedRemoteUsers: List<PeerUser> = emptyList()
    private var cachedFriendIds: Set<String> = emptySet()

    private val _currentUser = MutableStateFlow<PeerUser?>(null)
    val currentUser: StateFlow<PeerUser?> = _currentUser.asStateFlow()

    private val _isEngineReady = MutableStateFlow(false)
    val isEngineReady: StateFlow<Boolean> = _isEngineReady.asStateFlow()

    private val _isP2pReady = MutableStateFlow(false)
    val isP2pReady: StateFlow<Boolean> = _isP2pReady.asStateFlow()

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

    private val _groupMessages = MutableStateFlow<List<PeerMessage>>(emptyList())
    val groupMessages: StateFlow<List<PeerMessage>> = _groupMessages.asStateFlow()

    private val _chatGroups = MutableStateFlow<List<ChatGroup>>(emptyList())
    val chatGroups: StateFlow<List<ChatGroup>> = _chatGroups.asStateFlow()

    private val _groupChatMessages = MutableStateFlow<Map<String, List<PeerMessage>>>(emptyMap())
    val groupChatMessages: StateFlow<Map<String, List<PeerMessage>>> = _groupChatMessages.asStateFlow()

    private val _privateMessages = MutableStateFlow<Map<String, List<PeerMessage>>>(emptyMap())
    val privateMessages: StateFlow<Map<String, List<PeerMessage>>> = _privateMessages.asStateFlow()

    private val _typingStatus = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val typingStatus: StateFlow<Map<String, Boolean>> = _typingStatus.asStateFlow()

    private val _registeredAccounts = MutableStateFlow<List<PeerUser>>(emptyList())

    private val _peers = MutableStateFlow<List<PeerUser>>(emptyList())
    val peers: StateFlow<List<PeerUser>> = _peers.asStateFlow()

    init {
        loadRegisteredAccounts()
        loadChatHistory()
        loadChatGroups()
        loadGroupChatHistory()
        loadSession()
    }

    fun clearOnlineError() {
        _onlineError.value = null
    }

    fun clearCallError() {
        _callError.value = null
    }

    fun attachWebView(view: WebView) {
        this.webView = view
    }

    private fun jsArg(value: String): String = JSONObject.quote(value)

    private fun executeJs(script: String) {
        webView?.post {
            webView?.evaluateJavascript(script, null)
        }
    }

    private fun initPeerEngineIfReady() {
        val user = _currentUser.value ?: return
        if (!_isEngineReady.value) return
        executeJs("initPeer(${jsArg(user.id)}, ${jsArg(user.fullName)})")
    }

    private fun connectToOnlinePeers() {
        if (!_isP2pReady.value) return
        val myId = _currentUser.value?.id ?: return
        cachedRemoteUsers
            .filter { it.id != myId && it.isOnline }
            .forEach { connectToPeer(it.id) }
    }

    private fun friendlyAuthError(e: Exception?): String {
        if (e == null) return "Autentikasi gagal."
        val code = (e as? FirebaseAuthException)?.errorCode
        val msg = e.message.orEmpty()
        Log.e("PeerViewModel", "Auth error (code=$code): $msg", e)

        return when (code) {
            "ERROR_INVALID_EMAIL" -> "Format email tidak valid."
            "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" -> "Email atau password salah."
            "ERROR_USER_NOT_FOUND" -> "Akun dengan email ini belum terdaftar."
            "ERROR_EMAIL_ALREADY_IN_USE" -> "Email sudah terdaftar. Silakan masuk di tab Masuk."
            "ERROR_WEAK_PASSWORD" -> "Password terlalu lemah (minimal 6 karakter)."
            "ERROR_TOO_MANY_REQUESTS" -> "Terlalu banyak percobaan. Coba beberapa saat lagi."
            "ERROR_OPERATION_NOT_ALLOWED" -> "Login Email/Password belum diaktifkan."
            "ERROR_USER_DISABLED" -> "Akun ini telah dinonaktifkan."
            "ERROR_NETWORK_REQUEST_FAILED" -> "Tidak ada koneksi internet. Periksa jaringan Anda."
            else -> when {
                msg.contains("network error", ignoreCase = true) ->
                    "Tidak ada koneksi internet. Periksa jaringan Anda."
                msg.isNotBlank() -> msg
                else -> "Autentikasi gagal."
            }
        }
    }

    private fun hasInternetConnection(): Boolean {
        val cm = getApplication<Application>()
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun friendlyFirestoreError(e: Exception?): String {
        if (e == null) return "Gagal terhubung ke server."
        val fsCode = (e as? FirebaseFirestoreException)?.code
        val msg = e.message.orEmpty()
        Log.e("PeerViewModel", "Server error (code=$fsCode): $msg", e)

        return when {
            fsCode == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                msg.contains("PERMISSION_DENIED", ignoreCase = true) -> {
                "Akses ke server ditolak. Coba masuk ulang atau periksa koneksi akun."
            }
            fsCode == FirebaseFirestoreException.Code.NOT_FOUND ||
                msg.contains("NOT_FOUND", ignoreCase = true) ->
                "Layanan belum siap. Silakan coba lagi nanti."
            fsCode == FirebaseFirestoreException.Code.UNAUTHENTICATED ||
                msg.contains("UNAUTHENTICATED", ignoreCase = true) ->
                "Sesi autentikasi berakhir. Silakan masuk lagi."
            fsCode == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                "Koneksi ke server timeout. Silakan coba lagi."
            fsCode == FirebaseFirestoreException.Code.UNAVAILABLE ||
                msg.contains("UNAVAILABLE", ignoreCase = true) ||
                msg.contains("offline", ignoreCase = true) -> {
                if (!hasInternetConnection()) {
                    "Tidak ada koneksi internet. Periksa Wi-Fi atau data seluler Anda."
                } else {
                    "Server tidak dapat dijangkau. Silakan coba lagi."
                }
            }
            msg.isNotBlank() -> msg
            else -> "Gagal terhubung ke server."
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
                        statusMessage = obj.optString("statusMessage", "Available (Ready for P2P)"),
                        isOnline = obj.optBoolean("isOnline", false),
                        isFriend = obj.optBoolean("isFriend", false),
                        photoBase64 = obj.optString("photoBase64", "").ifBlank { null }
                    )
                )
            }
            _registeredAccounts.value = list
        } catch (e: Exception) {
            e.printStackTrace()
        }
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
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun cacheAccount(user: PeerUser) {
        val updated = _registeredAccounts.value
            .filterNot { it.username.equals(user.username, ignoreCase = true) } + user
        _registeredAccounts.value = updated
        saveRegisteredAccounts(updated)
    }

    private fun parseFriendIds(raw: Any?): Set<String> {
        val list = raw as? List<*> ?: return emptySet()
        return list.mapNotNull { item ->
            (item as? String)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        }.toSet()
    }

    private fun saveFriendsCache(username: String, friends: Set<String>) {
        val key = "friends_${username.trim().lowercase()}"
        val arr = JSONArray()
        friends.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun loadFriendsCache(username: String): Set<String> {
        val key = "friends_${username.trim().lowercase()}"
        val jsonStr = prefs.getString(key, null) ?: return emptySet()
        return try {
            val arr = JSONArray(jsonStr)
            buildSet {
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i).trim().lowercase()
                    if (id.isNotEmpty()) add(id)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            emptySet()
        }
    }

    private fun loadSession() {
        val firebaseUser = auth.currentUser
        if (firebaseUser == null) {
            saveSession(null)
            return
        }

        val currentUsername = prefs.getString("current_username", null)?.trim()?.lowercase()
        if (!currentUsername.isNullOrEmpty()) {
            val cachedUser = _registeredAccounts.value.find {
                it.username.equals(currentUsername, ignoreCase = true)
            } ?: PeerUser(
                id = currentUsername,
                username = currentUsername,
                fullName = currentUsername,
                statusMessage = "Online (P2P Ready)",
                isOnline = true
            )
            cachedFriendIds = loadFriendsCache(currentUsername)
            _currentUser.value = cachedUser
            mergePeersAndFriends()
            startDirectoryListeners(currentUsername)
            setOnlineStatus(true)
            return
        }

        // Recover username profile & friends from server when Auth session exists without local prefs
        db.collection("users")
            .whereEqualTo("authUid", firebaseUser.uid)
            .limit(1)
            .get(Source.SERVER)
            .addOnSuccessListener { snapshot ->
                val doc = snapshot.documents.firstOrNull() ?: return@addOnSuccessListener
                completeLoginFromDocument(doc)
            }
            .addOnFailureListener { e ->
                _onlineError.value = friendlyFirestoreError(e)
            }
    }

    private fun saveSession(username: String?) {
        prefs.edit().putString("current_username", username).apply()
    }

    private fun loadChatGroups() {
        val jsonStr = prefs.getString("chat_groups", null) ?: return
        try {
            val arr = JSONArray(jsonStr)
            val list = (0 until arr.length()).mapNotNull { ChatGroup.fromJson(arr.getString(it)) }
            _chatGroups.value = list
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun saveChatGroups() {
        try {
            val arr = JSONArray()
            _chatGroups.value.forEach { arr.put(it.toJson()) }
            prefs.edit().putString("chat_groups", arr.toString()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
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
                for (i in 0 until arr.length()) {
                    PeerMessage.parseJson(arr.getString(i))?.let { list.add(it) }
                }
                map[groupId] = list
            }
            _groupChatMessages.value = map
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun saveGroupChatHistory() {
        try {
            val root = JSONObject()
            _groupChatMessages.value.forEach { (groupId, list) ->
                val arr = JSONArray()
                list.takeLast(300).forEach { arr.put(it.toJson()) }
                root.put(groupId, arr)
            }
            prefs.edit().putString("group_chat_messages", root.toString()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun loadChatHistory() {
        val groupJson = prefs.getString("group_messages", null)
        if (groupJson != null) {
            try {
                val arr = JSONArray(groupJson)
                val list = mutableListOf<PeerMessage>()
                for (i in 0 until arr.length()) {
                    PeerMessage.parseJson(arr.getString(i))?.let { list.add(it) }
                }
                _groupMessages.value = list
            } catch (e: Exception) {
                e.printStackTrace()
            }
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
                    for (i in 0 until arr.length()) {
                        PeerMessage.parseJson(arr.getString(i))?.let { list.add(it) }
                    }
                    map[friendId] = list
                }
                _privateMessages.value = map
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun saveChatHistory() {
        try {
            val groupArr = JSONArray()
            for (msg in _groupMessages.value.takeLast(300)) {
                groupArr.put(msg.toJson())
            }
            prefs.edit().putString("group_messages", groupArr.toString()).apply()

            val privateObj = JSONObject()
            for ((friendId, list) in _privateMessages.value) {
                val arr = JSONArray()
                for (msg in list.takeLast(300)) {
                    arr.put(msg.toJson())
                }
                privateObj.put(friendId, arr)
            }
            prefs.edit().putString("private_messages", privateObj.toString()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun mergePeersAndFriends() {
        val myId = _currentUser.value?.id?.trim()?.lowercase()
        val activeIds = _connectedPeerIds.value
        val byId = LinkedHashMap<String, PeerUser>()

        for (u in cachedRemoteUsers) {
            val uid = u.id.trim().lowercase()
            if (uid.isEmpty() || uid == myId) continue
            byId[uid] = u.copy(
                id = uid,
                username = u.username.trim().lowercase().ifEmpty { uid },
                isFriend = cachedFriendIds.contains(uid),
                isOnline = u.isOnline || activeIds.contains(uid)
            )
        }

        // Include peers discovered directly via P2P even if directory snapshot hasn't arrived yet
        for (existing in _peers.value) {
            val eid = existing.id.trim().lowercase()
            if (eid.isEmpty() || eid == myId || byId.containsKey(eid)) continue
            if (activeIds.contains(eid) || cachedFriendIds.contains(eid)) {
                byId[eid] = existing.copy(
                    id = eid,
                    username = eid,
                    isFriend = cachedFriendIds.contains(eid),
                    isOnline = activeIds.contains(eid)
                )
            }
        }

        // Guarantee saved friends always appear even before full directory loads
        for (friendId in cachedFriendIds) {
            val fid = friendId.trim().lowercase()
            if (fid.isEmpty() || fid == myId || byId.containsKey(fid)) continue
            byId[fid] = PeerUser(
                id = fid,
                username = fid,
                fullName = fid,
                statusMessage = "Memuat profil...",
                isOnline = activeIds.contains(fid),
                isFriend = true
            )
        }

        _peers.value = byId.values.sortedWith(
            compareByDescending<PeerUser> { activeIds.contains(it.id) }
                .thenByDescending { it.isFriend }
                .thenByDescending { it.isOnline }
                .thenBy { it.fullName.lowercase() }
        )
    }

    private fun startDirectoryListeners(username: String) {
        stopDirectoryListeners()
        val cleanUsername = username.trim().lowercase()

        // 1. Current user profile & friends list (Firestore - real-time across devices)
        currentUserListener = db.collection("users").document(cleanUsername)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    _isOnlineConnected.value = false
                    _onlineError.value = friendlyFirestoreError(error)
                    return@addSnapshotListener
                }
                if (snapshot != null && snapshot.exists()) {
                    // Treat cache/server snapshots as connected; Firestore syncs in background.
                    _isOnlineConnected.value = true

                    val fullName = snapshot.getString("fullName") ?: cleanUsername
                    val status = snapshot.getString("statusMessage") ?: "Online (P2P Ready)"
                    val isOnline = snapshot.getBoolean("isOnline") ?: true
                    val friends = parseFriendIds(snapshot.get("friends"))
                    val reqs = parseFriendIds(snapshot.get("friendRequests"))
                    cachedFriendIds = friends
                    saveFriendsCache(cleanUsername, friends)
                    _friendRequests.value = reqs.toList()

                    val updatedUser = PeerUser(
                        id = cleanUsername,
                        username = cleanUsername,
                        fullName = fullName,
                        statusMessage = status,
                        isOnline = isOnline,
                        photoBase64 = snapshot.getString("photoBase64")?.ifBlank { null } ?: _currentUser.value?.photoBase64
                    )
                    _currentUser.value = updatedUser
                    cacheAccount(updatedUser)
                    mergePeersAndFriends()
                }
            }

        // 2. All registered users for online discovery & P2P ID lookup
        usersListener = db.collection("users")
            .addSnapshotListener { snapshots, error ->
                if (error != null) {
                    _isOnlineConnected.value = false
                    _onlineError.value = friendlyFirestoreError(error)
                    return@addSnapshotListener
                }
                if (snapshots != null) {
                    _isOnlineConnected.value = true
                    cachedRemoteUsers = snapshots.documents.mapNotNull { doc ->
                        val uName = (doc.getString("username") ?: doc.id).trim().lowercase()
                        if (uName.isBlank()) return@mapNotNull null
                        PeerUser(
                            id = uName,
                            username = uName,
                            fullName = doc.getString("fullName") ?: uName,
                            statusMessage = doc.getString("statusMessage") ?: "Available (Ready for P2P)",
                            isOnline = doc.getBoolean("isOnline") ?: false,
                            isFriend = cachedFriendIds.contains(uName),
                            photoBase64 = doc.getString("photoBase64")?.ifBlank { null }
                        )
                    }
                    mergePeersAndFriends()
                    connectToOnlinePeers()
                }
            }

        // 3. Semua grup yang diikuti pengguna (query array-contains, real-time)
        startGroupsListener(cleanUsername)

        // 4. Hybrid chat fallback/sync via Firebase (agar chat tetap lancar saat P2P belum connect)
        startGlobalChatListener()
        startPrivateInboxListener(cleanUsername)
        syncGroupMessageListeners()
    }

    private fun stopDirectoryListeners() {
        currentUserListener?.remove()
        currentUserListener = null
        usersListener?.remove()
        usersListener = null
        groupsListener?.remove()
        groupsListener = null
        globalChatListener?.remove()
        globalChatListener = null
        privateInboxListener?.remove()
        privateInboxListener = null
        groupMessageListeners.values.forEach { it.remove() }
        groupMessageListeners.clear()
    }

    /** Dengarkan grup yang memberIds-nya memuat username kita, tanpa mengubah dokumen user lain. */
    private fun startGroupsListener(username: String) {
        groupsListener?.remove()
        groupsListener = db.collection("groups")
            .whereArrayContains("memberIds", username.trim().lowercase())
            .addSnapshotListener { snapshots, error ->
                if (error != null) {
                    _onlineError.value = friendlyFirestoreError(error)
                    return@addSnapshotListener
                }
                val groups = snapshots?.documents?.mapNotNull { ChatGroup.fromMap(it.data) }
                    ?: emptyList()
                _chatGroups.value = groups
                saveChatGroups()
                groups.forEach { group ->
                    group.memberIds.filter { it != _currentUser.value?.id }.forEach { connectToPeer(it) }
                }
                syncGroupMessageListeners()
            }
    }

    private fun startGlobalChatListener() {
        globalChatListener?.remove()
        globalChatListener = db.collection("global_chat_messages")
            .orderBy("timestamp", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(120)
            .addSnapshotListener { snapshots, error ->
                if (error != null) {
                    Log.w("PeerViewModel", "Global chat listener error: ${error.message}")
                    return@addSnapshotListener
                }
                snapshots?.documentChanges?.forEach { change ->
                    if (change.type == com.google.firebase.firestore.DocumentChange.Type.ADDED ||
                        change.type == com.google.firebase.firestore.DocumentChange.Type.MODIFIED
                    ) {
                        val msg = PeerMessage.fromMap(change.document.data) ?: return@forEach
                        processIncomingMessage(msg, fromFirebase = true)
                    }
                }
            }
    }

    private fun startPrivateInboxListener(username: String) {
        privateInboxListener?.remove()
        privateInboxListener = db.collection("users").document(username.trim().lowercase())
            .collection("private_inbox")
            .orderBy("timestamp", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(200)
            .addSnapshotListener { snapshots, error ->
                if (error != null) {
                    Log.w("PeerViewModel", "Private inbox listener error: ${error.message}")
                    return@addSnapshotListener
                }
                snapshots?.documentChanges?.forEach { change ->
                    if (change.type == com.google.firebase.firestore.DocumentChange.Type.ADDED ||
                        change.type == com.google.firebase.firestore.DocumentChange.Type.MODIFIED
                    ) {
                        val msg = PeerMessage.fromMap(change.document.data) ?: return@forEach
                        processIncomingMessage(msg, fromFirebase = true)
                    }
                }
            }
    }

    private fun syncGroupMessageListeners() {
        val activeIds = _chatGroups.value.map { it.id }.toSet()
        val toRemove = groupMessageListeners.keys - activeIds
        toRemove.forEach { id ->
            groupMessageListeners.remove(id)?.remove()
        }

        activeIds.forEach { groupId ->
            if (groupMessageListeners.containsKey(groupId)) return@forEach
            val reg = db.collection("groups").document(groupId)
                .collection("messages")
                .orderBy("timestamp", com.google.firebase.firestore.Query.Direction.DESCENDING)
                .limit(120)
                .addSnapshotListener { snapshots, error ->
                    if (error != null) {
                        Log.w("PeerViewModel", "Group chat listener error ($groupId): ${error.message}")
                        return@addSnapshotListener
                    }
                    snapshots?.documentChanges?.forEach { change ->
                        if (change.type == com.google.firebase.firestore.DocumentChange.Type.ADDED ||
                            change.type == com.google.firebase.firestore.DocumentChange.Type.MODIFIED
                        ) {
                            val msg = PeerMessage.fromMap(change.document.data) ?: return@forEach
                            processIncomingMessage(msg, fromFirebase = true)
                        }
                    }
                }
            groupMessageListeners[groupId] = reg
        }
    }

    private fun isPeerDirectlyConnected(peerId: String): Boolean =
        _connectedPeerIds.value.contains(peerId.trim().lowercase())

    private fun publishMessageToFirebase(msg: PeerMessage) {
        val data = msg.toMap()
        try {
            when (msg.type) {
                "group", "image", "video", "ping", "reaction" -> {
                    val gid = msg.groupId
                    if (msg.targetId.isNullOrEmpty() && (gid.isNullOrEmpty() || gid == PeerMessage.GLOBAL_GROUP_ID)) {
                        db.collection("global_chat_messages").document(msg.id).set(data)
                    } else if (!gid.isNullOrEmpty()) {
                        db.collection("groups").document(gid).collection("messages").document(msg.id).set(data)
                    } else if (!msg.targetId.isNullOrEmpty()) {
                        // private image/video/ping/reaction fallback via recipient inbox
                        db.collection("users").document(msg.targetId).collection("private_inbox").document(msg.id).set(data)
                    }
                }
                "private", "receipt" -> {
                    val target = msg.targetId?.trim()?.lowercase().orEmpty()
                    if (target.isNotEmpty()) {
                        db.collection("users").document(target).collection("private_inbox").document(msg.id).set(data)
                    }
                }
                "typing" -> {
                    // Ephemeral signaling; P2P only to reduce Firestore noise/cost.
                }
            }
        } catch (e: Exception) {
            Log.w("PeerViewModel", "Failed to publish chat to Firebase: ${e.message}")
        }
    }

    fun isUsernameAvailable(username: String): Boolean {
        val cleanUsername = username.trim().lowercase()
        if (cleanUsername.isEmpty()) return false
        val takenInRemote = cachedRemoteUsers.any { it.username.equals(cleanUsername, ignoreCase = true) }
        val takenInCurrent = _currentUser.value?.username?.equals(cleanUsername, ignoreCase = true) == true
        return !(takenInRemote || takenInCurrent)
    }

    fun registerUser(
        fullName: String,
        username: String,
        email: String,
        password: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        val cleanFullName = fullName.trim()
        val cleanUsername = username.trim().lowercase()
        val cleanEmail = email.trim()

        if (cleanFullName.isEmpty() || cleanUsername.isEmpty() || cleanEmail.isEmpty() || password.isEmpty()) {
            onResult(false, "Semua kolom wajib diisi.")
            return
        }
        if (cleanUsername.length < 3 || !cleanUsername.matches(Regex("^[a-z0-9_]+$"))) {
            onResult(false, "Username minimal 3 karakter (huruf kecil, angka, atau garis bawah).")
            return
        }
        if (!Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
            onResult(false, "Format email tidak valid.")
            return
        }
        if (password.length < 6) {
            onResult(false, "Password minimal 6 karakter.")
            return
        }

        auth.createUserWithEmailAndPassword(cleanEmail, password)
            .addOnSuccessListener { authResult ->
                val createdUser = authResult.user
                if (createdUser == null) {
                    onResult(false, "Gagal membuat akun autentikasi.")
                    return@addOnSuccessListener
                }

                val docRef = db.collection("users").document(cleanUsername)
                docRef.get(Source.SERVER)
                    .addOnSuccessListener { existing ->
                        if (existing.exists()) {
                            createdUser.delete().addOnCompleteListener {
                                auth.signOut()
                                onResult(false, "Username '@$cleanUsername' sudah digunakan. Pilih username lain.")
                            }
                            return@addOnSuccessListener
                        }

                        val now = System.currentTimeMillis()
                        val user = PeerUser(
                            id = cleanUsername,
                            username = cleanUsername,
                            fullName = cleanFullName,
                            statusMessage = "Online (P2P Ready)",
                            isOnline = true
                        )

                        val userData = hashMapOf<String, Any>(
                            "username" to cleanUsername,
                            "fullName" to cleanFullName,
                            "statusMessage" to user.statusMessage,
                            "friends" to emptyList<String>(),
                            "isOnline" to true,
                            "lastSeen" to now,
                            "createdAt" to now,
                            "authUid" to createdUser.uid
                        )

                        docRef.set(userData)
                            .addOnSuccessListener {
                                cacheAccount(user)
                                _currentUser.value = user
                                cachedFriendIds = emptySet()
                                saveSession(user.username)
                                startDirectoryListeners(user.username)

                                val welcomeMsg = PeerMessage(
                                    type = "group",
                                    senderId = "system",
                                    senderName = "Sistem Grup",
                                    content = "Selamat datang ${user.fullName} (@${user.username}) di Randooom!"
                                )
                                _groupMessages.update { it + welcomeMsg }
                                saveChatHistory()

                                initPeerEngineIfReady()
                                onResult(true, null)
                            }
                            .addOnFailureListener { e ->
                                val errMsg = friendlyFirestoreError(e)
                                createdUser.delete().addOnCompleteListener {
                                    auth.signOut()
                                    onResult(false, errMsg)
                                }
                            }
                    }
                    .addOnFailureListener { e ->
                        val errMsg = friendlyFirestoreError(e)
                        createdUser.delete().addOnCompleteListener {
                            auth.signOut()
                            onResult(false, errMsg)
                        }
                    }
            }
            .addOnFailureListener { e ->
                onResult(false, friendlyAuthError(e))
            }
    }

    fun loginUser(
        email: String,
        password: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty() || password.isEmpty()) {
            onResult(false, "Email dan password wajib diisi.")
            return
        }
        if (!Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
            onResult(false, "Format email tidak valid.")
            return
        }

        auth.signInWithEmailAndPassword(cleanEmail, password)
            .addOnSuccessListener { authResult ->
                val firebaseUser = authResult.user
                if (firebaseUser == null) {
                    onResult(false, "Gagal masuk ke akun.")
                    return@addOnSuccessListener
                }

                db.collection("users")
                    .whereEqualTo("authUid", firebaseUser.uid)
                    .limit(1)
                    .get(Source.SERVER)
                    .addOnSuccessListener { snapshot ->
                        val document = snapshot.documents.firstOrNull()
                        if (document == null) {
                            auth.signOut()
                            onResult(false, "Profil akun tidak ditemukan. Silakan daftar baru.")
                            return@addOnSuccessListener
                        }

                        completeLoginFromDocument(document)
                        onResult(true, null)
                    }
                    .addOnFailureListener { e ->
                        auth.signOut()
                        onResult(false, friendlyFirestoreError(e))
                    }
            }
            .addOnFailureListener { e ->
                onResult(false, friendlyAuthError(e))
            }
    }

    private fun completeLoginFromDocument(document: DocumentSnapshot) {
        val username = (document.getString("username") ?: document.id).trim().lowercase()
        val fullName = document.getString("fullName") ?: username
        val status = document.getString("statusMessage") ?: "Online (P2P Ready)"
        val friends = parseFriendIds(document.get("friends"))
        val reqs = parseFriendIds(document.get("friendRequests"))
        cachedFriendIds = friends
        saveFriendsCache(username, friends)
        _friendRequests.value = reqs.toList()

        val remoteUser = PeerUser(
            id = username,
            username = username,
            fullName = fullName,
            statusMessage = status,
            isOnline = true,
            photoBase64 = document.getString("photoBase64")?.ifBlank { null }
        )

        document.reference.set(
            mapOf(
                "isOnline" to true,
                "lastSeen" to System.currentTimeMillis()
            ),
            SetOptions.merge()
        )

        cacheAccount(remoteUser)
        _currentUser.value = remoteUser
        saveSession(remoteUser.username)
        mergePeersAndFriends()
        startDirectoryListeners(remoteUser.username)
        initPeerEngineIfReady()
    }



    /** Batalkan alur Google yang belum sempat dibuatkan profilnya (user menekan Batal). */
    fun abortGoogleSignIn() {
        auth.signOut()
    }

    fun createGoogleUserProfile(
        uid: String,
        fullName: String,
        candidate: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        val cleanCandidate = candidate.trim().lowercase()
        if (cleanCandidate.length < 3 || !cleanCandidate.matches(Regex("^[a-z0-9_]+$"))) {
            onResult(false, "Username minimal 3 karakter (huruf kecil, angka, atau garis bawah).")
            return
        }
        if (auth.currentUser?.uid != uid) {
            onResult(false, "Sesi Google berakhir. Silakan masuk lagi dengan Google.")
            return
        }

        val docRef = db.collection("users").document(cleanCandidate)
        docRef.get(Source.SERVER)
            .addOnSuccessListener { existing ->
                if (existing.exists()) {
                    onResult(false, "Username '@$cleanCandidate' sudah digunakan. Pilih yang lain.")
                    return@addOnSuccessListener
                }

                val now = System.currentTimeMillis()
                val safeName = fullName.trim().ifEmpty { cleanCandidate }.take(100)
                val user = PeerUser(
                    id = cleanCandidate,
                    username = cleanCandidate,
                    fullName = safeName,
                    statusMessage = "Online (P2P Ready)",
                    isOnline = true
                )
                val userData = hashMapOf<String, Any>(
                    "username" to cleanCandidate,
                    "fullName" to safeName,
                    "statusMessage" to user.statusMessage,
                    "friends" to emptyList<String>(),
                    "isOnline" to true,
                    "lastSeen" to now,
                    "createdAt" to now,
                    "authUid" to uid
                )

                docRef.set(userData)
                    .addOnSuccessListener {
                        cacheAccount(user)
                        _currentUser.value = user
                        cachedFriendIds = emptySet()
                        saveSession(user.username)
                        startDirectoryListeners(user.username)

                        val welcomeMsg = PeerMessage(
                            type = "group",
                            senderId = "system",
                            senderName = "Sistem Grup",
                            content = "Selamat datang ${user.fullName} (@${user.username}) di Randooom!"
                        )
                        _groupMessages.update { it + welcomeMsg }
                        saveChatHistory()

                        initPeerEngineIfReady()
                        onResult(true, null)
                    }
                    .addOnFailureListener { e ->
                        onResult(false, friendlyFirestoreError(e))
                    }
            }
            .addOnFailureListener { e ->
                onResult(false, friendlyFirestoreError(e))
            }
    }

    fun signInWithGoogleIdToken(idToken: String, onResult: (Boolean, Boolean, String?, String?, String?) -> Unit) {
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        auth.signInWithCredential(credential)
            .addOnSuccessListener { authResult ->
                val firebaseUser = authResult.user
                if (firebaseUser == null) {
                    onResult(false, false, null, null, "Gagal masuk dengan akun Google.")
                    return@addOnSuccessListener
                }

                db.collection("users")
                    .whereEqualTo("authUid", firebaseUser.uid)
                    .limit(1)
                    .get(Source.SERVER)
                    .addOnSuccessListener { snapshot ->
                        val document = snapshot.documents.firstOrNull()
                        if (document != null) {
                            completeLoginFromDocument(document)
                            onResult(true, false, null, null, null)
                        } else {
                            val emailStr = (firebaseUser.email ?: "").toString()
                            val atIdx = emailStr.indexOf("@")
                            val nameBase = if (atIdx != -1) emailStr.substring(0, atIdx) else emailStr
                            val rawName = (firebaseUser.displayName ?: if (nameBase.isNotEmpty()) nameBase else "user").toString()
                            val suggestedUsername = rawName.lowercase().replace(Regex("[^a-z0-9_]"), "").take(15)
                            val baseSuggestion = suggestedUsername.ifEmpty { "user" }
                            val safeSuggestion = if (baseSuggestion.length < 3) {
                                (baseSuggestion + "user").take(15)
                            } else {
                                baseSuggestion
                            }
                            val fUid = firebaseUser.uid.toString()
                            val fName = (firebaseUser.displayName ?: rawName).toString()
                            onResult(true, true, fUid, fName, safeSuggestion)
                        }
                    }
                    .addOnFailureListener { e ->
                        auth.signOut()
                        onResult(false, false, null, null, friendlyFirestoreError(e))
                    }
            }
            .addOnFailureListener { e ->
                onResult(false, false, null, null, friendlyAuthError(e))
            }
    }

    fun sendPasswordReset(email: String, onResult: (Boolean, String) -> Unit) {
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty() || !Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
            onResult(false, "Masukkan email yang valid terlebih dahulu.")
            return
        }
        auth.sendPasswordResetEmail(cleanEmail)
            .addOnSuccessListener {
                onResult(true, "Link reset password telah dikirim ke $cleanEmail.")
            }
            .addOnFailureListener { e ->
                onResult(false, friendlyAuthError(e))
            }
    }

    fun setOnlineStatus(online: Boolean) {
        val user = _currentUser.value ?: return
        if (auth.currentUser == null) return
        db.collection("users").document(user.username)
            .set(
                mapOf(
                    "isOnline" to online,
                    "lastSeen" to System.currentTimeMillis()
                ),
                SetOptions.merge()
            )
        if (online) {
            initPeerEngineIfReady()
            connectToOnlinePeers()
        }
    }

    fun logoutUser() {
        val prevUser = _currentUser.value
        val prevUid = auth.currentUser?.uid
        stopDirectoryListeners()
        executeJs("destroyPeer()")
        _isP2pReady.value = false
        _connectedPeerIds.value = emptySet()
        _currentUser.value = null
        _isOnlineConnected.value = false
        _typingStatus.value = emptyMap()
        cachedRemoteUsers = emptyList()
        cachedFriendIds = emptySet()
        _peers.value = emptyList()
        saveSession(null)

        if (prevUser != null && prevUid != null) {
            db.collection("users").document(prevUser.username)
                .set(
                    mapOf(
                        "isOnline" to false,
                        "lastSeen" to System.currentTimeMillis()
                    ),
                    SetOptions.merge()
                )
                .addOnCompleteListener {
                    if (_currentUser.value == null && auth.currentUser?.uid == prevUid) {
                        auth.signOut()
                    }
                }
        } else {
            auth.signOut()
        }
    }

    fun updateStatusMessage(newStatus: String) {
        val user = _currentUser.value ?: return
        val cleanStatus = newStatus.trim()
        val updated = user.copy(statusMessage = cleanStatus)
        _currentUser.value = updated
        cacheAccount(updated)

        db.collection("users").document(user.username)
            .set(mapOf("statusMessage" to cleanStatus), SetOptions.merge())
            .addOnFailureListener { e ->
                _onlineError.value = friendlyFirestoreError(e)
            }
    }

    fun updateFullName(fullName: String) {
        val user = _currentUser.value ?: return
        val cleanName = fullName.trim()
        if (cleanName.isEmpty()) return
        val updated = user.copy(fullName = cleanName)
        _currentUser.value = updated
        cacheAccount(updated)

        db.collection("users").document(user.username)
            .set(mapOf("fullName" to cleanName), SetOptions.merge())
            .addOnFailureListener { e ->
                _onlineError.value = friendlyFirestoreError(e)
            }
    }

    fun updateProfilePhoto(photoBase64: String) {
        val user = _currentUser.value ?: return
        val updated = user.copy(photoBase64 = photoBase64)
        _currentUser.value = updated
        cacheAccount(updated)

        db.collection("users").document(user.username)
            .set(mapOf("photoBase64" to photoBase64), SetOptions.merge())
            .addOnFailureListener { e ->
                _onlineError.value = friendlyFirestoreError(e)
            }
    }

    fun sendFriendRequest(targetPeerId: String, onResult: (Boolean, String?) -> Unit) {
        val user = _currentUser.value ?: return
        val cleanTarget = targetPeerId.trim().lowercase()
        if (cleanTarget.isEmpty() || cleanTarget == user.username) {
            onResult(false, "Tidak dapat menambah diri sendiri.")
            return
        }
        if (cachedFriendIds.contains(cleanTarget)) {
            onResult(false, "Sudah menjadi teman.")
            return
        }

        db.collection("users").document(cleanTarget)
            .set(mapOf<String, Any>("friendRequests" to FieldValue.arrayUnion(user.username)), SetOptions.merge())
            .addOnSuccessListener {
                onResult(true, "Permintaan pertemanan terkirim!")
            }
            .addOnFailureListener { e ->
                onResult(false, friendlyFirestoreError(e))
            }
    }

    fun acceptFriendRequest(senderId: String, onResult: (Boolean, String?) -> Unit) {
        val user = _currentUser.value ?: return
        val cleanSender = senderId.trim().lowercase()
        if (cleanSender.isEmpty()) return

        val batch = db.batch()
        val myRef = db.collection("users").document(user.username)
        val senderRef = db.collection("users").document(cleanSender)

        batch.set(myRef, mapOf<String, Any>("friends" to FieldValue.arrayUnion(cleanSender), "friendRequests" to FieldValue.arrayRemove(cleanSender)), SetOptions.merge())
        batch.set(senderRef, mapOf<String, Any>("friends" to FieldValue.arrayUnion(user.username)), SetOptions.merge())

        batch.commit()
            .addOnSuccessListener {
                cachedFriendIds = cachedFriendIds + cleanSender
                saveFriendsCache(user.username, cachedFriendIds)
                _friendRequests.update { it - cleanSender }
                mergePeersAndFriends()
                connectToPeer(cleanSender)
                onResult(true, null)
            }
            .addOnFailureListener { e ->
                onResult(false, friendlyFirestoreError(e))
            }
    }

    fun rejectFriendRequest(senderId: String, onResult: (Boolean, String?) -> Unit) {
        val user = _currentUser.value ?: return
        val cleanSender = senderId.trim().lowercase()
        if (cleanSender.isEmpty()) return

        db.collection("users").document(user.username)
            .set(mapOf<String, Any>("friendRequests" to FieldValue.arrayRemove(cleanSender)), SetOptions.merge())
            .addOnSuccessListener {
                _friendRequests.update { it - cleanSender }
                onResult(true, null)
            }
            .addOnFailureListener { e ->
                onResult(false, friendlyFirestoreError(e))
            }
    }

    fun connectToPeer(peerId: String) {
        val cleanId = peerId.trim().lowercase()
        if (cleanId.isEmpty() || cleanId == _currentUser.value?.id) return
        executeJs("connectToPeer(${jsArg(cleanId)})")
    }

    private fun flushPendingPrivateMessages(peerId: String) {
        // No-op: JS engine already flushes queued messages when data channel opens.
        // Hook reserved for future Tinode/P2P outbox reconciliation.
        if (peerId.isBlank()) return
    }

    // --- Group Chat via PeerJS P2P ---

    fun sendGroupMessage(
        text: String,
        replyToId: String? = null,
        replyToName: String? = null,
        replyToContent: String? = null
    ) {
        sendGlobalGroupMessage(
            type = "group",
            content = text.trim(),
            replyToId = replyToId,
            replyToName = replyToName,
            replyToContent = replyToContent
        )
    }

    fun sendGlobalGroupPing() {
        val user = _currentUser.value ?: return
        sendGlobalGroupMessage(
            type = "ping",
            content = "CUY!!"
        )
    }

    fun sendGlobalGroupMedia(type: String, content: String, caption: String = "") {
        val cleanType = if (type == "video") "video" else "image"
        val cleanContent = content.trim()
        if (cleanContent.isEmpty()) return
        sendGlobalGroupMessage(type = cleanType, content = cleanContent)
    }

    private fun sendGlobalGroupMessage(
        type: String,
        content: String,
        replyToId: String? = null,
        replyToName: String? = null,
        replyToContent: String? = null
    ) {
        val user = _currentUser.value ?: return
        val cleanContent = content.trim()
        if (cleanContent.isEmpty()) return

        val msg = PeerMessage(
            type = type,
            senderId = user.id,
            senderName = user.fullName,
            senderUsername = user.username,
            content = cleanContent,
            replyToId = replyToId,
            replyToName = replyToName,
            replyToContent = replyToContent
        )

        _groupMessages.update { current ->
            if (current.any { it.id == msg.id }) current else current + msg
        }
        saveChatHistory()

        // Prioritas P2P; fallback ke Firebase jika P2P offline
        if (_connectedPeerIds.value.isNotEmpty()) {
            executeJs("sendGroupMessage(${jsArg(msg.toJson())})")
        } else {
            publishMessageToFirebase(msg)
            connectToOnlinePeers()
        }
    }

    /** Buat grup baru: simpan metadata grup, lalu hubungkan semua anggota. */
    fun createGroup(
        name: String,
        memberIds: List<String>,
        onResult: (Boolean, String?) -> Unit
    ) {
        val me = _currentUser.value?.id?.trim()?.lowercase()
        if (me.isNullOrEmpty()) {
            onResult(false, "Anda belum masuk.")
            return
        }
        val cleanName = name.trim().take(60)
        if (cleanName.length < 2) {
            onResult(false, "Nama grup minimal 2 karakter.")
            return
        }
        val members = (listOf(me) + memberIds.map { it.trim().lowercase() })
            .filter { it.isNotEmpty() }
            .distinct()
        if (members.size < 2) {
            onResult(false, "Pilih minimal satu teman untuk membuat grup.")
            return
        }

        val group = ChatGroup(name = cleanName, memberIds = members, createdBy = me, adminIds = listOf(me))
        db.collection("groups").document(group.id)
            .set(group.toMap())
            .addOnSuccessListener {
                _chatGroups.update { current ->
                    if (current.any { it.id == group.id }) current else current + group
                }
                saveChatGroups()
                group.memberIds.forEach { connectToPeer(it) }

                val welcome = PeerMessage(
                    type = "group",
                    groupId = group.id,
                    senderId = "system",
                    senderName = "Sistem Grup",
                    content = "Grup '${group.name}' dibuat dengan ${group.memberIds.size} anggota."
                )
                _groupChatMessages.update { current ->
                    current + (group.id to ((current[group.id] ?: emptyList()) + welcome))
                }
                saveGroupChatHistory()
                onResult(true, null)
            }
            .addOnFailureListener { e ->
                onResult(false, friendlyFirestoreError(e))
            }
    }

    fun inviteToGroup(groupId: String, friendIds: List<String>, onResult: (Boolean, String?) -> Unit) {
        val me = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val group = _chatGroups.value.firstOrNull { it.id == groupId }
        if (group == null) {
            onResult(false, "Grup tidak ditemukan.")
            return
        }
        if (!group.isAdmin(me)) {
            onResult(false, "Hanya admin yang bisa mengundang anggota.")
            return
        }
        val toAdd = friendIds.map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it != me && !group.memberIds.contains(it) }
            .distinct()
        if (toAdd.isEmpty()) {
            onResult(false, "Tidak ada teman baru untuk diundang.")
            return
        }
        val updatedMembers = (group.memberIds + toAdd).distinct()
        db.collection("groups").document(groupId)
            .set(mapOf("memberIds" to updatedMembers), SetOptions.merge())
            .addOnSuccessListener {
                val updatedGroup = group.copy(memberIds = updatedMembers)
                _chatGroups.update { list -> list.map { if (it.id == groupId) updatedGroup else it } }
                saveChatGroups()
                toAdd.forEach { connectToPeer(it) }
                val sys = PeerMessage(
                    type = "group",
                    groupId = groupId,
                    senderId = "system",
                    senderName = "Sistem Grup",
                    content = "${toAdd.size} anggota baru diundang ke grup."
                )
                _groupChatMessages.update { current ->
                    val msgs = current[groupId] ?: emptyList()
                    current + (groupId to (msgs + sys))
                }
                saveGroupChatHistory()
                onResult(true, null)
            }
            .addOnFailureListener { e -> onResult(false, friendlyFirestoreError(e)) }
    }

    /** Kirim pesan ke grup buatan: kirim hanya ke anggota grup. */
    fun sendGroupChatMessage(
        groupId: String,
        text: String,
        replyToId: String? = null,
        replyToName: String? = null,
        replyToContent: String? = null
    ) {
        sendNamedGroupMessage(
            groupId = groupId,
            type = "group",
            content = text.trim(),
            replyToId = replyToId,
            replyToName = replyToName,
            replyToContent = replyToContent
        )
    }

    fun sendGroupChatPing(groupId: String) {
        val user = _currentUser.value ?: return
        sendNamedGroupMessage(
            groupId = groupId,
            type = "ping",
            content = "CUY!!"
        )
    }

    fun sendGroupChatMedia(groupId: String, type: String, content: String) {
        val cleanType = if (type == "video") "video" else "image"
        val cleanContent = content.trim()
        if (cleanContent.isEmpty()) return
        sendNamedGroupMessage(groupId = groupId, type = cleanType, content = cleanContent)
    }

    private fun sendNamedGroupMessage(
        groupId: String,
        type: String,
        content: String,
        replyToId: String? = null,
        replyToName: String? = null,
        replyToContent: String? = null
    ) {
        val user = _currentUser.value ?: return
        val cleanGroupId = groupId.trim()
        val cleanContent = content.trim()
        if (cleanGroupId.isEmpty() || cleanContent.isEmpty()) return
        val group = _chatGroups.value.firstOrNull { it.id == cleanGroupId } ?: return

        val msg = PeerMessage(
            type = type,
            groupId = cleanGroupId,
            senderId = user.id,
            senderName = user.fullName,
            senderUsername = user.username,
            content = cleanContent,
            replyToId = replyToId,
            replyToName = replyToName,
            replyToContent = replyToContent
        )
        _groupChatMessages.update { current ->
            val list = current[cleanGroupId] ?: emptyList()
            if (list.any { it.id == msg.id }) current else current + (cleanGroupId to (list + msg))
        }
        saveGroupChatHistory()

        val membersJson = JSONArray().apply { group.memberIds.forEach { put(it) } }.toString()
        val connected = _connectedPeerIds.value
        val hasP2pTargets = group.memberIds.any { it != user.id && connected.contains(it) }
        val allP2pTargets = group.memberIds.filter { it != user.id }.all { connected.contains(it) }
        // Prioritas P2P; fallback ke Firebase jika P2P offline / sebagian peer offline
        if (hasP2pTargets) {
            executeJs("sendGroupToMembers(${jsArg(membersJson)}, ${jsArg(msg.toJson())})")
        }
        if (!hasP2pTargets || !allP2pTargets) {
            publishMessageToFirebase(msg)
        }

        group.memberIds.filterNot { connected.contains(it) }.forEach { connectToPeer(it) }
    }

    // --- Private Chat, Ping, Typing, Read Receipts via PeerJS P2P ---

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

        // Prioritas P2P; fallback ke Firebase jika P2P offline
        if (isPeerDirectlyConnected(cleanTarget)) {
            executeJs("sendPrivateMessage(${jsArg(cleanTarget)}, ${jsArg(msg.toJson())})")
        } else {
            publishMessageToFirebase(msg)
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

        _privateMessages.update { currentMap ->
            val list = currentMap[cleanTarget] ?: emptyList()
            if (list.any { it.id == msg.id }) currentMap else currentMap + (cleanTarget to (list + msg))
        }
        saveChatHistory()

        // Prioritas P2P; fallback ke Firebase jika P2P offline
        if (isPeerDirectlyConnected(cleanTarget)) {
            executeJs("sendPrivateMessage(${jsArg(cleanTarget)}, ${jsArg(msg.toJson())})")
        } else {
            publishMessageToFirebase(msg)
        }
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
        // Prioritas P2P; fallback ke Firebase jika P2P offline
        if (isPeerDirectlyConnected(cleanTarget)) {
            executeJs("sendPrivateMessage(${jsArg(cleanTarget)}, ${jsArg(msg.toJson())})")
        } else {
            publishMessageToFirebase(msg)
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
        // Prioritas P2P; fallback ke Firebase jika P2P offline
        if (_connectedPeerIds.value.isNotEmpty()) {
            executeJs("sendGroupMessage(${jsArg(msg.toJson())})")
        } else {
            publishMessageToFirebase(msg)
        }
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
        val membersJson = JSONArray().apply { group.memberIds.forEach { put(it) } }.toString()
        val connected = _connectedPeerIds.value
        val hasP2pTargets = group.memberIds.any { it != user.id && connected.contains(it) }
        val allP2pTargets = group.memberIds.filter { it != user.id }.all { connected.contains(it) }
        // Prioritas P2P; fallback ke Firebase jika P2P offline / sebagian peer offline
        if (hasP2pTargets) {
            executeJs("sendGroupToMembers(${jsArg(membersJson)}, ${jsArg(msg.toJson())})")
        }
        if (!hasP2pTargets || !allP2pTargets) {
            publishMessageToFirebase(msg)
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

        // Prioritas P2P; fallback ke Firebase jika P2P offline
        if (isPeerDirectlyConnected(cleanTarget)) {
            executeJs("sendPrivateMessage(${jsArg(cleanTarget)}, ${jsArg(msg.toJson())})")
        } else {
            publishMessageToFirebase(msg)
        }
    }

    fun startCall(targetPeerId: String, video: Boolean) {
        val cleanTarget = targetPeerId.trim().lowercase()
        if (cleanTarget.isEmpty()) return
        if (webView == null || !_isEngineReady.value) {
            _callError.value = "Engine P2P belum siap atau belum terhubung. Mohon tunggu beberapa saat dan coba lagi."
            return
        }
        if (_activeCall.value != null) return
        val name = _peers.value.firstOrNull { it.id == cleanTarget }?.fullName ?: cleanTarget
        _activeCall.value = CallUiState(peerId = cleanTarget, peerName = name, isVideo = video, status = "outgoing")
        executeJs("startCall(${jsArg(cleanTarget)}, ${if (video) "true" else "false"})")
    }

    fun acceptIncomingCall() {
        val call = _activeCall.value ?: return
        if (webView == null) {
            _onlineError.value = "Engine panggilan belum siap. Coba lagi."
            com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
            _activeCall.value = null
            return
        }
        com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
        _activeCall.value = call.copy(status = "connecting")
        executeJs("acceptCall(${if (call.isVideo) "true" else "false"})")
    }

    fun rejectIncomingCall() {
        val call = _activeCall.value ?: return
        com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
        executeJs("rejectCall()")
        _activeCall.value = null
    }

    fun endCall() {
        com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
        executeJs("endCall()")
        _activeCall.value = null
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
        executeJs("sendPrivateMessage(${jsArg(cleanTarget)}, ${jsArg(msg.toJson())})")
    }

    fun markMessagesAsRead(friendId: String) {
        val user = _currentUser.value ?: return
        val cleanFriendId = friendId.trim().lowercase()
        if (cleanFriendId.isEmpty()) return

        val receiptMsg = PeerMessage(
            type = "receipt",
            senderId = user.id,
            senderName = user.fullName,
            targetId = cleanFriendId,
            content = "",
            msgStatus = "read"
        )
        // Prioritas P2P; fallback ke Firebase jika P2P offline
        if (isPeerDirectlyConnected(cleanFriendId)) {
            executeJs("sendPrivateMessage(${jsArg(cleanFriendId)}, ${jsArg(receiptMsg.toJson())})")
        } else {
            publishMessageToFirebase(receiptMsg)
        }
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

            rootObj.toString(2)
        } catch (e: Exception) {
            e.printStackTrace()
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
            e.printStackTrace()
            false
        }
    }

    // --- PeerBridgeListener callbacks (invoked on JS bridge thread) ---

    override fun onEngineReady() {
        _isEngineReady.value = true
        initPeerEngineIfReady()
    }

    override fun onPeerOpened(peerId: String, name: String) {
        _isP2pReady.value = true
        _onlineError.value = null
        connectToOnlinePeers()
    }

    override fun onPeerDiscovered(peerId: String, name: String) {
        val cleanId = peerId.trim().lowercase()
        if (cleanId.isEmpty() || cleanId == _currentUser.value?.id) return

        _connectedPeerIds.update { it + cleanId }
        _peers.update { current ->
            if (current.any { it.id == cleanId }) {
                current.map {
                    if (it.id == cleanId) it.copy(fullName = name.ifBlank { it.fullName }, isOnline = true) else it
                }
            } else {
                current + PeerUser(
                    id = cleanId,
                    username = cleanId,
                    fullName = name.ifBlank { cleanId },
                    isOnline = true,
                    isFriend = cachedFriendIds.contains(cleanId)
                )
            }
        }
        mergePeersAndFriends()
    }

    override fun onConnectionStatusChanged(peerId: String, isConnected: Boolean) {
        val cleanId = peerId.trim().lowercase()
        _connectedPeerIds.update { current ->
            if (isConnected) current + cleanId else current - cleanId
        }
        mergePeersAndFriends()

        if (!isConnected && cleanId.isNotEmpty() && cleanId != _currentUser.value?.id) {
            val shouldRetry = _peers.value.any { it.id == cleanId && (it.isOnline || it.isFriend) }
            if (shouldRetry) {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    if (_isP2pReady.value && !_connectedPeerIds.value.contains(cleanId)) {
                        connectToPeer(cleanId)
                    }
                }, 2000)
            }
        } else if (isConnected && cleanId.isNotEmpty()) {
            flushPendingPrivateMessages(cleanId)
        }
    }

    private fun notifyIncoming(msg: PeerMessage, isGroup: Boolean, groupName: String? = null, notifType: String? = null) {
        val myId = _currentUser.value?.id ?: return
        if (msg.senderId == myId || msg.senderId == "system") return
        val title = if (isGroup) (groupName ?: "Randooom") else msg.senderName
        val isPing = msg.type == "ping" || msg.content == "CUY!!"
        val type = notifType ?: if (isGroup) "group" else "private"
        if (isPing && com.sixcy.randooom.notif.ChatNotifications.isAppInForeground) {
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
        com.sixcy.randooom.notif.ChatNotifications.showMessageNotification(
            getApplication(),
            key = if (isGroup) "group_${msg.groupId ?: "global"}_${msg.id}" else "dm_${msg.senderId}_${msg.id}",
            title = title,
            body = body,
            type = type,
            isPing = isPing
        )
    }

    override fun onMessageReceived(jsonStr: String) {
        val msg = PeerMessage.parseJson(jsonStr) ?: return
        processIncomingMessage(msg, fromFirebase = false)
    }

    private fun processIncomingMessage(msg: PeerMessage, fromFirebase: Boolean) {
        val myId = _currentUser.value?.id?.trim()?.lowercase().orEmpty()
        val senderId = msg.senderId.trim().lowercase()
        val isFromSelf = senderId.isNotEmpty() && senderId == myId

        when (msg.type) {
            "reaction" -> {
                if (isFromSelf) return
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
                if (isFromSelf) return
                val gid = msg.groupId
                val isGroupMsg = msg.targetId.isNullOrEmpty() && (msg.type == "group" || msg.type == "image" || msg.type == "video" || msg.type == "ping")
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
                        // Prioritas P2P; fallback ke Firebase jika P2P offline
                        val receipt = PeerMessage(type = "receipt", senderId = myId, senderName = "", targetId = friendId, content = msg.id, msgStatus = "delivered")
                        if (isPeerDirectlyConnected(friendId)) {
                            executeJs("sendPrivateMessage(${jsArg(friendId)}, ${jsArg(receipt.toJson())})")
                        } else {
                            publishMessageToFirebase(receipt)
                        }
                    }
                }
            }
            "private" -> {
                if (isFromSelf) return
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
                    if (isPeerDirectlyConnected(friendId)) {
                        executeJs("sendPrivateMessage(${jsArg(friendId)}, ${jsArg(receipt.toJson())})")
                    } else {
                        publishMessageToFirebase(receipt)
                    }
                }
            }
            "typing" -> {
                if (isFromSelf) return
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
    override fun onError(errorType: String, message: String) {
        if (errorType == "disconnected" || errorType == "network") {
            _isP2pReady.value = false
        }
        // Avoid noisy toast for expected offline target peer during auto-connect
        if (errorType == "call-error") {
            com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
            _activeCall.value = null
            _callError.value = message.ifBlank { "Panggilan gagal terhubung." }
            return
        }
        if (errorType != "peer-unavailable") {
            _onlineError.value = "Koneksi chat ($errorType): $message"
        }
    }

    override fun onIncomingCall(peerId: String, isVideo: Boolean) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            val name = _peers.value.firstOrNull { it.id == peerId }?.fullName ?: peerId
            _activeCall.value = CallUiState(peerId = peerId, peerName = name, isVideo = isVideo, status = "incoming")
            com.sixcy.randooom.notif.ChatNotifications.showIncomingCallNotification(
                getApplication(),
                callerName = name,
                isVideo = isVideo
            )
        }
    }

    override fun onCallState(peerId: String, state: String, isVideo: Boolean) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            when (state) {
                "ended" -> {
                    com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
                    _activeCall.value = null
                }
                "connected" -> {
                    com.sixcy.randooom.notif.ChatNotifications.cancelIncomingCallNotification(getApplication())
                    val name = _peers.value.firstOrNull { it.id == peerId }?.fullName ?: peerId
                    _activeCall.value = CallUiState(peerId = peerId, peerName = name, isVideo = isVideo, status = state)
                }
                "outgoing", "connecting" -> {
                    val name = _peers.value.firstOrNull { it.id == peerId }?.fullName ?: peerId
                    _activeCall.value = CallUiState(peerId = peerId, peerName = name, isVideo = isVideo, status = state)
                }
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
        executeJs("destroyPeer()")
        webView = null
    }
}







