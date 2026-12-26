package com.sixcy.randooom.ui

import android.widget.Toast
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
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.peer.PeerMessage
import com.sixcy.randooom.peer.PeerUser
import com.sixcy.randooom.peer.OnlineStatusState
import com.sixcy.randooom.peer.ChatThreadMetadata

@Composable
fun FriendsScreen(
    friends: List<PeerUser>,
    allPeers: List<PeerUser>,
    connectedPeerIds: Set<String>,
    privateMessages: Map<String, List<PeerMessage>> = emptyMap(),
    archivedChatIds: Set<String> = emptySet(),
    chatMetadata: Map<String, ChatThreadMetadata> = emptyMap(),
    onOpenPrivateChat: (PeerUser) -> Unit,
    onBrowseMembers: () -> Unit,
    onPinChat: (String, Boolean) -> Unit = { _, _ -> },
    onArchiveChat: (String, Boolean) -> Unit = { _, _ -> },
    onClearChat: (String) -> Unit = {},
    onDeleteFriend: (String, Boolean, (Boolean, String?) -> Unit) -> Unit = { _, _, _ -> }
) {
    var selectedTab by remember { mutableStateOf(0) } // 0 = Chat, 1 = Daftar Teman
    var showArchived by remember { mutableStateOf(false) }
    val context = LocalContext.current

    var friendToDelete by remember { mutableStateOf<PeerUser?>(null) }
    var alsoClearChatOnDelete by remember { mutableStateOf(true) }
    var chatToClear by remember { mutableStateOf<PeerUser?>(null) }

    // Hapus Teman Dialog
    if (friendToDelete != null) {
        val target = friendToDelete!!
        AlertDialog(
            onDismissRequest = { friendToDelete = null },
            title = { Text("Hapus Teman", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text("Hapus ${target.fullName.ifBlank { "teman ini" }} dari daftar teman?")
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { alsoClearChatOnDelete = !alsoClearChatOnDelete }
                    ) {
                        Checkbox(
                            checked = alsoClearChatOnDelete,
                            onCheckedChange = { alsoClearChatOnDelete = it }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Sekalian hapus riwayat chat dengan teman ini", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val f = friendToDelete
                        friendToDelete = null
                        if (f != null) {
                            onDeleteFriend(f.id, alsoClearChatOnDelete) { success, msg ->
                                Toast.makeText(context, msg ?: if (success) "Teman dihapus." else "Gagal menghapus teman.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Red)
                ) { Text("Hapus") }
            },
            dismissButton = {
                TextButton(onClick = { friendToDelete = null }) { Text("Batal") }
            }
        )
    }

    // Hapus Chat Dialog
    if (chatToClear != null) {
        val target = chatToClear!!
        AlertDialog(
            onDismissRequest = { chatToClear = null },
            title = { Text("Hapus Riwayat Chat", fontWeight = FontWeight.Bold) },
            text = { Text("Hapus semua pesan chat dengan ${target.fullName.ifBlank { "teman ini" }}? Teman tidak akan dihapus dari daftar teman.") },
            confirmButton = {
                Button(
                    onClick = {
                        val f = chatToClear
                        chatToClear = null
                        if (f != null) {
                            onClearChat(f.id)
                            Toast.makeText(context, "Riwayat chat dibersihkan.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Red)
                ) { Text("Hapus Chat") }
            },
            dismissButton = {
                TextButton(onClick = { chatToClear = null }) { Text("Batal") }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Teman & Chat", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
        Spacer(modifier = Modifier.height(10.dp))

        if (!showArchived) {
            TabRow(selectedTabIndex = selectedTab, containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.primary) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Chat", fontWeight = FontWeight.Bold) }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Daftar Teman", fontWeight = FontWeight.Bold) }
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (showArchived) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showArchived = false }) {
                    Text("â† Kembali ke Chat Utama")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text("Chat Diarsipkan", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Spacer(modifier = Modifier.height(8.dp))

            val archivedFriends = friends.filter { friend ->
                val meta = chatMetadata[friend.id.lowercase()] ?: chatMetadata[friend.id]
                meta?.isArchived == true || archivedChatIds.contains(friend.id.lowercase())
            }

            if (archivedFriends.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text("Belum ada chat yang diarsipkan.", color = MaterialTheme.colorScheme.outline, fontSize = 14.sp)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(archivedFriends, key = { it.id }) { friend ->
                        val isP2pConnected = connectedPeerIds.contains(friend.id)
                        val msgs = privateMessages[friend.id] ?: privateMessages[friend.id.lowercase()] ?: emptyList()
                        val last = msgs.lastOrNull()?.content ?: "Belum ada pesan"
                        var menuOpen by remember(friend.id) { mutableStateOf(false) }

                        AuroraCard(modifier = Modifier.fillMaxWidth().clickable { onOpenPrivateChat(friend) }) {
                            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                val statusState = friend.resolveOnlineState(isRelayConnected = true)
                                val finalStatus = if (isP2pConnected && statusState == OnlineStatusState.OFFLINE) OnlineStatusState.ONLINE_FOREGROUND else statusState

                                val displayName = friend.fullName.ifBlank { friend.username.ifBlank { friend.id.take(10) } }
                                val username = friend.username.trim().removePrefix("@")
                                UserAvatar(name = displayName, photoBase64 = friend.photoBase64, size = 46.dp, onlineStatus = finalStatus)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(displayName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                    if (username.isNotBlank()) {
                                        Text("@$username", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(last, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                                Box {
                                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Menu") }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text("Keluarkan dari Arsip") },
                                            leadingIcon = { Icon(Icons.Default.Unarchive, contentDescription = null) },
                                            onClick = { menuOpen = false; onArchiveChat(friend.id, false); Toast.makeText(context, "Dikeluarkan dari arsip", Toast.LENGTH_SHORT).show() }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Hapus Chat") },
                                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = AuroraColors.Red) },
                                            onClick = { menuOpen = false; chatToClear = friend }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (selectedTab == 0) {
            val archivedCount = friends.count {
                val meta = chatMetadata[it.id.lowercase()] ?: chatMetadata[it.id]
                meta?.isArchived == true || archivedChatIds.contains(it.id.lowercase())
            }

            if (archivedCount > 0) {
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { showArchived = true },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Archive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("Chat Diarsipkan", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), fontSize = 14.sp)
                        Badge { Text(archivedCount.toString()) }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            val activeFriends = friends.filter { friend ->
                val meta = chatMetadata[friend.id.lowercase()] ?: chatMetadata[friend.id]
                val isArchived = meta?.isArchived == true || archivedChatIds.contains(friend.id.lowercase())
                val msgs = privateMessages[friend.id] ?: privateMessages[friend.id.lowercase()] ?: emptyList()
                !isArchived && (msgs.isNotEmpty() || friend.isFriend)
            }

            val sortedChats = activeFriends.sortedWith(
                compareByDescending<PeerUser> { friend ->
                    val meta = chatMetadata[friend.id.lowercase()] ?: chatMetadata[friend.id]
                    if (meta?.isPinned == true) 1 else 0
                }.thenByDescending { friend ->
                    val meta = chatMetadata[friend.id.lowercase()] ?: chatMetadata[friend.id]
                    meta?.pinnedAt ?: 0L
                }.thenByDescending { friend ->
                    val msgs = privateMessages[friend.id] ?: privateMessages[friend.id.lowercase()] ?: emptyList()
                    msgs.lastOrNull()?.timestamp ?: 0L
                }
            )

            if (sortedChats.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Belum ada percakapan aktif.", color = MaterialTheme.colorScheme.outline, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = { selectedTab = 1 }) { Text("Mulai Chat dari Daftar Teman") }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(sortedChats, key = { it.id }) { friend ->
                        val isP2pConnected = connectedPeerIds.contains(friend.id)
                        val msgs = privateMessages[friend.id] ?: privateMessages[friend.id.lowercase()] ?: emptyList()
                        val unreadCount = msgs.count { it.senderId.equals(friend.id, true) && it.msgStatus != "read" }
                        val last = msgs.lastOrNull()?.content ?: "Belum ada pesan"
                        val meta = chatMetadata[friend.id.lowercase()] ?: chatMetadata[friend.id]
                        val isPinned = meta?.isPinned == true
                        var menuOpen by remember(friend.id) { mutableStateOf(false) }

                        AuroraCard(modifier = Modifier.fillMaxWidth().clickable { onOpenPrivateChat(friend) }) {
                            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                val statusState = friend.resolveOnlineState(isRelayConnected = true)
                                val finalStatus = if (isP2pConnected && statusState == OnlineStatusState.OFFLINE) OnlineStatusState.ONLINE_FOREGROUND else statusState

                                val displayName = friend.fullName.ifBlank { friend.username.ifBlank { friend.id.take(10) } }
                                val username = friend.username.trim().removePrefix("@")
                                Box {
                                    UserAvatar(name = displayName, photoBase64 = friend.photoBase64, size = 46.dp, onlineStatus = finalStatus)
                                    if (unreadCount > 0) {
                                        Surface(shape = CircleShape, color = AuroraColors.Coral, modifier = Modifier.align(Alignment.TopEnd)) {
                                            Text(if (unreadCount > 9) "9+" else unreadCount.toString(), color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(displayName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f, fill = false))
                                        if (isPinned) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Icon(Icons.Default.Pin, contentDescription = "Pinned", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                        }
                                        if (unreadCount > 0) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(shape = RoundedCornerShape(10.dp), color = AuroraColors.Coral) {
                                                Text("$unreadCount baru", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                            }
                                        }
                                    }
                                    if (username.isNotBlank()) {
                                        Text("@$username", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(last, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    DetailedPresenceStatus(
                                        status = finalStatus,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                Box {
                                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Menu") }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text(if (isPinned) "Lepas Pin" else "Pin Chat") },
                                            onClick = { menuOpen = false; onPinChat(friend.id, !isPinned) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Arsipkan") },
                                            leadingIcon = { Icon(Icons.Default.Archive, contentDescription = null) },
                                            onClick = {
                                                menuOpen = false
                                                onArchiveChat(friend.id, true)
                                                Toast.makeText(context, "Chat diarsipkan", Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Hapus Chat") },
                                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = AuroraColors.Red) },
                                            onClick = { menuOpen = false; chatToClear = friend }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Hapus Teman") },
                                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = AuroraColors.Red) },
                                            onClick = { menuOpen = false; friendToDelete = friend }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            if (friends.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Belum ada teman tersimpan.", color = MaterialTheme.colorScheme.outline, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = onBrowseMembers) { Text("Cari & Tambah Teman") }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(friends, key = { it.id }) { friend ->
                        val isP2pConnected = connectedPeerIds.contains(friend.id)
                        var menuOpen by remember(friend.id) { mutableStateOf(false) }

                        AuroraCard(modifier = Modifier.fillMaxWidth().clickable { onOpenPrivateChat(friend) }) {
                            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                val statusState = friend.resolveOnlineState(isRelayConnected = true)
                                val finalStatus = if (isP2pConnected && statusState == OnlineStatusState.OFFLINE) OnlineStatusState.ONLINE_FOREGROUND else statusState

                                val displayName = friend.fullName.ifBlank { friend.username.ifBlank { friend.id.take(10) } }
                                val username = friend.username.trim().removePrefix("@")
                                UserAvatar(name = displayName, photoBase64 = friend.photoBase64, size = 46.dp, onlineStatus = finalStatus)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(displayName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                    if (username.isNotBlank()) {
                                        val sameUsernameCount = friends.count { it.username.trim().removePrefix("@").equals(username, true) }
                                        val usernameLabel = if (sameUsernameCount > 1) "@$username (#${friend.id.take(6)})" else "@$username"
                                        Text(usernameLabel, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                    }
                                    if (friend.statusMessage.isNotBlank()) {
                                        Text(friend.statusMessage, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                    DetailedPresenceStatus(
                                        status = finalStatus,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                Box {
                                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Menu") }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text("Buka Chat") },
                                            onClick = { menuOpen = false; onOpenPrivateChat(friend) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Hapus Teman") },
                                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = AuroraColors.Red) },
                                            onClick = { menuOpen = false; friendToDelete = friend }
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


