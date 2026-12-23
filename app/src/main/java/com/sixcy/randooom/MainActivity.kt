package com.sixcy.randooom

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sixcy.randooom.notif.ChatNotifications
import com.sixcy.randooom.notif.RandooomKeepAliveService
import com.sixcy.randooom.peer.CallUiState
import com.sixcy.randooom.peer.PeerUser
import com.sixcy.randooom.peer.PeerViewModel
import com.sixcy.randooom.ui.AppThemeMode
import com.sixcy.randooom.ui.AuroraBackground
import com.sixcy.randooom.ui.AuroraColors
import com.sixcy.randooom.ui.AuthScreen
import com.sixcy.randooom.ui.GroupChatScreen
import com.sixcy.randooom.ui.LegacyResetScreen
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
        val cameraOk = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        when {
            !audioOk -> {
                Toast.makeText(this, "Izin mikrofon diperlukan untuk panggilan.", Toast.LENGTH_LONG).show()
            }
            action != null -> {
                // Allow call to proceed even if camera denied (voice fallback handled by caller/UI), but warn.
                if (!cameraOk && grants.containsKey(Manifest.permission.CAMERA)) {
                    Toast.makeText(this, "Izin kamera ditolak. Panggilan video mungkin tanpa kamera.", Toast.LENGTH_LONG).show()
                }
                action.invoke()
            }
        }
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

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                ChatNotifications.isAppInForeground = true
                viewModel.setAppForeground(true)
            }

            override fun onStop(owner: LifecycleOwner) {
                ChatNotifications.isAppInForeground = false
                viewModel.setAppForeground(false)
            }
        })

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
                        val groupMessages by viewModel.filteredGroupMessages.collectAsState()
                        val chatGroups by viewModel.chatGroups.collectAsState()
                        val groupChatMessages by viewModel.groupChatMessages.collectAsState()
                        val peers by viewModel.peers.collectAsState()
                        val privateMessagesMap by viewModel.filteredPrivateMessages.collectAsState()
                        val chatMetadata by viewModel.chatMetadata.collectAsState()
                        val archivedPrivateChatIds by viewModel.archivedPrivateChats.collectAsState()
                        val typingStatusMap by viewModel.typingStatus.collectAsState()
                        val isOnlineConnected by viewModel.isOnlineConnected.collectAsState()
                        val isP2pReady by viewModel.isP2pReady.collectAsState()
                        val nostrRelayCount by viewModel.nostrRelayCount.collectAsState()
                        val connectedPeerIds by viewModel.connectedPeerIds.collectAsState()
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

                        // Google Sign-In removed (Nostr identity)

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
                                onEnd = { viewModel.endCall() },
                                onToggleMute = { viewModel.toggleCallMute() },
                                onToggleSpeaker = { viewModel.toggleCallSpeaker() },
                                onToggleCamera = { viewModel.toggleCallCamera() },
                                onSwitchCamera = { viewModel.switchCallCamera() }
                            )
                        }

                        val isLegacyFirebaseAccount by viewModel.isLegacyFirebaseAccount.collectAsState()

                        NavHost(
                            navController = navController,
                            startDestination = if (isLegacyFirebaseAccount) "legacy_reset" else if (currentUser == null) "auth" else "main"
                        ) {
                            composable("legacy_reset") {
                                LegacyResetScreen(
                                    onClearDataAndReset = { onDone ->
                                        viewModel.clearAllApplicationDataAndReset {
                                            onDone()
                                            navController.navigate("auth") {
                                                popUpTo(0) { inclusive = true }
                                            }
                                        }
                                    }
                                )
                            }
                            composable("auth") {
                                val isCreatingBackup by viewModel.isCreatingBackup.collectAsState()
                                val isRestoringBackup by viewModel.isRestoringBackup.collectAsState()
                                AuthScreen(
                                    onValidateUsername = { username ->
                                        viewModel.isUsernameAvailable(username)
                                    },
                                    onGetNostrKeys = {
                                        viewModel.getNostrPublicKey() to viewModel.getNostrSecretKey()
                                    },
                                    onCreateEncryptedBackup = { password ->
                                        viewModel.createEncryptedNsecBackup(password)
                                    },
                                    onGetBackupFileName = { viewModel.getBackupFileName() },
                                    onParseBackupPreview = { viewModel.parseBackupPreview(it) },
                                    onRestoreFromBackup = { payload, password, fullName, username, onResult ->
                                        viewModel.restoreFromEncryptedNsec(payload, password, fullName, username, onResult)
                                    },
                                    onRestoreFromPasswordManager = { onResult ->
                                        restoreNostrKeysFromPasswordManager(onResult)
                                    },
                                    onSaveToPasswordManager = { npub, encrypted, onResult ->
                                        saveNostrKeysToPasswordManager(npub, encrypted, onResult)
                                    },
                                    onContinue = { fullName, username, onResult ->
                                        viewModel.createOrLoginProfile(fullName, username) { success, error ->
                                            onResult(success, error)
                                        }
                                    },
                                    isCreatingBackup = isCreatingBackup,
                                    isRestoringBackup = isRestoringBackup,
                                    onDone = {
                                        navController.navigate("main") {
                                            popUpTo("auth") { inclusive = true }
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
                                    initialTab = initialTab,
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
                                        viewModel.addFriend(friendId) { _, _ -> }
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
                                        navController.navigate("auth") {
                                            popUpTo("main") { inclusive = true }
                                        }
                                    },
                                    archivedPrivateChatIds = archivedPrivateChatIds,
                                    chatMetadata = chatMetadata,
                                    onPinChat = { id, pin -> viewModel.pinPrivateChat(id, pin) },
                                    onArchiveChat = { id, archive -> viewModel.archivePrivateChat(id, archive) },
                                    onClearChat = { id -> viewModel.clearPrivateChat(id) },
                                    onDeleteFriend = { id, alsoClear, cb -> viewModel.deleteFriend(id, alsoClear, cb) }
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
                                val friendIds = peers.filter { it.isFriend }.map { it.id }.toSet()
                                val memberUsers = (group?.memberIds ?: emptyList()).map { id ->
                                    peers.firstOrNull { it.id == id } ?: com.sixcy.randooom.peer.PeerUser(
                                        id = id, username = "", fullName = id.take(8), statusMessage = "", isOnline = false,
                                        isFriend = friendIds.contains(id)
                                    )
                                }
                                val addableMembers = peers
                                    .filter { it.isFriend && it.id !in (group?.memberIds ?: emptyList()) && it.id !in (group?.kickedMemberIds ?: emptyList()) }
                                    .map { it.id to it.fullName }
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
                                    memberUsers = memberUsers,
                                    canManageGroup = isGroupAdmin,
                                    addableMembers = addableMembers,
                                    onStartGroupAudioCall = { ensureCallPermissions(false) { viewModel.startGroupCall(groupId, false) } },
                                    onStartGroupVideoCall = { ensureCallPermissions(true) { viewModel.startGroupCall(groupId, true) } },
                                    onLeaveGroupCall = { viewModel.leaveGroupCall() },
                                    onLeaveGroup = { viewModel.leaveGroup(groupId) { _, _ -> navController.popBackStack() } },
                                    onDeleteGroup = { viewModel.deleteGroup(groupId) { _, _ -> navController.popBackStack() } },
                                    onAddMember = { memberId -> viewModel.inviteToGroup(groupId, listOf(memberId)) { _, _ -> } },
                                    onKickMember = { memberId -> viewModel.kickMemberFromGroup(groupId, memberId) { _, msg -> if (msg != null) android.widget.Toast.makeText(this@MainActivity, msg, android.widget.Toast.LENGTH_SHORT).show() } },
                                    onAddFriend = { memberId -> viewModel.addFriend(memberId) { ok, msg -> android.widget.Toast.makeText(this@MainActivity, msg ?: if (ok) "Permintaan pertemanan dikirim" else "Gagal", android.widget.Toast.LENGTH_SHORT).show() } },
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
                                val isCreatingBackup by viewModel.isCreatingBackup.collectAsState()
                                val isDeletingEvents by viewModel.isDeletingEvents.collectAsState()
                                val settingsScope = androidx.compose.runtime.rememberCoroutineScope()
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
                                    isDeletingEvents = isDeletingEvents,
                                    onRequestDeleteMyRelayEvents = { onMessage ->
                                        settingsScope.launch {
                                            val result = viewModel.requestDeleteMyRelayEvents(targetKinds = null) { count -> count > 0 }
                                            onMessage(result.message)
                                        }
                                    },
                                    onCreateEncryptedBackup = { password ->
                                        viewModel.createEncryptedNsecBackup(password)
                                    },
                                    onGetBackupFileName = { viewModel.getBackupFileName() },
                                    isCreatingBackup = isCreatingBackup,
                                    onRequestAppPermissions = {
                                        requestAppPermissions()
                                    },
                                    onUnblockUser = { userId -> viewModel.unblockUser(userId) },
                                    onCheckUpdate = { callback ->
                                        viewModel.checkGitHubUpdate(callback)
                                    },
                                    onClearAllDataAndReset = {
                                        viewModel.clearAllApplicationDataAndReset {
                                            navController.navigate("auth") {
                                                popUpTo(0) { inclusive = true }
                                            }
                                        }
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
        viewModel.setAppForeground(true)
        checkForAppUpdateInBackground(force = false)
    }

    override fun onStop() {
        ChatNotifications.isAppInForeground = false
        viewModel.setAppForeground(false)
        super.onStop()
    }

    private fun ensureCallPermissions(video: Boolean, onGranted: () -> Unit) {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (video) needed += Manifest.permission.CAMERA
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            needed += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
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

    private fun saveNostrKeysToPasswordManager(npub: String, nsec: String, onResult: (Boolean, String?) -> Unit) {
        val credentialManager = androidx.credentials.CredentialManager.create(this)
        val request = androidx.credentials.CreatePasswordRequest(id = npub, password = nsec)
        lifecycleScope.launch {
            try {
                credentialManager.createCredential(this@MainActivity, request)
                onResult(true, null)
            } catch (_: androidx.credentials.exceptions.CreateCredentialCancellationException) {
                onResult(false, "Penyimpanan dibatalkan.")
            } catch (e: Exception) {
                Log.w("CredMan", "Save nostr keys failed: ${e.message}", e)
                onResult(false, e.message ?: "Gagal menyimpan ke Google Password Manager.")
            }
        }
    }

    private fun restoreNostrKeysFromPasswordManager(onResult: (String?, String?, String?) -> Unit) {
        val credentialManager = androidx.credentials.CredentialManager.create(this)
        val request = androidx.credentials.GetCredentialRequest(
            listOf(androidx.credentials.GetPasswordOption())
        )
        lifecycleScope.launch {
            try {
                val result = credentialManager.getCredential(this@MainActivity, request)
                val cred = result.credential
                if (cred is androidx.credentials.PasswordCredential) {
                    onResult(cred.id, cred.password, null)
                } else {
                    onResult(null, null, "Kredensial tidak dikenali.")
                }
            } catch (_: androidx.credentials.exceptions.GetCredentialCancellationException) {
                onResult(null, null, "Dibatalkan.")
            } catch (e: androidx.credentials.exceptions.NoCredentialException) {
                onResult(null, null, "Tidak ada kode cadangan tersimpan di Google Password Manager.")
            } catch (e: Exception) {
                Log.w("CredMan", "Restore nostr keys failed: ${e.message}", e)
                onResult(null, null, e.message ?: "Gagal mengambil dari Google Password Manager.")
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
    onEnd: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleCamera: () -> Unit,
    onSwitchCamera: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? android.app.Activity

    DisposableEffect(call.callId, call.isVideo, call.status) {
        val window = activity?.window
        if (call.isVideo && call.status in listOf("outgoing", "incoming", "connecting", "connected", "reconnecting")) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (call.isVideo) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    Dialog(
        onDismissRequest = { /* keep call active */ },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color(0xFF101318))) {
            AndroidView(
                factory = { ctx ->
                    org.webrtc.SurfaceViewRenderer(ctx).apply {
                        runCatching { init(webRtcManager.eglContext(), null) }
                        setMirror(false)
                        setEnableHardwareScaler(true)
                        setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                        webRtcManager.attachRemoteRenderer(this)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { view ->
                    webRtcManager.detachRemoteRenderer(view)
                    runCatching { view.clearImage() }
                    runCatching { view.release() }
                }
            )

            if (call.isVideo) {
                AndroidView(
                    factory = { ctx ->
                        org.webrtc.SurfaceViewRenderer(ctx).apply {
                            runCatching { init(webRtcManager.eglContext(), null) }
                            setMirror(call.isFrontCamera)
                            setEnableHardwareScaler(true)
                            setZOrderMediaOverlay(true)
                            setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                            webRtcManager.attachLocalRenderer(this)
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 24.dp, end = 16.dp)
                        .size(width = 110.dp, height = 160.dp),
                    update = { view -> view.setMirror(call.isFrontCamera) },
                    onRelease = { view ->
                        webRtcManager.detachLocalRenderer(view)
                        runCatching { view.clearImage() }
                        runCatching { view.release() }
                    }
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 36.dp, start = 20.dp, end = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val title = if (call.isVideo) "Video Call" else "Panggilan Suara"
                val status = when (call.status) {
                    "incoming" -> "Panggilan masuk..."
                    "outgoing" -> "Memanggil..."
                    "connecting" -> "Menghubungkan..."
                    "reconnecting" -> "Menyambungkan ulang..."
                    "connected" -> "Terhubung"
                    "ended" -> "Panggilan berakhir"
                    "failed" -> "Panggilan gagal"
                    else -> call.status
                }
                Text(text = title, color = Color.White, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(6.dp))
                Text(text = call.peerName.ifBlank { call.peerId.take(8) }, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = status, color = Color(0xFFB0BEC5), fontSize = 14.sp)
                if (!call.errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = call.errorMessage, color = Color(0xFFFFCDD2), fontSize = 12.sp)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (call.status in listOf("outgoing", "connecting", "connected", "reconnecting")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onToggleMute, modifier = Modifier.size(52.dp).background(Color(0x33FFFFFF), CircleShape)) {
                            Icon(if (call.isMuted) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = "Mute", tint = Color.White)
                        }
                        IconButton(onClick = onToggleSpeaker, modifier = Modifier.size(52.dp).background(Color(0x33FFFFFF), CircleShape)) {
                            Icon(if (call.isSpeakerOn) Icons.Default.VolumeUp else Icons.Default.VolumeOff, contentDescription = "Speaker", tint = Color.White)
                        }
                        if (call.isVideo) {
                            IconButton(onClick = onToggleCamera, modifier = Modifier.size(52.dp).background(Color(0x33FFFFFF), CircleShape)) {
                                Icon(if (call.isCameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff, contentDescription = "Kamera", tint = Color.White)
                            }
                            IconButton(onClick = onSwitchCamera, modifier = Modifier.size(52.dp).background(Color(0x33FFFFFF), CircleShape)) {
                                Icon(Icons.Default.Cameraswitch, contentDescription = "Ganti kamera", tint = Color.White)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    if (call.status == "incoming") {
                        Button(onClick = onAccept, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF43A047)), shape = RoundedCornerShape(28.dp)) {
                            Text("Terima", color = Color.White)
                        }
                        Button(onClick = onReject, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935)), shape = RoundedCornerShape(28.dp)) {
                            Text("Tolak", color = Color.White)
                        }
                    } else {
                        Button(onClick = onEnd, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935)), shape = RoundedCornerShape(28.dp)) {
                            Text("Akhiri", color = Color.White)
                        }
                    }
                }
            }
        }
    }
}
