package com.sixcy.randooom.feed

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.ui.AuroraColors
import com.sixcy.randooom.ui.AuroraCard
import com.sixcy.randooom.ui.FullScreenImageViewer
import com.sixcy.randooom.peer.ProfilePhotoHelper
import com.sixcy.randooom.ui.UserAvatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedContent(
    modifier: Modifier = Modifier,
    filter: FeedFilter,
    state: FeedUiState,
    myPubkey: String,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenComposer: () -> Unit,
    onCloseComposer: () -> Unit,
    onComposerTextChange: (String) -> Unit,
    onComposerImageChange: (String?) -> Unit,
    onSendPost: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onCloseDetail: () -> Unit,
    onReplyTextChange: (String) -> Unit,
    onSendReply: (FeedPost) -> Unit,
    onToggleLike: (FeedPost) -> Unit,
    onDeletePost: (FeedPost) -> Unit,
    onDeleteReply: (FeedReply) -> Unit,
    onReportAndBlock: (targetEventId: String, targetPubkey: String, reasonCode: String) -> Unit,
    onClearMessage: () -> Unit,
    onOpenProfile: (String) -> Unit = {},
    resolveName: (String) -> String,
    resolveUsername: (String) -> String,
    resolvePhoto: (String) -> String?,
    emptyTitle: String,
    emptyBody: String
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var fullScreenImage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.error) {
        state.error?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            onClearMessage()
        }
    }
    LaunchedEffect(state.infoMessage) {
        state.infoMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            onClearMessage()
        }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= (state.posts.size - 3).coerceAtLeast(0)
        }
    }
    LaunchedEffect(shouldLoadMore, state.posts.size, state.canLoadMore, state.isLoadingMore) {
        if (shouldLoadMore && state.canLoadMore && !state.isLoadingMore && state.posts.isNotEmpty()) {
            onLoadMore()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (filter) {
                        FeedFilter.PUBLIC -> "Postingan terbaru"
                        FeedFilter.FRIENDS -> "Postingan teman"
                        FeedFilter.MINE -> "Postingan saya"
                    },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefresh, enabled = !state.isRefreshing) {
                    Icon(Icons.Default.Refresh, contentDescription = "Muat ulang")
                }
            }

            if (state.isRefreshing && state.posts.isEmpty()) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (state.posts.isEmpty() && !state.isRefreshing) {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(emptyTitle, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(emptyBody, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(onClick = onRefresh) { Text("Coba Lagi") }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 96.dp, top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.posts, key = { it.id }) { post ->
                        FeedPostCard(
                            post = post,
                            resolveName = resolveName,
                            resolveUsername = resolveUsername,
                            resolvePhoto = resolvePhoto,
                            onOpen = { onOpenDetail(post.id) },
                            onOpenProfile = onOpenProfile,
                            onOpenImage = { fullScreenImage = it },
                            onLike = { onToggleLike(post) },
                            onDelete = { onDeletePost(post) },
                            onReportAndBlock = { reason -> onReportAndBlock(post.id, post.pubkey, reason) }
                        )
                    }
                    if (state.isLoadingMore) {
                        item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(modifier = Modifier.size(24.dp)) } }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onOpenComposer,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            containerColor = MaterialTheme.colorScheme.primary
        ) {
            Icon(Icons.Default.Add, contentDescription = "Tulis postingan")
        }
    }

    if (state.composerOpen) {
        FeedComposerSheet(
            title = "Tulis Postingan",
            text = state.composerText,
            imageDataUrl = state.composerImageDataUrl,
            isSending = state.isSending,
            onTextChange = onComposerTextChange,
            onImageChange = onComposerImageChange,
            onDismiss = onCloseComposer,
            onSend = onSendPost
        )
    }

    val selectedPost = state.selectedPostId?.let { id -> state.posts.firstOrNull { it.id == id } }
    if (state.selectedPostId != null && selectedPost != null) {
        FeedDetailSheet(
            post = selectedPost,
            replies = state.replies,
            isLoadingReplies = state.isLoadingReplies,
            replyText = state.replyText,
            isSendingReply = state.isSendingReply,
            isAiReplying = state.isAiReplying,
            onDismiss = onCloseDetail,
            onReplyTextChange = onReplyTextChange,
            onSendReply = { onSendReply(selectedPost) },
            onToggleLike = { onToggleLike(selectedPost) },
            onDeletePost = { onDeletePost(selectedPost); onCloseDetail() },
            onDeleteReply = onDeleteReply,
            onOpenImage = { fullScreenImage = it },
            onReportAndBlock = { targetId, targetPubkey, reason -> onReportAndBlock(targetId, targetPubkey, reason) },
            resolveName = resolveName,
            resolveUsername = resolveUsername,
            resolvePhoto = resolvePhoto
        )
    }

    if (fullScreenImage != null) {
        FullScreenImageViewer(imageSource = fullScreenImage!!, onDismiss = { fullScreenImage = null }, onSave = { saveFeedImage(context, fullScreenImage!!) })
    }
}

@Composable
private fun FeedPostCard(
    post: FeedPost,
    resolveName: (String) -> String,
    resolveUsername: (String) -> String,
    resolvePhoto: (String) -> String?,
    onOpenProfile: (String) -> Unit = {},
    onOpen: () -> Unit,
    onOpenImage: (String) -> Unit,
    onLike: () -> Unit,
    onDelete: () -> Unit,
    onReportAndBlock: (String) -> Unit
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    val name = resolveName(post.pubkey).ifBlank { "Pengguna" }
    val username = resolveUsername(post.pubkey)
    val photo = resolvePhoto(post.pubkey)
    val isImage = FeedProtocol.isImageContent(post.content)

    if (showReportDialog) {
        ReportDialog(
            onDismiss = { showReportDialog = false },
            onSubmit = { reason -> showReportDialog = false; onReportAndBlock(reason) }
        )
    }

    AuroraCard(modifier = Modifier.fillMaxWidth().clickable { onOpen() }) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onOpenProfile(post.pubkey) }
            ) {
                UserAvatar(name = name, photoBase64 = photo, size = 42.dp)
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(name, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = buildString {
                        if (username.isNotBlank()) append("@${username.removePrefix("@")}")
                        if (isNotEmpty()) append("  ")
                        append(formatTime(post.createdAt))
                    }
                    Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Menu") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Salin Teks") }, onClick = {
                            menuOpen = false
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("postingan", if (isImage) "[Foto]" else post.content))
                            Toast.makeText(context, "Teks disalin.", Toast.LENGTH_SHORT).show()
                        })
                        if (post.isMine) {
                            DropdownMenuItem(text = { Text("Hapus", color = AuroraColors.Red) }, onClick = { menuOpen = false; onDelete() })
                        } else {
                            DropdownMenuItem(text = { Text("Laporkan & Blokir Pengguna", color = AuroraColors.Red) }, onClick = { menuOpen = false; showReportDialog = true })
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            if (isImage) {
                FeedImage(
                    dataUrl = post.content,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onOpenImage(post.content) }
                )
            } else {
                Text(post.content, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, lineHeight = 20.sp)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onLike) {
                    Icon(
                        if (post.likedByMe) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Suka",
                        tint = if (post.likedByMe) AuroraColors.Red else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text("${post.likeCount}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.width(16.dp))
                Icon(Icons.Default.ChatBubbleOutline, contentDescription = "Balasan", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("${post.replyCount}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun FeedImage(dataUrl: String, modifier: Modifier = Modifier) {
    val bitmapState by produceState<Result<android.graphics.Bitmap?>?>(initialValue = null, dataUrl) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val base64 = dataUrl.substringAfter(",", "")
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }
    }
    val bmp = bitmapState?.getOrNull()
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "Foto postingan",
            modifier = modifier.heightIn(min = 120.dp),
            contentScale = ContentScale.Fit
        )
    } else {
        Box(
            modifier = modifier.heightIn(min = 180.dp).background(AuroraColors.Glass2),
            contentAlignment = Alignment.Center
        ) {
            val failed = bitmapState != null && bitmapState?.getOrNull() == null
            Text(
                if (failed) "Foto tidak dapat dimuat" else "Memuat foto...",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedComposerSheet(
    title: String,
    text: String,
    imageDataUrl: String?,
    isSending: Boolean,
    onTextChange: (String) -> Unit,
    onImageChange: (String?) -> Unit,
    onDismiss: () -> Unit,
    onSend: () -> Unit
) {
    val context = LocalContext.current
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            val dataUrl = runCatching { encodeFeedImage(context, uri) }.getOrNull()
            if (dataUrl != null) onImageChange(dataUrl)
            else Toast.makeText(context, "Gagal memuat foto.", Toast.LENGTH_SHORT).show()
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = AuroraColors.Bg1) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f), color = AuroraColors.Ink)
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Tutup") }
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp),
                placeholder = { Text("Tulis sesuatu... (opsional jika kirim foto)") },
                maxLines = 6
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${text.length}/${FeedProtocol.MAX_TEXT_LENGTH}",
                    fontSize = 12.sp,
                    color = if (text.length > FeedProtocol.MAX_TEXT_LENGTH) AuroraColors.Red else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            com.sixcy.randooom.ai.FeedAiAssistBar(
                currentText = text,
                onResult = { onTextChange(it) },
                enabled = !isSending
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (imageDataUrl != null) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    FeedImage(dataUrl = imageDataUrl, modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(10.dp)))
                    IconButton(onClick = { onImageChange(null) }, modifier = Modifier.align(Alignment.TopEnd)) {
                        Icon(Icons.Default.Close, contentDescription = "Hapus foto", tint = Color.White)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { imagePicker.launch("image/*") }) {
                    Icon(Icons.Default.Image, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (imageDataUrl == null) "Tambah Foto" else "Ganti Foto")
                }
                Spacer(modifier = Modifier.weight(1f))
                Button(onClick = onSend, enabled = !isSending && (imageDataUrl != null || (text.trim().isNotEmpty() && text.length <= FeedProtocol.MAX_TEXT_LENGTH))) {
                    Text(if (isSending) "Mengirim..." else "Kirim")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedDetailSheet(
    post: FeedPost,
    replies: List<FeedReply>,
    isLoadingReplies: Boolean,
    replyText: String,
    isSendingReply: Boolean,
    isAiReplying: Boolean,
    onDismiss: () -> Unit,
    onReplyTextChange: (String) -> Unit,
    onSendReply: () -> Unit,
    onToggleLike: () -> Unit,
    onDeletePost: () -> Unit,
    onDeleteReply: (FeedReply) -> Unit,
    onOpenImage: (String) -> Unit,
    onReportAndBlock: (targetEventId: String, targetPubkey: String, reasonCode: String) -> Unit,
    resolveName: (String) -> String,
    resolveUsername: (String) -> String,
    resolvePhoto: (String) -> String?
) {
    val context = LocalContext.current
    var showReportFor by remember { mutableStateOf<Pair<String, String>?>(null) } // eventId,pubkey

    if (showReportFor != null) {
        val (eventId, pubkey) = showReportFor!!
        ReportDialog(onDismiss = { showReportFor = null }, onSubmit = { reason -> onReportAndBlock(eventId, pubkey, reason); showReportFor = null })
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = AuroraColors.Bg1) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f).navigationBarsPadding().imePadding()) {
            Row(modifier = Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Postingan", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f), color = AuroraColors.Ink)
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Tutup") }
            }
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    FeedPostCard(
                        post = post,
                        resolveName = resolveName,
                        resolveUsername = resolveUsername,
                        resolvePhoto = resolvePhoto,
                        onOpen = {},
                        onOpenImage = onOpenImage,
                        onLike = onToggleLike,
                        onDelete = onDeletePost,
                        onReportAndBlock = { reason -> onReportAndBlock(post.id, post.pubkey, reason) }
                    )
                }
                item { Text("Balasan", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface) }
                if (isLoadingReplies) {
                    item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
                }
                if (!isLoadingReplies && replies.isEmpty()) {
                    item { Text("Belum ada balasan.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                items(replies, key = { it.id }) { reply ->
                    ReplyRow(
                        reply = reply,
                        resolveName = resolveName,
                        resolveUsername = resolveUsername,
                        resolvePhoto = resolvePhoto,
                        onDelete = { onDeleteReply(reply) },
                        onReport = { showReportFor = reply.id to reply.pubkey },
                        onCopy = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("balasan", reply.content))
                            Toast.makeText(context, "Teks disalin.", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
                if (isAiReplying) {
                    item(key = "ai_reply_loading") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF38BDF8)
                            )
                            Text(
                                text = "@randooomAI sedang menulis balasan...",
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            HorizontalDivider()
            Column(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 14.dp)) {
                OutlinedTextField(
                    value = replyText,
                    onValueChange = onReplyTextChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Tulis balasan...") },
                    maxLines = 4,
                    trailingIcon = {
                        TextButton(onClick = onSendReply, enabled = !isSendingReply && replyText.trim().isNotEmpty() && replyText.length <= FeedProtocol.MAX_TEXT_LENGTH) {
                            Text(if (isSendingReply) "..." else "Kirim")
                        }
                    }
                )
                Text("${replyText.length}/${FeedProtocol.MAX_TEXT_LENGTH}", fontSize = 11.sp, color = if (replyText.length > FeedProtocol.MAX_TEXT_LENGTH) AuroraColors.Red else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ReplyRow(
    reply: FeedReply,
    resolveName: (String) -> String,
    resolveUsername: (String) -> String,
    resolvePhoto: (String) -> String?,
    onDelete: () -> Unit,
    onReport: () -> Unit,
    onCopy: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val isAiBot = FeedProtocol.isAiBotPubkey(reply.pubkey)
    val name = if (isAiBot) FeedProtocol.AI_BOT_HANDLE else resolveName(reply.pubkey).ifBlank { "Pengguna" }
    val username = if (isAiBot) "" else resolveUsername(reply.pubkey)
    val photo = if (isAiBot) null else resolvePhoto(reply.pubkey)
    Row(modifier = Modifier.fillMaxWidth()) {
        if (isAiBot) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0B1957)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = "@randooomAI",
                    tint = Color(0xFF93E2FF),
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            UserAvatar(name = name, photoBase64 = photo, size = 34.dp)
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        name,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isAiBot) {
                        Surface(
                            color = Color(0xFF0B1957),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "AI",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF93E2FF),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(formatTime(reply.createdAt), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.MoreVert, contentDescription = "Menu", modifier = Modifier.size(18.dp)) }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Salin Teks") }, onClick = { menuOpen = false; onCopy() })
                        if (reply.isMine) {
                            DropdownMenuItem(text = { Text("Hapus", color = AuroraColors.Red) }, onClick = { menuOpen = false; onDelete() })
                        } else {
                            DropdownMenuItem(text = { Text("Laporkan & Blokir Pengguna", color = AuroraColors.Red) }, onClick = { menuOpen = false; onReport() })
                        }
                    }
                }
            }
            if (username.isNotBlank()) Text("@${username.removePrefix("@")}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(2.dp))
            Text(reply.content, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun ReportDialog(onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var selected by remember { mutableStateOf(FeedReportReasons.ALL.first().code) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Laporkan & Blokir Pengguna", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("Pilih alasan laporan. Pengguna ini juga akan diblokir dari Feed di perangkat Anda.", fontSize = 13.sp)
                Spacer(modifier = Modifier.height(8.dp))
                FeedReportReasons.ALL.forEach { reason ->
                    Row(modifier = Modifier.fillMaxWidth().clickable { selected = reason.code }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected == reason.code, onClick = { selected = reason.code })
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(reason.label, fontSize = 14.sp)
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onSubmit(selected) }, colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Red)) { Text("Kirim Laporan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

private fun formatTime(createdAtSec: Long): String {
    if (createdAtSec <= 0L) return ""
    val ms = createdAtSec * 1000L
    val now = System.currentTimeMillis()
    val diff = now - ms
    return when {
        diff < 60_000 -> "Baru saja"
        diff < 3_600_000 -> "${diff / 60_000} mnt"
        diff < 86_400_000 -> "${diff / 3_600_000} jam"
        else -> SimpleDateFormat("dd MMM", Locale.forLanguageTag("id-ID")).format(Date(ms))
    }
}

private fun encodeFeedImage(context: Context, uri: Uri): String? {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    var scaled = ProfilePhotoHelper.decodeSampledBitmap(bytes, 800) ?: return null
    var quality = 70
    fun compress(bmp: android.graphics.Bitmap, q: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, out)
        return out.toByteArray()
    }
    var result = compress(scaled, quality)
    while (result.size > 45_000 && quality > 25) {
        quality -= 10
        result = compress(scaled, quality)
    }
    while (result.size > 55_000 && (scaled.width > 320 || scaled.height > 320)) {
        val w = (scaled.width * 0.75f).toInt().coerceAtLeast(320)
        val h = (scaled.height * 0.75f).toInt().coerceAtLeast(320)
        if (w == scaled.width && h == scaled.height) break
        scaled = android.graphics.Bitmap.createScaledBitmap(scaled, w, h, true)
        result = compress(scaled, quality.coerceAtMost(45))
    }
    val b64 = Base64.encodeToString(result, Base64.NO_WRAP)
    val dataUrl = "data:image/jpeg;base64,$b64"
    return if (dataUrl.length <= FeedProtocol.MAX_IMAGE_DATA_URL_LENGTH) dataUrl else null
}

private fun saveFeedImage(context: Context, source: String) {
    try {
        val bytes: ByteArray? = when {
            source.startsWith("data:image") -> {
                val base64 = source.substringAfter(",", "")
                Base64.decode(base64, Base64.DEFAULT)
            }
            source.startsWith("content://") || source.startsWith("file://") -> {
                context.contentResolver.openInputStream(Uri.parse(source))?.use { it.readBytes() }
            }
            source.startsWith("http://") || source.startsWith("https://") -> null
            else -> {
                val f = java.io.File(source)
                if (f.exists()) f.readBytes() else null
            }
        }
        if (bytes == null) {
            Toast.makeText(context, "Gagal menyimpan foto.", Toast.LENGTH_SHORT).show()
            return
        }
        val filename = "Randooom_Feed_${System.currentTimeMillis()}.jpg"
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val contentValues = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/Randooom")
            }
            val uri = context.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            uri?.let { context.contentResolver.openOutputStream(it)?.use { os -> os.write(bytes) } }
        } else {
            val picturesDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES)
            val randooomDir = java.io.File(picturesDir, "Randooom").apply { mkdirs() }
            java.io.File(randooomDir, filename).writeBytes(bytes)
        }
        Toast.makeText(context, "Foto disimpan ke Galeri.", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(context, "Gagal menyimpan foto.", Toast.LENGTH_SHORT).show()
    }
}
