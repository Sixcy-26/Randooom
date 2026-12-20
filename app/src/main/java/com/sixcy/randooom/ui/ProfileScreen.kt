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
    val firebaseColor = if (isOnlineConnected) Color(0xFF4CAF50) else Color(0xFFF44336)
    val firebaseText = if (isOnlineConnected) "Firebase: Online" else "Firebase: Offline"
    val p2pColor = if (isP2pReady) Color(0xFF4CAF50) else Color(0xFFF44336)
    val p2pText = if (isP2pReady) {
        val n = connectedPeerIds.size
        if (n > 0) "P2P: Online ($n peer)" else "P2P: Online"
    } else {
        "P2P: Offline"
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
                UserAvatar(
                    name = currentUser?.fullName ?: "User",
                    photoBase64 = currentUser?.photoBase64,
                    size = 96.dp,
                    fontSize = 34.sp
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = currentUser?.fullName ?: "Pengguna Randooom",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "@${currentUser?.username ?: "-"}",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "\"${currentUser?.statusMessage?.ifBlank { "Belum ada status" } ?: "Belum ada status"}\"",
                    fontSize = 13.sp,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(firebaseColor)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = firebaseText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = firebaseColor
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(p2pColor)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = p2pText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = p2pColor
                    )
                }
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
                    Text("Informasi Akun", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }

                Spacer(modifier = Modifier.height(12.dp))

                ProfileInfoRow(label = "Username (ID Login)", value = currentUser?.username ?: "-")
                ProfileInfoRow(label = "Peer ID", value = currentUser?.id ?: "-")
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
