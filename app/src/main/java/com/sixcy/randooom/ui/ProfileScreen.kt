package com.sixcy.randooom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.peer.PeerUser
import com.sixcy.randooom.peer.OnlineStatusState

@Composable
fun ProfileScreen(
    currentUser: PeerUser?,
    friendCount: Int,
    groupCount: Int,
    isOnlineConnected: Boolean,
    isP2pReady: Boolean,
    connectedPeerIds: Set<String>,
    onOpenSettings: () -> Unit,
    onLogout: () -> Unit
) {
    val statusState = currentUser?.resolveOnlineState(isRelayConnected = isOnlineConnected)
        ?: (if (isP2pReady) OnlineStatusState.ONLINE_FOREGROUND else OnlineStatusState.OFFLINE)
    val finalStatus = if (isP2pReady && statusState == OnlineStatusState.OFFLINE) {
        OnlineStatusState.ONLINE_FOREGROUND
    } else {
        statusState
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        AuroraCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val displayName = currentUser?.fullName?.takeIf { it.isNotBlank() }
                    ?: currentUser?.username?.takeIf { it.isNotBlank() }
                    ?: "Pengguna Randooom"
                val username = currentUser?.username?.trim()?.removePrefix("@").orEmpty()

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

                if (username.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "@$username",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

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


        AuroraCard(
            modifier = Modifier.fillMaxWidth()
        ) {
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

                val username = currentUser?.username?.trim()?.removePrefix("@").orEmpty()
                ProfileInfoRow(label = "Nama", value = currentUser?.fullName?.takeIf { it.isNotBlank() } ?: "-")
                ProfileInfoRow(label = "Username", value = if (username.isNotBlank()) "@$username" else "-")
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
