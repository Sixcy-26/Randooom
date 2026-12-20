package com.sixcy.randooom.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sixcy.randooom.peer.CompressedProfilePhoto
import com.sixcy.randooom.peer.ProfilePhotoHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun ProfilePhotoCropDialog(
    imageUri: Uri,
    onDismiss: () -> Unit,
    onCropped: (CompressedProfilePhoto) -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }

    var viewportSizePx by remember { mutableFloatStateOf(0f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(imageUri) {
        isLoading = true
        val decoded = withContext(Dispatchers.IO) {
            try {
                ProfilePhotoHelper.decodeOrientedBitmap(context, imageUri)
            } catch (_: Throwable) {
                null
            }
        }
        if (decoded == null) {
            onError("Gagal membaca gambar. Pilih file foto lain.")
            onDismiss()
        } else {
            sourceBitmap = decoded
        }
        isLoading = false
    }

    DisposableEffect(Unit) {
        onDispose {
            sourceBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            sourceBitmap = null
        }
    }

    fun clampOffsets(bmp: Bitmap, targetZoom: Float, rawX: Float, rawY: Float): Pair<Float, Float> {
        if (viewportSizePx <= 0f) return 0f to 0f
        val baseScale = viewportSizePx / min(bmp.width, bmp.height).toFloat()
        val displayW = bmp.width * baseScale * targetZoom
        val displayH = bmp.height * baseScale * targetZoom
        val maxOffsetX = ((displayW - viewportSizePx) / 2f).coerceAtLeast(0f)
        val maxOffsetY = ((displayH - viewportSizePx) / 2f).coerceAtLeast(0f)
        return rawX.coerceIn(-maxOffsetX, maxOffsetX) to rawY.coerceIn(-maxOffsetY, maxOffsetY)
    }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Potong Foto Profil (1:1)",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Geser & cubit untuk mengatur posisi • WebP optimal",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            zoom = 1f
                            offsetX = 0f
                            offsetY = 0f
                        },
                        enabled = !isSaving && sourceBitmap != null
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reset posisi"
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF121218))
                        .onSizeChanged { size ->
                            viewportSizePx = size.width.toFloat()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = sourceBitmap
                    when {
                        isLoading || bmp == null -> {
                            CircularProgressIndicator()
                        }
                        else -> {
                            val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                            val baseScale = if (viewportSizePx > 0f) {
                                viewportSizePx / min(bmp.width, bmp.height).toFloat()
                            } else 1f
                            val imgW = bmp.width * baseScale
                            val imgH = bmp.height * baseScale

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(bmp, viewportSizePx) {
                                        detectTransformGestures { _, pan, gestureZoom, _ ->
                                            val newZoom = (zoom * gestureZoom).coerceIn(1f, 4f)
                                            val (clampedX, clampedY) = clampOffsets(
                                                bmp = bmp,
                                                targetZoom = newZoom,
                                                rawX = offsetX + pan.x,
                                                rawY = offsetY + pan.y
                                            )
                                            zoom = newZoom
                                            offsetX = clampedX
                                            offsetY = clampedY
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap = imageBitmap,
                                    contentDescription = "Pratinjau crop foto profil",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .requiredSize(
                                            width = with(androidx.compose.ui.platform.LocalDensity.current) { imgW.toDp() },
                                            height = with(androidx.compose.ui.platform.LocalDensity.current) { imgH.toDp() }
                                        )
                                        .graphicsLayer(
                                            scaleX = zoom,
                                            scaleY = zoom,
                                            translationX = offsetX,
                                            translationY = offsetY
                                        )
                                )

                                // Circular preview mask & 1:1 grid guide
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val side = size.minDimension
                                    val circlePath = Path().apply {
                                        addOval(Rect(Offset.Zero, size))
                                    }
                                    clipPath(circlePath, clipOp = ClipOp.Difference) {
                                        drawRect(color = Color.Black.copy(alpha = 0.45f))
                                    }
                                    drawCircle(
                                        color = Color.White.copy(alpha = 0.85f),
                                        radius = side / 2f,
                                        style = Stroke(width = 2.dp.toPx())
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (sourceBitmap != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Zoom",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Slider(
                            value = zoom,
                            onValueChange = { newZoom ->
                                val bmp = sourceBitmap ?: return@Slider
                                val (cx, cy) = clampOffsets(bmp, newZoom, offsetX, offsetY)
                                zoom = newZoom
                                offsetX = cx
                                offsetY = cy
                            },
                            valueRange = 1f..4f,
                            enabled = !isSaving,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${String.format(java.util.Locale.getDefault(), "%.1f", zoom)}x",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isSaving,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Batal")
                    }
                    Button(
                        onClick = {
                            val bmp = sourceBitmap ?: return@Button
                            if (viewportSizePx <= 0f) return@Button
                            isSaving = true

                            val totalScale = (viewportSizePx / min(bmp.width, bmp.height).toFloat()) * zoom
                            val cropSidePx = (viewportSizePx / totalScale).roundToInt()
                                .coerceIn(1, min(bmp.width, bmp.height))
                            val cropLeftPx = (
                                (bmp.width - cropSidePx) / 2f - (offsetX / totalScale)
                                ).roundToInt().coerceIn(0, (bmp.width - cropSidePx).coerceAtLeast(0))
                            val cropTopPx = (
                                (bmp.height - cropSidePx) / 2f - (offsetY / totalScale)
                                ).roundToInt().coerceIn(0, (bmp.height - cropSidePx).coerceAtLeast(0))

                            scope.launch {
                                val result = withContext(Dispatchers.Default) {
                                    try {
                                        ProfilePhotoHelper.cropSquareAndCompress(
                                            source = bmp,
                                            cropLeftPx = cropLeftPx,
                                            cropTopPx = cropTopPx,
                                            cropSidePx = cropSidePx
                                        )
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                                isSaving = false
                                if (result != null && result.base64.isNotEmpty()) {
                                    onCropped(result)
                                } else {
                                    onError("Gagal memproses foto profil.")
                                }
                            }
                        },
                        enabled = !isSaving && sourceBitmap != null,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Text("Simpan 1:1")
                        }
                    }
                }
            }
        }
    }
}
