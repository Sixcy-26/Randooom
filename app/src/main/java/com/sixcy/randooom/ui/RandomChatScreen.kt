package com.sixcy.randooom.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.peer.PeerMessage
import com.sixcy.randooom.peer.PeerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RandomChatScreen(
    uiState: PeerViewModel.RandomRoomUiState,
    currentUserId: String,
    resolveName: (String) -> String = { it.take(10) },
    resolvePhoto: (String) -> String? = { null },
    resolveUsername: (String) -> String = { "" },
    mentionCandidates: List<MentionCandidate> = emptyList(),
    onOpenProfile: (String) -> Unit = {},
    onBack: () -> Unit,
    onStartMatching: () -> Unit,
    onLeaveRoom: () -> Unit,
    onSend: (String) -> Unit,
    onDelete: (seq: Long, clientMsgId: String?) -> Unit,
    onKick: (String) -> Unit,
    onBan: (String) -> Unit,
    onReportAndBlock: (String) -> Unit = {},
    onReaction: (seq: Long, emoji: String) -> Unit = { _, _ -> },
    onTypingChanged: (Boolean) -> Unit = {}
    , onSetPreferences: (String, String) -> Unit = { _, _ -> }
) {
    var input by remember { mutableStateOf("") }
    val mentionQuery = activeMentionQuery(input)
    val mentionSuggestions = remember(mentionQuery, mentionCandidates) {
        val q = mentionQuery?.trim()?.lowercase().orEmpty()
        if (mentionQuery == null) emptyList() else mentionCandidates.filter { c ->
            val uname = c.username.trim().lowercase(); val name = c.displayName.trim().lowercase()
            q.isEmpty() || uname.contains(q) || name.contains(q)
        }.take(5)
    }
    val listState = rememberLazyListState()
    val me = currentUserId.trim().lowercase()

    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty()) runCatching { listState.animateScrollToItem((uiState.messages.size - 1).coerceAtLeast(0)) }
    }
    LaunchedEffect(input) {
        if (input.isNotBlank()) {
            kotlinx.coroutines.delay(3000)
            onTypingChanged(false)
        } else {
            onTypingChanged(false)
        }
    }

    val isLocked = uiState.phase == "kicked" || uiState.phase == "banned"
    val inRoom = uiState.roomId != null && (uiState.phase == "connected" || uiState.phase == "joining" || isLocked)

    BackHandler {
        if (inRoom && !isLocked) onLeaveRoom() else onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(if (inRoom) "Random Group" else "Random Matchmaking", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = when {
                            uiState.phase == "searching" -> "Mencari grup..."
                            uiState.phase == "joining" -> "Menghubungkan..."
                            uiState.phase == "connected" -> "Terhubung - ${uiState.members.size} member"
                            uiState.phase == "kicked" -> "Kamu dikeluarkan"
                            uiState.phase == "banned" -> "Kamu di-ban"
                            uiState.phase == "error" -> uiState.statusText.ifBlank { "Error" }
                            else -> "Acak lewat backend"
                        }
                        Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = { if (inRoom && !isLocked) onLeaveRoom() else onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali") } },
                actions = { if (inRoom && !isLocked) TextButton(onClick = onLeaveRoom) { Text("Keluar") } }
            )
        },
        bottomBar = {
            if (inRoom) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(8.dp)) {
                    if (uiState.typingUsers.isNotEmpty()) {
                        Text("Ada yang mengetik...", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                    if (isLocked) {
                        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(uiState.statusText.ifBlank { "Akses room diblokir." }, color = MaterialTheme.colorScheme.onErrorContainer, fontSize = 13.sp)
                                Spacer(Modifier.height(4.dp))
                                Text("Kamu tidak bisa mengirim pesan atau gabung ulang ke room ini.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                    } else {
                        if (mentionSuggestions.isNotEmpty()) {
                            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                    mentionSuggestions.forEach { c ->
                                        Row(modifier = Modifier.fillMaxWidth().clickable { input = applyMentionCompletion(input, c) }.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(c.displayName.ifBlank { c.username.ifBlank { c.pubkey.take(10) } }, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            if (c.username.isNotBlank()) { Spacer(Modifier.width(6.dp)); Text("@" + c.username.removePrefix("@"), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary) }
                                        }
                                    }
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = input, onValueChange = { input = it; onTypingChanged(it.isNotBlank()) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Pesan...") }, maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            FilledIconButton(
                                onClick = { val tmsg = input.trim(); if (tmsg.isNotEmpty()) { onSend(tmsg); input = ""; onTypingChanged(false) } },
                                enabled = uiState.phase == "connected"
                            ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Kirim") }
                        }
                    }
                }
            }
        }
    ) { padding ->
        if (!inRoom) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Random Group Chat", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("Matchmaking acak lewat backend (tanpa topik, sesuai endpoint).", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                if (uiState.statusText.isNotBlank()) {
                    Text(uiState.statusText, color = if (uiState.phase == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                }
                Button(onClick = onStartMatching, enabled = uiState.phase != "searching") {
                    Text(if (uiState.phase == "searching") "Mencari..." else "Cari Grup")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onSetPreferences("any", "general") }) { Text("Preferensi: Semua topik") }
                if (uiState.phase == "error") {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onStartMatching) { Text("Coba lagi") }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                items(uiState.messages, key = { it.id }) { msg ->
                    val mine = msg.senderId.trim().lowercase() == me
                    val canModerate = uiState.myRole == "admin" && !mine
                    val seq = msg.id.substringBefore("|").toLongOrNull() ?: 0L
                    val clientMsgId = msg.id.substringAfter("|", msg.id)
                    RandomMessageBubble(
                        msg = msg, mine = mine, canModerate = canModerate, seq = seq,
                        displayName = resolveName(msg.senderId).ifBlank { msg.senderName.ifBlank { msg.senderId.take(10) } },
                        photoBase64 = resolvePhoto(msg.senderId),
                        resolveName = resolveName,
                        resolveUsername = resolveUsername,
                        onOpenProfile = onOpenProfile,
                        onDelete = { onDelete(seq, clientMsgId) },
                        onKick = { onKick(msg.senderId) },
                        onBan = { onBan(msg.senderId) },
                        onReportAndBlock = { onReportAndBlock(msg.senderId) },
                        onReaction = { emoji -> if (seq > 0) onReaction(seq, emoji) }
                    )
                }
            }
        }
    }
}

@Composable
private fun RandomMessageBubble(
    msg: PeerMessage,
    mine: Boolean,
    canModerate: Boolean,
    seq: Long,
    displayName: String,
    photoBase64: String?,
    resolveName: (String) -> String = { it },
    resolveUsername: (String) -> String = { "" },
    onOpenProfile: (String) -> Unit = {},
    onDelete: () -> Unit,
    onKick: () -> Unit,
    onBan: () -> Unit,
    onReportAndBlock: () -> Unit = {},
    onReaction: (String) -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        if (!mine) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { if (msg.senderId.isNotBlank()) onOpenProfile(msg.senderId) }) {
                val bmp = remember(photoBase64) {
                    runCatching {
                        val bytes = Base64.decode(photoBase64 ?: "", Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }.getOrNull()
                }
                if (bmp != null) {
                    Image(bitmap = bmp, contentDescription = null, modifier = Modifier.size(18.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                    Spacer(Modifier.width(6.dp))
                }
                Text(displayName, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            }
        }
        Box {
            Surface(
                color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.widthIn(max = 300.dp).clickable { menu = true }
            ) {
                Column(Modifier.padding(10.dp)) {
                    if (msg.isDeleted) {
                        Text("Pesan dihapus", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        MentionText(text = msg.content, mentions = msg.mentions, resolveName = resolveName, resolveUsername = resolveUsername, mentionColor = MaterialTheme.colorScheme.primary, onMentionClick = onOpenProfile, color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    }
                    if (msg.reactions.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        val reactionText = msg.reactions.values
                            .map { ReactionEmojiResolver.resolve(it) }
                            .groupingBy { it }
                            .eachCount()
                            .entries
                            .joinToString(" ") { (e, c) -> if (c > 1) "$e $c" else e }
                        Text(reactionText, fontSize = 11.sp)
                    }
                }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (!msg.isDeleted && seq > 0) {
                    DropdownMenuItem(text = { Text("👍 Reaksi") }, onClick = { menu = false; onReaction("👍") })
                    DropdownMenuItem(text = { Text("❤️ Reaksi") }, onClick = { menu = false; onReaction("❤️") })
                }
                if (mine && !msg.isDeleted) DropdownMenuItem(text = { Text("Hapus") }, onClick = { menu = false; onDelete() })
                if (canModerate) DropdownMenuItem(text = { Text("Kick member") }, onClick = { menu = false; onKick() })
                if (canModerate) DropdownMenuItem(text = { Text("Ban member") }, onClick = { menu = false; onBan() })
                if (!mine) DropdownMenuItem(text = { Text("Laporkan & blokir") }, onClick = { menu = false; onReportAndBlock() })
            }
        }
    }
}
