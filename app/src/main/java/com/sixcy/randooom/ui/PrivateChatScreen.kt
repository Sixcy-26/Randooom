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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import com.sixcy.randooom.peer.ProfilePhotoHelper
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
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
    onUnblockUser: () -> Unit = {}
) {
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var selectedMessage by remember { mutableStateOf<PeerMessage?>(null) }
    var replyTo by remember { mutableStateOf<PeerMessage?>(null) }
    var showMediaPicker by remember { mutableStateOf(false) }
    var pendingPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingVideoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCameraIsVideo by remember { mutableStateOf(false) }
    var cameraPermissionRetryTick by remember { mutableStateOf(0) }
    var fullScreenImageBase64 by remember { mutableStateOf<String?>(null) }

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
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isPreparingMedia = true
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val type = context.contentResolver.getType(uri) ?: ""
                    when {
                        type.startsWith("image/") -> {
                            val prepared = ChatMediaPreparer.prepareImageFromUri(context, uri)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                onSendAttachment("image", prepared.dataUri)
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
    fun saveImageMessage(msg: PeerMessage) {
        try {
            if (!msg.content.startsWith("data:image")) {
                Toast.makeText(context, "Bukan foto.", Toast.LENGTH_SHORT).show()
                return
            }
            val base64 = msg.content.substringAfter(",", "")
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bitmap == null) {
                Toast.makeText(context, "Gagal membaca foto.", Toast.LENGTH_SHORT).show()
                return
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
                Toast.makeText(context, "Gagal menyimpan foto.", Toast.LENGTH_SHORT).show()
                return
            }
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            Toast.makeText(context, "Foto disimpan ke Galeri.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(context, "Gagal menyimpan foto: ${e.message ?: "error"}", Toast.LENGTH_SHORT).show()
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
                        val finalStatus = if (isDirectP2pConnected && statusState == OnlineStatusState.OFFLINE) {
                            OnlineStatusState.ONLINE_FOREGROUND
                        } else {
                            statusState
                        }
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
                        Column(modifier = Modifier.clickable { onOpenProfile(friend.id) }) {
                            Text(
                                text = friend.fullName,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = AuroraColors.HeaderInk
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
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(imageVector = Icons.Default.MoreVert, contentDescription = "Opsi chat", tint = AuroraColors.HeaderInk)
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(text = { Text("Panggilan Suara") }, leadingIcon = { Icon(Icons.Default.Call, contentDescription = null) }, onClick = { showMenu = false; onStartCall(false) })
                            DropdownMenuItem(text = { Text("Panggilan Video") }, leadingIcon = { Icon(Icons.Default.Videocam, contentDescription = null) }, onClick = { showMenu = false; onStartCall(true) })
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
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(messages) { msg ->
                    val isMe = msg.senderId == currentUser?.id

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isMe) Arrangement.End else Arrangement.Start,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        if (!isMe) {
                            UserAvatar(
                                name = friend.fullName,
                                photoBase64 = friend.photoBase64,
                                size = 28.dp,
                                fontSize = 11.sp
                            )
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

                            if (msg.type == "image" && msg.content.startsWith("data:image")) {
                                val bytes = remember(msg.id) {
                                    runCatching {
                                        val base64 = msg.content.substringAfter(",", "")
                                        Base64.decode(base64, Base64.DEFAULT)
                                    }.getOrNull()
                                }
                                val bitmap = remember(msg.id) { bytes?.let { ProfilePhotoHelper.decodeSampledBitmap(it, 400) } }
                                val isFailedOutgoing = isMe && (msg.outgoingMediaState == "FAILED_UPLOAD" || msg.outgoingMediaState == "FAILED_SEND")
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isMe) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .widthIn(max = 260.dp)
                                        .clickable {
                                            if (isFailedOutgoing) onRetryMedia(msg.id) else fullScreenImageBase64 = msg.content
                                        }
                                ) {
                                    Column(modifier = Modifier.padding(6.dp)) {
                                        Box(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(10.dp))) {
                                            if (bitmap != null) {
                                                Image(
                                                    bitmap = bitmap.asImageBitmap(),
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
                                        com.sixcy.randooom.peer.MediaStorageHelper.ensureLocalMediaFile(context, msg.id, "video", msg.content)
                                    }
                                }
                                val localFile = remember(msg.id, msg.content, mediaState.status) { com.sixcy.randooom.peer.MediaStorageHelper.getLocalFile(context, msg.id, "video", msg.content) }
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
                                                    val file = com.sixcy.randooom.peer.MediaStorageHelper.ensureLocalMediaFile(context, msg.id, "video", msg.content)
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
                            } else {
                                AuroraMessageBubble(
                                    isOutgoing = isMe,
                                    text = msg.content,
                                    time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestamp)),
                                    msgStatus = msg.msgStatus
                                )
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

            // Input Row Footer
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = AuroraColors.FooterBg,
                contentColor = AuroraColors.FooterInk,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                border = BorderStroke(1.dp, AuroraColors.Line)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    var lastPingAt by remember { mutableStateOf(0L) }
                    IconButton(onClick = { showMediaPicker = true }) {
                        Icon(
                            imageVector = Icons.Default.CameraAlt,
                            contentDescription = "Buka Kamera",
                            tint = AuroraColors.FooterInk
                        )
                    }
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

                    OutlinedTextField(
                        value = inputText,
                        onValueChange = {
                            inputText = it
                            onTypingChanged(it.isNotEmpty())
                        },
                        placeholder = { Text("Ketik pesan pribadi...") },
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
                            if (inputText.trim().isNotEmpty()) {
                                onSendMessage(inputText, replyTo?.id, replyTo?.senderName, replyTo?.content)
                                inputText = ""
                                replyTo = null
                                onTypingChanged(false)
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
                imageBase64 = fullScreenImageBase64!!,
                onDismiss = { fullScreenImageBase64 = null },
                onSave = {
                    val msg = selectedMessage ?: PeerMessage(type = "image", content = fullScreenImageBase64!!, senderId = "", senderName = "")
                    saveImageMessage(msg)
                }
            )
        }
    }
}
