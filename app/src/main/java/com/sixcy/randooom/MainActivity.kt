package com.sixcy.randooom

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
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
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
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
import com.sixcy.randooom.ui.RegisterScreen
import com.sixcy.randooom.auth.FirebaseAuthManager
import com.sixcy.randooom.nostr.RandooomProtocol
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    private val feedViewModel: com.sixcy.randooom.feed.FeedViewModel by viewModels()
    private val aiAssistantViewModel: com.sixcy.randooom.ai.AiAssistantViewModel by viewModels()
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

    private var pendingOpenBackupSettings by mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleCallIntent(intent)
        handleBackupIntent(intent)
    }

    private fun handleBackupIntent(intent: Intent?) {
        val i = intent ?: return
        if (i.getBooleanExtra("open_backup_settings", false)) {
            pendingOpenBackupSettings = true
            i.removeExtra("open_backup_settings")
        }
    }

    private fun handleCallIntent(intent: Intent?) {
        val i = intent ?: return
        val action = i.getStringExtra("call_action") ?: return
        val callId = i.getStringExtra("callId").orEmpty()
        if (callId.isBlank()) return
        val mode = i.getStringExtra("mode") ?: "voice"
        val kind = i.getStringExtra("kind") ?: "direct"
        val callerName = i.getStringExtra("callerName").orEmpty()
        val callerPubkey = i.getStringExtra("callerPubkey").orEmpty()
        val expiresAt = i.getLongExtra("expiresAt", 0L)

        // Always stop local ring/notification first.
        ChatNotifications.cancelIncomingCallNotification(this)
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm.cancel(("call_" + callId).hashCode())

        if (expiresAt > 0L && System.currentTimeMillis() > expiresAt) {
            Toast.makeText(this, "Undangan panggilan sudah kedaluwarsa.", Toast.LENGTH_SHORT).show()
            i.removeExtra("call_action")
            return
        }

        when (action) {
            com.sixcy.randooom.notif.RandooomMessagingService.ACTION_ACCEPT_CALL -> {
                viewModel.acceptIncomingCallFromBackend(callId = callId, mode = mode, kind = kind, callerName = callerName, callerPubkey = callerPubkey)
            }
            com.sixcy.randooom.notif.RandooomMessagingService.ACTION_DECLINE_CALL -> {
                viewModel.rejectIncomingCallFromBackend(callId)
            }
        }
        i.removeExtra("call_action")
    }

    private fun hideSystemNavigationBar() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.navigationBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemNavigationBar()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        hideSystemNavigationBar()
        ChatNotifications.ensureChannels(this)
        ensureNotificationPermissionAndStartService()
        ensureAppPermissions()
        handleBackupIntent(intent)
        runCatching { com.sixcy.randooom.backup.DriveBackupWorker.cancelLegacyWorkOnce(this) }
        com.sixcy.randooom.telecom.TelecomHelper.registerPhoneAccount(this)
        com.sixcy.randooom.telecom.CallActionReceiver.onAnswer = { viewModel.acceptIncomingCall() }
        com.sixcy.randooom.telecom.CallActionReceiver.onReject = { viewModel.rejectIncomingCall() }
        com.sixcy.randooom.telecom.CallActionReceiver.onEnd = { viewModel.endCall() }
        setupBiometricLock()
        checkForAppUpdateInBackground(force = false)
        handleCallIntent(intent)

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
                        LaunchedEffect(currentUser?.id) {
                            ChatNotifications.setActiveAccount(currentUser?.id)
                        }
                        LaunchedEffect(pendingOpenBackupSettings, currentUser?.id) {
                            if (pendingOpenBackupSettings && currentUser != null) {
                                runCatching { navController.navigate("settings") { launchSingleTop = true } }
                                pendingOpenBackupSettings = false
                            }
                        }
                        val groupMessages by viewModel.filteredGroupMessages.collectAsState()
                        val chatGroups by viewModel.chatGroups.collectAsState()
                        val groupChatMessages by viewModel.groupChatMessages.collectAsState()
                        val peers by viewModel.peers.collectAsState()
                        val privateMessagesMap by viewModel.filteredPrivateMessages.collectAsState()
                        val chatMetadata by viewModel.chatMetadata.collectAsState()
                        val archivedPrivateChatIds by viewModel.archivedPrivateChats.collectAsState()
                        val callHistory by viewModel.callHistory.collectAsState()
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

                        var profileSheetPubkey by remember { mutableStateOf<String?>(null) }
                        var profileSheetHideNpub by remember { mutableStateOf(false) }
                        val profileSheetUser = profileSheetPubkey?.let { pk ->
                            val norm = pk.trim().lowercase()
                            if (currentUser?.id?.trim()?.lowercase() == norm) currentUser
                            else peers.firstOrNull { it.id.trim().lowercase() == norm } ?: com.sixcy.randooom.peer.PeerUser(id = norm, username = "", fullName = viewModel.resolveProfileName(norm), isFriend = false)
                        }
                        if (profileSheetPubkey != null) {
                            val resolvedSheetStatus = profileSheetUser?.resolveOnlineState(isRelayConnected = isOnlineConnected)
                                ?: com.sixcy.randooom.peer.OnlineStatusState.OFFLINE
                            val sheetStatus = resolvedSheetStatus
                            com.sixcy.randooom.ui.UserProfileSheet(
                                user = profileSheetUser,
                                myPubkey = currentUser?.id.orEmpty(),
                                status = sheetStatus,
                                showNpub = !profileSheetHideNpub,
                                onDismiss = { profileSheetPubkey = null; profileSheetHideNpub = false },
                                onAddFriend = { id -> viewModel.addFriend(id) { _, _ -> } },
                                onRemoveFriend = { id -> viewModel.deleteFriend(id, false) { _, _ -> } },
                                onOpenDm = { id -> navController.navigate("private_chat/$id") },
                                onOpenMyProfile = { navController.navigate("profile") }
                            )
                        }
                        LaunchedEffect(currentUser?.id) { profileSheetPubkey = null; profileSheetHideNpub = false }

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
                            val localVideoTrack by viewModel.liveKitCallManager.localVideoTrack.collectAsState()
                            val remoteVideoTracks by viewModel.liveKitCallManager.remoteVideoTracks.collectAsState()
                            CallOverlay(
                                call = call,
                                localVideoTrack = localVideoTrack,
                                remoteVideoTracks = remoteVideoTracks,
                                onInitRenderer = { renderer -> viewModel.liveKitCallManager.currentRoom()?.initVideoRenderer(renderer) },
                                onAccept = { ensureCallPermissions(call.isVideo) { viewModel.acceptIncomingCall() } },
                                onReject = { viewModel.rejectIncomingCall() },
                                onEnd = { viewModel.endCall() },
                                onToggleMute = { viewModel.toggleCallMute() },
                                onToggleSpeaker = { viewModel.toggleCallSpeaker() },
                                onToggleCamera = { viewModel.toggleCallCamera() },
                                onSwitchCamera = { viewModel.switchCallCamera() },
                                onUpgradeVideo = {
                                    ensureCallPermissions(true) { viewModel.upgradeCallToVideo() }
                                }
                            )
                        }

                        val firebaseAuthManager = remember { FirebaseAuthManager(applicationContext) }
                        val firebaseUser = remember { mutableStateOf(firebaseAuthManager.currentUser()) }
                        var authLoading by remember { mutableStateOf(false) }
                        var authError by remember { mutableStateOf("") }
                        var authInfo by remember { mutableStateOf("") }
                        val authScope = androidx.compose.runtime.rememberCoroutineScope()

                        val identityGate = remember {
                            com.sixcy.randooom.auth.IdentityGateCoordinator(
                                backupRepo = com.sixcy.randooom.backup.FirestoreKeyBackupRepository(),
                                hasLocalKey = { uid -> viewModel.hasLocalNostrKeyForUid(uid) },
                                loadLocalKey = { uid ->
                                    runCatching { viewModel.nostrSignerSwitchAccount(uid) }.isSuccess && viewModel.hasLocalNostrKeyForUid(uid)
                                },
                                generateKeyMaterial = { viewModel.generateNostrKeyMaterial() },
                                storeNsecForUid = { uid, nsec -> viewModel.importNsecOrHexForUid(uid, nsec) },
                                bindAfterReady = { uid, _ -> viewModel.bindFirebaseSessionAwait(uid, firebaseUser.value?.displayName.orEmpty(), firebaseUser.value?.email.orEmpty()) }
                            )
                        }
                        val gateState by identityGate.state.collectAsState()
                        var gateActionError by remember { mutableStateOf("") }

                        // Pastikan identitas chat lokal terikat ke akun Firebase yang aktif.
                        LaunchedEffect(firebaseUser.value?.uid) {
                            val fu = firebaseUser.value
                            if (fu == null) {
                                identityGate.reset()
                                return@LaunchedEffect
                            }
                            runCatching { com.sixcy.randooom.backup.DriveBackupWorker.cancelLegacyWorkForUid(this@MainActivity, fu.uid) }
                            identityGate.onFirebaseSignedIn(fu.uid)
                        }

                        if (firebaseUser.value != null && gateState !is com.sixcy.randooom.auth.IdentityGateState.Ready) {
                            val effectiveState = if (gateActionError.isNotBlank() && gateState is com.sixcy.randooom.auth.IdentityGateState.NeedsNewPin) {
                                // tampilkan error lewat snackbar-like text di card? handled by local UI; keep simple
                                gateState
                            } else gateState
                            com.sixcy.randooom.ui.IdentityGateHost(
                                state = effectiveState,
                                onSubmitNewPin = { pin, confirm ->
                                    gateActionError = ""
                                    authScope.launch {
                                        runCatching { identityGate.submitNewPin(firebaseUser.value?.uid.orEmpty(), pin, confirm) }
                                            .onFailure { e -> gateActionError = e.message ?: "PIN tidak valid." }
                                    }
                                },
                                onSubmitUnlockPin = { pin ->
                                    gateActionError = ""
                                    authScope.launch {
                                        runCatching { identityGate.submitUnlockPin(firebaseUser.value?.uid.orEmpty(), pin) }
                                            .onFailure { e -> gateActionError = e.message ?: "Gagal membuka cadangan akun." }
                                    }
                                },
                                onRetry = { authScope.launch { firebaseUser.value?.let { identityGate.onFirebaseSignedIn(it.uid) } } },
                                onLogout = {
                                    authScope.launch {
                                        runCatching { viewModel.logoutUser() }
                                        runCatching { firebaseAuthManager.signOut() }
                                        identityGate.reset()
                                        firebaseUser.value = null
                                        navController.navigate("auth") { popUpTo("main") { inclusive = true } }
                                    }
                                }
                            )
                        }

                        val canShowApp = firebaseUser.value == null || gateState is com.sixcy.randooom.auth.IdentityGateState.Ready
                        if (canShowApp) NavHost(
                            navController = navController,
                            startDestination = if (firebaseUser.value == null) "auth" else "main"
                        ) {
                            composable("auth") {
                                AuthScreen(
                                    isLoading = authLoading,
                                    errorMessage = authError,
                                    infoMessage = authInfo,
                                    onClearError = { authError = ""; authInfo = "" },
                                    onLoginEmail = { email, password ->
                                        authLoading = true; authError = ""; authInfo = ""
                                        authScope.launch {
                                            val res = firebaseAuthManager.signInWithEmail(email, password)
                                            authLoading = false
                                            res.onSuccess { user ->
                                                firebaseUser.value = user
                                                navController.navigate("main") { popUpTo("auth") { inclusive = true } }
                                            }.onFailure { e -> authError = FirebaseAuthManager.friendlyError(e) }
                                        }
                                    },
                                    onGoogleSignIn = {
                                        authLoading = true; authError = ""; authInfo = ""
                                        authScope.launch {
                                            val webClientId = com.sixcy.randooom.auth.FirebaseAuthManager.DEFAULT_WEB_CLIENT_ID
                                            val res = firebaseAuthManager.signInWithGoogle(this@MainActivity, webClientId)
                                            authLoading = false
                                            res.onSuccess { user ->
                                                firebaseUser.value = user
                                                navController.navigate("main") { popUpTo("auth") { inclusive = true } }
                                            }.onFailure { e -> authError = FirebaseAuthManager.friendlyError(e) }
                                        }
                                    },
                                    onForgotPassword = { email ->
                                        authLoading = true; authError = ""; authInfo = ""
                                        authScope.launch {
                                            val res = firebaseAuthManager.sendPasswordReset(email)
                                            authLoading = false
                                            res.onSuccess { authInfo = "Link reset kata sandi sudah dikirim ke email kamu." }
                                                .onFailure { e -> authError = FirebaseAuthManager.friendlyError(e) }
                                        }
                                    },
                                    onOpenRegister = { authError = ""; authInfo = ""; navController.navigate("register") }
                                )
                            }
                            composable("register") {
                                RegisterScreen(
                                    isLoading = authLoading,
                                    errorMessage = authError,
                                    onClearError = { authError = "" },
                                    onRegisterEmail = { name, email, password ->
                                        authLoading = true; authError = ""
                                        authScope.launch {
                                            val res = firebaseAuthManager.registerWithEmail(name, email, password)
                                            authLoading = false
                                            res.onSuccess { user ->
                                                firebaseUser.value = user
                                                navController.navigate("main") { popUpTo("auth") { inclusive = true } }
                                            }.onFailure { e -> authError = FirebaseAuthManager.friendlyError(e) }
                                        }
                                    },
                                    onGoogleSignIn = {
                                        authLoading = true; authError = ""
                                        authScope.launch {
                                            val webClientId = com.sixcy.randooom.auth.FirebaseAuthManager.DEFAULT_WEB_CLIENT_ID
                                            val res = firebaseAuthManager.signInWithGoogle(this@MainActivity, webClientId)
                                            authLoading = false
                                            res.onSuccess { user ->
                                                firebaseUser.value = user
                                                navController.navigate("main") { popUpTo("auth") { inclusive = true } }
                                            }.onFailure { e -> authError = FirebaseAuthManager.friendlyError(e) }
                                        }
                                    },
                                    onBackToLogin = { authError = ""; navController.popBackStack() }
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
                                    feedViewModel = feedViewModel,
                                    peerViewModel = viewModel,
                                    initialTab = initialTab,
                                    onOpenProfile = { profileSheetPubkey = it; profileSheetHideNpub = true },
                                    mentionCandidates = peers.map { com.sixcy.randooom.ui.peerToMentionCandidate(it) },
                                    resolveNameOverride = { pk -> viewModel.resolveProfileName(pk) },
                                    resolveUsernameOverride = { pk -> viewModel.resolveProfileUsername(pk) },
                                    resolvePhotoOverride = { pk -> viewModel.resolveProfilePhoto(pk) },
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
                                    onAskAiGlobal = { question, rName, rContent, onDone ->
                                        viewModel.askAiInChat(
                                            chatType = "global",
                                            targetId = com.sixcy.randooom.peer.PeerMessage.GLOBAL_GROUP_ID,
                                            chatTitle = "Randooom Chat Global",
                                            question = question,
                                            replyToName = rName,
                                            replyToContent = rContent,
                                            onFinished = onDone
                                        )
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
                                    onOpenRandomChat = { navController.navigate("random_chat") },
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
                                    onOpenAiAssistant = {
                                        navController.navigate("ai_assistant")
                                    },
                                    onUpdateStatus = { status ->
                                        viewModel.updateStatusMessage(status)
                                    },
                                    onLogout = {
                                        authScope.launch {
                                            runCatching { firebaseAuthManager.signOut(this@MainActivity) }
                                            viewModel.logoutUser()
                                            firebaseUser.value = null
                                            navController.navigate("auth") {
                                                popUpTo("main") { inclusive = true }
                                            }
                                        }
                                    },
                                    archivedPrivateChatIds = archivedPrivateChatIds,
                                    chatMetadata = chatMetadata,
                                    onPinChat = { id, pin -> viewModel.pinPrivateChat(id, pin) },
                                    onArchiveChat = { id, archive -> viewModel.archivePrivateChat(id, archive) },
                                    onClearChat = { id -> viewModel.clearPrivateChat(id) },
                                    onDeleteFriend = { id, alsoClear, cb -> viewModel.deleteFriend(id, alsoClear, cb) },
                                    callHistory = callHistory,
                                    onLoadCallHistory = { viewModel.loadCallHistory() },
                                    onClearCallHistory = { viewModel.clearCallHistory() }
                                )
                            }

                            composable("random_chat") {
                                val randomState by viewModel.randomRoomUiState.collectAsState()
                                com.sixcy.randooom.ui.RandomChatScreen(
                                    uiState = randomState,
                                    currentUserId = currentUser?.id ?: "",
                                    resolveName = { pk -> viewModel.resolveProfileName(pk) },
                                    resolvePhoto = { pk -> viewModel.resolveProfilePhoto(pk) },
                                    resolveUsername = { pk -> viewModel.resolveProfileUsername(pk) },
                                    mentionCandidates = peers.map { com.sixcy.randooom.ui.peerToMentionCandidate(it) },
                                    onOpenProfile = { profileSheetPubkey = it },
                                    onBack = { navController.popBackStack() },
                                    onStartMatching = { viewModel.startRandomMatchmaking() },
                                    onLeaveRoom = { viewModel.leaveRandomRoom(); navController.popBackStack() },
                                    onSend = { text -> viewModel.sendRandomRoomMessage(text) },
                                    onDelete = { seq, clientMsgId -> viewModel.deleteRandomRoomMessage(seq, clientMsgId) },
                                    onKick = { pk -> viewModel.kickRandomRoomMember(pk) },
                                    onBan = { pk -> viewModel.banRandomRoomMember(pk) },
                                    onReportAndBlock = { pk -> viewModel.reportAndBlockRandomRoomMember(pk) },
                                    onReaction = { seq, emoji -> viewModel.reactRandomRoomMessage(seq, emoji) },
                                    onTypingChanged = { typing -> viewModel.sendRandomRoomTyping(typing) }
                                    , onSetPreferences = { language, topic -> viewModel.setRandomMatchingPreferences(language, topic) }
                                )
                            }

                            composable(
                                route = "group_chat/{groupId}",
                                arguments = listOf(navArgument("groupId") { type = NavType.StringType })
                            ) { backStackEntry ->
                                val groupId = backStackEntry.arguments?.getString("groupId") ?: ""
                                val group = chatGroups.find { it.id == groupId }
                                // Captured once so the header does not flash the "Grup" fallback
                                // when the group is removed (e.g. after delete) before popBackStack.
                                // Only cache a valid (non-blank, non-"Grup") name.
                                val groupName = remember(groupId) {
                                    val n = chatGroups.firstOrNull { it.id == groupId }?.name
                                    if (!n.isNullOrBlank() && n != "Grup") n else null
                                }
                                val connectedCount = group?.memberIds?.count { connectedPeerIds.contains(it) } ?: 0

                                LaunchedEffect(groupId) {
                                    viewModel.markGroupMessagesAsRead(groupId)
                                }

                                val notifContext = androidx.compose.ui.platform.LocalContext.current
                                DisposableEffect(groupId) {
                                    ChatNotifications.onEnterChatRoom(notifContext, "group", groupId)
                                    onDispose {
                                        ChatNotifications.onLeaveChatRoom(notifContext, "group", groupId)
                                    }
                                }

                                val activeGroupCall = groupCall?.takeIf { it.groupId == groupId }
                                val isGroupAdmin = group?.isAdmin(currentUser?.id.orEmpty()) == true
                                val friendIds = peers.filter { it.isFriend }.map { it.id }.toSet()
                                val memberUsers = (group?.memberIds ?: emptyList()).map { id ->
                                    peers.firstOrNull { it.id == id } ?: com.sixcy.randooom.peer.PeerUser(
                                        id = id, username = "", fullName = viewModel.resolveProfileName(id), statusMessage = "", isOnline = false,
                                        isFriend = friendIds.contains(id)
                                    )
                                }
                                val addableMembers = peers
                                    .filter { it.isFriend && it.id !in (group?.memberIds ?: emptyList()) && it.id !in (group?.kickedMemberIds ?: emptyList()) }
                                    .map { it.id to (it.fullName.ifBlank { it.username.ifBlank { viewModel.resolveProfileName(it.id) } }) }
                                GroupChatScreen(
                                    currentUser = currentUser,
                                    messages = groupChatMessages[groupId] ?: emptyList(),
                                    isP2pReady = isP2pReady,
                                    connectedPeerCount = connectedCount,
                                    onlineUserCount = group?.memberIds?.count { memberId -> peers.any { it.id == memberId && it.isOnline } } ?: 0,
                                    groupName = groupName ?: (group?.name ?: "Grup"),
                                    senderPhotos = peers.associateBy({ it.id }, { it.photoBase64 }),
                                    resolveName = { pk -> viewModel.resolveProfileName(pk) },
                                    resolveUsername = { pk -> viewModel.resolveProfileUsername(pk) },
                                    mentionCandidates = peers.map { com.sixcy.randooom.ui.peerToMentionCandidate(it) },
                                    onOpenProfile = { profileSheetPubkey = it },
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
                                    onDeleteGroup = {
                                    viewModel.deleteGroup(groupId) { ok, msg ->
                                        if (ok) {
                                            android.widget.Toast.makeText(this@MainActivity, "Grup dihapus", android.widget.Toast.LENGTH_SHORT).show()
                                            navController.popBackStack()
                                        } else {
                                            android.widget.Toast.makeText(this@MainActivity, msg ?: "Gagal menghapus grup", android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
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
                                    },
                                    onAskAi = { question, rName, rContent, onDone ->
                                        viewModel.askAiInChat(
                                            chatType = "group",
                                            targetId = groupId,
                                            chatTitle = groupName ?: (group?.name ?: "Grup"),
                                            question = question,
                                            replyToName = rName,
                                            replyToContent = rContent,
                                            onFinished = onDone
                                        )
                                    }
                                )
                            }

                            composable("ai_assistant") {
                                com.sixcy.randooom.ui.AiAssistantScreen(
                                    viewModel = aiAssistantViewModel,
                                    backend = viewModel.feedBackend(),
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable("settings") {
                                val blockedUsers = peers.filter { blockedUserIds.contains(it.id) } +
                                    blockedUserIds.filter { id -> peers.none { it.id == id } }.map { id -> com.sixcy.randooom.peer.PeerUser(id = id, username = id, fullName = id) }
                                val feedBlocked by feedViewModel.blockedPubkeysFlow.collectAsState()
                                val isDeletingEvents by viewModel.isDeletingEvents.collectAsState()
                                val settingsScope = androidx.compose.runtime.rememberCoroutineScope()
                                val fbUser = firebaseUser.value
                                val fbProvider = fbUser?.providerData?.mapNotNull { it.providerId }?.firstOrNull { it == "google.com" || it == "password" } ?: (if (fbUser?.email.isNullOrBlank()) "" else "password")
                                val fbProviderLabel = when (fbProvider) { "google.com" -> "Google"; "password" -> "Email"; else -> fbProvider.ifBlank { "Email" } }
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
                                    feedBlockedPubkeys = feedBlocked.toList(),
                                    onUnblockFeedUser = { pk -> feedViewModel.unblockPubkey(pk) },
                                    resolveFeedName = { pk -> viewModel.resolveProfileName(pk) },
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
                                    firebaseName = fbUser?.displayName.orEmpty(),
                                    firebaseEmail = fbUser?.email.orEmpty(),
                                    firebaseProvider = fbProviderLabel,
                                    firebaseUid = fbUser?.uid.orEmpty(),
                                    onResetPassword = {
                                        val email = fbUser?.email.orEmpty()
                                        if (email.isBlank()) {
                                            Toast.makeText(this@MainActivity, "Email akun tidak ditemukan.", Toast.LENGTH_SHORT).show()
                                        } else {
                                            settingsScope.launch {
                                                val res = firebaseAuthManager.sendPasswordReset(email)
                                                Toast.makeText(this@MainActivity, res.fold({ "Link reset kata sandi sudah dikirim ke email kamu." }, { FirebaseAuthManager.friendlyError(it) }), Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    },
                                    onChangeBackupPin = { currentPin, newPin, confirmNewPin ->
                                        val uid = firebaseUser.value?.uid.orEmpty()
                                        val newPinCopy = newPin.copyOf()
                                        val confirmCopy = confirmNewPin.copyOf()
                                        try {
                                            identityGate.changePin(uid, currentPin, newPin, confirmNewPin)
                                        } catch (e: Exception) {
                                            if (e.message?.contains("Cadangan akun belum ditemukan") == true) {
                                                val npub = viewModel.getLocalNpubOrEmpty()
                                                val nsec = viewModel.getLocalNsecOrNull().orEmpty()
                                                if (npub.isBlank() || nsec.isBlank()) {
                                                    newPinCopy.fill(' '); confirmCopy.fill(' '); throw e
                                                }
                                                identityGate.createBackupForLoadedKey(uid, npub, nsec, newPinCopy, confirmCopy)
                                            } else {
                                                newPinCopy.fill(' '); confirmCopy.fill(' '); throw e
                                            }
                                        } finally {
                                            // originals already cleared by coordinator methods
                                            if (newPinCopy.any { it != ' ' }) newPinCopy.fill(' ')
                                            if (confirmCopy.any { it != ' ' }) confirmCopy.fill(' ')
                                        }
                                    },
                                    onLogout = {
                                        authScope.launch {
                                            runCatching { firebaseAuthManager.signOut(this@MainActivity) }
                                            viewModel.logoutUser()
                                            identityGate.reset()
                                            firebaseUser.value = null
                                            navController.navigate("auth") { popUpTo(0) { inclusive = true } }
                                        }
                                    },
                                    onRequestAppPermissions = {
                                        requestAppPermissions()
                                    },
                                    onOnlineVisibilityChanged = { visible -> viewModel.setOnlineStatus(visible) },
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

                                val notifContext = androidx.compose.ui.platform.LocalContext.current
                                DisposableEffect(friendId) {
                                    ChatNotifications.onEnterChatRoom(notifContext, "private", friendId)
                                    
                                    onDispose {
                                        ChatNotifications.onLeaveChatRoom(notifContext, "private", friendId)
                                        
                                        viewModel.sendTypingStatus(friendId, false)
                                    }
                                }

                                PrivateChatScreen(
                                    currentUser = currentUser,
                                    friend = friend,
                                    messages = conversation,
                                    isTyping = isTyping,
                                    isDirectP2pConnected = isDirectP2pConnected,
                                    isBlocked = blockedUserIds.contains(friendId),
                                    onBack = { navController.popBackStack() },
                                    onOpenProfile = { profileSheetPubkey = it },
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
                                    onSetDisappearingDuration = { duration -> viewModel.setPrivateMessageExpiry(duration) },
                                    onSendAttachment = { type, content ->
                                        viewModel.sendPrivateAttachment(friendId, type, content)
                                    },
                                    onClearChat = {
                                        viewModel.clearPrivateChat(friendId)
                                    },
                                    onBlockUser = {
                                        viewModel.blockUser(friendId)
                                        navController.popBackStack()
                                    },
                                    onUnblockUser = {
                                        viewModel.unblockUser(friendId)
                                    },
                                    onAskAi = { question, rName, rContent, onDone ->
                                        viewModel.askAiInChat(
                                            chatType = "private",
                                            targetId = friendId,
                                            chatTitle = friend.fullName.ifBlank { friend.username.ifBlank { "Chat Pribadi" } },
                                            question = question,
                                            replyToName = rName,
                                            replyToContent = rContent,
                                            onFinished = onDone
                                        )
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
            .setTitle("Autentikasi Biometrik Randooom 2.0")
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
                contentDescription = "Randooom 2.0",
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
    localVideoTrack: io.livekit.android.room.track.VideoTrack?,
    remoteVideoTracks: List<com.sixcy.randooom.webrtc.RemoteVideoParticipant>,
    onInitRenderer: (io.livekit.android.renderer.SurfaceViewRenderer) -> Unit,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onEnd: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleCamera: () -> Unit,
    onSwitchCamera: () -> Unit,
    onUpgradeVideo: () -> Unit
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
            if (call.isVideo) {
                val remotes = remoteVideoTracks.take(6)
                if (remotes.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Menunggu video peserta...", color = Color(0xFFB0BEC5))
                    }
                } else if (remotes.size == 1) {
                    LiveKitVideoRenderer(
                        track = remotes[0].track,
                        modifier = Modifier.fillMaxSize(),
                        mirror = false,
                        onInitRenderer = onInitRenderer
                    )
                } else {
                    // Group grid (max 4-6 active cameras). Simple 2-column grid.
                    Column(Modifier.fillMaxSize()) {
                        val rows = remotes.chunked(2)
                        rows.forEach { rowItems ->
                            Row(Modifier.weight(1f).fillMaxWidth()) {
                                rowItems.forEach { p ->
                                    Box(Modifier.weight(1f).fillMaxHeight().padding(2.dp).background(Color(0xFF1A1F27), RoundedCornerShape(8.dp))) {
                                        LiveKitVideoRenderer(
                                            track = p.track,
                                            modifier = Modifier.fillMaxSize(),
                                            mirror = false,
                                            onInitRenderer = onInitRenderer
                                        )
                                        Text(
                                            text = p.identity.take(10).ifBlank { "Peserta" },
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            modifier = Modifier.align(Alignment.BottomStart).background(Color(0x66000000)).padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (rowItems.size == 1) Spacer(Modifier.weight(1f).fillMaxHeight())
                            }
                        }
                    }
                }

                // Local camera PiP
                if (call.isCameraOn && localVideoTrack != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 24.dp, end = 16.dp)
                            .size(width = 110.dp, height = 160.dp)
                            .background(Color(0xFF2A2F3A), RoundedCornerShape(12.dp))
                    ) {
                        LiveKitVideoRenderer(
                            track = localVideoTrack,
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
                            mirror = call.isFrontCamera,
                            onInitRenderer = onInitRenderer
                        )
                    }
                }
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
                    "ringing" -> "Menelepon..."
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
                if (call.status in listOf("outgoing", "ringing", "connecting", "connected", "reconnecting")) {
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
                        } else if (call.status == "connected") {
                            // Upgrade voice -> video: runtime CAMERA permission requested by caller before invoking.
                            IconButton(onClick = onUpgradeVideo, modifier = Modifier.size(52.dp).background(Color(0x33FFFFFF), CircleShape)) {
                                Icon(Icons.Default.Videocam, contentDescription = "Upgrade ke Video", tint = Color.White)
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

@Composable
private fun LiveKitVideoRenderer(
    track: io.livekit.android.room.track.VideoTrack,
    modifier: Modifier = Modifier,
    mirror: Boolean = false,
    onInitRenderer: (io.livekit.android.renderer.SurfaceViewRenderer) -> Unit
) {
    AndroidView(
        factory = { ctx ->
            io.livekit.android.renderer.SurfaceViewRenderer(ctx).apply {
                onInitRenderer(this)
                setMirror(mirror)
                setEnableHardwareScaler(true)
                track.addRenderer(this)
            }
        },
        modifier = modifier,
        update = { view -> view.setMirror(mirror) },
        onRelease = { view ->
            runCatching { track.removeRenderer(view) }
            runCatching { view.release() }
        }
    )
}







