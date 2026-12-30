package com.sixcy.randooom.ui

import android.content.Intent
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import java.io.File

@Composable
fun VideoPlayerDialog(
    uri: Uri,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val controller = MediaController(ctx)
                        controller.setAnchorView(this)
                        setMediaController(controller)
                        setVideoURI(uri)
                        setOnPreparedListener { mp ->
                            mp.isLooping = false
                            start()
                            controller.show(0)
                        }
                        setOnErrorListener { _, _, _ ->
                            android.widget.Toast.makeText(ctx, "Video tidak bisa diputar di pemutar internal.", android.widget.Toast.LENGTH_SHORT).show()
                            false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.Center)
                    .heightIn(min = 240.dp)
            )

            Row(
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = {
                    runCatching {
                        val targetUri = when (uri.scheme) {
                            "file" -> {
                                val f = File(uri.path ?: "")
                                FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f)
                            }
                            else -> uri
                        }
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(targetUri, "video/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "Buka video dengan"))
                    }.onFailure {
                        android.widget.Toast.makeText(context, "Tidak ada aplikasi pemutar video yang cocok.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Buka di luar", color = Color.White) }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Tutup", tint = Color.White)
                }
            }
        }
    }
}
