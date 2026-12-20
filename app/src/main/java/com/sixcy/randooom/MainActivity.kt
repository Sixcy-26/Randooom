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
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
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
import com.sixcy.randooom.peer.PeerBridge
import com.sixcy.randooom.peer.PeerUser
import com.sixcy.randooom.peer.PeerViewModel
import com.sixcy.randooom.ui.AuroraBackground
import com.sixcy.randooom.ui.AuroraColors
import com.sixcy.randooom.ui.AuthScreen
import com.sixcy.randooom.ui.GoogleUsernameDialog
import com.sixcy.randooom.ui.GroupChatScreen
import com.sixcy.randooom.ui.MainScreen
import com.sixcy.randooom.ui.PrivateChatScreen
import com.sixcy.randooom.ui.SettingsScreen
import kotlinx.coroutines.launch

private val RandooomAuroraColors = darkColorScheme(
    primary = AuroraColors.Violet,
    onPrimary = Color.White,
    primaryContainer = AuroraColors.Violet.copy(alpha = 0.24f),
    onPrimaryContainer = AuroraColors.Ink,
    secondary = AuroraColors.Cyan,
    onSecondary = AuroraColors.Bg0,
    secondaryContainer = AuroraColors.Cyan.copy(alpha = 0.14f),
    onSecondaryContainer = AuroraColors.Cyan,
    tertiary = AuroraColors.Coral,
    onTertiary = Color.White,
    background = Color.Transparent,
    onBackground = AuroraColors.Ink,
    surface = AuroraColors.Glass2,
    onSurface = AuroraColors.Ink,
    surfaceVariant = AuroraColors.Glass,
    onSurfaceVariant = AuroraColors.Muted,
    outline = AuroraColors.Faint,
    error = AuroraColors.Red,
    onError = Color.White,
)

class MainActivity : AppCompatActivity() {

    private val viewModel: PeerViewModel by viewModels()
    private var peerWebView: WebView? = null
    private var isBiometricUnlocked by mutableStateOf(true)

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        RandooomKeepAliveService.start(this)
    }

    private var pendingWebPermissionRequest: PermissionRequest? = null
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
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatNotifications.ensureChannels(this)
        ensureNotificationPermissionAndStartService()
        setupBiometricLock()
        checkForAppUpdateInBackground(force = false)

        setContent {
            AuroraBackground {
                MaterialTheme(colorScheme = RandooomAuroraColors) {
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
                        val typingStatusMap by viewModel.typingStatus.collectAsState()
                        val isOnlineConnected by viewModel.isOnlineConnected.collectAsState()
                        val isP2pReady by viewModel.isP2pReady.collectAsState()
                        val connectedPeerIds by viewModel.connectedPeerIds.collectAsState()
                        val friendRequests by viewModel.friendRequests.collectAsState()
                        val onlineError by viewModel.onlineError.collectAsState()
                        val callError by viewModel.callError.collectAsState()
                        val activeCall by viewModel.activeCall.collectAsState()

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

                        val call = activeCall
                        if (call != null) {
                            CallOverlay(
                                call = call,
                                webView = peerWebView,
                                onAccept = { viewModel.acceptIncomingCall() },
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
                                MainScreen(
                                    currentUser = currentUser,
                                    groupMessages = groupMessages,
                                    chatGroups = chatGroups,
                                    groupChatMessages = groupChatMessages,
                                    peers = peers,
                                    privateMessages = privateMessagesMap,
                                    friendRequests = friendRequests,
                                    onAcceptRequest = { senderId -> viewModel.acceptFriendRequest(senderId) { _, _ -> } },
                                    onRejectRequest = { senderId -> viewModel.rejectFriendRequest(senderId) { _, _ -> } },
                                    isOnlineConnected = isOnlineConnected,
                                    isP2pReady = isP2pReady,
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
                                    }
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

                                GroupChatScreen(
                                    currentUser = currentUser,
                                    messages = groupChatMessages[groupId] ?: emptyList(),
                                    isP2pReady = isP2pReady,
                                    connectedPeerCount = connectedCount,
                                    onlineUserCount = group?.memberIds?.count { memberId -> peers.any { it.id == memberId && it.isOnline } } ?: 0,
                                    groupName = group?.name ?: "Grup",
                                    senderPhotos = peers.associateBy({ it.id }, { it.photoBase64 }),
                                    onBack = { navController.popBackStack() },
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
                                    }
                                )
                            }

                            composable("settings") {
                                SettingsScreen(
                                    currentUser = currentUser,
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
                                    onDispose {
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
                                        viewModel.startCall(friendId, video)
                                    },
                                    onSendAttachment = { type, content ->
                                        viewModel.sendPrivateAttachment(friendId, type, content)
                                    }
                                )
                            }
                        }
                        }
                    }
                }
            }
        }

        // Defer WebView PeerJS init until after first Compose frame for faster startup
        window.decorView.post {
            initPeerWebView()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initPeerWebView() {
        if (isFinishing || isDestroyed || peerWebView != null) return
        peerWebView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                    val text = "${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})"
                    if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        Log.e("PeerJS", text)
                    } else {
                        Log.d("PeerJS", text)
                    }
                    return true
                }

                override fun onPermissionRequest(request: PermissionRequest) {
                    val wanted = request.resources.filter {
                        it == PermissionRequest.RESOURCE_AUDIO_CAPTURE ||
                            it == PermissionRequest.RESOURCE_VIDEO_CAPTURE
                    }.toTypedArray()
                    if (wanted.isEmpty()) {
                        request.deny()
                        return
                    }
                    val perms = mutableListOf<String>()
                    if (wanted.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) perms.add(Manifest.permission.RECORD_AUDIO)
                    if (wanted.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) perms.add(Manifest.permission.CAMERA)
                    val missing = perms.filter { ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED }
                    if (missing.isEmpty()) {
                        request.grant(wanted)
                    } else {
                        pendingWebPermissionRequest = request
                        callPermissionsLauncher.launch(missing.toTypedArray())
                    }
                }
            }
            addJavascriptInterface(PeerBridge(viewModel), "AndroidBridge")
            loadUrl("file:///android_asset/peer_engine.html")
        }
        viewModel.attachWebView(peerWebView!!)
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

    override fun onDestroy() {
        super.onDestroy()
        peerWebView?.destroy()
        peerWebView = null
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
        containerColor = Color(0xFF13183B),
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
    webView: WebView?,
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
            if (webView != null) {
                AndroidView(
                    factory = { _ ->
                        (webView.parent as? ViewGroup)?.removeView(webView)
                        webView
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Call engine tidak siap", color = Color.White)
                }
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
