package com.sixcy.randooom.ui

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoCamera
import com.sixcy.randooom.peer.ProfilePhotoHelper
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.sixcy.randooom.peer.PeerMessage
import com.sixcy.randooom.peer.PeerUser
import com.sixcy.randooom.peer.OnlineStatusState
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun OutgoingMediaStatusOverlay(
    state: String?,
    error: String?,
    onRetry: () -> Unit
) {
    if (state.isNullOrBlank()) return
    when (state) {
        "UPLOADING", "SENDING_EVENT" -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Surface(shape = RoundedCornerShape(12.dp), color = Color.Black.copy(alpha = 0.45f)) {
                    Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text(if (state == "UPLOADING") "Mengunggah..." else "Mengirim...", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        "SENT" -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
                Surface(shape = RoundedCornerShape(10.dp), color = Color(0xCC1B5E20), modifier = Modifier.padding(6.dp)) {
                    Text("Terkirim", color = Color.White, fontSize = 9.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
        }
        "FAILED_UPLOAD", "FAILED_SEND" -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(onClick = onRetry),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(10.dp)) {
                    Text("⚠", color = Color(0xFFFFCDD2), fontSize = 20.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (state == "FAILED_UPLOAD") "Gagal upload • Ketuk untuk kirim ulang" else "Gagal kirim • Ketuk untuk kirim ulang",
                        color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                    )
                    if (!error.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(error.take(60), color = Color.White.copy(alpha = 0.85f), fontSize = 9.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GroupChatScreen(
    currentUser: PeerUser?,
    messages: List<PeerMessage>,
    isP2pReady: Boolean,
    connectedPeerCount: Int,
    onlineUserCount: Int,
    groupName: String = "Randooom Chat Global",
    senderPhotos: Map<String, String?> = emptyMap(),
    resolveName: (String) -> String = { id -> id.take(10) },
    resolveUsername: (String) -> String = { "" },
    mentionCandidates: List<MentionCandidate> = emptyList(),
    onOpenProfile: (String) -> Unit = {},
    onBack: (() -> Unit)? = null,
    isOnlineConnected: Boolean = true,
    groupCallActive: Boolean = false,
    groupCallLabel: String = "",
    groupCallParticipants: List<String> = emptyList(),
    groupCallSpeaking: List<String> = emptyList(),
    memberUsers: List<PeerUser> = emptyList(),
    canManageGroup: Boolean = false,
    addableMembers: List<Pair<String, String>> = emptyList(), // id to name
    onStartGroupAudioCall: (() -> Unit)? = null,
    onStartGroupVideoCall: (() -> Unit)? = null,
    onLeaveGroupCall: (() -> Unit)? = null,
    onLeaveGroup: (() -> Unit)? = null,
    onDeleteGroup: (() -> Unit)? = null,
    onAddMember: ((String) -> Unit)? = null,
    onKickMember: ((String) -> Unit)? = null,
    onAddFriend: ((String) -> Unit)? = null,
    onSendMessage: (String, String?, String?, String?) -> Boolean,
    onSendPing: () -> Unit,
    onSendAttachment: (String, String) -> Unit = { _, _ -> },
    onSendReaction: (String, String) -> Unit = { _, _ -> },
    onRetryMedia: (String) -> Unit = {},
    onClearChat: () -> Unit = {},
    onAskAi: ((String, String?, String?, (String?) -> Unit) -> Unit)? = null
) {
    var inputText by remember { mutableStateOf("") }
    var isAiAnswering by remember { mutableStateOf(false) }
    val mentionQuery = activeMentionQuery(inputText)
    val mentionSuggestions = remember(mentionQuery, mentionCandidates, onAskAi) {
        filterMentionSuggestions(
            query = mentionQuery,
            candidates = mentionCandidates,
            includeAi = onAskAi != null
        )
    }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var selectedMessage by remember { mutableStateOf<PeerMessage?>(null) }
    var replyTo by remember { mutableStateOf<PeerMessage?>(null) }
    var showMediaPicker by remember { mutableStateOf(false) }
    var pendingPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingVideoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCameraIsVideo by remember { mutableStateOf(false) }
    var cameraPermissionRetryTick by remember { mutableStateOf(0) }
    var fullScreenImageBase64 by remember { mutableStateOf<String?>(null) }
    var mediaError by remember { mutableStateOf("") }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            cameraPermissionRetryTick++
        } else {
            Toast.makeText(context, "Izin kamera diperlukan.", Toast.LENGTH_SHORT).show()
        }
    }

    val takePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingPhotoUri
        if (success && uri != null) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                val bytes = input?.use { it.readBytes() }
                if (bytes != null && bytes.size != 0) {
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bitmap != null) {
                        val out = ByteArrayOutputStream()
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out)
                        val base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                        onSendAttachment("image", "data:image/jpeg;base64,$base64")
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Gagal memproses foto: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val recordVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CaptureVideo()
    ) { success ->
        val uri = pendingVideoUri
        if (success && uri != null) {
            onSendAttachment("video", uri.toString())
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val type = context.contentResolver.getType(uri) ?: ""
                if (type.startsWith("image/")) {
                    val input = context.contentResolver.openInputStream(uri)
                    val bytes = input?.use { it.readBytes() }
                    if (bytes != null && bytes.size != 0) {
                        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bitmap != null) {
                            val out = ByteArrayOutputStream()
                            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out)
                            val base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                            onSendAttachment("image", "data:image/jpeg;base64,$base64")
                        } else {
                            Toast.makeText(context, "Bukan foto.", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else if (type.startsWith("video/")) {
                    onSendAttachment("video", uri.toString())
                } else {
                    Toast.makeText(context, "Pilih foto atau video.", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Gagal membuka media: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun launchCamera(isVideo: Boolean) {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) {
            pendingCameraIsVideo = isVideo
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        try {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File(
                dir,
                if (isVideo) "vid_${System.currentTimeMillis()}.mp4" else "img_${System.currentTimeMillis()}.jpg"
            )
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            if (isVideo) {
                pendingVideoUri = uri
                recordVideoLauncher.launch(uri)
            } else {
                pendingPhotoUri = uri
                takePhotoLauncher.launch(uri)
            }
        } catch (e: Exception) {
            Toast.makeText(context, "Tidak dapat membuka kamera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(cameraPermissionRetryTick) {
        if (cameraPermissionRetryTick > 0) {
            launchCamera(pendingCameraIsVideo)
        }
    }

    fun canReadUri(uriString: String): Boolean = runCatching {
        context.contentResolver.openInputStream(android.net.Uri.parse(uriString))?.use { true } ?: false
    }.getOrDefault(false)

    fun resolveMediaSource(msg: PeerMessage): String {
        val local = msg.localMediaPath?.trim().orEmpty()
        if (local.isNotBlank()) {
            val localFile = when {
                local.startsWith("file://") -> android.net.Uri.parse(local).path?.let { java.io.File(it) }
                local.startsWith("content://") -> null
                else -> java.io.File(local)
            }
            if (localFile?.exists() == true) return local
            if (local.startsWith("content://")) {
                if (canReadUri(local)) return local
                val up = msg.uploadedUrl?.trim().orEmpty()
                if (up.isNotBlank()) return up
                if (msg.content.isNotBlank() && msg.content != local) return msg.content
                return local
            }
            if (localFile != null) return local
        }
        val up = msg.uploadedUrl?.trim().orEmpty()
        if (up.isNotBlank()) return up
        val content = msg.content
        if (content.startsWith("content://") && !canReadUri(content)) {
            val up2 = msg.uploadedUrl?.trim().orEmpty()
            if (up2.isNotBlank()) return up2
        }
        return content
    }

    fun saveImageMessage(msg: PeerMessage) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                val source = resolveMediaSource(msg)
                val bytes: ByteArray? = when {
                    source.startsWith("data:image") -> {
                        val base64 = source.substringAfter(",", "")
                        Base64.decode(base64, Base64.DEFAULT)
                    }
                    source.startsWith("content://") || source.startsWith("file://") -> {
                        context.contentResolver.openInputStream(Uri.parse(source))?.use { it.readBytes() }
                    }
                    source.startsWith("http://") || source.startsWith("https://") -> {
                        val conn = (java.net.URL(source).openConnection() as java.net.HttpURLConnection)
                        try {
                            conn.connectTimeout = 15000
                            conn.readTimeout = 30000
                            conn.inputStream.use { it.readBytes() }
                        } finally {
                            conn.disconnect()
                        }
                    }
                    else -> {
                        val f = java.io.File(source)
                        if (f.exists()) f.readBytes() else null
                    }
                }
                val bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                if (bitmap == null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { Toast.makeText(context, "Gagal membaca foto.", Toast.LENGTH_SHORT).show() }
                    return@launch
                }
                val filename = "randooom_${msg.timestamp}.jpg"
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Randooom")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri == null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { Toast.makeText(context, "Gagal menyimpan foto.", Toast.LENGTH_SHORT).show() }
                    return@launch
                }
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { Toast.makeText(context, "Foto disimpan ke Galeri.", Toast.LENGTH_SHORT).show() }
            } catch (e: Exception) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { Toast.makeText(context, "Gagal menyimpan foto: ${e.message ?: "error"}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    var showClearDialog by remember { mutableStateOf(false) }
    val geminiClient = remember { com.sixcy.randooom.ai.GeminiClient() }
    val aiScope = rememberCoroutineScope()
    var showSummaryDialog by remember { mutableStateOf(false) }
    var summaryLoading by remember { mutableStateOf(false) }
    var summaryText by remember { mutableStateOf<String?>(null) }
    var summaryError by remember { mutableStateOf<String?>(null) }
    var smartReplies by remember { mutableStateOf<List<String>>(emptyList()) }
    var smartReplyLoading by remember { mutableStateOf(false) }
    var smartReplyError by remember { mutableStateOf<String?>(null) }
    var showAiMenu by remember { mutableStateOf(false) }
    fun requestSummary() {
        showSummaryDialog = true
        summaryLoading = true
        summaryText = null
        summaryError = null
        aiScope.launch {
            geminiClient.summarizeMessages(
                chatTitle = groupName,
                messages = messages,
                myUserId = currentUser?.id.orEmpty()
            ).onSuccess { text ->
                summaryText = text
            }.onFailure { err ->
                summaryError = err.message ?: "Gagal merangkum chat."
            }
            summaryLoading = false
        }
    }
    fun requestSmartReplies() {
        if (smartReplyLoading) return
        smartReplyLoading = true
        smartReplyError = null
        aiScope.launch {
            geminiClient.suggestReplies(
                chatTitle = groupName,
                messages = messages,
                myUserId = currentUser?.id.orEmpty()
            ).onSuccess { list ->
                smartReplies = list
            }.onFailure { err ->
                smartReplyError = err.message ?: "Gagal membuat saran balasan."
            }
            smartReplyLoading = false
        }
    }
    if (showSummaryDialog) {
        com.sixcy.randooom.ai.ChatSummaryDialog(
            chatTitle = groupName,
            isLoading = summaryLoading,
            summary = summaryText,
            error = summaryError,
            onRetry = { requestSummary() },
            onDismiss = { showSummaryDialog = false }
        )
    }
    var showGroupInfoDialog by remember { mutableStateOf(false) }
    var confirmDeleteGroup by remember { mutableStateOf(false) }
    var confirmLeaveGroup by remember { mutableStateOf(false) }
    var playingVideoUri by remember { mutableStateOf<Uri?>(null) }
    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Bersihkan Chat", fontWeight = FontWeight.Bold) },
            text = { Text("Hapus semua pesan dalam chat ini?") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearChat()
                        showClearDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Red)
                ) { Text("Hapus") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Batal") }
            }
        )
    }

    if (showGroupInfoDialog && onLeaveGroup != null) {
        AlertDialog(
            onDismissRequest = { showGroupInfoDialog = false },
            title = { Text(groupName, fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    item {
                        Text("Anggota grup:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    if (memberUsers.isEmpty()) {
                        item { Text("Belum ada data anggota.", fontSize = 12.sp) }
                    } else {
                        items(memberUsers, key = { it.id }) { member ->
                            val isMe = member.id == currentUser?.id?.trim()?.lowercase()
                            val isFriend = member.isFriend
                            val displayName = member.fullName.ifBlank { member.username.ifBlank { resolveName(member.id) } }
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text(
                                    text = displayName + if (isMe) " (Anda)" else "",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (!isMe) {
                                    Text(text = member.id.take(12) + "...", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (!isMe && !isFriend && onAddFriend != null) {
                                        TextButton(onClick = { onAddFriend(member.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                                            Text("Tambah Teman", fontSize = 12.sp)
                                        }
                                    }
                                    if (!isMe && isFriend) {
                                        Text("Teman", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp))
                                    }
                                    if (canManageGroup && !isMe && onKickMember != null) {
                                        TextButton(onClick = { onKickMember(member.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                                            Text("Keluarkan", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                    if (canManageGroup && addableMembers.isNotEmpty() && onAddMember != null) {
                        item {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("Tambah anggota:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        items(addableMembers, key = { "add_${it.first}" }) { (id, name) ->
                            TextButton(onClick = { onAddMember(id) }) { Text("+ $name") }
                        }
                    }
                }
            },
            confirmButton = {
                Column {
                    if (canManageGroup && onDeleteGroup != null) {
                        Button(
                            onClick = { showGroupInfoDialog = false; confirmDeleteGroup = true },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        ) { Text("Hapus Grup") }
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    Button(
                        onClick = { showGroupInfoDialog = false; confirmLeaveGroup = true },
                        colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Coral)
                    ) { Text("Keluar Grup", color = Color.White) }
                }
            },
            dismissButton = {
                TextButton(onClick = { showGroupInfoDialog = false }) { Text("Tutup") }
            }
        )
    }

    if (confirmDeleteGroup && onDeleteGroup != null) {
        AlertDialog(
            onDismissRequest = { confirmDeleteGroup = false },
            title = { Text("Hapus Grup") },
            text = { Text("Apakah Anda yakin ingin menghapus grup ini? Semua anggota dan riwayat pesan grup akan dihapus.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteGroup = false
                        onDeleteGroup()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Hapus") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteGroup = false }) { Text("Batal") }
            }
        )
    }

    if (confirmLeaveGroup && onLeaveGroup != null) {
        AlertDialog(
            onDismissRequest = { confirmLeaveGroup = false },
            title = { Text("Keluar Grup") },
            text = { Text("Apakah Anda yakin ingin keluar dari grup ini?") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmLeaveGroup = false
                        onLeaveGroup()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Coral)
                ) { Text("Keluar") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeaveGroup = false }) { Text("Batal") }
            }
        )
    }

    playingVideoUri?.let { uri ->
        VideoPlayerDialog(uri = uri, onDismiss = { playingVideoUri = null })
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        // Top Banner Header
        Surface(
            modifier = Modifier
                .fillMaxWidth(),
            color = AuroraColors.HeaderBg,
            contentColor = AuroraColors.HeaderInk,
            shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
            border = BorderStroke(1.dp, AuroraColors.Line)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Kembali",
                            tint = AuroraColors.HeaderInk
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Column(modifier = Modifier.weight(1f).then(if (onLeaveGroup != null) Modifier.clickable { showGroupInfoDialog = true } else Modifier)) {
                    Text(
                        text = groupName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = AuroraColors.HeaderInk,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    val groupStatus = if (isP2pReady) OnlineStatusState.ONLINE_FOREGROUND else OnlineStatusState.OFFLINE
                    val groupSubtitle = if (memberUsers.isNotEmpty()) {
                        "${memberUsers.size} anggota • $connectedPeerCount terhubung P2P"
                    } else {
                        groupStatus.label
                    }
                    Text(
                        text = groupSubtitle,
                        fontSize = 11.sp,
                        color = if (memberUsers.isNotEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else groupStatus.color,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(onClick = { showAiMenu = true }) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "Fitur AI",
                                tint = if (LocalThemePalette.current.hasGradients) AuroraColors.Cyan else AuroraColors.HeaderInk
                            )
                        }
                        DropdownMenu(expanded = showAiMenu, onDismissRequest = { showAiMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Ringkas Chat (AI)") },
                                leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AuroraColors.Cyan) },
                                onClick = { showAiMenu = false; requestSummary() }
                            )
                            DropdownMenuItem(
                                text = { Text("Saran Balasan (AI)") },
                                leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AuroraColors.Violet) },
                                onClick = { showAiMenu = false; requestSmartReplies() }
                            )
                        }
                    }
                    if (onStartGroupAudioCall != null && onStartGroupVideoCall != null) {
                        IconButton(onClick = onStartGroupAudioCall, enabled = !groupCallActive) {
                            Icon(Icons.Default.Call, contentDescription = "Group Call", tint = AuroraColors.HeaderInk)
                        }
                        IconButton(onClick = onStartGroupVideoCall, enabled = !groupCallActive) {
                            Icon(Icons.Default.Videocam, contentDescription = "Group Video Call", tint = AuroraColors.HeaderInk)
                        }
                    }
                    if (onLeaveGroup != null) {
                        IconButton(onClick = { showGroupInfoDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "Info grup",
                                tint = AuroraColors.HeaderInk
                            )
                        }
                    } else {
                        IconButton(onClick = { showClearDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = "Bersihkan chat",
                                tint = AuroraColors.HeaderInk
                            )
                        }
                    }
                }
            }
        }

        if (groupCallActive) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(groupCallLabel.ifBlank { "Group call aktif" }, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    if (groupCallParticipants.isNotEmpty()) {
                        Text("Peserta: ${groupCallParticipants.joinToString(", ")}", fontSize = 11.sp)
                    }
                    if (groupCallSpeaking.isNotEmpty()) {
                        Text("Ngomong: ${groupCallSpeaking.joinToString(", ")}", fontSize = 11.sp, color = Color(0xFF1B5E20))
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(onClick = { onLeaveGroupCall?.invoke() }, colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Coral)) {
                        Text("Akhiri / Keluar Call", color = Color.White)
                    }
                }
            }
        }

        // Message List
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                val isMe = msg.senderId == currentUser?.id
                val isSystem = msg.senderId == "system"

                if (isSystem) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        AuroraCard(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = msg.content,
                                fontSize = 12.sp,
                                color = AuroraColors.Ink
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isMe) Arrangement.End else Arrangement.Start,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        if (!isMe) {
                            if (isAiChatMessage(msg.senderId)) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                        .background(Color(0xFF0B1957)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = "@randooomAI",
                                        tint = Color(0xFF93E2FF),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else {
                                Box(modifier = Modifier.clickable { onOpenProfile(msg.senderId) }) {
                                    UserAvatar(
                                        name = resolveName(msg.senderId).ifBlank { msg.senderName },
                                        photoBase64 = senderPhotos[msg.senderId],
                                        size = 28.dp,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                        }

                        Column(
                            horizontalAlignment = if (isMe) Alignment.End else Alignment.Start,
                            modifier = Modifier.combinedClickable(
                                onClick = {},
                                onLongClick = { selectedMessage = msg }
                            )
                        ) {
                            if (!msg.replyToContent.isNullOrBlank()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.padding(bottom = 4.dp).widthIn(max = 260.dp)
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                                        Text(
                                            text = "Balas ${msg.replyToName ?: ""}",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = AuroraColors.Cyan
                                        )
                                        Text(
                                            text = msg.replyToContent.take(60),
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestamp))

                            if (msg.type == "image") {
                                val imageSource = remember(msg.id, msg.content, msg.localMediaPath, msg.uploadedUrl) { resolveMediaSource(msg) }
                                val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, imageSource, msg.id) {
                                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        runCatching {
                                            when {
                                                imageSource.startsWith("data:image") -> {
                                                    val base64 = imageSource.substringAfter(",", "")
                                                    val bytes = Base64.decode(base64, Base64.DEFAULT)
                                                    bytes?.let { ProfilePhotoHelper.decodeSampledBitmap(it, 400) }
                                                }
                                                imageSource.startsWith("content://") || imageSource.startsWith("file://") -> {
                                                    context.contentResolver.openInputStream(Uri.parse(imageSource))?.use { input ->
                                                        val bytes = input.readBytes()
                                                        ProfilePhotoHelper.decodeSampledBitmap(bytes, 400)
                                                    }
                                                }
                                                imageSource.startsWith("http://") || imageSource.startsWith("https://") -> {
                                                    val file = com.sixcy.randooom.peer.MediaStorageHelper.ensureLocalMediaFile(context, msg.id, "image", imageSource)
                                                    file?.takeIf { it.exists() }?.let { ProfilePhotoHelper.decodeSampledBitmap(it.readBytes(), 400) }
                                                }
                                                else -> {
                                                    val f = java.io.File(imageSource)
                                                    if (f.exists()) ProfilePhotoHelper.decodeSampledBitmap(f.readBytes(), 400) else null
                                                }
                                            }
                                        }.getOrNull()
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isMe) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .widthIn(max = 260.dp)
                                        .clickable { fullScreenImageBase64 = imageSource }
                                ) {
                                    Column(modifier = Modifier.padding(6.dp)) {
                                        Text(
                                            text = resolveName(msg.senderId).ifBlank { msg.senderName.ifBlank { "Pengguna" } },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = AuroraColors.Cyan,
                                            modifier = Modifier.clickable { if (msg.senderId.isNotBlank()) onOpenProfile(msg.senderId) }
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        val bmp = bitmap
                                        if (bmp != null) {
                                            Image(
                                                bitmap = bmp.asImageBitmap(),
                                                contentDescription = "Gambar",
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 260.dp)
                                                    .clip(RoundedCornerShape(10.dp)),
                                                contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Text("Gambar", fontSize = 13.sp)
                                        }
                                        Text(
                                            text = timeStr,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.align(Alignment.End).padding(top = 4.dp)
                                        )
                                    }
                                }
                            } else if (msg.type == "video") {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isMe) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .widthIn(max = 260.dp)
                                        .combinedClickable(
                                            onClick = {
                                                runCatching {
                                                    val file = com.sixcy.randooom.peer.MediaStorageHelper.ensureLocalMediaFile(context, msg.id, "video", resolveMediaSource(msg))
                                                    if (file != null && file.exists() && file.length() > 0) {
                                                        playingVideoUri = Uri.fromFile(file)
                                                    } else {
                                                        Toast.makeText(context, "Video belum siap. Coba lagi.", Toast.LENGTH_SHORT).show()
                                                    }
                                                }.onFailure {
                                                    Toast.makeText(context, "Gagal membuka video.", Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            onLongClick = { selectedMessage = msg }
                                        )
                                ) {
                                    val mediaState = remember(msg.id, msg.content) { com.sixcy.randooom.peer.MediaStorageHelper.getState(context, msg.id, "video") }
                                    LaunchedEffect(msg.id, msg.content) {
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            com.sixcy.randooom.peer.MediaStorageHelper.ensureLocalMediaFile(context, msg.id, "video", resolveMediaSource(msg))
                                        }
                                    }
                                    val localFile = remember(msg.id, msg.content, msg.localMediaPath, msg.uploadedUrl, mediaState.status) { com.sixcy.randooom.peer.MediaStorageHelper.getLocalFile(context, msg.id, "video", resolveMediaSource(msg)) }
                                    val thumbBitmap = remember(localFile?.absolutePath, mediaState.thumbPath) {
                                        val tp = mediaState.thumbPath ?: com.sixcy.randooom.peer.MediaStorageHelper.getState(context, msg.id, "video").thumbPath
                                        tp?.let { runCatching { BitmapFactory.decodeFile(it) }.getOrNull() }
                                    }
                                    Column(modifier = Modifier.padding(6.dp)) {
                                        Text(
                                            text = resolveName(msg.senderId).ifBlank { msg.senderName.ifBlank { "Pengguna" } },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = AuroraColors.Cyan,
                                            modifier = Modifier.clickable { if (msg.senderId.isNotBlank()) onOpenProfile(msg.senderId) }
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(170.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Color.Black),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (thumbBitmap != null) {
                                                Image(bitmap = thumbBitmap.asImageBitmap(), contentDescription = "Thumbnail video", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                            }
                                            Surface(shape = RoundedCornerShape(24.dp), color = Color.Black.copy(alpha = 0.45f)) {
                                                Icon(Icons.Default.PlayArrow, contentDescription = "Putar video", tint = Color.White, modifier = Modifier.padding(10.dp).size(28.dp))
                                            }
                                            val dur = mediaState.durationMs.takeIf { it > 0L } ?: com.sixcy.randooom.peer.MediaStorageHelper.getState(context, msg.id, "video").durationMs
                                            val label = when {
                                                localFile == null || (localFile != null && !localFile.exists()) -> "Mengunduh..."
                                                dur > 0L -> com.sixcy.randooom.peer.MediaStorageHelper.formatDuration(dur)
                                                else -> "Video"
                                            }
                                            Surface(shape = RoundedCornerShape(8.dp), color = Color.Black.copy(alpha = 0.55f), modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
                                                Text(label, color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                            }
                                        }
                                        Text(
                                            text = timeStr,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.align(Alignment.End).padding(top = 4.dp, end = 2.dp)
                                        )
                                    }
                                }
                            } else if (msg.type == "ping") {
                                Column(
                                    horizontalAlignment = if (isMe) Alignment.End else Alignment.Start
                                ) {
                                    Text(
                                        text = resolveName(msg.senderId).ifBlank { msg.senderName.ifBlank { "Pengguna" } },
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isMe) AuroraColors.Violet2 else AuroraColors.Cyan,
                                        modifier = Modifier.padding(bottom = 2.dp).clickable { if (msg.senderId.isNotBlank()) onOpenProfile(msg.senderId) }
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = Color(0xFFFFF8E1),
                                        border = BorderStroke(2.dp, Color(0xFFFFB300)),
                                        modifier = Modifier.widthIn(max = 280.dp)
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                            Text(
                                                text = msg.content,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = Color(0xFFE65100)
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = timeStr,
                                                fontSize = 10.sp,
                                                color = Color(0xFFF57C00),
                                                modifier = Modifier.align(Alignment.End)
                                            )
                                        }
                                    }
                                }
                            } else {
                                val isAiMsg = isAiChatMessage(msg.senderId)
                                Column(
                                    horizontalAlignment = if (isMe) Alignment.End else Alignment.Start
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.padding(bottom = 2.dp)
                                    ) {
                                        Text(
                                            text = if (isAiMsg) "@$AI_MENTION_HANDLE" else resolveName(msg.senderId).ifBlank { msg.senderName.ifBlank { "Pengguna" } },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = when {
                                                isAiMsg -> Color(0xFF38BDF8)
                                                isMe -> AuroraColors.Violet2
                                                else -> AuroraColors.Cyan
                                            },
                                            modifier = if (isAiMsg) Modifier else Modifier.clickable { if (msg.senderId.isNotBlank()) onOpenProfile(msg.senderId) }
                                        )
                                        if (isAiMsg) {
                                            Surface(
                                                color = Color(0xFF0B1957),
                                                shape = RoundedCornerShape(5.dp)
                                            ) {
                                                Text(
                                                    text = "AI",
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF93E2FF),
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                    AuroraMessageBubble(
                                        isOutgoing = isMe,
                                        text = msg.content,
                                        time = timeStr,
                                        msgStatus = msg.msgStatus,
                                        mentionPubkeys = msg.mentions,
                                        resolveName = resolveName,
                                        resolveUsername = resolveUsername,
                                        onMentionClick = onOpenProfile
                                    )
                                }
                            }

                            if (msg.reactions.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.padding(top = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    msg.reactions.values.map { ReactionEmojiResolver.resolve(it) }.groupingBy { it }.eachCount().forEach { (emoji, count) ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant
                                        ) {
                                            Text(
                                                text = if (count > 1) "$emoji $count" else emoji,
                                                fontSize = 11.sp,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (isMe) {
                            Spacer(modifier = Modifier.width(6.dp))
                            UserAvatar(
                                name = currentUser?.fullName ?: "Saya",
                                photoBase64 = currentUser?.photoBase64,
                                size = 28.dp,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
            if (isAiAnswering) {
                item(key = "chat_ai_answering") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF38BDF8)
                        )
                        Text(
                            text = "@$AI_MENTION_HANDLE sedang menjawab...",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        val actionMsg = selectedMessage
        if (actionMsg != null) {
            AlertDialog(
                onDismissRequest = { selectedMessage = null },
                containerColor = AuroraColors.Bg1,
                titleContentColor = AuroraColors.Ink,
                textContentColor = AuroraColors.Ink,
                shape = RoundedCornerShape(24.dp),
                title = { Text("Aksi Pesan", fontWeight = FontWeight.Bold, color = AuroraColors.Ink) },
                text = {
                    Column {
                        TextButton(
                            onClick = {
                                replyTo = actionMsg
                                selectedMessage = null
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = AuroraColors.Cyan)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Balas", fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(actionMsg.content))
                                selectedMessage = null
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = AuroraColors.Ink)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Salin", fontWeight = FontWeight.SemiBold)
                        }
                        if (actionMsg.type == "image" && actionMsg.content.startsWith("data:image")) {
                            TextButton(
                                onClick = {
                                    saveImageMessage(actionMsg)
                                    selectedMessage = null
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = AuroraColors.Teal)
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Simpan foto", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("👍", "❤️", "😂", "🔥", "😢").forEach { emoji ->
                                TextButton(onClick = {
                                    onSendReaction(actionMsg.id, emoji)
                                    selectedMessage = null
                                }) { Text(emoji, fontSize = 18.sp) }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(
                        onClick = { selectedMessage = null },
                        colors = ButtonDefaults.textButtonColors(contentColor = AuroraColors.Muted)
                    ) { Text("Tutup") }
                }
            )
        }

        if (showMediaPicker) {
            AlertDialog(
                onDismissRequest = { showMediaPicker = false },
                containerColor = Color(0xFF13183B),
                titleContentColor = AuroraColors.Ink,
                textContentColor = AuroraColors.Muted,
                iconContentColor = AuroraColors.Cyan,
                shape = RoundedCornerShape(24.dp),
                title = { Text("Kirim Foto / Video", fontWeight = FontWeight.Bold, color = AuroraColors.Ink) },
                text = { Text("Pilih sumber media untuk dikirim:", color = AuroraColors.Muted) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showMediaPicker = false
                            launchCamera(false)
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = AuroraColors.Cyan)
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Kamera Foto", fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(
                            onClick = {
                                showMediaPicker = false
                                launchCamera(true)
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = AuroraColors.Cyan)
                        ) {
                            Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Kamera Video", fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(
                            onClick = {
                                showMediaPicker = false
                                galleryLauncher.launch(arrayOf("image/*", "video/*"))
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = AuroraColors.Cyan)
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Galeri", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            )
        }

        if (replyTo != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Membalas ${replyTo?.senderName ?: ""}", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = AuroraColors.Cyan)
                    Text(replyTo?.content?.take(60) ?: "", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { replyTo = null }) { Text("Batal") }
            }
        }

        if (mediaError.isNotBlank()) {
            Text(
                text = mediaError,
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }

        com.sixcy.randooom.ai.SmartReplyRow(
            replies = smartReplies,
            isLoading = smartReplyLoading,
            error = smartReplyError,
            onSelectReply = { suggested ->
                inputText = suggested
                smartReplies = emptyList()
                smartReplyError = null
            },
            onRefresh = { requestSmartReplies() },
            onDismiss = {
                smartReplies = emptyList()
                smartReplyError = null
            }
        )

        // Bottom Input Row Footer
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = AuroraColors.FooterBg,
            contentColor = AuroraColors.FooterInk,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            border = BorderStroke(1.dp, AuroraColors.Line)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                if (mentionSuggestions.isNotEmpty()) {
                    Surface(color = AuroraColors.Glass2, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            mentionSuggestions.forEach { c ->
                                val isAiCand = isAiChatMessage(c.pubkey)
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { inputText = applyMentionCompletion(inputText, c) }.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isAiCand) {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = AuroraColors.Cyan,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "@$AI_MENTION_HANDLE",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = AuroraColors.Ink
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Surface(color = Color(0xFF0B1957), shape = RoundedCornerShape(5.dp)) {
                                            Text(
                                                text = "AI",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF93E2FF),
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                        Spacer(Modifier.width(6.dp))
                                        Text("Tanya AI", fontSize = 11.sp, color = AuroraColors.Muted)
                                    } else {
                                        Text(c.displayName.ifBlank { c.username.ifBlank { c.pubkey.take(10) } }, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = AuroraColors.Ink)
                                        if (c.username.isNotBlank()) {
                                            Spacer(Modifier.width(6.dp))
                                            Text("@${c.username.removePrefix("@")}", fontSize = 12.sp, color = AuroraColors.Cyan)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            Row(
                modifier = Modifier
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { showMediaPicker = true }) {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = "Kamera / Galeri",
                        tint = AuroraColors.FooterInk
                    )
                }

                IconButton(onClick = onSendPing) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = "Ping",
                        tint = Color(0xFFFFC107)
                    )
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Chat Randooom...") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    shape = RoundedCornerShape(24.dp),
                    maxLines = 3
                )

                IconButton(
                    onClick = {
                        val text = inputText.trim()
                        if (text.isNotEmpty()) {
                            val rId = replyTo?.id
                            val rName = replyTo?.senderName
                            val rContent = replyTo?.content
                            val ok = onSendMessage(text, rId, rName, rContent)
                            if (ok) {
                                inputText = ""
                                replyTo = null
                                if (onAskAi != null && containsAiChatMention(text)) {
                                    isAiAnswering = true
                                    onAskAi(text, currentUser?.fullName, text) { err ->
                                        isAiAnswering = false
                                        if (!err.isNullOrBlank()) {
                                            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.primary)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Kirim",
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
            }
        }

        if (fullScreenImageBase64 != null) {
            FullScreenImageViewer(
                imageSource = fullScreenImageBase64!!,
                onDismiss = { fullScreenImageBase64 = null },
                onSave = {
                    val msg = selectedMessage ?: PeerMessage(type = "image", content = fullScreenImageBase64!!, senderId = "", senderName = "")
                    saveImageMessage(msg)
                }
            )
        }
    }
}
