package com.sixcy.randooom.ui

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaRecorder
import android.media.MediaPlayer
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import com.sixcy.randooom.peer.ProfilePhotoHelper
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.launch
import java.io.File
import androidx.compose.runtime.*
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
import com.sixcy.randooom.peer.PeerMessage
import com.sixcy.randooom.peer.PeerUser
import com.sixcy.randooom.peer.OnlineStatusState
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
fun PrivateChatScreen(
    currentUser: PeerUser?,
    friend: PeerUser,
    messages: List<PeerMessage>,
    isTyping: Boolean,
    isDirectP2pConnected: Boolean = false,
    isBlocked: Boolean = false,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit = {},
    onSendMessage: (String, String?, String?, String?) -> Unit,
    onSendPing: () -> Unit,
    onSendReaction: (String, String) -> Unit = { _, _ -> },
    onTypingChanged: (Boolean) -> Unit,
    onMarkAsRead: () -> Unit,
    onStartCall: (Boolean) -> Unit = {},
    onSendAttachment: (String, String) -> Unit = { _, _ -> },
    onRetryMedia: (String) -> Unit = {},
    onClearChat: () -> Unit = {},
    onBlockUser: () -> Unit = {},
    onUnblockUser: () -> Unit = {},
    onSetDisappearingDuration: (Long) -> Unit = {},
    onAskAi: ((String, String?, String?, (String?) -> Unit) -> Unit)? = null
) {
    var inputText by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var isAiAnswering by remember { mutableStateOf(false) }
    val mentionCandidates = remember(friend, currentUser) {
        listOfNotNull(
            peerToMentionCandidate(friend),
            currentUser?.let { peerToMentionCandidate(it) }
        ).distinctBy { normalizeMentionKey(it.pubkey) }
    }
    val mentionQuery = activeMentionQuery(inputText)
    val mentionSuggestions = remember(mentionQuery, mentionCandidates, onAskAi) {
        filterMentionSuggestions(
            query = mentionQuery,
            candidates = mentionCandidates,
            includeAi = onAskAi != null
        )
    }
    val resolveMentionName: (String) -> String = { pk ->
        when {
            isAiChatMessage(pk) -> "@$AI_MENTION_HANDLE"
            pk.equals(friend.id, true) -> friend.fullName.ifBlank { friend.username }
            pk.equals(currentUser?.id, true) -> currentUser?.fullName.orEmpty()
            else -> pk.take(10)
        }
    }
    val resolveMentionUsername: (String) -> String = { pk ->
        when {
            isAiChatMessage(pk) -> AI_MENTION_HANDLE
            pk.equals(friend.id, true) -> friend.username
            pk.equals(currentUser?.id, true) -> currentUser?.username.orEmpty()
            else -> ""
        }
    }
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var selectedMessage by remember { mutableStateOf<PeerMessage?>(null) }
    var replyTo by remember { mutableStateOf<PeerMessage?>(null) }
    val geminiClient = remember { com.sixcy.randooom.ai.GeminiClient() }
    var showSummaryDialog by remember { mutableStateOf(false) }
    var summaryLoading by remember { mutableStateOf(false) }
    var summaryText by remember { mutableStateOf<String?>(null) }
    var summaryError by remember { mutableStateOf<String?>(null) }
    var smartReplies by remember { mutableStateOf<List<String>>(emptyList()) }
    var smartReplyLoading by remember { mutableStateOf(false) }
    var smartReplyError by remember { mutableStateOf<String?>(null) }
    var showMediaPicker by remember { mutableStateOf(false) }
    var pendingPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingVideoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCameraIsVideo by remember { mutableStateOf(false) }
    var cameraPermissionRetryTick by remember { mutableStateOf(0) }
    var fullScreenImageBase64 by remember { mutableStateOf<String?>(null) }
    var audioRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var audioRecordingFile by remember { mutableStateOf<File?>(null) }
    var isRecordingAudio by remember { mutableStateOf(false) }
    var playingAudioId by remember { mutableStateOf<String?>(null) }
    var audioPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    val visibleMessages = remember(messages, searchQuery) {
        val query = searchQuery.trim().lowercase()
        val active = messages.filter { it.expiresAt <= 0L || it.expiresAt > System.currentTimeMillis() }
        if (query.isBlank()) active else active.filter { message ->
            message.content.lowercase().contains(query) ||
                message.senderName.lowercase().contains(query) ||
                message.replyToContent.orEmpty().lowercase().contains(query)
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            cameraPermissionRetryTick++
        } else {
            Toast.makeText(context, "Izin kamera diperlukan.", Toast.LENGTH_SHORT).show()
        }
    }

    val scope = rememberCoroutineScope()
    val audioPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val file = File(context.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
            runCatching {
                context.cacheDir.mkdirs()
                MediaRecorder().apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioEncodingBitRate(128000)
                    setAudioSamplingRate(44100)
                    setOutputFile(file.absolutePath)
                    prepare()
                    start()
                }.also { audioRecorder = it; audioRecordingFile = file; isRecordingAudio = true }
            }.onFailure { error ->
                audioRecorder = null
                audioRecordingFile = null
                isRecordingAudio = false
                Toast.makeText(context, "Gagal memulai rekaman: ${error.message ?: "mikrofon tidak tersedia"}", Toast.LENGTH_LONG).show()
            }
        } else Toast.makeText(context, "Izin mikrofon diperlukan untuk merekam suara.", Toast.LENGTH_LONG).show()
    }
    fun toggleAudioRecording() {
        if (isRecordingAudio) {
            val recorder = audioRecorder
            val file = audioRecordingFile
            runCatching { recorder?.stop() }
            recorder?.release()
            audioRecorder = null
            audioRecordingFile = null
            isRecordingAudio = false
            if (file != null && file.length() > 0) onSendAttachment("audio", file.absolutePath)
        } else {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    var isPreparingMedia by remember { mutableStateOf(false) }

    val takePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingPhotoUri
        pendingPhotoUri = null
        if (success && uri != null) {
            isPreparingMedia = true
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val prepared = ChatMediaPreparer.prepareImageFromUri(context, uri)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onSendAttachment("image", prepared.dataUri)
                    }
                }.onFailure { e ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        Toast.makeText(context, e.message ?: "Gagal memproses foto", Toast.LENGTH_SHORT).show()
                    }
                }
                runCatching { context.contentResolver.delete(uri, null, null) }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { isPreparingMedia = false }
            }
        } else if (uri != null) {
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
    }

    val recordVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CaptureVideo()
    ) { success ->
        val uri = pendingVideoUri
        pendingVideoUri = null
        if (success && uri != null) {
            isPreparingMedia = true
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val prepared = ChatMediaPreparer.prepareVideoFromUri(context, uri)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onSendAttachment("video", prepared.uriString)
                    }
                }.onFailure { e ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        Toast.makeText(context, e.message ?: "Gagal memproses video", Toast.LENGTH_SHORT).show()
                    }
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { isPreparingMedia = false }
            }
        } else if (uri != null) {
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            isPreparingMedia = true
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val type = context.contentResolver.getType(uri) ?: ""
                    when {
                        type.startsWith("image/") -> {
                            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            if (bytes == null || bytes.isEmpty()) throw IllegalStateException("Tidak bisa membaca foto")
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                                throw IllegalStateException("Format foto tidak valid")
                            }
                            val maxDimension = 1280
                            var sample = 1
                            while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) {
                                sample *= 2
                            }
                            val options = BitmapFactory.Options().apply {
                                inSampleSize = sample
                                inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                            }
                            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                                ?: throw IllegalStateException("Tidak bisa membaca foto")
                            val out = ByteArrayOutputStream()
                            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out)
                            bitmap.recycle()
                            val resizedBytes = out.toByteArray()
                            val dataUri = "data:image/jpeg;base64," + Base64.encodeToString(resizedBytes, Base64.NO_WRAP)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                onSendAttachment("image", dataUri)
                            }
                        }
                        type.startsWith("video/") -> {
                            val prepared = ChatMediaPreparer.prepareVideoFromUri(context, uri)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                onSendAttachment("video", prepared.uriString)
                            }
                        }
                        else -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            Toast.makeText(context, "Pilih foto atau video.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.onFailure { e ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        Toast.makeText(context, e.message ?: "Gagal membuka media", Toast.LENGTH_SHORT).show()
                    }
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { isPreparingMedia = false }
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
            val suffix = if (isVideo) ".mp4" else ".jpg"
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File(dir, "capture_${System.currentTimeMillis()}$suffix")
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
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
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

    LaunchedEffect(Unit) {
        onMarkAsRead()
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
            onMarkAsRead()
        }
    }

    var showClearDialog by remember { mutableStateOf(false) }
    var showBlockDialog by remember { mutableStateOf(false) }
    var playingVideoUri by remember { mutableStateOf<Uri?>(null) }
    playingVideoUri?.let { uri ->
        VideoPlayerDialog(uri = uri, onDismiss = { playingVideoUri = null })
    }
    if (showBlockDialog) {
        AlertDialog(
            onDismissRequest = { showBlockDialog = false },
            title = { Text(if (isBlocked) "Buka Blokir Pengguna" else "Blokir Pengguna", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (isBlocked) "Buka blokir ${friend.fullName}? Anda akan bisa menerima pesan/panggilan lagi dari pengguna ini."
                    else "Blokir ${friend.fullName}? Pengguna ini akan diblokir dan tidak bisa mengganggu Anda."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBlockDialog = false
                        if (isBlocked) onUnblockUser() else onBlockUser()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text(if (isBlocked) "Buka Blokir" else "Blokir") }
            },
            dismissButton = { TextButton(onClick = { showBlockDialog = false }) { Text("Batal") } }
        )
    }
    fun requestSummary() {
        showSummaryDialog = true
        summaryLoading = true
        summaryText = null
        summaryError = null
        scope.launch {
            geminiClient.summarizeMessages(
                chatTitle = friend.fullName.ifBlank { friend.username.ifBlank { "Chat Pribadi" } },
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
        scope.launch {
            geminiClient.suggestReplies(
                chatTitle = friend.fullName.ifBlank { friend.username.ifBlank { "Chat Pribadi" } },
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
            chatTitle = friend.fullName.ifBlank { friend.username.ifBlank { "Chat Pribadi" } },
            isLoading = summaryLoading,
            summary = summaryText,
            error = summaryError,
            onRetry = { requestSummary() },
            onDismiss = { showSummaryDialog = false }
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Bersihkan Chat", fontWeight = FontWeight.Bold) },
            text = { Text("Hapus semua pesan dalam percakapan ini?") },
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val statusState = friend.resolveOnlineState(isRelayConnected = true)
                        val finalStatus = statusState
                        Box(modifier = Modifier.clickable { onOpenProfile(friend.id) }) {
                            UserAvatar(
                                name = friend.fullName,
                                photoBase64 = friend.photoBase64,
                                size = 36.dp,
                                fontSize = 14.sp,
                                onlineStatus = finalStatus
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f, fill = false).clickable { onOpenProfile(friend.id) }) {
                            Text(
                                text = friend.fullName,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = AuroraColors.HeaderInk,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                            if (isTyping) {
                                Text(
                                    text = "Sedang mengetik...",
                                    fontSize = 10.sp,
                                    color = Color(0xFFFF9800)
                                )
                            } else {
                                Text(text = finalStatus.label, fontSize = 10.sp, lineHeight = 12.sp, color = finalStatus.color)
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Kembali",
                            tint = AuroraColors.HeaderInk
                        )
                    }
                },
                actions = {
                    var showMenu by remember { mutableStateOf(false) }
                    var lastPingAt by remember { mutableStateOf(0L) }
                    IconButton(onClick = {
                        val now = System.currentTimeMillis()
                        if (now - lastPingAt < 3000L) {
                            Toast.makeText(context, "Tunggu sebentar sebelum kirim ping lagi", Toast.LENGTH_SHORT).show()
                        } else {
                            lastPingAt = now
                            onSendPing()
                        }
                    }) {
                        Icon(
                            imageVector = Icons.Default.FlashOn,
                            contentDescription = "Kirim Ping",
                            tint = Color(0xFFFFC107)
                        )
                    }
                    IconButton(onClick = { requestSmartReplies() }) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Saran balasan AI",
                            tint = if (LocalThemePalette.current.hasGradients) AuroraColors.Cyan else AuroraColors.HeaderInk
                        )
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(imageVector = Icons.Default.MoreVert, contentDescription = "Opsi chat", tint = AuroraColors.HeaderInk)
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(text = { Text("Panggilan Suara") }, leadingIcon = { Icon(Icons.Default.Call, contentDescription = null) }, onClick = { showMenu = false; onStartCall(false) })
                            DropdownMenuItem(text = { Text("Panggilan Video") }, leadingIcon = { Icon(Icons.Default.Videocam, contentDescription = null) }, onClick = { showMenu = false; onStartCall(true) })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Ringkas Chat (AI)") }, leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AuroraColors.Cyan) }, onClick = { showMenu = false; requestSummary() })
                            DropdownMenuItem(text = { Text("Saran Balasan (AI)") }, leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = AuroraColors.Violet) }, onClick = { showMenu = false; requestSmartReplies() })
                            DropdownMenuItem(text = { Text("Cari Pesan") }, leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }, onClick = { showMenu = false; searchQuery = " " })
                            DropdownMenuItem(text = { Text("Pesan Sementara: 24 jam") }, onClick = { showMenu = false; onSetDisappearingDuration(24 * 60 * 60 * 1000L) })
                            DropdownMenuItem(text = { Text("Matikan Pesan Sementara") }, onClick = { showMenu = false; onSetDisappearingDuration(0L) })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text(if (isBlocked) "Buka Blokir Pengguna" else "Blokir Pengguna", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Default.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error) }, onClick = { showMenu = false; showBlockDialog = true })
                            DropdownMenuItem(text = { Text("Hapus Chat", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = MaterialTheme.colorScheme.error) }, onClick = { showMenu = false; showClearDialog = true })
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AuroraColors.HeaderBg,
                    titleContentColor = AuroraColors.HeaderInk,
                    actionIconContentColor = AuroraColors.HeaderInk,
                    navigationIconContentColor = AuroraColors.HeaderInk
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
        ) {
            if (searchQuery.isNotBlank()) {
                OutlinedTextField(
                    value = searchQuery.trimStart(),
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    singleLine = true,
                    label = { Text("Cari pesan") },
                    trailingIcon = {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Tutup pencarian")
                        }
                    }
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(visibleMessages) { msg ->
                    val isMe = msg.senderId == currentUser?.id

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
                                        .clip(CircleShape)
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
                                UserAvatar(
                                    name = friend.fullName,
                                    photoBase64 = friend.photoBase64,
                                    size = 28.dp,
                                    fontSize = 11.sp
                                )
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
                                val isFailedOutgoing = isMe && (msg.outgoingMediaState == "FAILED_UPLOAD" || msg.outgoingMediaState == "FAILED_SEND")
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isMe) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .widthIn(max = 260.dp)
                                        .clickable {
                                            if (isFailedOutgoing) onRetryMedia(msg.id) else fullScreenImageBase64 = imageSource
                                        }
                                ) {
                                    Column(modifier = Modifier.padding(6.dp)) {
                                        Box(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(10.dp))) {
                                            val bmp = bitmap
                                            if (bmp != null) {
                                                Image(
                                                    bitmap = bmp.asImageBitmap(),
                                                    contentDescription = "Gambar",
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(max = 260.dp),
                                                    contentScale = ContentScale.Crop
                                                )
                                            } else {
                                                Text("Gambar", fontSize = 13.sp, modifier = Modifier.padding(16.dp))
                                            }
                                            if (isMe) {
                                                OutgoingMediaStatusOverlay(
                                                    state = msg.outgoingMediaState,
                                                    error = msg.mediaError,
                                                    onRetry = { onRetryMedia(msg.id) }
                                                )
                                            }
                                        }
                                        Text(
                                            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestamp)),
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.align(Alignment.End).padding(top = 4.dp)
                                        )
                                    }
                                }
                            } else if (msg.type == "video") {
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
                                    Column(modifier = Modifier.padding(6.dp)) {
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
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = Color.Black.copy(alpha = 0.55f),
                                                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                                            ) {
                                                Text(label, color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                            }
                                        }
                                        Text(
                                            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestamp)),
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.align(Alignment.End).padding(top = 4.dp, end = 2.dp)
                                        )
                                    }
                                }
                            } else if (msg.type == "audio") {
                                val audioSource = resolveMediaSource(msg)
                                Surface(shape = RoundedCornerShape(14.dp), color = if (isMe) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.widthIn(max = 260.dp).clickable {
                                        if (playingAudioId == msg.id) {
                                            audioPlayer?.stop(); audioPlayer?.release(); audioPlayer = null; playingAudioId = null
                                        } else runCatching {
                                            audioPlayer?.release()
                                            MediaPlayer().apply {
                                                if (audioSource.startsWith("content://") || audioSource.startsWith("file://")) setDataSource(context, Uri.parse(audioSource)) else setDataSource(audioSource)
                                                prepare(); start(); setOnCompletionListener { playingAudioId = null; release() }
                                            }.also { audioPlayer = it; playingAudioId = msg.id }
                                        }.onFailure { Toast.makeText(context, "Audio belum siap diputar", Toast.LENGTH_SHORT).show() }
                                    }) {
                                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(if (playingAudioId == msg.id) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = "Putar voice message")
                                        Spacer(Modifier.width(8.dp)); Text(if (playingAudioId == msg.id) "Memutar voice message" else "Voice message")
                                    }
                                }
                            } else {
                                val isAiMsg = isAiChatMessage(msg.senderId)
                                Column(horizontalAlignment = if (isMe) Alignment.End else Alignment.Start) {
                                    if (isAiMsg) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            modifier = Modifier.padding(bottom = 2.dp)
                                        ) {
                                            Text(
                                                text = "@$AI_MENTION_HANDLE",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF38BDF8)
                                            )
                                            Surface(color = Color(0xFF0B1957), shape = RoundedCornerShape(5.dp)) {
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
                                        time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestamp)),
                                        msgStatus = msg.msgStatus,
                                        mentionPubkeys = msg.mentions,
                                        resolveName = resolveMentionName,
                                        resolveUsername = resolveMentionUsername,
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
                if (isAiAnswering) {
                    item(key = "private_ai_answering") {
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
                                    galleryLauncher.launch(
                            androidx.activity.result.PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.ImageAndVideo
                            )
                        )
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

            com.sixcy.randooom.ai.SmartReplyRow(
                replies = smartReplies,
                isLoading = smartReplyLoading,
                error = smartReplyError,
                onSelectReply = { suggested ->
                    inputText = suggested
                    onTypingChanged(true)
                    smartReplies = emptyList()
                    smartReplyError = null
                },
                onRefresh = { requestSmartReplies() },
                onDismiss = {
                    smartReplies = emptyList()
                    smartReplyError = null
                }
            )

            // Input Row Footer
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = AuroraColors.FooterBg,
                contentColor = AuroraColors.FooterInk,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                border = BorderStroke(1.dp, AuroraColors.Line)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    if (mentionSuggestions.isNotEmpty()) {
                        Surface(
                            color = AuroraColors.Glass2,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                        ) {
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                mentionSuggestions.forEach { c ->
                                    val isAiCand = isAiChatMessage(c.pubkey)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                inputText = applyMentionCompletion(inputText, c)
                                                onTypingChanged(true)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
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
                                            Text(
                                                text = c.displayName.ifBlank { c.username.ifBlank { c.pubkey.take(10) } },
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp,
                                                color = AuroraColors.Ink
                                            )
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
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { showMediaPicker = true }) {
                            Icon(
                                imageVector = Icons.Default.CameraAlt,
                                contentDescription = "Buka Kamera",
                                tint = AuroraColors.FooterInk
                            )
                        }
                        IconButton(onClick = { toggleAudioRecording() }) {
                            Icon(imageVector = Icons.Default.Mic, contentDescription = if (isRecordingAudio) "Berhenti merekam" else "Rekam suara", tint = if (isRecordingAudio) AuroraColors.Red else AuroraColors.FooterInk)
                        }
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = {
                                inputText = it
                                onTypingChanged(it.isNotEmpty())
                            },
                            placeholder = { Text("Ketik pesan atau @randooomAI...") },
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
                                    onSendMessage(text, replyTo?.id, replyTo?.senderName, replyTo?.content)
                                    inputText = ""
                                    replyTo = null
                                    onTypingChanged(false)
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
