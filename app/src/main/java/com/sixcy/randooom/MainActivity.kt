package com.sixcy.randooom

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.sixcy.randooom.notif.ChatNotifications
import com.sixcy.randooom.notif.RandooomKeepAliveService
import com.sixcy.randooom.peer.CallUiState
import com.sixcy.randooom.peer.PeerUser
import com.sixcy.randooom.peer.PeerViewModel
import com.sixcy.randooom.ui.AppThemeMode
import com.sixcy.randooom.ui.AuroraBackground
import com.sixcy.randooom.ui.AuroraColors
import com.sixcy.randooom.ui.AuthScreen
import com.sixcy.randooom.ui.GoogleUsernameDialog
import com.sixcy.randooom.ui.GroupChatScreen
import com.sixcy.randooom.ui.MainScreen
import com.sixcy.randooom.ui.PrivateChatScreen
import com.sixcy.randooom.ui.RandooomAppTheme
import com.sixcy.randooom.ui.SettingsScreen
import com.sixcy.randooom.ui.UpdateGateScreen
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val viewModel: PeerViewModel by viewModels()
    private var isBiometricUnlocked by mutableStateOf(true)

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        RandooomKeepAliveService.start(this)
    }

    private val appPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* no-op, user can retry from settings */ }

    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var pendingCallAction: (() -> Unit)? = null
    private val callPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val req = pendingWebPermissionRequest
        pendingWebPermissionRequest = null
        if (req != null) {
            val audioOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val cameraOk = grants[Manifest.permission.CAMERA] == true ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

            val grantedResources = req.resources.filter { res ->
                when (res) {
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> audioOk
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> cameraOk
                    else -> false
                }
            }.toTypedArray()

            if (grantedResources.isNotEmpty()) {
                req.grant(grantedResources)
            } else {
                req.deny()
            }
            return@registerForActivityResult
        }

        val action = pendingCallAction
        pendingCallAction = null
        val audioOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (audioOk) action?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatNotifications.ensureChannels(this)
        ensureNotificationPermissionAndStartService()
        ensureAppPermissions()
        com.sixcy.randooom.telecom.TelecomHelper.registerPhoneAccount(this)
        com.sixcy.randooom.telecom.CallActionReceiver.onAnswer = { viewModel.acceptIncomingCall() }
        com.sixcy.randooom.telecom.CallActionReceiver.onReject = { viewModel.rejectIncomingCall() }
        com.sixcy.randooom.telecom.CallActionReceiver.onEnd = { viewModel.endCall() }
        setupBiometricLock()
        checkForAppUpdateInBackground(force = false)

        setContent {
            val prefs = getSharedPreferences("randooom_prefs", MODE_PRIVATE)
            var currentThemeMode by remember {
                mutableStateOf(
                    AppThemeMode.entries.firstOrNull {
                        it.key == prefs.getString("app_theme", AppThemeMode.MODS_SOLID.key)
                    } ?: AppThemeMode.MODS_SOLID
                )
            }

            RandooomAppTheme(themeMode = currentThemeMode) {
                AuroraBackground {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = Color.Transparent
                    ) {
                        if (!isBiometricUnlocked) {
                            BiometricLockScreen(
                                onUnlock = { showBiometricPrompt() }
                            )
                        } else {
                        val navController = rememberNavController()

                        val currentUser by viewModel.currentUser.collectAsState()
                        val groupMessages by viewModel.groupMessages.collectAsState()
                        val chatGroups by viewModel.chatGroups.collectAsState()
                        val groupChatMessages by viewModel.groupChatMessages.collectAsState()
                        val peers by viewModel.peers.collectAsState()
                        val privateMessagesMap by viewModel.privateMessages.collectAsState()
                        val archivedPrivateChatIds by viewModel.archivedPrivateChats.collectAsState()
                        val typingStatusMap by viewModel.typingStatus.collectAsState()
                        val isOnlineConnected by viewModel.isOnlineConnected.collectAsState()
                        val isP2pReady by viewModel.isP2pReady.collectAsState()
                        val nostrRelayCount by viewModel.nostrRelayCount.collectAsState()
                        val connectedPeerIds by viewModel.connectedPeerIds.collectAsState()
                        val friendRequests by viewModel.friendRequests.collectAsState()
                        val onlineError by viewModel.onlineError.collectAsState()
                        val callError by viewModel.callError.collectAsState()
                        val blockedUserIds by viewModel.blockedUserIds.collectAsState()
                        val activeCall by viewModel.activeCall.collectAsState()
                        val groupCall: com.sixcy.randooom.peer.GroupCallUiState? = viewModel.groupCall.collectAsState().value

                        if (callError != null) {
                            CallErrorDialog(
                                message = callError!!,
                                onDismiss = { viewModel.clearCallError() }
                            )
                        }

                        var showGoogleUsernameDialog by remember { mutableStateOf(false) }
                        var pendingGoogleUid by remember { mutableStateOf("") }
                        var pendingGoogleFullName by remember { mutableStateOf("") }
                        var pendingGoogleSuggestedUsername by remember { mutableStateOf("") }
                        var googleUsernameError by remember { mutableStateOf("") }
                        var isSavingGoogleUsername by remember { mutableStateOf(false) }

                        if (showGoogleUsernameDialog) {
                            GoogleUsernameDialog(
                                initialUsername = pendingGoogleSuggestedUsername,
                                isSaving = isSavingGoogleUsername,
                                error = googleUsernameError,
                                onClearError = { googleUsernameError = "" },
                                onValidateUsername = { username ->
                                    viewModel.isUsernameAvailable(username)
                                },
                                onConfirm = { chosenUsername ->
                                    isSavingGoogleUsername = true
                                    googleUsernameError = ""
                                    viewModel.createGoogleUserProfile(
                                        uid = pendingGoogleUid,
                                        fullName = pendingGoogleFullName,
                                        candidate = chosenUsername
                                    ) { success, err ->
                                        isSavingGoogleUsername = false
                                        if (success) {
                                            showGoogleUsernameDialog = false
                                            navController.navigate("main") {
                                                popUpTo("auth") { inclusive = true }
                                            }
                                        } else {
                                            googleUsernameError = err
                                                ?: "Gagal menyimpan username. Silakan coba lagi."
                                        }
                                    }
                                },
                                onCancel = {
                                    showGoogleUsernameDialog = false
                                    googleUsernameError = ""
                                    viewModel.abortGoogleSignIn()
                                }
                            )
                        }

                        var updateReady by remember { mutableStateOf(false) }
                        if (!updateReady) {
                            UpdateGateScreen(onUpToDate = { updateReady = true })
                        } else {

                        val call = activeCall
                        if (call != null) {
                            CallOverlay(
                                call = call,
                                webRtcManager = viewModel.webRtcManager,
                                onAccept = { ensureCallPermissions(call.isVideo) { viewModel.acceptIncomingCall() } },
                                onReject = { viewModel.rejectIncomingCall() },
                                onEnd = { viewModel.endCall() }
                            )
                        }

                        NavHost(
                            navController = navController,
                            startDestination = if (currentUser == null) "auth" else "main"
                        ) {
                            composable("auth") {
                                AuthScreen(
                                    onValidateUsername = { username ->
                                        viewModel.isUsernameAvailable(username)
                                    },
                                    onLogin = { email, password, onResult ->
                                        viewModel.loginUser(email, password) { success, error ->
                                            if (success) {
                                                navController.navigate("main") {
                                                    popUpTo("auth") { inclusive = true }
                                                }
                                            }
                                            onResult(success, error)
                                        }
                                    },
                                    onResetPassword = { email, onResult ->
                                        viewModel.sendPasswordReset(email, onResult)
                                    },
                                    onGoogleSignIn = { onResult ->
                                        googleUsernameError = ""
                                        launchGoogleSignIn { success, needsUsername, uid, fullName, suggestionOrError ->
                                            if (success && !needsUsername) {
                                                navController.navigate("main") {
                                                    popUpTo("auth") { inclusive = true }
                                                }
                                                onResult(true, null)
                                            } else if (success && uid != null && fullName != null) {
                                                pendingGoogleUid = uid
                                                pendingGoogleFullName = fullName
                                                pendingGoogleSuggestedUsername = suggestionOrError ?: ""
                                                showGoogleUsernameDialog = true
                                                onResult(true, null)
                                            } else {
                                                onResult(false, suggestionOrError ?: "Gagal login Google.")
                                            }
                                        }
                                    },
                                    onRegisterSuccess = { fullName, username, email, password, onResult ->
                                        viewModel.registerUser(fullName, username, email, password) { success, error ->
                                            if (success) {
                                                navController.navigate("main") {
                                                    popUpTo("auth") { inclusive = true }
                                                }
                                            }
                                            onResult(success, error)
                                        }
                                    }
                                )
                            }

                            composable("main") {
                                val activity = LocalContext.current as? android.app.Activity
                                val initialTab = activity?.intent?.getIntExtra("nav_tab", 2) ?: 2
                                MainScreen(
                                    currentUser = currentUser,
                                    groupMessages = groupMessages,
                                    chatGroups = chatGroups,
                                    groupChatMessages = groupChatMessages,
                                    peers = peers,
                                    privateMessages = privateMessagesMap,
                                    friendRequests = friendRequests,
                                    initialTab = initialTab,
                                    onAcceptRequest = { senderId -> viewModel.acceptFriendRequest(senderId) { _, _ -> } },
                                    onRejectRequest = { senderId -> viewModel.rejectFriendRequest(senderId) { _, _ -> } },
                                    isOnlineConnected = isOnlineConnected,
                                    isP2pReady = isP2pReady,
                                    nostrRelayCount = nostrRelayCount,
                                    connectedPeerIds = connectedPeerIds,
                                    onlineError = onlineError,
                                    onDismissError = { viewModel.clearOnlineError() },
                                    onSendGroupMessage = { text, replyId, replyName, replyContent ->
                                        viewModel.sendGroupMessage(text, replyId, replyName, replyContent)
                                    },
                                    onSendGroupPing = {
                                        viewModel.sendGlobalGroupPing()
                                    },
                                    onSendGroupAttachment = { type, content ->
                                        viewModel.sendGlobalGroupMedia(type, content)
                                    },
                                    onSendGroupReaction = { msgId, emoji ->
                                        viewModel.sendGlobalGroupReaction(msgId, emoji)
                                    },
                                    onClearGlobalChat = {
                                        viewModel.clearGlobalChat()
                                    },
                                    onCreateGroup = { name, members, onResult ->
                                        viewModel.createGroup(name, members, onResult)
                                    },
                                    onInviteToGroup = { groupId, memberIds, onResult ->
                                        viewModel.inviteToGroup(groupId, memberIds, onResult)
                                    },
                                    onOpenGroup = { groupId ->
                                        navController.navigate("group_chat/$groupId")
                                    },
                                    onAddFriend = { friendId ->
                                        viewModel.sendFriendRequest(friendId) { _, _ -> }
                                    },
                                    onOpenPrivateChat = { friend ->
                                        viewModel.connectToPeer(friend.id)
                                        navController.navigate("private_chat/${friend.id}")
                                    },
                                    onOpenSettings = {
                                        navController.navigate("settings")
                                    },
                                    onUpdateStatus = { status ->
                                        viewModel.updateStatusMessage(status)
                                    },
                                    onLogout = {
                                        viewModel.logoutUser()
                                        clearGoogleCredentialState()
                                        navController.navigate("auth") {
                                            popUpTo("main") { inclusive = true }
                                        }
                                    },
                                    archivedPrivateChatIds = archivedPrivateChatIds,
                                    onArchivePrivateChat = { viewModel.archivePrivateChat(it) },
                                    onUnarchivePrivateChat = { viewModel.unarchivePrivateChat(it) },
                                    onDeletePrivateChat = { viewModel.clearPrivateChat(it) }
                                )
                            }

                            composable(
                                route = "group_chat/{groupId}",
                                arguments = listOf(navArgument("groupId") { type = NavType.StringType })
                            ) { backStackEntry ->
                                val groupId = backStackEntry.arguments?.getString("groupId") ?: ""
                                val group = chatGroups.find { it.id == groupId }
                                val connectedCount = group?.memberIds?.count { connectedPeerIds.contains(it) } ?: 0

                                LaunchedEffect(groupId) {
                                    viewModel.markGroupMessagesAsRead(groupId)
                                }

                                DisposableEffect(groupId) {
                                    ChatNotifications.activeChatType = "group"
                                    ChatNotifications.activeChatId = groupId
                                    onDispose {
                                        if (ChatNotifications.activeChatType == "group" && ChatNotifications.activeChatId == groupId) {
                                            ChatNotifications.activeChatType = null
                                            ChatNotifications.activeChatId = null
                                        }
                                    }
                                }

                                val activeGroupCall = groupCall?.takeIf { it.groupId == groupId }
                                val isGroupAdmin = group?.isAdmin(currentUser?.id.orEmpty()) == true
                                val memberNames = group?.memberIds?.map { id -> peers.firstOrNull { it.id == id }?.fullName ?: id } ?: emptyList()
                                val addableMembers = peers.filter { it.isFriend && group?.memberIds?.contains(it.id) != true }.map { it.id to it.fullName }
                                GroupChatScreen(
                                    currentUser = currentUser,
                                    messages = groupChatMessages[groupId] ?: emptyList(),
                                    isP2pReady = isP2pReady,
                                    connectedPeerCount = connectedCount,
                                    onlineUserCount = group?.memberIds?.count { memberId -> peers.any { it.id == memberId && it.isOnline } } ?: 0,
                                    groupName = group?.name ?: "Grup",
                                    senderPhotos = peers.associateBy({ it.id }, { it.photoBase64 }),
                                    onBack = { navController.popBackStack() },
                                    groupCallActive = activeGroupCall != null,
                                    groupCallLabel = activeGroupCall?.let { "Group call ${if (it.isVideo) "video" else "suara"} aktif" } ?: "",
                                    groupCallParticipants = activeGroupCall?.participants?.values?.toList() ?: emptyList(),
                                    groupCallSpeaking = activeGroupCall?.let { gc -> gc.speakingPeerIds.mapNotNull { id -> gc.participants[id] } } ?: emptyList(),
                                    memberNames = memberNames,
                                    canManageGroup = isGroupAdmin,
                                    addableMembers = addableMembers,
                                    onStartGroupAudioCall = { ensureCallPermissions(false) { viewModel.startGroupCall(groupId, false) } },
                                    onStartGroupVideoCall = { ensureCallPermissions(true) { viewModel.startGroupCall(groupId, true) } },
                                    onLeaveGroupCall = { viewModel.leaveGroupCall() },
                                    onLeaveGroup = { viewModel.leaveGroup(groupId) { _, _ -> navController.popBackStack() } },
                                    onDeleteGroup = { viewModel.deleteGroup(groupId) { _, _ -> navController.popBackStack() } },
                                    onAddMember = { memberId -> viewModel.inviteToGroup(groupId, listOf(memberId)) { _, _ -> } },
                                    onSendMessage = { text, replyId, replyName, replyContent ->
                                        viewModel.sendGroupChatMessage(groupId, text, replyId, replyName, replyContent)
                                    },
                                    onSendPing = {
                                        viewModel.sendGroupChatPing(groupId)
                                    },
                                    onSendAttachment = { type, content ->
                                        viewModel.sendGroupChatMedia(groupId, type, content)
                                    },
                                    onSendReaction = { msgId, emoji ->
                                        viewModel.sendGroupChatReaction(groupId, msgId, emoji)
                                    },
                                    onClearChat = {
                                        viewModel.clearGroupChat(groupId)
                                    }
                                )
                            }

                            composable("settings") {
                                val blockedUsers = peers.filter { blockedUserIds.contains(it.id) } +
                                    blockedUserIds.filter { id -> peers.none { it.id == id } }.map { id -> com.sixcy.randooom.peer.PeerUser(id = id, username = id, fullName = id) }
                                SettingsScreen(
                                    currentUser = currentUser,
                                    currentThemeMode = currentThemeMode,
                                    onThemeChange = { newTheme ->
                                        currentThemeMode = newTheme
                                        prefs.edit().putString("app_theme", newTheme.key).apply()
                                    },
                                    friends = peers.filter { it.isFriend },
                                    chatGroups = chatGroups,
                                    blockedUsers = blockedUsers,
                                    onBack = { navController.popBackStack() },
                                    onUpdateFullName = { fullName ->
                                        viewModel.updateFullName(fullName)
                                    },
                                    onUpdateStatus = { status ->
                                        viewModel.updateStatusMessage(status)
                                    },
                                    onUpdateProfilePhoto = { base64 ->
                                        viewModel.updateProfilePhoto(base64)
                                    },
                                    onExportBackup = {
                                        viewModel.exportChatBackup()
                                    },
                                    onRestoreBackup = { json ->
                                        viewModel.restoreChatBackup(json)
                                    },
                                    onClearAllChats = {
                                        viewModel.clearAllChats()
                                    },
                                    onRequestAppPermissions = {
                                        requestAppPermissions()
                                    },
                                    onUnblockUser = { userId -> viewModel.unblockUser(userId) },
                                    onCheckUpdate = { callback ->
                                        viewModel.checkGitHubUpdate(callback)
                                    }
                                )
                            }

                            composable(
                                route = "private_chat/{friendId}",
                                arguments = listOf(navArgument("friendId") { type = NavType.StringType })
                            ) { backStackEntry ->
                                val friendId = backStackEntry.arguments?.getString("friendId") ?: ""
                                val friend = peers.find { it.id == friendId } ?: PeerUser(
                                    id = friendId,
                                    username = friendId,
                                    fullName = friendId,
                                    statusMessage = "...",
                                    isOnline = false,
                                    isFriend = true
                                )
                                val conversation = privateMessagesMap[friendId] ?: emptyList()
                                val isTyping = typingStatusMap[friendId] == true
                                val isDirectP2pConnected = connectedPeerIds.contains(friendId)

                                LaunchedEffect(friendId) {
                                    viewModel.connectToPeer(friendId)
                                }

                                DisposableEffect(friendId) {
                                    ChatNotifications.activeChatType = "private"
                                    ChatNotifications.activeChatId = friendId
                                    onDispose {
                                        if (ChatNotifications.activeChatType == "private" && ChatNotifications.activeChatId == friendId) {
                                            ChatNotifications.activeChatType = null
                                            ChatNotifications.activeChatId = null
                                        }
                                        viewModel.sendTypingStatus(friendId, false)
                                    }
                                }

                                PrivateChatScreen(
                                    currentUser = currentUser,
                                    friend = friend,
                                    messages = conversation,
                                    isTyping = isTyping,
                                    isDirectP2pConnected = isDirectP2pConnected,
                                    onBack = { navController.popBackStack() },
                                    onSendMessage = { text, replyId, replyName, replyContent ->
                                        viewModel.sendPrivateMessage(friendId, text, replyId, replyName, replyContent)
                                    },
                                    onSendPing = {
                                        viewModel.sendPing(friendId)
                                    },
                                    onSendReaction = { msgId, emoji ->
                                        viewModel.sendPrivateReaction(friendId, msgId, emoji)
                                    },
                                    onTypingChanged = { typing ->
                                        viewModel.sendTypingStatus(friendId, typing)
                                    },
                                    onMarkAsRead = {
                                        viewModel.markMessagesAsRead(friendId)
                                    },
                                    onStartCall = { video ->
                                        ensureCallPermissions(video) { viewModel.startCall(friendId, video) }
                                    },
                                    onSendAttachment = { type, content ->
                                        viewModel.sendPrivateAttachment(friendId, type, content)
                                    },
                                    onClearChat = {
                                        viewModel.clearPrivateChat(friendId)
                                    },
                                    onBlockUser = {
                                        viewModel.blockUser(friendId)
                                        navController.popBackStack()
                                    }
                                )
                            }
                        }
                        }
                        }
                    }
                }
            }
        }

        // Native Nostr engine starts from ViewModel session init (no WebView P2P engine).
    }

    override fun onStart() {
        super.onStart()
        ChatNotifications.isAppInForeground = true
        viewModel.setOnlineStatus(true)
        checkForAppUpdateInBackground(force = false)
    }

    override fun onStop() {
        ChatNotifications.isAppInForeground = false
        // Jangan set offline saat keluar aplikasi (onStop), user tetap online di background / keep-alive service.
        super.onStop()
    }

    private fun ensureCallPermissions(video: Boolean, onGranted: () -> Unit) {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (video) needed += Manifest.permission.CAMERA
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            onGranted()
        } else {
            pendingCallAction = onGranted
            callPermissionsLauncher.launch(missing.toTypedArray())
        }
    }

    private fun ensureAppPermissions() {
        val needed = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE
        )
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            appPermissionsLauncher.launch(missing.toTypedArray())
        }
    }

    fun requestAppPermissions() {
        ensureAppPermissions()
    }

    private fun ensureNotificationPermissionAndStartService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        RandooomKeepAliveService.start(this)
    }

    override fun onResume() {
        super.onResume()
        com.sixcy.randooom.notif.ChatNotifications.isAppInForeground = true
    }

    override fun onPause() {
        com.sixcy.randooom.notif.ChatNotifications.isAppInForeground = false
        super.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    private fun launchGoogleSignIn(onResult: (Boolean, Boolean, String?, String?, String?) -> Unit) {
        val webClientId = getString(R.string.default_web_client_id)
        val credentialManager = CredentialManager.create(this)
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(false)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        lifecycleScope.launch {
            try {
                val result = credentialManager.getCredential(
                    context = this@MainActivity,
                    request = request
                )
                val credential = result.credential
                if (credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
                    viewModel.signInWithGoogleIdToken(googleCredential.idToken, onResult)
                } else {
                    onResult(false, false, null, null, "Kredensial Google tidak valid.")
                }
            } catch (_: GetCredentialCancellationException) {
                onResult(false, false, null, null, null)
            } catch (_: NoCredentialException) {
                onResult(
                    false,
                    false,
                    null,
                    null,
                    "Tidak ada akun Google tersedia di perangkat ini. Tambahkan akun Google di Pengaturan atau gunakan Email/Password."
                )
            } catch (e: GetCredentialException) {
                Log.e("GoogleSignIn", "Credential error: ${e.message}", e)
                onResult(false, false, null, null, "Gagal login Google: ${e.message ?: e.type}")
            } catch (e: Exception) {
                Log.e("GoogleSignIn", "Unexpected error: ${e.message}", e)
                onResult(false, false, null, null, "Gagal login Google: ${e.message ?: "kesalahan tidak diketahui"}")
            }
        }
    }

    private fun clearGoogleCredentialState() {
        val credentialManager = CredentialManager.create(this)
        lifecycleScope.launch {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("GoogleSignIn", "Failed to clear credential state: ${e.message}")
            }
        }
    }

    private fun isBiometricLockEnabled(): Boolean {
        val prefs = getSharedPreferences("randooom_prefs", MODE_PRIVATE)
        return prefs.getBoolean("biometric_lock_enabled", false)
    }

    private fun setupBiometricLock() {
        if (!isBiometricLockEnabled()) {
            isBiometricUnlocked = true
            return
        }
        isBiometricUnlocked = false
        showBiometricPrompt()
    }

    private fun showBiometricPrompt() {
        if (!isBiometricLockEnabled()) {
            isBiometricUnlocked = true
            return
        }
        val executor = ContextCompat.getMainExecutor(this)
        val biometricPrompt = androidx.biometric.BiometricPrompt(
            this,
            executor,
            object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    isBiometricUnlocked = true
                    Log.d("Biometric", "Authentication succeeded!")
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    Log.w("Biometric", "Auth error: $errorCode $errString")
                    // Tetap terkunci; user bisa menekan tombol buka di layar logo.
                    if (errorCode == androidx.biometric.BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == androidx.biometric.BiometricPrompt.ERROR_USER_CANCELED
                    ) {
                        finish()
                    }
                }
            }
        )

        val promptInfo = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
            .setTitle("Autentikasi Biometrik Randooom")
            .setSubtitle("Gunakan sidik jari atau wajah untuk membuka aplikasi")
            .setNegativeButtonText("Batal")
            .build()

        try {
            biometricPrompt.authenticate(promptInfo)
        } catch (e: Exception) {
            Log.e("Biometric", "Failed to show biometric prompt: ${e.message}", e)
            // Tetap terkunci; layar logo akan menampilkan tombol coba lagi.
        }
    }

    private fun checkForAppUpdateInBackground(force: Boolean) {
        val minIntervalMs = 6L * 60L * 60L * 1000L // 6 jam
        if (!force && !com.sixcy.randooom.peer.AppUpdateChecker.shouldCheckNow(this, minIntervalMs)) {
            return
        }
        lifecycleScope.launch {
            val currentVersion = com.sixcy.randooom.peer.AppUpdateChecker.getCurrentVersionName(this@MainActivity)
            val info = com.sixcy.randooom.peer.AppUpdateChecker.checkForGitHubUpdate(currentVersion)
            com.sixcy.randooom.peer.AppUpdateChecker.markChecked(this@MainActivity)
            if (info.hasUpdate && com.sixcy.randooom.peer.AppUpdateChecker.shouldNotify(this@MainActivity, info.latestVersion)) {
                ChatNotifications.showUpdateNotification(
                    context = this@MainActivity,
                    latestVersion = info.latestVersion,
                    releaseNotes = info.releaseNotes,
                    downloadUrl = info.downloadUrl
                )
                com.sixcy.randooom.peer.AppUpdateChecker.markNotified(this@MainActivity, info.latestVersion)
            } else if (!info.hasUpdate) {
                // Jika sudah di versi terbaru, jangan spam notifikasi versi lama.
                com.sixcy.randooom.peer.AppUpdateChecker.markNotified(this@MainActivity, currentVersion)
            }
        }
    }
}

@Composable
private fun BiometricLockScreen(onUnlock: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(id = R.drawable.app_logo),
                contentDescription = "Randooom",
                modifier = Modifier.size(140.dp)
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = onUnlock,
                colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Violet)
            ) {
                Text("Buka dengan Biometrik")
            }
        }
    }
}

@Composable
private fun CallErrorDialog(
    message: String,
    onDismiss: () -> Unit
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AuroraColors.Bg1,
        titleContentColor = AuroraColors.Ink,
        textContentColor = AuroraColors.Ink,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = AuroraColors.Coral
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Panggilan Gagal", fontWeight = FontWeight.Bold, color = AuroraColors.Ink)
            }
        },
        text = {
            Text(message, color = AuroraColors.Muted, fontSize = 14.sp)
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Violet),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("OK", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun CallOverlay(
    call: CallUiState,
    webRtcManager: com.sixcy.randooom.webrtc.NativeWebRtcCallManager,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onEnd: () -> Unit
) {
    Dialog(
        onDismissRequest = { /* keep call active */ },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                factory = { ctx ->
                    org.webrtc.SurfaceViewRenderer(ctx).apply {
                        runCatching { init(webRtcManager.eglContext(), null) }
                        setMirror(false)
                        webRtcManager.attachRemoteRenderer(this)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            if (call.isVideo) {
                AndroidView(
                    factory = { ctx ->
                        org.webrtc.SurfaceViewRenderer(ctx).apply {
                            runCatching { init(webRtcManager.eglContext(), null) }
                            setMirror(true)
                            setZOrderMediaOverlay(true)
                            webRtcManager.attachLocalRenderer(this)
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 24.dp, end = 16.dp)
                        .size(width = 110.dp, height = 160.dp)
                )
            }

            // Top info / controls overlay
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 36.dp, start = 20.dp, end = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val title = if (call.isVideo) "Video Call" else "Telepon"
                val status = when (call.status) {
                    "incoming" -> "Panggilan masuk..."
                    "outgoing" -> "Memanggil..."
                    "connecting" -> "Menghubungkan..."
                    "connected" -> "Terhubung"
                    else -> call.status
                }
                Text(text = title, color = Color.White)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = call.peerName.ifBlank { call.peerId },
                    color = Color.White,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = status, color = Color(0xFFB0BEC5), maxLines = 1)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 36.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                if (call.status == "incoming") {
                    Button(
                        onClick = onAccept,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF43A047))
                    ) {
                        Text("Terima")
                    }
                    Button(
                        onClick = onReject,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935))
                    ) {
                        Text("Tolak")
                    }
                } else {
                    Button(
                        onClick = onEnd,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935))
                    ) {
                        Text("Akhiri")
                    }
                }
            }
        }
    }
}







