package com.sixcy.randooom.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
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
import com.sixcy.randooom.ai.AiAssistantMode
import com.sixcy.randooom.ai.AiAssistantViewModel
import com.sixcy.randooom.ai.AiChatMessage
import com.sixcy.randooom.ai.GeminiClient
import com.sixcy.randooom.backend.RandooomBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAssistantScreen(
    viewModel: AiAssistantViewModel,
    backend: RandooomBackend? = null,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    var inputText by remember { mutableStateOf("") }
    var showClearDialog by remember { mutableStateOf(false) }
    var fullScreenImage by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun saveGeneratedImage(dataUrl: String) {
        scope.launch(Dispatchers.IO) {
            val saved = saveDataUrlToGallery(context, dataUrl)
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    if (saved) "Gambar disimpan ke Galeri (Pictures/Randooom)." else "Gagal menyimpan gambar.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    LaunchedEffect(state.messages.size, state.isLoading) {
        val total = state.messages.size + if (state.isLoading) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = AuroraColors.Bg1,
            title = { Text("Hapus Percakapan AI", fontWeight = FontWeight.Bold, color = AuroraColors.Ink) },
            text = { Text("Semua riwayat obrolan & gambar Randooom AI pada sesi ini akan dibersihkan.", color = AuroraColors.Muted) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearConversation()
                        showClearDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Red)
                ) {
                    Text("Hapus")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Batal") }
            }
        )
    }

    if (fullScreenImage != null) {
        FullScreenImageViewer(
            imageSource = fullScreenImage!!,
            onDismiss = { fullScreenImage = null },
            onSave = { saveGeneratedImage(fullScreenImage!!) }
        )
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(AuroraGradients.VioletCyan),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Randooom AI",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = AuroraColors.HeaderInk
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
                    if (state.messages.isNotEmpty()) {
                        IconButton(onClick = { showClearDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = "Bersihkan chat AI",
                                tint = AuroraColors.HeaderInk
                            )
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
            if (state.mode == AiAssistantMode.CHAT && !viewModel.isConfigured) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    color = AuroraColors.Red.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, AuroraColors.Red.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = AuroraColors.Red
                        )
                        Text(
                            text = GeminiClient.NOT_CONFIGURED_MESSAGE,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = AuroraColors.Ink
                        )
                    }
                }
            }

            if (state.messages.isEmpty()) {
                AiWelcomeEmptyState(
                    mode = state.mode,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    onPromptClick = { prompt ->
                        if (state.mode == AiAssistantMode.IMAGE) {
                            viewModel.generateImage(prompt, backend)
                        } else {
                            viewModel.sendMessage(prompt)
                        }
                    }
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.messages, key = { it.id }) { msg ->
                        AiMessageBubble(
                            message = msg,
                            onCopy = {
                                clipboard.setText(AnnotatedString(msg.text))
                                Toast.makeText(context, "Teks disalin.", Toast.LENGTH_SHORT).show()
                            },
                            onOpenImage = { dataUrl -> fullScreenImage = dataUrl },
                            onSaveImage = { dataUrl -> saveGeneratedImage(dataUrl) }
                        )
                    }
                    if (state.isLoading) {
                        item(key = "ai_typing") {
                            AiTypingBubble(label = state.loadingLabel)
                        }
                    }
                }
            }

            // Input Footer
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = AuroraColors.FooterBg,
                contentColor = AuroraColors.FooterInk,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                border = BorderStroke(1.dp, AuroraColors.Line)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = state.mode == AiAssistantMode.CHAT,
                            onClick = { viewModel.setMode(AiAssistantMode.CHAT) },
                            label = { Text(AiAssistantMode.CHAT.label, fontSize = 12.sp) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.ChatBubbleOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                        FilterChip(
                            selected = state.mode == AiAssistantMode.IMAGE,
                            onClick = { viewModel.setMode(AiAssistantMode.IMAGE) },
                            label = { Text(AiAssistantMode.IMAGE.label, fontSize = 12.sp) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Image,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                        if (state.mode == AiAssistantMode.IMAGE && state.remainingImageQuota != null) {
                            val quotaText = if (state.imageDailyLimit != null) {
                                "Sisa ${state.remainingImageQuota}/${state.imageDailyLimit}"
                            } else {
                                "Sisa ${state.remainingImageQuota}"
                            }
                            Text(
                                text = quotaText,
                                fontSize = 11.sp,
                                color = AuroraColors.FooterInk.copy(alpha = 0.78f),
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }

                    if (state.mode == AiAssistantMode.IMAGE) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Rasio:",
                                fontSize = 11.sp,
                                color = AuroraColors.FooterInk.copy(alpha = 0.75f)
                            )
                            AiAssistantViewModel.ASPECT_RATIOS.forEach { ratio ->
                                AssistChip(
                                    onClick = { viewModel.setAspectRatio(ratio) },
                                    label = { Text(ratio, fontSize = 11.sp) },
                                    border = BorderStroke(
                                        1.dp,
                                        if (state.aspectRatio == ratio) AuroraColors.Cyan else AuroraColors.Line
                                    ),
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = if (state.aspectRatio == ratio) AuroraColors.Cyan.copy(alpha = 0.2f) else Color.Transparent,
                                        labelColor = AuroraColors.FooterInk
                                    ),
                                    modifier = Modifier.height(28.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = {
                                inputText = if (state.mode == AiAssistantMode.IMAGE) it.take(500) else it
                            },
                            placeholder = {
                                Text(
                                    if (state.mode == AiAssistantMode.IMAGE) {
                                        "Deskripsikan gambar yang ingin dibuat..."
                                    } else {
                                        "Tanya apa saja ke Randooom AI..."
                                    }
                                )
                            },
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
                            maxLines = 4
                        )
                        IconButton(
                            onClick = {
                                val trimmed = inputText.trim()
                                if (trimmed.isNotEmpty() && !state.isLoading) {
                                    if (state.mode == AiAssistantMode.IMAGE) {
                                        viewModel.generateImage(trimmed, backend)
                                    } else {
                                        viewModel.sendMessage(trimmed)
                                    }
                                    inputText = ""
                                }
                            },
                            enabled = inputText.trim().isNotEmpty() && !state.isLoading,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(
                                    if (inputText.trim().isNotEmpty() && !state.isLoading) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                                    }
                                )
                        ) {
                            Icon(
                                imageVector = if (state.mode == AiAssistantMode.IMAGE) {
                                    Icons.Default.AutoAwesome
                                } else {
                                    Icons.AutoMirrored.Filled.Send
                                },
                                contentDescription = if (state.mode == AiAssistantMode.IMAGE) "Buat Gambar" else "Kirim",
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiWelcomeEmptyState(
    mode: AiAssistantMode,
    modifier: Modifier = Modifier,
    onPromptClick: (String) -> Unit
) {
    val isImage = mode == AiAssistantMode.IMAGE
    val prompts = if (isImage) AiAssistantViewModel.IMAGE_STARTER_PROMPTS else AiAssistantViewModel.STARTER_PROMPTS

    Column(
        modifier = modifier.padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(AuroraGradients.Main),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isImage) Icons.Default.Image else Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(30.dp)
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = if (isImage) "Buat Gambar dengan AI" else "Halo! Aku Randooom AI",
            fontWeight = FontWeight.Bold,
            fontSize = 19.sp,
            color = AuroraColors.Ink
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (isImage) {
                "Ketik deskripsi gambar yang kamu inginkan, lalu simpan hasilnya ke Galeri HP."
            } else {
                "Tanya apa saja, cari ide postingan Feed, atau minta bantuan merangkai kata untuk chat."
            },
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = AuroraColors.Muted
        )
        Spacer(Modifier.height(20.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            prompts.forEach { prompt ->
                OutlinedCard(
                    onClick = { onPromptClick(prompt) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, AuroraColors.Line),
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = AuroraColors.Glass
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isImage) Icons.Default.Image else Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = AuroraColors.Cyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = prompt,
                            fontSize = 13.sp,
                            color = AuroraColors.Ink
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AiMessageBubble(
    message: AiChatMessage,
    onCopy: () -> Unit,
    onOpenImage: (String) -> Unit,
    onSaveImage: (String) -> Unit
) {
    val isUser = message.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isUser) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (message.isError) AuroraColors.Red else AuroraColors.Violet),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
        }

        Surface(
            modifier = Modifier.widthIn(max = 310.dp),
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            color = when {
                isUser -> AuroraColors.Violet
                message.isError -> AuroraColors.Red.copy(alpha = 0.14f)
                else -> AuroraColors.Bg2
            },
            border = if (!isUser) BorderStroke(
                1.dp,
                if (message.isError) AuroraColors.Red.copy(alpha = 0.4f) else AuroraColors.Line
            ) else null
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                val imageUrl = message.imageDataUrl
                if (!imageUrl.isNullOrBlank()) {
                    AiGeneratedImageView(
                        dataUrl = imageUrl,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp, max = 320.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenImage(imageUrl) }
                    )
                    if (message.text.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                    }
                }
                if (message.text.isNotBlank()) {
                    Text(
                        text = message.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = when {
                            isUser -> Color.White
                            message.isError -> AuroraColors.Red
                            else -> AuroraColors.Ink
                        }
                    )
                }
                if (!isUser && !message.isError) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!imageUrl.isNullOrBlank()) {
                            TextButton(
                                onClick = { onSaveImage(imageUrl) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "Simpan",
                                    modifier = Modifier.size(13.dp),
                                    tint = AuroraColors.Cyan
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Simpan", fontSize = 11.sp, color = AuroraColors.Cyan)
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        TextButton(
                            onClick = onCopy,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Salin",
                                modifier = Modifier.size(13.dp),
                                tint = AuroraColors.Muted
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Salin", fontSize = 11.sp, color = AuroraColors.Muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiGeneratedImageView(dataUrl: String, modifier: Modifier = Modifier) {
    val bitmapState by produceState<android.graphics.Bitmap?>(initialValue = null, dataUrl) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val base64 = dataUrl.substringAfter(",", "")
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
    }
    val bmp = bitmapState
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "Gambar buatan AI",
            modifier = modifier,
            contentScale = ContentScale.Fit
        )
    } else {
        Box(
            modifier = modifier.background(AuroraColors.Glass2),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = AuroraColors.Cyan
            )
        }
    }
}

@Composable
private fun AiTypingBubble(label: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(AuroraColors.Violet),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(15.dp)
            )
        }
        Spacer(Modifier.width(6.dp))
        Surface(
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 4.dp),
            color = AuroraColors.Bg2,
            border = BorderStroke(1.dp, AuroraColors.Line)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = AuroraColors.Cyan
                )
                Text(label, fontSize = 12.5.sp, color = AuroraColors.Muted)
            }
        }
    }
}

private fun saveDataUrlToGallery(context: Context, dataUrl: String): Boolean {
    return try {
        val header = dataUrl.substringBefore(",", "")
        val mime = when {
            header.contains("image/jpeg", true) || header.contains("image/jpg", true) -> "image/jpeg"
            header.contains("image/webp", true) -> "image/webp"
            else -> "image/png"
        }
        val ext = when (mime) {
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            else -> "png"
        }
        val base64 = dataUrl.substringAfter(",", "")
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        if (bytes.isEmpty()) return false
        val filename = "Randooom_AI_${System.currentTimeMillis()}.$ext"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Randooom")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            context.contentResolver.openOutputStream(uri)?.use { os -> os.write(bytes) } ?: return false
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        } else {
            val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val randooomDir = File(picturesDir, "Randooom").apply { mkdirs() }
            File(randooomDir, filename).writeBytes(bytes)
        }
        true
    } catch (_: Exception) {
        false
    }
}
