package com.sixcy.randooom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.R
import com.sixcy.randooom.peer.ChatGroup
import com.sixcy.randooom.peer.PeerMessage
import com.sixcy.randooom.peer.PeerUser
import com.sixcy.randooom.peer.OnlineStatusState
import com.sixcy.randooom.peer.ChatThreadMetadata

@Composable
private fun SideDockTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val activeColor = AuroraColors.FooterInk
    val inactiveColor = AuroraColors.FooterInk.copy(alpha = 0.65f)
    val highlightColor = if (LocalThemePalette.current.hasGradients) AuroraColors.Cyan else AuroraColors.Red

    Column(
        modifier = Modifier
            .width(56.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            modifier = Modifier.size(22.dp),
            tint = if (selected) highlightColor else inactiveColor
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) activeColor else inactiveColor,
            maxLines = 1
        )
        if (selected) {
            Spacer(modifier = Modifier.height(2.dp))
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(highlightColor)
            )
        }
    }
}

@Composable
private fun CenterDockButton(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.clickable(
            onClick = onClick,
            indication = null,
            interactionSource = remember { MutableInteractionSource() }
        ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Outer Glowing Gradient Ring Container
        Box(
            modifier = Modifier
                .size(62.dp)
                .shadow(
                    elevation = if (selected) 16.dp else 8.dp,
                    shape = CircleShape,
                    spotColor = AuroraColors.Violet,
                    ambientColor = AuroraColors.Cyan
                )
                .clip(CircleShape)
                .background(AuroraGradients.Main)
                .padding(3.dp),
            contentAlignment = Alignment.Center
        ) {
            // Inner Translucent Dark Circle
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(
                        if (selected) {
                            Brush.verticalGradient(
                                colors = listOf(Color(0xFF1F1A3A), Color(0xFF0F142D))
                            )
                        } else {
                            Brush.verticalGradient(
                                colors = listOf(Color(0xFF131730), Color(0xFF090D21))
                            )
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.app_logo),
                    contentDescription = "Randooom 2.0",
                    modifier = Modifier.size(34.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = "Randooom 2.0",
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.72f)
        )
    }
}

@Composable
fun AuroraBottomDock(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 20.dp, bottom = 8.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        // Floating Glass Dock Bar
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            shape = RoundedCornerShape(32.dp),
            color = AuroraColors.FooterBg,
            border = BorderStroke(
                1.dp,
                if (LocalThemePalette.current.hasGradients) {
                    Brush.horizontalGradient(
                        colors = listOf(
                            AuroraColors.Violet.copy(alpha = 0.45f),
                            AuroraColors.Cyan.copy(alpha = 0.45f),
                            AuroraColors.Coral.copy(alpha = 0.45f)
                        )
                    )
                } else {
                    androidx.compose.ui.graphics.SolidColor(AuroraColors.Line)
                }
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Tab 0: Users
                SideDockTab(
                    icon = Icons.Default.People,
                    label = "Users",
                    selected = selectedTab == 0,
                    onClick = { onTabSelected(0) }
                )

                // Tab 1: Teman
                SideDockTab(
                    icon = Icons.Default.Person,
                    label = "Teman",
                    selected = selectedTab == 1,
                    onClick = { onTabSelected(1) }
                )

                // Spacer for Center Floating Button
                Spacer(modifier = Modifier.width(64.dp))

                // Tab 3: Grup
                SideDockTab(
                    icon = Icons.Default.Forum,
                    label = "Grup",
                    selected = selectedTab == 3,
                    onClick = { onTabSelected(3) }
                )

                // Tab 4: Profil
                SideDockTab(
                    icon = Icons.Default.AccountCircle,
                    label = "Profil",
                    selected = selectedTab == 4,
                    onClick = { onTabSelected(4) }
                )
            }
        }

        // Center Floating Glowing Button (Tab 2: Randooom 2.0)
        CenterDockButton(
            selected = selectedTab == 2,
            onClick = { onTabSelected(2) },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-14).dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    currentUser: PeerUser?,
    groupMessages: List<PeerMessage>,
    chatGroups: List<ChatGroup>,
    groupChatMessages: Map<String, List<PeerMessage>>,
    peers: List<PeerUser>,
    privateMessages: Map<String, List<PeerMessage>>,
    isOnlineConnected: Boolean,
    isP2pReady: Boolean,
    nostrRelayCount: Int = 0,
    connectedPeerIds: Set<String>,
    onlineError: String?,
    onDismissError: () -> Unit,
    onSendGroupMessage: (String, String?, String?, String?) -> Boolean,
    onSendGroupPing: () -> Unit,
    onSendGroupAttachment: (String, String) -> Unit,
    onSendGroupReaction: (String, String) -> Unit,
    onCreateGroup: (String, List<String>, (Boolean, String?) -> Unit) -> Unit,
    onInviteToGroup: (String, List<String>, (Boolean, String?) -> Unit) -> Unit,
    onOpenGroup: (String) -> Unit,
    onOpenRandomChat: () -> Unit = {},
    onAddFriend: (String) -> Unit,
    onOpenPrivateChat: (PeerUser) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAiAssistant: () -> Unit = {},
    onUpdateStatus: (String) -> Unit,
    onLogout: () -> Unit,
    onClearGlobalChat: () -> Unit = {},
    onRetryGlobalMedia: (String) -> Unit = {},
    onAskAiGlobal: ((String, String?, String?, (String?) -> Unit) -> Unit)? = null,
    archivedPrivateChatIds: Set<String> = emptySet(),
    chatMetadata: Map<String, ChatThreadMetadata> = emptyMap(),
    onPinChat: (String, Boolean) -> Unit = { _, _ -> },
    onArchiveChat: (String, Boolean) -> Unit = { _, _ -> },
    onClearChat: (String) -> Unit = {},
    onDeleteFriend: (String, Boolean, (Boolean, String?) -> Unit) -> Unit = { _, _, _ -> },
    callHistory: List<com.sixcy.randooom.peer.CallHistoryEntry> = emptyList(),
    onLoadCallHistory: () -> Unit = {},
    onClearCallHistory: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {},
    mentionCandidates: List<MentionCandidate> = emptyList(),
    initialTab: Int = 2,
    resolveNameOverride: ((String) -> String)? = null,
    resolveUsernameOverride: ((String) -> String)? = null,
    resolvePhotoOverride: ((String) -> String?)? = null,
    feedViewModel: com.sixcy.randooom.feed.FeedViewModel? = null,
    peerViewModel: com.sixcy.randooom.peer.PeerViewModel? = null,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(initialTab) }
    val friends = peers.filter { it.isFriend }
    val snackbarHostState = remember { SnackbarHostState() }
    val publicFeedState by (feedViewModel?.publicState ?: kotlinx.coroutines.flow.MutableStateFlow(com.sixcy.randooom.feed.FeedUiState())).collectAsState()
    val friendsFeedState by (feedViewModel?.friendsState ?: kotlinx.coroutines.flow.MutableStateFlow(com.sixcy.randooom.feed.FeedUiState())).collectAsState()
    val mineFeedState by (feedViewModel?.mineState ?: kotlinx.coroutines.flow.MutableStateFlow(com.sixcy.randooom.feed.FeedUiState())).collectAsState()

    LaunchedEffect(feedViewModel, peerViewModel, currentUser?.id) {
        if (feedViewModel != null && peerViewModel != null) {
            feedViewModel.bind(peerViewModel)
            feedViewModel.onAccountMaybeChanged(peerViewModel)
        }
    }

    LaunchedEffect(onlineError) {
        if (!onlineError.isNullOrBlank()) {
            snackbarHostState.showSnackbar(onlineError)
            onDismissError()
        }
    }

    val notifContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(selectedTab) {
        if (selectedTab == 2) {
            com.sixcy.randooom.notif.ChatNotifications.onEnterChatRoom(notifContext, "global", com.sixcy.randooom.peer.PeerMessage.GLOBAL_GROUP_ID)
        } else {
            com.sixcy.randooom.notif.ChatNotifications.onLeaveChatRoom(notifContext, "global", com.sixcy.randooom.peer.PeerMessage.GLOBAL_GROUP_ID)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            com.sixcy.randooom.notif.ChatNotifications.onLeaveChatRoom(notifContext, "global", com.sixcy.randooom.peer.PeerMessage.GLOBAL_GROUP_ID)
        }
    }

    val imeVisible = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(id = R.drawable.app_header),
                                contentDescription = "Randooom 2.0",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.height(28.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            val statusState = currentUser?.resolveOnlineState(isRelayConnected = isOnlineConnected)
                                ?: (if (isP2pReady) OnlineStatusState.ONLINE_FOREGROUND else OnlineStatusState.OFFLINE)
                            val finalStatus = if (isP2pReady && statusState == OnlineStatusState.OFFLINE) {
                                OnlineStatusState.ONLINE_FOREGROUND
                            } else {
                                statusState
                            }
                            StackedPresenceIndicator(
                                status = finalStatus,
                                compact = true
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = finalStatus.label,
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                maxLines = 1,
                                color = AuroraColors.HeaderInk.copy(alpha = 0.85f)
                            )
                        }
                        if (currentUser != null) {
                            Text(
                                text = currentUser.fullName,
                                style = MaterialTheme.typography.labelSmall,
                                color = AuroraColors.HeaderInk.copy(alpha = 0.8f)
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenAiAssistant) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Randooom AI",
                            tint = if (LocalThemePalette.current.hasGradients) AuroraColors.Cyan else AuroraColors.HeaderInk
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Pengaturan"
                        )
                    }
                    IconButton(onClick = onLogout) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                            contentDescription = "Keluar / Logout"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AuroraColors.HeaderBg,
                    titleContentColor = AuroraColors.HeaderInk,
                    actionIconContentColor = AuroraColors.HeaderInk
                )
            )
        },
        bottomBar = {
            if (!imeVisible) {
                AuroraBottomDock(
                    selectedTab = selectedTab,
                    onTabSelected = { selectedTab = it }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> MembersScreen(
                    currentUser = currentUser,
                    peers = peers,
                    connectedPeerIds = connectedPeerIds,
                    onAddFriend = onAddFriend,
                    onOpenPrivateChat = onOpenPrivateChat,
                    onUpdateStatus = onUpdateStatus,
                    feedContent = if (feedViewModel != null && peerViewModel != null) {
                        {
                            val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
                            DisposableEffect(lifecycleOwner, feedViewModel) {
                                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                    when (event) {
                                        androidx.lifecycle.Lifecycle.Event.ON_START -> feedViewModel.startPublic()
                                        androidx.lifecycle.Lifecycle.Event.ON_STOP -> feedViewModel.stopPublic()
                                        else -> Unit
                                    }
                                }
                                lifecycleOwner.lifecycle.addObserver(observer)
                                if (lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                                    feedViewModel.startPublic()
                                }
                                onDispose {
                                    lifecycleOwner.lifecycle.removeObserver(observer)
                                    feedViewModel.stopPublic()
                                }
                            }
                            com.sixcy.randooom.feed.FeedContent(
                                filter = com.sixcy.randooom.feed.FeedFilter.PUBLIC,
                                state = publicFeedState,
                                myPubkey = peerViewModel.feedOwnPubkey(),
                                onRefresh = { feedViewModel.refreshPublic() },
                                onLoadMore = { feedViewModel.loadMore(com.sixcy.randooom.feed.FeedFilter.PUBLIC) },
                                onOpenComposer = { feedViewModel.openComposer(com.sixcy.randooom.feed.FeedFilter.PUBLIC) },
                                onCloseComposer = { feedViewModel.closeComposer(com.sixcy.randooom.feed.FeedFilter.PUBLIC) },
                                onComposerTextChange = { feedViewModel.setComposerText(com.sixcy.randooom.feed.FeedFilter.PUBLIC, it) },
                                onComposerImageChange = { feedViewModel.setComposerImage(com.sixcy.randooom.feed.FeedFilter.PUBLIC, it) },
                                onSendPost = { feedViewModel.sendPost(com.sixcy.randooom.feed.FeedFilter.PUBLIC) },
                                onOpenDetail = { feedViewModel.openDetail(com.sixcy.randooom.feed.FeedFilter.PUBLIC, it) },
                                onCloseDetail = { feedViewModel.closeDetail(com.sixcy.randooom.feed.FeedFilter.PUBLIC) },
                                onReplyTextChange = { feedViewModel.setReplyText(com.sixcy.randooom.feed.FeedFilter.PUBLIC, it) },
                                onSendReply = { feedViewModel.sendReply(com.sixcy.randooom.feed.FeedFilter.PUBLIC, it) },
                                onToggleLike = { feedViewModel.toggleLike(com.sixcy.randooom.feed.FeedFilter.PUBLIC, it) },
                                onDeletePost = { feedViewModel.deletePost(com.sixcy.randooom.feed.FeedFilter.PUBLIC, it) },
                                onDeleteReply = { feedViewModel.deleteReply(com.sixcy.randooom.feed.FeedFilter.PUBLIC, it) },
                                onReportAndBlock = { id, pk, reason -> feedViewModel.reportAndBlock(com.sixcy.randooom.feed.FeedFilter.PUBLIC, id, pk, reason) },
                                onClearMessage = { feedViewModel.clearMessage(com.sixcy.randooom.feed.FeedFilter.PUBLIC) },
                                onOpenProfile = onOpenProfile,
                                resolveName = { pk -> resolveNameOverride?.invoke(pk) ?: pk.take(10) },
                                resolveUsername = { pk -> resolveUsernameOverride?.invoke(pk).orEmpty() },
                                resolvePhoto = { pk -> resolvePhotoOverride?.invoke(pk) },
                                emptyTitle = "Belum ada postingan",
                                emptyBody = "Jadilah yang pertama berbagi cerita. Tarik ke bawah nanti untuk memuat ulang, atau cek koneksi jika feed masih kosong."
                            )
                        }
                    } else null
                )
                1 -> FriendsScreen(
                    friends = friends,
                    allPeers = peers,
                    connectedPeerIds = connectedPeerIds,
                    privateMessages = privateMessages,
                    archivedChatIds = archivedPrivateChatIds,
                    chatMetadata = chatMetadata,
                    onOpenPrivateChat = onOpenPrivateChat,
                    onBrowseMembers = { selectedTab = 0 },
                    onPinChat = onPinChat,
                    onArchiveChat = onArchiveChat,
                    onClearChat = onClearChat,
                    onDeleteFriend = onDeleteFriend,
                    callHistory = callHistory,
                    onLoadCallHistory = onLoadCallHistory,
                    onClearCallHistory = onClearCallHistory,
                    feedContent = if (feedViewModel != null && peerViewModel != null) {
                        {
                            val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
                            val friendsKey = friends.map { it.id }.sorted().joinToString(",")
                            DisposableEffect(lifecycleOwner, feedViewModel, friendsKey) {
                                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                    when (event) {
                                        androidx.lifecycle.Lifecycle.Event.ON_START -> feedViewModel.startFriends()
                                        androidx.lifecycle.Lifecycle.Event.ON_STOP -> feedViewModel.stopFriends()
                                        else -> Unit
                                    }
                                }
                                lifecycleOwner.lifecycle.addObserver(observer)
                                if (lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                                    feedViewModel.startFriends()
                                }
                                onDispose {
                                    lifecycleOwner.lifecycle.removeObserver(observer)
                                    feedViewModel.stopFriends()
                                }
                            }
                            com.sixcy.randooom.feed.FeedContent(
                                filter = com.sixcy.randooom.feed.FeedFilter.FRIENDS,
                                state = friendsFeedState,
                                myPubkey = peerViewModel.feedOwnPubkey(),
                                onRefresh = { feedViewModel.refreshFriends() },
                                onLoadMore = { feedViewModel.loadMore(com.sixcy.randooom.feed.FeedFilter.FRIENDS) },
                                onOpenComposer = { feedViewModel.openComposer(com.sixcy.randooom.feed.FeedFilter.FRIENDS) },
                                onCloseComposer = { feedViewModel.closeComposer(com.sixcy.randooom.feed.FeedFilter.FRIENDS) },
                                onComposerTextChange = { feedViewModel.setComposerText(com.sixcy.randooom.feed.FeedFilter.FRIENDS, it) },
                                onComposerImageChange = { feedViewModel.setComposerImage(com.sixcy.randooom.feed.FeedFilter.FRIENDS, it) },
                                onSendPost = { feedViewModel.sendPost(com.sixcy.randooom.feed.FeedFilter.FRIENDS) },
                                onOpenDetail = { feedViewModel.openDetail(com.sixcy.randooom.feed.FeedFilter.FRIENDS, it) },
                                onCloseDetail = { feedViewModel.closeDetail(com.sixcy.randooom.feed.FeedFilter.FRIENDS) },
                                onReplyTextChange = { feedViewModel.setReplyText(com.sixcy.randooom.feed.FeedFilter.FRIENDS, it) },
                                onSendReply = { feedViewModel.sendReply(com.sixcy.randooom.feed.FeedFilter.FRIENDS, it) },
                                onToggleLike = { feedViewModel.toggleLike(com.sixcy.randooom.feed.FeedFilter.FRIENDS, it) },
                                onDeletePost = { feedViewModel.deletePost(com.sixcy.randooom.feed.FeedFilter.FRIENDS, it) },
                                onDeleteReply = { feedViewModel.deleteReply(com.sixcy.randooom.feed.FeedFilter.FRIENDS, it) },
                                onReportAndBlock = { id, pk, reason -> feedViewModel.reportAndBlock(com.sixcy.randooom.feed.FeedFilter.FRIENDS, id, pk, reason) },
                                onClearMessage = { feedViewModel.clearMessage(com.sixcy.randooom.feed.FeedFilter.FRIENDS) },
                                onOpenProfile = onOpenProfile,
                                resolveName = { pk -> resolveNameOverride?.invoke(pk) ?: pk.take(10) },
                                resolveUsername = { pk -> resolveUsernameOverride?.invoke(pk).orEmpty() },
                                resolvePhoto = { pk -> resolvePhotoOverride?.invoke(pk) },
                                emptyTitle = if (friends.isEmpty()) "Belum ada teman" else "Belum ada postingan teman",
                                emptyBody = if (friends.isEmpty()) "Tambahkan teman dari tab Users untuk melihat postingan mereka di sini. Postingan milik Anda sendiri tetap bisa muncul." else "Tarik untuk memuat ulang. Postingan teman dan postingan Anda akan tampil di sini."
                            )
                        }
                    } else null
                )
                2 -> GroupChatScreen(
                    currentUser = currentUser,
                    messages = groupMessages,
                    isP2pReady = isP2pReady,
                    connectedPeerCount = connectedPeerIds.size,
                    onlineUserCount = peers
                        .asSequence()
                        .filter { it.isOnline }
                        .map { it.id.trim().lowercase() }
                        .filter { it.isNotEmpty() && it != currentUser?.id?.trim()?.lowercase().orEmpty() }
                        .distinct()
                        .count() + if (isOnlineConnected) 1 else 0,
                    senderPhotos = peers.associateBy({ it.id }, { it.photoBase64 }).let { base ->
                        val me = currentUser
                        if (me != null && !me.photoBase64.isNullOrBlank()) base + (me.id.trim().lowercase() to me.photoBase64) else base
                    },
                    resolveName = { pk ->
                        resolveNameOverride?.invoke(pk) ?: run {
                            if (pk.trim().equals(currentUser?.id?.trim(), true)) {
                                currentUser?.fullName?.ifBlank { currentUser?.username.orEmpty() }.orEmpty().ifBlank { pk.take(10) }
                            } else {
                                peers.firstOrNull { it.id.equals(pk, true) }?.let { u -> u.fullName.ifBlank { u.username } }
                                    ?: pk.take(10)
                            }
                        }
                    },
                    resolveUsername = { pk ->
                        resolveUsernameOverride?.invoke(pk) ?: run {
                            if (pk.trim().equals(currentUser?.id?.trim(), true)) currentUser?.username.orEmpty()
                            else peers.firstOrNull { it.id.equals(pk, true) }?.username.orEmpty()
                        }
                    },
                    mentionCandidates = mentionCandidates.ifEmpty { peers.map { peerToMentionCandidate(it) } },
                    onOpenProfile = onOpenProfile,
                    onSendMessage = onSendGroupMessage,
                    onSendPing = onSendGroupPing,
                    onSendAttachment = onSendGroupAttachment,
                    onSendReaction = onSendGroupReaction,
                    isOnlineConnected = isOnlineConnected,
                    onRetryMedia = onRetryGlobalMedia,
                    onClearChat = onClearGlobalChat,
                    onAskAi = onAskAiGlobal
                )
                3 -> ChatGroupsScreen(
                    groups = chatGroups,
                    friends = peers.filter { it.isFriend },
                    connectedPeerIds = connectedPeerIds,
                    messagesByGroup = groupChatMessages,
                    currentUserId = currentUser?.id ?: "",
                    onCreateGroup = onCreateGroup,
                    onInviteToGroup = onInviteToGroup,
                    onOpenRandomChat = onOpenRandomChat,
                    onOpenGroup = onOpenGroup
                )
                4 -> ProfileScreen(
                    currentUser = currentUser,
                    friendCount = friends.size,
                    groupCount = chatGroups.size,
                    isOnlineConnected = isOnlineConnected,
                    isP2pReady = isP2pReady,
                    connectedPeerIds = connectedPeerIds,
                    onOpenSettings = onOpenSettings,
                    onLogout = onLogout,
                    myFeedState = mineFeedState,
                    myPubkey = currentUser?.id.orEmpty(),
                    onRefreshMyFeed = { feedViewModel?.refreshMine() },
                    onLoadMoreMyFeed = { feedViewModel?.loadMore(com.sixcy.randooom.feed.FeedFilter.MINE) },
                    onOpenMyComposer = { feedViewModel?.openComposer(com.sixcy.randooom.feed.FeedFilter.MINE) },
                    onCloseMyComposer = { feedViewModel?.closeComposer(com.sixcy.randooom.feed.FeedFilter.MINE) },
                    onMyComposerTextChange = { feedViewModel?.setComposerText(com.sixcy.randooom.feed.FeedFilter.MINE, it) },
                    onMyComposerImageChange = { feedViewModel?.setComposerImage(com.sixcy.randooom.feed.FeedFilter.MINE, it) },
                    onSendMyPost = { feedViewModel?.sendPost(com.sixcy.randooom.feed.FeedFilter.MINE) },
                    onOpenMyDetail = { feedViewModel?.openDetail(com.sixcy.randooom.feed.FeedFilter.MINE, it) },
                    onCloseMyDetail = { feedViewModel?.closeDetail(com.sixcy.randooom.feed.FeedFilter.MINE) },
                    onMyReplyTextChange = { feedViewModel?.setReplyText(com.sixcy.randooom.feed.FeedFilter.MINE, it) },
                    onSendMyReply = { feedViewModel?.sendReply(com.sixcy.randooom.feed.FeedFilter.MINE, it) },
                    onToggleMyLike = { feedViewModel?.toggleLike(com.sixcy.randooom.feed.FeedFilter.MINE, it) },
                    onDeleteMyPost = { feedViewModel?.deletePost(com.sixcy.randooom.feed.FeedFilter.MINE, it) },
                    onDeleteMyReply = { feedViewModel?.deleteReply(com.sixcy.randooom.feed.FeedFilter.MINE, it) },
                    onReportAndBlock = { id, pk, reason -> feedViewModel?.reportAndBlock(com.sixcy.randooom.feed.FeedFilter.MINE, id, pk, reason) },
                    onClearMyFeedMessage = { feedViewModel?.clearMessage(com.sixcy.randooom.feed.FeedFilter.MINE) },
                    resolveName = { pk -> peerViewModel?.resolveProfileName(pk) ?: pk.take(8) },
                    resolveUsername = { pk -> peerViewModel?.resolveProfileUsername(pk).orEmpty() },
                    resolvePhoto = { pk -> peerViewModel?.resolveProfilePhoto(pk) }
                )
            }
        }
    }
}

