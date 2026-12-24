package com.sixcy.randooom.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.nostr.Nip19
import com.sixcy.randooom.peer.OnlineStatusState
import com.sixcy.randooom.peer.PeerUser

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserProfileSheet(
    user: PeerUser?,
    myPubkey: String,
    status: OnlineStatusState,
    onDismiss: () -> Unit,
    onAddFriend: (String) -> Unit,
    onRemoveFriend: (String) -> Unit,
    onOpenDm: (String) -> Unit,
    onOpenMyProfile: () -> Unit
) {
    if (user == null) return
    val ctx = LocalContext.current
    val isMe = user.id.trim().lowercase() == myPubkey.trim().lowercase()
    val npub = remember(user.id) {
        runCatching { Nip19.npub(user.id.trim().lowercase()) }.getOrDefault(user.id)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = AuroraColors.Glass) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            UserAvatar(name = user.fullName.ifBlank { user.username.ifBlank { user.id.take(10) } }, photoBase64 = user.photoBase64, size = 76.dp, fontSize = 28.sp, onlineStatus = status)
            Spacer(Modifier.height(12.dp))
            Text(user.fullName.ifBlank { user.username.ifBlank { npub.take(14) + "…" } }, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = AuroraColors.Ink)
            val uname = user.username.trim().removePrefix("@")
            if (uname.isNotBlank() && !uname.equals(user.fullName.trim(), true)) {
                Text("@$uname", fontSize = 13.sp, color = AuroraColors.Cyan)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AuroraStatusDot(status = status)
                Spacer(Modifier.width(6.dp))
                Text(status.label, fontSize = 12.sp, color = status.color)
            }
            if (user.statusMessage.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(user.statusMessage, fontSize = 13.sp, color = AuroraColors.Muted)
            }
            Spacer(Modifier.height(14.dp))
            Surface(shape = RoundedCornerShape(10.dp), color = AuroraColors.Glass2, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(npub, fontSize = 11.sp, color = AuroraColors.Muted, modifier = Modifier.weight(1f), maxLines = 2)
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("npub", npub))
                        Toast.makeText(ctx, "npub disalin", Toast.LENGTH_SHORT).show()
                    }) { Text("Salin") }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (isMe) {
                Button(onClick = { onOpenMyProfile(); onDismiss() }, modifier = Modifier.fillMaxWidth()) { Text("Buka Profil Saya") }
            } else if (user.isFriend) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onOpenDm(user.id); onDismiss() }, modifier = Modifier.weight(1f)) { Text("Kirim Pesan") }
                    OutlinedButton(onClick = { onRemoveFriend(user.id) }, modifier = Modifier.weight(1f)) { Text("Hapus Teman") }
                }
                Spacer(Modifier.height(8.dp))
                AssistChip(onClick = {}, label = { Text("Sudah Berteman") }, enabled = false)
            } else {
                Button(onClick = { onAddFriend(user.id) }, modifier = Modifier.fillMaxWidth()) { Text("Tambah Teman") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onOpenDm(user.id); onDismiss() }, modifier = Modifier.fillMaxWidth()) { Text("Kirim Pesan (DM)") }
            }
        }
    }
}
