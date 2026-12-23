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
import androidx.compose.material.icons.filled.PhotoCamera
import com.sixcy.randooom.peer.ProfilePhotoHelper
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PrivateChatScreen(
    currentUser: PeerUser?,
    friend: PeerUser,
    messages: List<PeerMessage>,
    isTyping: Boolean,
    isDirectP2pConnected: Boolean = false,
    onBack: () -> Unit,
    onSendMessage: (String, String?, String?, String?) -> Unit,
    onSendPing: () -> Unit,
    onSendReaction: (String, String) -> Unit = { _, _ -> },
    onTypingChanged: (Boolean) -> Unit,
    onMarkAsRead: () -> Unit,
    onStartCall: (Boolean) -> Unit = {},
    onSendAttachment: (String, String) -> Unit = { _, _ -> },
    onClearChat: () -> Unit = {},
    onBlockUser: () -> Unit = {}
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

    val takePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingPhotoUri
        if (success && uri != null) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                val bytes = input?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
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
            try {
                val input = context.contentResolver.openInputStream(uri)
                val bytes = input?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    onSendAttachment("video", "data:video/mp4;base64,$base64")
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Gagal mengirim video: ${e.message}", Toast.LENGTH_SHORT).show()
            }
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
                    if (bytes != null && bytes.isNotEmpty()) {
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
                    val input = context.contentResolver.openInputStream(uri)
                    val bytes = input?.use { it.readBytes() }
                    if (bytes != null && bytes.isNotEmpty()) {
                        val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        onSendAttachment("video", "data:video/mp4;base64,$base64")
                    }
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
            title = { Text("Blokir Teman", fontWeight = FontWeight.Bold) },
            text = { Text("Blokir ${friend.fullName}? Dia akan hilang dari daftar teman dan tidak bisa mengirim pesan ke Anda.") },
            confirmButton = {
                Button(onClick = { showBlockDialog = false; onBlockUser() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text("Blokir")
                }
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
                        UserAvatar(
                            name = friend.fullName,
                            photoBase64 = friend.photoBase64,
                            size = 36.dp,
                            fontSize = 14.sp,
                            onlineStatus = finalStatus
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = friend.name,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = AuroraColors.HeaderInk
                            )
                            val subtitleText = when {
                                isTyping -> "Sedang mengetik..."
                                else -> "${finalStatus.label} • \"${friend.statusMessage}\""
                            }
                            val subtitleColor = when {
                                isTyping -> Color(0xFFFF9800)
                                else -> finalStatus.color
                            }
                            Text(
                                text = subtitleText,
                                fontSize = 10.sp,
                                color = subtitleColor
                            )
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
                    IconButton(onClick = { onStartCall(false) }) {
                        Icon(
                            imageVector = Icons.Default.Call,
                            contentDescription = "Telepon",
                            tint = AuroraColors.Cyan
                        )
                    }
                    IconButton(onClick = { onStartCall(true) }) {
                        Icon(
                            imageVector = Icons.Default.Videocam,
                            contentDescription = "Video Call",
                            tint = AuroraColors.Cyan
                        )
                    }
                    // BBM Ping! Button
                    IconButton(onClick = onSendPing) {
                        Icon(
                            imageVector = Icons.Default.FlashOn,
                            contentDescription = "Kirim Ping!",
                            tint = Color(0xFFFFC107)
                        )
                    }
                    // Clear Chat
                    IconButton(onClick = { showBlockDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Block,
                            contentDescription = "Blokir",
                            tint = AuroraColors.Coral
                        )
                    }
                    IconButton(onClick = { showClearDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "Bersihkan Chat",
                            tint = AuroraColors.HeaderInk
                        )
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
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isMe) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .widthIn(max = 260.dp)
                                        .clickable { fullScreenImageBase64 = msg.content }
                                ) {
                                    Column(modifier = Modifier.padding(6.dp)) {
                                        if (bitmap != null) {
                                            Image(
                                                bitmap = bitmap.asImageBitmap(),
                                                contentDescription = "Gambar",
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 260.dp)
                                                    .clip(RoundedCornerShape(10.dp)),
                                                contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Text("ðŸ–¼ï¸ Gambar", fontSize = 13.sp)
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
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isMe) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .widthIn(max = 260.dp)
                                        .combinedClickable(
                                            onClick = {
                                                runCatching {
                                                    val localUri = com.sixcy.randooom.peer.MediaStorageHelper.getOrSaveLocalMediaUri(context, msg.id, "video", msg.content)
                                                    if (localUri != null) {
                                                        playingVideoUri = localUri
                                                    } else {
                                                        Toast.makeText(context, "Tidak dapat memutar video.", Toast.LENGTH_SHORT).show()
                                                    }
                                                }.onFailure {
                                                    Toast.makeText(context, "Tidak dapat memutar video.", Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            onLongClick = { selectedMessage = msg }
                                        )
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("🎥 Video (ketuk untuk buka)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(
                                            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestamp)),
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.align(Alignment.End).padding(top = 4.dp)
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
                                    msg.reactions.values.groupingBy { it }.eachCount().forEach { (emoji, count) ->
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
                                listOf("ðŸ‘", "â¤ï¸", "ðŸ˜‚", "ðŸ”¥", "ðŸ˜®").forEach { emoji ->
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
                    IconButton(onClick = { showMediaPicker = true }) {
                        Icon(
                            imageVector = Icons.Default.CameraAlt,
                            contentDescription = "Lampiran",
                            tint = AuroraColors.FooterInk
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
