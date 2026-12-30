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
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Videocam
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
    onDeleteFriend: (String, Boolean, (Boolean, String?) -> Unit) -> Unit = { _, _, _ -> },
    callHistory: List<com.sixcy.randooom.peer.CallHistoryEntry> = emptyList(),
    onLoadCallHistory: () -> Unit = {},
    onClearCallHistory: () -> Unit = {},
    feedContent: (@Composable () -> Unit)? = null,
) {
    var selectedTab by remember { mutableStateOf(0) } // 0 = Chat, 1 = Daftar Teman
    var showArchived by remember { mutableStateOf(false) }
    var mainSubTab by remember { mutableStateOf(0) } // 0 = Daftar Teman (existing), 1 = Feed Teman
    var searchQuery by remember { mutableStateOf("") }
    var onlineOnly by remember { mutableStateOf(false) }
    var favoritesOnly by remember { mutableStateOf(false) }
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

    LaunchedEffect(selectedTab) {
        if (selectedTab == 2) onLoadCallHistory()
    }

    val visibleFriends = friends.filter { friend ->
        val query = searchQuery.trim().lowercase()
        val matchesQuery = query.isBlank() || listOf(friend.fullName, friend.username, friend.id)
            .any { it.contains(query, ignoreCase = true) }
        val isOnline = friend.resolveOnlineState(isRelayConnected = true) != OnlineStatusState.OFFLINE || connectedPeerIds.contains(friend.id)
        val isFavorite = chatMetadata[friend.id.lowercase()]?.isPinned == true || chatMetadata[friend.id]?.isPinned == true
        matchesQuery && (!onlineOnly || isOnline) && (!favoritesOnly || isFavorite)
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Teman & Chat", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = AuroraColors.Ink)
                Text("Semua percakapanmu, lebih rapi.", fontSize = 12.sp, color = AuroraColors.Muted)
            }
            AuroraPill(text = "${friends.size} teman", color = AuroraColors.Cyan)
        }
        Spacer(modifier = Modifier.height(14.dp))
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = AuroraShapes.Button,
            placeholder = { Text("Cari nama atau username...", color = AuroraColors.Faint) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Cari teman") },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { favoritesOnly = !favoritesOnly }) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = if (favoritesOnly) "Tampilkan semua teman" else "Hanya favorit",
                            tint = if (favoritesOnly) AuroraColors.Coral else AuroraColors.Muted
                        )
                    }
                    IconButton(onClick = { onlineOnly = !onlineOnly }) {
                        Icon(
                            Icons.Default.FilterList,
                            contentDescription = if (onlineOnly) "Tampilkan semua teman" else "Hanya yang online",
                            tint = if (onlineOnly) AuroraColors.Cyan else AuroraColors.Muted
                        )
                    }
                }
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AuroraColors.Violet,
                unfocusedBorderColor = AuroraColors.Line
            )
        )
        Spacer(modifier = Modifier.height(10.dp))

        if (feedContent != null) {
            TabRow(selectedTabIndex = mainSubTab, containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.primary) {
                Tab(selected = mainSubTab == 0, onClick = { mainSubTab = 0 }, text = { Text("Daftar Teman", fontWeight = FontWeight.SemiBold) })
                Tab(selected = mainSubTab == 1, onClick = { mainSubTab = 1 }, text = { Text("Feed Teman", fontWeight = FontWeight.SemiBold) })
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (mainSubTab == 1 && feedContent != null) {
            feedContent()
            return@Column
        }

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
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("Panggilan", fontWeight = FontWeight.Bold) }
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
                        val lastMessage = msgs.lastOrNull()
                        val last = when {
                            lastMessage == null -> "Belum ada pesan"
                            lastMessage.type in setOf("image", "video", "audio", "file") -> "Media"
                            lastMessage.content.startsWith("/data/") ||
                                lastMessage.content.startsWith("content://") ||
                                lastMessage.content.startsWith("data:") -> "Media"
                            else -> lastMessage.content
                        }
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

            val activeFriends = visibleFriends.filter { friend ->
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
                        val lastMessage = msgs.lastOrNull()
                        val last = when {
                            lastMessage == null -> "Belum ada pesan"
                            lastMessage.type in setOf("image", "video", "audio", "file") -> "Media"
                            lastMessage.content.startsWith("/data/") ||
                                lastMessage.content.startsWith("content://") ||
                                lastMessage.content.startsWith("data:") -> "Media"
                            else -> lastMessage.content
                        }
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
        } else if (selectedTab == 1) {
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
                    items(visibleFriends, key = { it.id }) { friend ->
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
        } else {
            CallHistoryTab(
                callHistory = callHistory,
                onClearCallHistory = onClearCallHistory
            )
        }
    }
}

@Composable
private fun CallHistoryTab(
    callHistory: List<com.sixcy.randooom.peer.CallHistoryEntry>,
    onClearCallHistory: () -> Unit
) {
    val context = LocalContext.current
    var showClearDialog by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("all") } // all | incoming | outgoing | missed

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Hapus riwayat panggilan", fontWeight = FontWeight.Bold) },
            text = { Text("Semua riwayat panggilan akan dihapus dari perangkat ini.") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearCallHistory()
                        showClearDialog = false
                        Toast.makeText(context, "Riwayat panggilan dihapus.", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Red)
                ) { Text("Hapus") }
            },
            dismissButton = { TextButton(onClick = { showClearDialog = false }) { Text("Batal") } }
        )
    }

    val filtered = when (filter) {
        "incoming" -> callHistory.filter { it.direction == "incoming" }
        "outgoing" -> callHistory.filter { it.direction == "outgoing" }
        "missed" -> callHistory.filter { it.status == "missed" || it.status == "rejected" }
        else -> callHistory
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = filter == "all",
                onClick = { filter = "all" },
                label = { Text("Semua") }
            )
            FilterChip(
                selected = filter == "incoming",
                onClick = { filter = "incoming" },
                label = { Text("Masuk") }
            )
            FilterChip(
                selected = filter == "outgoing",
                onClick = { filter = "outgoing" },
                label = { Text("Keluar") }
            )
            FilterChip(
                selected = filter == "missed",
                onClick = { filter = "missed" },
                label = { Text("Tak terjawab") }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (callHistory.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { showClearDialog = true }) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = AuroraColors.Red)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Hapus riwayat", color = AuroraColors.Red)
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = when (filter) {
                        "incoming" -> "Belum ada panggilan masuk."
                        "outgoing" -> "Belum ada panggilan keluar."
                        "missed" -> "Belum ada panggilan tak terjawab."
                        else -> "Belum ada riwayat panggilan."
                    },
                    color = MaterialTheme.colorScheme.outline,
                    fontSize = 14.sp
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 96.dp)
            ) {
                items(filtered, key = { "${it.callId}_${it.timestamp}_${it.direction}_${it.status}" }) { entry ->
                    val isMissed = entry.status == "missed" || entry.status == "rejected"
                    val icon = when {
                        isMissed -> Icons.AutoMirrored.Filled.CallMissed
                        entry.direction == "outgoing" -> Icons.AutoMirrored.Filled.CallMade
                        else -> Icons.AutoMirrored.Filled.CallReceived
                    }
                    val tint = when {
                        entry.status == "missed" -> AuroraColors.Red
                        entry.status == "rejected" -> AuroraColors.Red
                        entry.status == "failed" -> AuroraColors.Red
                        entry.direction == "outgoing" -> MaterialTheme.colorScheme.primary
                        else -> Color(0xFF2E7D32)
                    }
                    val statusLabel = when (entry.status) {
                        "completed" -> if (entry.direction == "incoming") "Masuk" else "Keluar"
                        "missed" -> "Tak terjawab"
                        "rejected" -> "Ditolak"
                        "cancelled" -> "Dibatalkan"
                        "failed" -> "Gagal"
                        else -> entry.status
                    }
                    val timeLabel = remember(entry.timestamp) {
                        val sdf = java.text.SimpleDateFormat("dd MMM, HH:mm", java.util.Locale.forLanguageTag("id-ID"))
                        sdf.format(java.util.Date(entry.timestamp))
                    }
                    val durationLabel = if (entry.durationSec > 0) {
                        val m = entry.durationSec / 60
                        val s = entry.durationSec % 60
                        if (m > 0) " • ${m}m ${s}d" else " • ${s}d"
                    } else ""

                    AuroraCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(tint.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(icon, contentDescription = null, tint = tint)
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.peerName.ifBlank { entry.peerId.take(10) },
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = if (isMissed) AuroraColors.Red else MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (entry.isVideo) Icons.Default.Videocam else Icons.Default.Call,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "$statusLabel$durationLabel",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = timeLabel,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}


