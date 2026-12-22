package com.sixcy.randooom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.peer.PeerMessage
import com.sixcy.randooom.peer.PeerUser

@Composable
fun FriendsScreen(
    friends: List<PeerUser>,
    friendRequests: List<String>,
    allPeers: List<PeerUser>,
    connectedPeerIds: Set<String>,
    privateMessages: Map<String, List<PeerMessage>> = emptyMap(),
    archivedChatIds: Set<String> = emptySet(),
    onAcceptRequest: (String) -> Unit,
    onRejectRequest: (String) -> Unit,
    onOpenPrivateChat: (PeerUser) -> Unit,
    onBrowseMembers: () -> Unit,
    onArchiveChat: (String) -> Unit = {},
    onUnarchiveChat: (String) -> Unit = {},
    onDeleteChat: (String) -> Unit = {}
) {
    var tab by remember { mutableIntStateOf(0) } // 0=Chat,1=Permintaan
    var showArchived by remember { mutableStateOf(false) }
    val hasRequests = friendRequests.isNotEmpty()
    val tabs = listOf("Chat", "Permintaan" + if (hasRequests) " (${friendRequests.size})" else "")

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Teman", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(10.dp))
        if (tabs.size > 1) {
            TabRow(selectedTabIndex = tab.coerceIn(0, tabs.lastIndex), containerColor = Color.Transparent) {
                tabs.forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title, maxLines = 1) })
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        if (tab == 1) {
            FriendRequestsPane(friendRequests = friendRequests, allPeers = allPeers, onAcceptRequest = onAcceptRequest, onRejectRequest = onRejectRequest)
        } else {
            val visibleFriends = friends.filter { friend ->
                val id = friend.id.lowercase()
                val hasChat = !privateMessages[id].isNullOrEmpty() || !privateMessages[friend.id].isNullOrEmpty()
                val archived = archivedChatIds.contains(id)
                if (showArchived) archived else (!archived && (hasChat || true))
            }
            val archivedCount = friends.count { archivedChatIds.contains(it.id.lowercase()) }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (showArchived) "Chat Diarsipkan" else "Chat Pribadi", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { showArchived = !showArchived }) {
                    Text(if (showArchived) "Kembali" else "Arsip ($archivedCount)")
                }
            }

            if (visibleFriends.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (showArchived) "Belum ada chat yang diarsipkan." else "Belum ada chat pribadi.", color = MaterialTheme.colorScheme.outline, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        if (!showArchived) Button(onClick = onBrowseMembers) { Text("Lihat Randooom Users") }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    items(visibleFriends, key = { it.id }) { friend ->
                        val isP2pConnected = connectedPeerIds.contains(friend.id)
                        val msgs = privateMessages[friend.id] ?: privateMessages[friend.id.lowercase()] ?: emptyList()
                        val unreadCount = msgs.count { it.senderId.equals(friend.id, true) && it.msgStatus != "read" }
                        val last = msgs.lastOrNull()?.content ?: "Belum ada pesan"
                        val archived = archivedChatIds.contains(friend.id.lowercase())
                        var menuOpen by remember(friend.id) { mutableStateOf(false) }

                        AuroraCard(modifier = Modifier.fillMaxWidth().clickable { onOpenPrivateChat(friend) }) {
                            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box {
                                    UserAvatar(name = friend.fullName, photoBase64 = friend.photoBase64, size = 46.dp)
                                    if (unreadCount > 0) {
                                        Surface(shape = CircleShape, color = AuroraColors.Coral, modifier = Modifier.align(Alignment.TopEnd)) {
                                            Text(if (unreadCount > 9) "9+" else unreadCount.toString(), color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(friend.fullName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f, fill = false))
                                        if (unreadCount > 0) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(shape = RoundedCornerShape(10.dp), color = AuroraColors.Coral) {
                                                Text("$unreadCount baru", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                            }
                                        }
                                    }
                                    Text("@${friend.username}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                    Text(last, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                                        val isOnlineNostr = friend.isOnline || isP2pConnected
                                        val dotColor = when {
                                            isP2pConnected -> Color(0xFF4CAF50)
                                            isOnlineNostr -> Color(0xFF2196F3)
                                            else -> Color.Gray
                                        }
                                        val statusText = if (isOnlineNostr) "Online" else "Offline"
                                        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            statusText,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Box {
                                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Menu") }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text(if (archived) "Batal arsip" else "Arsipkan") },
                                            leadingIcon = { Icon(if (archived) Icons.Default.Unarchive else Icons.Default.Archive, contentDescription = null) },
                                            onClick = { menuOpen = false; if (archived) onUnarchiveChat(friend.id) else onArchiveChat(friend.id) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Hapus chat") },
                                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = AuroraColors.Red) },
                                            onClick = { menuOpen = false; onDeleteChat(friend.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendRequestsPane(
    friendRequests: List<String>,
    allPeers: List<PeerUser>,
    onAcceptRequest: (String) -> Unit,
    onRejectRequest: (String) -> Unit
) {
    if (friendRequests.isEmpty()) {
        Box(modifier = Modifier.fillMaxWidth().fillMaxHeight(), contentAlignment = Alignment.Center) {
            Text("Tidak ada permintaan pertemanan.", color = MaterialTheme.colorScheme.outline, fontSize = 14.sp)
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(friendRequests, key = { it }) { reqId ->
            val requester = allPeers.find { it.id == reqId } ?: PeerUser(id = reqId, username = reqId, fullName = reqId, isOnline = true)
            AuroraCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    UserAvatar(name = requester.fullName, photoBase64 = requester.photoBase64, size = 40.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(requester.fullName, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("@${requester.username}", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Button(onClick = { onAcceptRequest(reqId) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF43A047)), shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Text("Terima", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Button(onClick = { onRejectRequest(reqId) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935)), shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Text("Tolak", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
