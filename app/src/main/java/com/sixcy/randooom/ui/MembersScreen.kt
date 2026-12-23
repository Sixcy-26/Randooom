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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.peer.PeerUser
import com.sixcy.randooom.peer.OnlineStatusState

@Composable
fun MembersScreen(
    currentUser: PeerUser?,
    peers: List<PeerUser>,
    connectedPeerIds: Set<String> = emptySet(),
    onAddFriend: (String) -> Unit,
    onOpenPrivateChat: (PeerUser) -> Unit,
    onUpdateStatus: (String) -> Unit
) {
    var showStatusDialog by remember { mutableStateOf(false) }
    var newStatusText by remember { mutableStateOf(currentUser?.statusMessage ?: "") }
    var selectedPeer by remember { mutableStateOf<PeerUser?>(null) }

    if (showStatusDialog && currentUser != null) {
        AlertDialog(
            onDismissRequest = { showStatusDialog = false },
            containerColor = AuroraColors.Bg1,
            titleContentColor = AuroraColors.Ink,
            textContentColor = AuroraColors.Ink,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Ubah Pesan Status", fontWeight = FontWeight.Bold, color = AuroraColors.Ink) },
            text = {
                OutlinedTextField(
                    value = newStatusText,
                    onValueChange = { newStatusText = it },
                    label = { Text("Status Pesan") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onUpdateStatus(newStatusText)
                    showStatusDialog = false
                }) {
                    Text("Simpan")
                }
            },
            dismissButton = {
                TextButton(onClick = { showStatusDialog = false }) {
                    Text("Batal")
                }
            }
        )
    }

    // Detail profil pengguna: pilih profil untuk menambah teman / membuka chat
    val selected = selectedPeer
    if (selected != null) {
        AlertDialog(
            onDismissRequest = { selectedPeer = null },
            containerColor = Color(0xFF13183B),
            titleContentColor = AuroraColors.Ink,
            textContentColor = AuroraColors.Ink,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Profil Pengguna", fontWeight = FontWeight.Bold, color = AuroraColors.Ink) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    UserAvatar(
                        name = selected.fullName,
                        photoBase64 = selected.photoBase64,
                        size = 72.dp,
                        fontSize = 26.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = selected.fullName,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "@${selected.username}",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "\"${selected.statusMessage}\"",
                        fontSize = 13.sp,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val isP2pConnected = connectedPeerIds.contains(selected.id)
                    val statusState = selected.resolveOnlineState(isRelayConnected = true)
                    val finalStatus = if (isP2pConnected && statusState == OnlineStatusState.OFFLINE) {
                        OnlineStatusState.ONLINE_FOREGROUND
                    } else {
                        statusState
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AuroraStatusDot(status = finalStatus)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = finalStatus.label,
                            fontSize = 12.sp,
                            color = finalStatus.color
                        )
                    }
                    if (selected.isFriend) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Sudah menjadi teman",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        selectedPeer = null
                        if (selected.isFriend) {
                            onOpenPrivateChat(selected)
                        } else {
                            onAddFriend(selected.username.ifBlank { selected.id })
                        }
                    },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = if (selected.isFriend) Icons.AutoMirrored.Filled.Chat else Icons.Default.PersonAdd,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (selected.isFriend) "Buka Chat" else "Tambah Teman")
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedPeer = null }) {
                    Text("Tutup")
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        // My Username & Status Card
        if (currentUser != null) {
            AuroraCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Username Anda",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                            )
                            Text(
                                text = "@${currentUser.username}",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = {
                            newStatusText = currentUser.statusMessage
                            showStatusDialog = true
                        }) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Ubah Status",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Status: \"${currentUser.statusMessage}\"",
                        fontSize = 13.sp,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "Randooom Users",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "Menampilkan user yang sedang online (diperbarui otomatis). Ketuk profil untuk menambah teman.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))

        val myId = currentUser?.id?.trim()?.lowercase().orEmpty()
        val filteredPeers = peers
            .filter { peer ->
                val pid = peer.id.trim().lowercase()
                pid.isNotEmpty() && pid != myId && peer.isOnline
            }
            .distinctBy { it.id.trim().lowercase() }

        if (filteredPeers.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Belum ada user lain yang online.",
                    color = MaterialTheme.colorScheme.outline
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(filteredPeers, key = { it.id }) { peer ->
                    AuroraCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedPeer = peer }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val isP2pConnected = connectedPeerIds.contains(peer.id)
                            val statusState = peer.resolveOnlineState(isRelayConnected = true)
                            val finalStatus = if (isP2pConnected && statusState == OnlineStatusState.OFFLINE) {
                                OnlineStatusState.ONLINE_FOREGROUND
                            } else {
                                statusState
                            }
                            UserAvatar(
                                name = peer.fullName,
                                photoBase64 = peer.photoBase64,
                                size = 46.dp,
                                onlineStatus = finalStatus
                            )

                            Spacer(modifier = Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = peer.fullName,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp
                                )
                                val sameUsernameCount = peers.count { it.username.equals(peer.username, true) }
                                val displayName = if (sameUsernameCount > 1) "@${peer.username} (#${peer.id.take(6)})" else "@${peer.username}"
                                Text(
                                    text = displayName,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "\"${peer.statusMessage}\"",
                                    fontSize = 12.sp,
                                    fontStyle = FontStyle.Italic,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(top = 2.dp)
                                ) {
                                    AuroraStatusDot(status = finalStatus)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (peer.isFriend) "Teman • ${finalStatus.label}" else finalStatus.label,
                                        fontSize = 11.sp,
                                        color = if (peer.isFriend) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (peer.isFriend) {
                                Text(
                                    text = "Teman",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

