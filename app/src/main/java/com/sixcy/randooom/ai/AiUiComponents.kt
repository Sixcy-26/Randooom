package com.sixcy.randooom.ai

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.ui.AuroraColors
import kotlinx.coroutines.launch

@Composable
fun ChatSummaryDialog(
    chatTitle: String,
    isLoading: Boolean,
    summary: String?,
    error: String?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AuroraColors.Bg1,
        titleContentColor = AuroraColors.Ink,
        textContentColor = AuroraColors.Ink,
        shape = RoundedCornerShape(24.dp),
        icon = {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = AuroraColors.Cyan
            )
        },
        title = {
            Text(
                text = "Ringkasan AI",
                fontWeight = FontWeight.Bold,
                color = AuroraColors.Ink
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = chatTitle,
                    fontSize = 12.sp,
                    color = AuroraColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                when {
                    isLoading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(vertical = 12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = AuroraColors.Cyan
                            )
                            Text(
                                text = "Merangkum percakapan...",
                                fontSize = 13.sp,
                                color = AuroraColors.Muted
                            )
                        }
                    }
                    !error.isNullOrBlank() -> {
                        Surface(
                            color = AuroraColors.Red.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, AuroraColors.Red.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = error,
                                fontSize = 13.sp,
                                color = AuroraColors.Red,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    !summary.isNullOrBlank() -> {
                        Text(
                            text = summary,
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            color = AuroraColors.Ink
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (!isLoading && !summary.isNullOrBlank()) {
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(summary))
                        Toast.makeText(context, "Ringkasan disalin.", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = AuroraColors.Cyan)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Salin", fontWeight = FontWeight.SemiBold)
                }
            } else if (!isLoading && !error.isNullOrBlank()) {
                TextButton(
                    onClick = onRetry,
                    colors = ButtonDefaults.textButtonColors(contentColor = AuroraColors.Cyan)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Coba Lagi", fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = AuroraColors.Muted)
            ) {
                Text("Tutup")
            }
        }
    )
}

@Composable
fun SmartReplyRow(
    replies: List<String>,
    isLoading: Boolean,
    error: String?,
    onSelectReply: (String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!isLoading && replies.isEmpty() && error.isNullOrBlank()) return

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
        color = AuroraColors.Glass,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, AuroraColors.Line)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = AuroraColors.Cyan,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isLoading) "Membuat saran balasan AI..." else "Saran Balasan AI",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AuroraColors.Muted,
                    modifier = Modifier.weight(1f)
                )
                if (!isLoading) {
                    IconButton(onClick = onRefresh, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Muat ulang saran",
                            tint = AuroraColors.Cyan,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Tutup saran",
                            tint = AuroraColors.Muted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
            if (isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 4.dp)
                        .height(2.dp),
                    color = AuroraColors.Cyan
                )
            } else if (!error.isNullOrBlank()) {
                Text(
                    text = error,
                    fontSize = 11.5.sp,
                    color = AuroraColors.Red,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    replies.forEach { reply ->
                        SuggestionChip(
                            onClick = { onSelectReply(reply) },
                            label = {
                                Text(
                                    text = reply,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = AuroraColors.Ink
                                )
                            },
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, AuroraColors.Cyan.copy(alpha = 0.45f)),
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = AuroraColors.Bg2
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FeedAiAssistBar(
    currentText: String,
    onResult: (String) -> Unit,
    enabled: Boolean = true,
    geminiClient: GeminiClient = remember { GeminiClient() },
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var activeMode by remember { mutableStateOf<FeedAssistMode?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val isBusy = activeMode != null

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = AuroraColors.Cyan,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "AI:",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = AuroraColors.Muted
            )
            FeedAssistMode.entries.forEach { mode ->
                val needsText = mode != FeedAssistMode.GENERATE
                val chipEnabled = enabled && !isBusy && (!needsText || currentText.isNotBlank())
                AssistChip(
                    onClick = {
                        errorMessage = null
                        activeMode = mode
                        scope.launch {
                            geminiClient.assistFeedPost(currentText, mode)
                                .onSuccess { improved ->
                                    onResult(improved)
                                }
                                .onFailure { err ->
                                    errorMessage = err.message ?: "Gagal memakai bantuan AI."
                                }
                            activeMode = null
                        }
                    },
                    enabled = chipEnabled,
                    label = {
                        if (activeMode == mode) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.5.dp,
                                    color = AuroraColors.Cyan
                                )
                                Text(mode.label, fontSize = 12.sp)
                            }
                        } else {
                            Text(mode.label, fontSize = 12.sp)
                        }
                    },
                    shape = RoundedCornerShape(16.dp)
                )
            }
        }
        if (!errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = errorMessage!!,
                fontSize = 11.5.sp,
                color = AuroraColors.Red
            )
        }
    }
}
