package com.sixcy.randooom.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.peer.OnlineStatusState
import com.sixcy.randooom.peer.ProfilePhotoHelper

@Composable
fun UserAvatar(
    name: String,
    photoBase64: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 18.sp,
    backgroundColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    onlineStatus: OnlineStatusState? = null
) {
    // Decode foto profil di worker thread. Daftar teman dapat menampilkan banyak
    // avatar sekaligus dan decoding Base64 di main thread membuat tab macet.
    val imageBitmap = produceState<androidx.compose.ui.graphics.ImageBitmap?>(
        initialValue = null,
        key1 = photoBase64
    ) {
        value = withContext(Dispatchers.Default) {
            ProfilePhotoHelper.decodeBase64Avatar(photoBase64)
        }
    }.value

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(backgroundColor),
            contentAlignment = Alignment.Center
        ) {
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "Foto profil $name",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = name.take(1).uppercase().ifEmpty { "?" },
                    fontWeight = FontWeight.Bold,
                    fontSize = fontSize,
                    color = contentColor
                )
            }
        }

        if (onlineStatus != null) {
            val dotSize = (size * 0.24f).coerceAtLeast(7.dp)
            val stroke = 1.5.dp
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(dotSize)
                    .clip(CircleShape)
                    .background(onlineStatus.color)
                    .border(stroke, MaterialTheme.colorScheme.surface, CircleShape)
                    .semantics {
                        contentDescription = "Status: ${onlineStatus.label}"
                    }
            )
        }
    }
}
