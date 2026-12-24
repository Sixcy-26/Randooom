package com.sixcy.randooom.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.peer.ChatGroup
import com.sixcy.randooom.peer.PeerMessage
import com.sixcy.randooom.peer.PeerUser
import com.sixcy.randooom.peer.OnlineStatusState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatGroupsScreen(
    groups: List<ChatGroup>,
    friends: List<PeerUser>,
    connectedPeerIds: Set<String>,
    messagesByGroup: Map<String, List<PeerMessage>>,
    currentUserId: String = "",
    onCreateGroup: (String, List<String>, (Boolean, String?) -> Unit) -> Unit,
    onInviteToGroup: (String, List<String>, (Boolean, String?) -> Unit) -> Unit = { _, _, cb -> cb(false, "Tidak tersedia") },
    onOpenRandomChat: () -> Unit = {},
    onOpenGroup: (String) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var inviteGroupId by remember { mutableStateOf<String?>(null) }

    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showCreateDialog = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Buat Grup") }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            Text(
                text = "Grup Chat P2P",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Buat grup bersama teman. Pesan dikirim langsung P2P tanpa lewat server chat.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            AuroraCard(modifier = Modifier.fillMaxWidth().clickable { onOpenRandomChat() }) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Random Group Chat", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("Matchmaking acak lewat backend (Cloudflare). Ketuk untuk cari grup.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (groups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Belum ada grup. Tekan 'Buat Grup' untuk memulai.",
                        color = MaterialTheme.colorScheme.outline,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(groups, key = { it.id }) { group ->
                        val lastMessage = messagesByGroup[group.id]?.lastOrNull()
                        val connectedMembers = group.memberIds.count { connectedPeerIds.contains(it) }
                        val isAdmin = group.isAdmin(currentUserId)
                        val unreadCount = messagesByGroup[group.id]?.count { it.senderId != currentUserId && it.msgStatus != "read" } ?: 0
                        AuroraCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenGroup(group.id) }
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = group.name,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (unreadCount > 0) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = AuroraColors.Coral
                                        ) {
                                            Text(
                                                text = "$unreadCount baru",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.weight(1f))
                                    if (isAdmin) {
                                        Surface(color = Color(0xFFFFF3E0), shape = RoundedCornerShape(8.dp)) {
                                            Text(
                                                text = "Admin",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFE65100),
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "${group.memberIds.size} anggota",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = "$connectedMembers terhubung P2P",
                                        fontSize = 12.sp,
                                        color = if (connectedMembers > 0) Color(0xFF2E7D32) else MaterialTheme.colorScheme.outline
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = lastMessage?.let { "${it.senderName}: ${it.content}" }
                                        ?: "Belum ada pesan",
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (isAdmin) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                        TextButton(onClick = { inviteGroupId = group.id }) {
                                            Text("Undang Teman")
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

    if (showCreateDialog) {
        CreateGroupDialog(
            friends = friends,
            connectedPeerIds = connectedPeerIds,
            onCreate = onCreateGroup,
            onDismiss = { showCreateDialog = false }
        )
    }

    val inviteGroup = groups.firstOrNull { it.id == inviteGroupId }
    if (inviteGroup != null) {
        InviteToGroupDialog(
            group = inviteGroup,
            friends = friends,
            onInvite = { selectedIds, cb ->
                onInviteToGroup(inviteGroup.id, selectedIds, cb)
            },
            onDismiss = { inviteGroupId = null }
        )
    }
}

@Composable
private fun CreateGroupDialog(
    friends: List<PeerUser>,
    connectedPeerIds: Set<String>,
    onCreate: (String, List<String>, (Boolean, String?) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var groupName by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var error by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        containerColor = AuroraColors.Bg1,
        titleContentColor = AuroraColors.Ink,
        textContentColor = AuroraColors.Ink,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Buat Grup Baru", fontWeight = FontWeight.Bold, color = AuroraColors.Ink) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = groupName,
                    onValueChange = {
                        groupName = it
                        if (error.isNotEmpty()) error = ""
                    },
                    label = { Text("Nama Grup") },
                    placeholder = { Text("contoh: Tim Randooom") },
                    singleLine = true,
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))
                Text("Pilih teman (${selected.size} dipilih)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)

                if (friends.isEmpty()) {
                    Text(
                        text = "Belum ada teman. Tambahkan teman lewat tab Users terlebih dahulu.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                        items(friends, key = { it.id }) { friend ->
                            val isConnected = connectedPeerIds.contains(friend.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isSaving) {
                                        selected = if (friend.id in selected) selected - friend.id else selected + friend.id
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = friend.id in selected,
                                    onCheckedChange = { checked ->
                                        selected = if (checked) selected + friend.id else selected - friend.id
                                    },
                                    enabled = !isSaving
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = friend.fullName, fontSize = 13.sp)
                                    val statusState = friend.resolveOnlineState(isRelayConnected = true)
                                    val finalStatus = if (isConnected && statusState == OnlineStatusState.OFFLINE) {
                                        OnlineStatusState.ONLINE_FOREGROUND
                                    } else {
                                        statusState
                                    }
                                    Text(
                                        text = "Teman • ${finalStatus.label}",
                                        fontSize = 11.sp,
                                        color = finalStatus.color
                                    )                            }
                            }
                        }
                    }
                }

                if (error.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = error, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanName = groupName.trim()
                    when {
                        cleanName.length < 2 -> error = "Nama grup minimal 2 karakter."
                        selected.isEmpty() -> error = "Pilih minimal satu teman."
                        else -> {
                            isSaving = true
                            error = ""
                            onCreate(cleanName, selected.toList()) { success, err ->
                                isSaving = false
                                if (success) {
                                    onDismiss()
                                } else {
                                    error = err ?: "Gagal membuat grup. Silakan coba lagi."
                                }
                            }
                        }
                    }
                },
                enabled = !isSaving
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Buat Grup")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text("Batal")
            }
        }
    )
}

@Composable
private fun InviteToGroupDialog(
    group: ChatGroup,
    friends: List<PeerUser>,
    onInvite: (List<String>, (Boolean, String?) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    val candidates = friends.filter { it.id !in group.memberIds }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var error by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        containerColor = AuroraColors.Bg1,
        titleContentColor = AuroraColors.Ink,
        textContentColor = AuroraColors.Ink,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Undang ke ${group.name}", fontWeight = FontWeight.Bold, color = AuroraColors.Ink) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text("Pilih teman untuk diundang sebagai anggota.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(8.dp))
                if (candidates.isEmpty()) {
                    Text("Semua teman sudah ada di grup ini.", fontSize = 12.sp)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                        items(candidates, key = { it.id }) { friend ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isSaving) {
                                        selected = if (friend.id in selected) selected - friend.id else selected + friend.id
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = friend.id in selected,
                                    onCheckedChange = { checked ->
                                        selected = if (checked) selected + friend.id else selected - friend.id
                                    },
                                    enabled = !isSaving
                                )
                                Text(text = friend.fullName, fontSize = 13.sp)
                            }
                        }
                    }
                }
                if (error.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = error, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (selected.isEmpty()) {
                        error = "Pilih minimal satu teman."
                        return@Button
                    }
                    isSaving = true
                    error = ""
                    onInvite(selected.toList()) { success, err ->
                        isSaving = false
                        if (success) onDismiss() else error = err ?: "Gagal mengundang."
                    }
                },
                enabled = !isSaving && candidates.isNotEmpty()
            ) { Text(if (isSaving) "Mengundang..." else "Undang") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Batal") }
        }
    )
}
