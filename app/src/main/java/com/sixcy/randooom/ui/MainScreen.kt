package com.sixcy.randooom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

@Composable
private fun SideDockTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val activeColor = AuroraColors.Ink
    val inactiveColor = AuroraColors.Muted.copy(alpha = 0.65f)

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
            tint = if (selected) AuroraColors.Cyan else inactiveColor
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
                    .background(AuroraColors.Cyan)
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
                    contentDescription = "Randooom",
                    modifier = Modifier.size(34.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = "Randooom",
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) AuroraColors.Ink else AuroraColors.Muted.copy(alpha = 0.75f)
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
            color = Color(0x3D0B102B),
            border = BorderStroke(
                1.dp,
                Brush.horizontalGradient(
                    colors = listOf(
                        AuroraColors.Violet.copy(alpha = 0.45f),
                        AuroraColors.Cyan.copy(alpha = 0.45f),
                        AuroraColors.Coral.copy(alpha = 0.45f)
                    )
                )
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

        // Center Floating Glowing Button (Tab 2: Randooom)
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
    friendRequests: List<String>,
    onAcceptRequest: (String) -> Unit,
    onRejectRequest: (String) -> Unit,
    isOnlineConnected: Boolean,
    isP2pReady: Boolean,
    connectedPeerIds: Set<String>,
    onlineError: String?,
    onDismissError: () -> Unit,
    onSendGroupMessage: (String, String?, String?, String?) -> Unit,
    onSendGroupPing: () -> Unit,
    onSendGroupAttachment: (String, String) -> Unit,
    onSendGroupReaction: (String, String) -> Unit,
    onCreateGroup: (String, List<String>, (Boolean, String?) -> Unit) -> Unit,
    onInviteToGroup: (String, List<String>, (Boolean, String?) -> Unit) -> Unit,
    onOpenGroup: (String) -> Unit,
    onAddFriend: (String) -> Unit,
    onOpenPrivateChat: (PeerUser) -> Unit,
    onOpenSettings: () -> Unit,
    onUpdateStatus: (String) -> Unit,
    onLogout: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(2) }
    val friends = peers.filter { it.isFriend }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(onlineError) {
        if (!onlineError.isNullOrBlank()) {
            snackbarHostState.showSnackbar(onlineError)
            onDismissError()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(id = R.drawable.app_header),
                                contentDescription = "Randooom - Random Group Chat",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.height(28.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            // Firebase status
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (isOnlineConnected) Color(0xFF4CAF50) else Color(0xFFF44336))
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = if (isOnlineConnected) "Firebase" else "Firebase off",
                                fontSize = 10.sp,
                                maxLines = 1,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            // P2P status
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (isP2pReady) Color(0xFF4CAF50) else Color(0xFFF44336))
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = if (isP2pReady) {
                                    if (connectedPeerIds.isNotEmpty()) "P2P (${connectedPeerIds.size})" else "P2P"
                                } else {
                                    "P2P off"
                                },
                                fontSize = 10.sp,
                                maxLines = 1,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                        }
                        if (currentUser != null) {
                            Text(
                                text = "${currentUser.fullName} (@${currentUser.username})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            )
                        }
                    }
                },
                actions = {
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
                    containerColor = AuroraColors.Glass,
                    titleContentColor = AuroraColors.Ink,
                    actionIconContentColor = AuroraColors.Ink
                )
            )
        },
        bottomBar = {
            AuroraBottomDock(
                selectedTab = selectedTab,
                onTabSelected = { selectedTab = it }
            )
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
                    onUpdateStatus = onUpdateStatus
                )
                1 -> FriendsScreen(
                    friends = friends,
                    friendRequests = friendRequests,
                    allPeers = peers,
                    connectedPeerIds = connectedPeerIds,
                    privateMessages = privateMessages,
                    onAcceptRequest = onAcceptRequest,
                    onRejectRequest = onRejectRequest,
                    onOpenPrivateChat = onOpenPrivateChat,
                    onBrowseMembers = { selectedTab = 0 }
                )
                2 -> GroupChatScreen(
                    currentUser = currentUser,
                    messages = groupMessages,
                    isP2pReady = isP2pReady,
                    connectedPeerCount = connectedPeerIds.size,
                    onlineUserCount = peers.count { it.isOnline } + if (isOnlineConnected) 1 else 0,
                    senderPhotos = peers.associateBy({ it.id }, { it.photoBase64 }),
                    onSendMessage = onSendGroupMessage,
                    onSendPing = onSendGroupPing,
                    onSendAttachment = onSendGroupAttachment,
                    onSendReaction = onSendGroupReaction,
                    isOnlineConnected = isOnlineConnected
                )
                3 -> ChatGroupsScreen(
                    groups = chatGroups,
                    friends = peers.filter { it.isFriend },
                    connectedPeerIds = connectedPeerIds,
                    messagesByGroup = groupChatMessages,
                    currentUserId = currentUser?.id ?: "",
                    onCreateGroup = onCreateGroup,
                    onInviteToGroup = onInviteToGroup,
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
                    onLogout = onLogout
                )
            }
        }
    }
}
