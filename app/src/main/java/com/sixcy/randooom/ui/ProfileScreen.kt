package com.sixcy.randooom.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.feed.FeedContent
import com.sixcy.randooom.feed.FeedFilter
import com.sixcy.randooom.feed.FeedPost
import com.sixcy.randooom.feed.FeedReply
import com.sixcy.randooom.feed.FeedUiState
import com.sixcy.randooom.peer.OnlineStatusState
import com.sixcy.randooom.peer.PeerUser

@Composable
fun ProfileScreen(
    currentUser: PeerUser?,
    friendCount: Int,
    groupCount: Int,
    isOnlineConnected: Boolean,
    isP2pReady: Boolean,
    connectedPeerIds: Set<String>,
    onOpenSettings: () -> Unit,
    onLogout: () -> Unit,
    myFeedState: FeedUiState = FeedUiState(),
    myPubkey: String = "",
    onRefreshMyFeed: () -> Unit = {},
    onLoadMoreMyFeed: () -> Unit = {},
    onOpenMyComposer: () -> Unit = {},
    onCloseMyComposer: () -> Unit = {},
    onMyComposerTextChange: (String) -> Unit = {},
    onMyComposerImageChange: (String?) -> Unit = {},
    onSendMyPost: () -> Unit = {},
    onOpenMyDetail: (String) -> Unit = {},
    onCloseMyDetail: () -> Unit = {},
    onMyReplyTextChange: (String) -> Unit = {},
    onSendMyReply: (FeedPost) -> Unit = {},
    onToggleMyLike: (FeedPost) -> Unit = {},
    onDeleteMyPost: (FeedPost) -> Unit = {},
    onDeleteMyReply: (FeedReply) -> Unit = {},
    onReportAndBlock: (targetEventId: String, targetPubkey: String, reasonCode: String) -> Unit = { _, _, _ -> },
    onClearMyFeedMessage: () -> Unit = {},
    resolveName: (String) -> String = { it.take(8) },
    resolveUsername: (String) -> String = { "" },
    resolvePhoto: (String) -> String? = { null }
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 profil, 1 postingan saya
    val statusState = currentUser?.resolveOnlineState(isRelayConnected = isOnlineConnected)
        ?: (if (isP2pReady) OnlineStatusState.ONLINE_FOREGROUND else OnlineStatusState.OFFLINE)
    val finalStatus = if (isP2pReady && statusState == OnlineStatusState.OFFLINE) {
        OnlineStatusState.ONLINE_FOREGROUND
    } else {
        statusState
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                label = { Text("Profil") }
            )
            FilterChip(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                label = { Text("Postingan Saya") }
            )
        }

        when (selectedTab) {
            0 -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    AuroraCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val displayName = currentUser?.fullName?.takeIf { it.isNotBlank() }
                                ?: currentUser?.username?.takeIf { it.isNotBlank() }
                                ?: "Pengguna Randooom"

                            UserAvatar(
                                name = displayName,
                                photoBase64 = currentUser?.photoBase64,
                                size = 96.dp,
                                fontSize = 34.sp,
                                onlineStatus = finalStatus
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            Text(
                                text = displayName,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = "\"${currentUser?.statusMessage?.ifBlank { "Belum ada status" } ?: "Belum ada status"}\"",
                                fontSize = 13.sp,
                                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            DetailedPresenceStatus(status = finalStatus)
                        }
                    }

                    AuroraCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Ringkasan Akun", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            ProfileInfoRow(label = "Nama", value = currentUser?.fullName?.takeIf { it.isNotBlank() } ?: "-")
                            ProfileInfoRow(label = "Jumlah Teman", value = friendCount.toString())
                            ProfileInfoRow(label = "Jumlah Grup", value = groupCount.toString())
                        }
                    }

                    Button(
                        onClick = onOpenSettings,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(imageVector = Icons.Default.Edit, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Edit Profil & Pengaturan")
                    }

                    OutlinedButton(
                        onClick = onLogout,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Keluar / Logout")
                    }
                }
            }

            1 -> {
                LaunchedEffect(Unit) { onRefreshMyFeed() }
                FeedContent(
                    modifier = Modifier.fillMaxSize(),
                    filter = FeedFilter.MINE,
                    state = myFeedState,
                    myPubkey = myPubkey,
                    onRefresh = onRefreshMyFeed,
                    onLoadMore = onLoadMoreMyFeed,
                    onOpenComposer = onOpenMyComposer,
                    onCloseComposer = onCloseMyComposer,
                    onComposerTextChange = onMyComposerTextChange,
                    onComposerImageChange = onMyComposerImageChange,
                    onSendPost = onSendMyPost,
                    onOpenDetail = onOpenMyDetail,
                    onCloseDetail = onCloseMyDetail,
                    onReplyTextChange = onMyReplyTextChange,
                    onSendReply = onSendMyReply,
                    onToggleLike = onToggleMyLike,
                    onDeletePost = onDeleteMyPost,
                    onDeleteReply = onDeleteMyReply,
                    onReportAndBlock = onReportAndBlock,
                    onClearMessage = onClearMyFeedMessage,
                    resolveName = resolveName,
                    resolveUsername = resolveUsername,
                    resolvePhoto = resolvePhoto,
                    emptyTitle = "Belum ada postingan",
                    emptyBody = "Postingan kamu akan muncul di sini."
                )
            }
        }
    }
}

@Composable
private fun ProfileInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
