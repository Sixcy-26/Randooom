package com.sixcy.randooom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.sixcy.randooom.peer.OnlineStatusState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

enum class AppThemeMode(val key: String, val title: String, val description: String) {
    MODS_SOLID("MODS_SOLID", "Mods Solid", "Solid Latar Putih, Merah, & Biru Gelap (Tanpa Gradien)"),
    AURORA("AURORA", "Aurora Cyberpunk", "Ungu, Coral, & Cyan Neon (Dengan Gradien)"),
    MIDNIGHT("MIDNIGHT", "Midnight Solid", "Biru Malam & Cyan Solid (Tanpa Gradien)")
}

data class AppThemePalette(
    val bg0: Color,
    val bg1: Color,
    val bg2: Color,
    val primary: Color,
    val primaryVariant: Color,
    val accent: Color,
    val cyan: Color,
    val teal: Color,
    val green: Color,
    val red: Color,
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val line: Color,
    val glass: Color,
    val glass2: Color,
    val headerBg: Color,
    val headerInk: Color,
    val footerBg: Color,
    val footerInk: Color,
    val hasGradients: Boolean = false
)

val ModsSolidPalette = AppThemePalette(
    bg0 = Color(0xFFFFFFFF),       // Solid Pure White Chat Background
    bg1 = Color(0xFFF1F5F9),       // Light Surface
    bg2 = Color(0xFFE2E8F0),       // Light Card / Incoming Bubble
    primary = Color(0xFFD32F2F),   // Solid Red (Mods Target center dot - Outgoing Bubble & Buttons)
    primaryVariant = Color(0xFFB71C1C),
    accent = Color(0xFF0B1957),     // Solid Navy Blue (Mods Target outer ring)
    cyan = Color(0xFF1976D2),       // High contrast Blue for actions/links on light background
    teal = Color(0xFF1976D2),
    green = Color(0xFF388E3C),
    red = Color(0xFFD32F2F),
    ink = Color(0xFF0B1957),       // Solid Navy Text on White Background
    muted = Color(0xFF334155),     // Dark Slate Muted Text for high contrast
    faint = Color(0xFF64748B),
    line = Color(0xFFCBD5E1),       // Border line
    glass = Color(0xFFF8FAFC),
    glass2 = Color(0xFFE2E8F0),
    headerBg = Color(0xFF0B1957),  // Solid Navy Blue Header
    headerInk = Color(0xFFFFFFFF), // Pure White text & icons in Header
    footerBg = Color(0xFF0B1957),  // Solid Navy Blue Footer
    footerInk = Color(0xFFFFFFFF), // Pure White text & icons in Footer
    hasGradients = false
)

val RoundelPalette = ModsSolidPalette

val AuroraPalette = AppThemePalette(
    bg0 = Color(0xFF070B1C),
    bg1 = Color(0xFF0E1430),
    bg2 = Color(0xFF151C42),
    primary = Color(0xFF7C5CFC),
    primaryVariant = Color(0xFFA78BFF),
    accent = Color(0xFFFF6B81),
    cyan = Color(0xFF38D0F5),
    teal = Color(0xFF2DD4BF),
    green = Color(0xFF34D399),
    red = Color(0xFFFB7185),
    ink = Color(0xFFF3F5FF),
    muted = Color(0xFF98A1C9),
    faint = Color(0xFF6B75A3),
    line = Color(0x1AFFFFFF),
    glass = Color(0x0EFFFFFF),
    glass2 = Color(0x17FFFFFF),
    headerBg = Color(0x0EFFFFFF),
    headerInk = Color(0xFFF3F5FF),
    footerBg = Color(0x3D0B102B),
    footerInk = Color(0xFFF3F5FF),
    hasGradients = true
)

val MidnightPalette = AppThemePalette(
    bg0 = Color(0xFF0B132B),
    bg1 = Color(0xFF1C2541),
    bg2 = Color(0xFF293241),
    primary = Color(0xFF48CAE4),
    primaryVariant = Color(0xFF00B4D8),
    accent = Color(0xFF90E0EF),
    cyan = Color(0xFF48CAE4),
    teal = Color(0xFF52B788),
    green = Color(0xFF74C69D),
    red = Color(0xFFE63946),
    ink = Color(0xFFEDF2F4),
    muted = Color(0xFF8D99AE),
    faint = Color(0xFF6C757D),
    line = Color(0xFF3D5A80),
    glass = Color(0xFF1C2541),
    glass2 = Color(0xFF293241),
    headerBg = Color(0xFF0B132B),
    headerInk = Color(0xFFEDF2F4),
    footerBg = Color(0xFF0B132B),
    footerInk = Color(0xFFEDF2F4),
    hasGradients = false
)

val LocalThemePalette = staticCompositionLocalOf { ModsSolidPalette }
val LocalAppThemeMode = staticCompositionLocalOf { AppThemeMode.MODS_SOLID }

object AuroraColors {
    val current: AppThemePalette
        @Composable
        get() = LocalThemePalette.current

    val Bg0: Color @Composable get() = current.bg0
    val Bg1: Color @Composable get() = current.bg1
    val Bg2: Color @Composable get() = current.bg2
    val Violet: Color @Composable get() = current.primary
    val Violet2: Color @Composable get() = current.primaryVariant
    val Coral: Color @Composable get() = current.accent
    val Coral2: Color @Composable get() = current.accent
    val Cyan: Color @Composable get() = current.cyan
    val Teal: Color @Composable get() = current.teal
    val Green: Color @Composable get() = current.green
    val Red: Color @Composable get() = current.red
    val Ink: Color @Composable get() = current.ink
    val Muted: Color @Composable get() = current.muted
    val Faint: Color @Composable get() = current.faint
    val Line: Color @Composable get() = current.line
    val Glass: Color @Composable get() = current.glass
    val Glass2: Color @Composable get() = current.glass2
    val HeaderBg: Color @Composable get() = current.headerBg
    val HeaderInk: Color @Composable get() = current.headerInk
    val FooterBg: Color @Composable get() = current.footerBg
    val FooterInk: Color @Composable get() = current.footerInk
}

object AuroraShapes {
    val Card = RoundedCornerShape(18.dp)
    val LargeCard = RoundedCornerShape(26.dp)
    val Button = RoundedCornerShape(18.dp)
    val Pill = RoundedCornerShape(50)
}

object AuroraGradients {
    val Main: Brush
        @Composable
        get() {
            val palette = LocalThemePalette.current
            return if (palette.hasGradients) {
                Brush.linearGradient(listOf(palette.primary, palette.accent, palette.cyan))
            } else {
                SolidColor(palette.primary)
            }
        }

    val VioletCyan: Brush
        @Composable
        get() {
            val palette = LocalThemePalette.current
            return if (palette.hasGradients) {
                Brush.linearGradient(listOf(palette.primary, palette.cyan))
            } else {
                SolidColor(palette.primary)
            }
        }

    val CoralPeach: Brush
        @Composable
        get() {
            val palette = LocalThemePalette.current
            return if (palette.hasGradients) {
                Brush.linearGradient(listOf(palette.accent, palette.accent))
            } else {
                SolidColor(palette.accent)
            }
        }

    val Hero: Brush
        @Composable
        get() {
            val palette = LocalThemePalette.current
            return SolidColor(palette.bg1)
        }
}

@Composable
fun AuroraBackground(content: @Composable () -> Unit) {
    val palette = LocalThemePalette.current
    if (palette.hasGradients) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(palette.bg0, palette.bg1, palette.bg0)
                    )
                )
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-70).dp, y = (-90).dp)
                    .size(280.dp)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                palette.primary.copy(alpha = 0.32f),
                                Color.Transparent
                            )
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 90.dp, y = 120.dp)
                    .size(260.dp)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                palette.accent.copy(alpha = 0.24f),
                                Color.Transparent
                            )
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = (-80).dp, y = 70.dp)
                    .size(300.dp)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                palette.cyan.copy(alpha = 0.20f),
                                Color.Transparent
                            )
                        )
                    )
            )
            content()
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.bg0)
        ) {
            content()
        }
    }
}

@Composable
fun AuroraCard(
    modifier: Modifier = Modifier,
    shape: Shape = AuroraShapes.Card,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier
            .shadow(8.dp, shape, ambientColor = AuroraColors.Bg0.copy(alpha = 0.28f), spotColor = AuroraColors.Bg0.copy(alpha = 0.28f)),
        shape = shape,
        color = AuroraColors.Glass,
        contentColor = AuroraColors.Ink,
        border = BorderStroke(1.dp, AuroraColors.Line)
    ) {
        Column(content = content)
    }
}

@Composable
fun AuroraGradientButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = AuroraShapes.Button,
    content: @Composable RowScope.() -> Unit
) {
    val palette = LocalThemePalette.current
    val backgroundBrush = if (enabled) {
        AuroraGradients.Main
    } else {
        SolidColor(palette.glass2)
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(backgroundBrush)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
fun AuroraPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    AuroraGradientButton(onClick = onClick, modifier = modifier, enabled = enabled) {
        Text(
            text = text,
            color = if (enabled) Color.White else AuroraColors.Muted,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
    }
}

@Composable
fun AuroraStatusDot(color: Color, modifier: Modifier = Modifier, contentDescription: String? = null) {
    Box(
        modifier = modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(color)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics {
                        this.contentDescription = contentDescription
                    }
                } else {
                    Modifier
                }
            )
    )
}

@Composable
fun AuroraStatusDot(status: OnlineStatusState, modifier: Modifier = Modifier) {
    AuroraStatusDot(
        color = status.color,
        modifier = modifier,
        contentDescription = status.description
    )
}

@Composable
fun StackedPresenceIndicator(
    status: OnlineStatusState,
    modifier: Modifier = Modifier,
    showLabels: Boolean = false,
    compact: Boolean = true
) {
    val dotSize = if (compact) 8.dp else 10.dp
    val borderColor = AuroraColors.Bg0
    Row(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = "Status: " + status.label
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(dotSize)
                .clip(CircleShape)
                .background(status.color)
                .border(BorderStroke(1.dp, borderColor), CircleShape)
        )
        if (showLabels) {
            Text(status.label, fontSize = 8.sp, color = AuroraColors.Muted, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun DetailedPresenceStatus(
    status: OnlineStatusState,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        AuroraStatusDot(status = status)
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = status.label, fontSize = 12.sp, color = status.color)
    }
}

@Composable
fun AuroraPill(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = AuroraColors.Green,
    background: Color = AuroraColors.Glass2
) {
    Surface(
        modifier = modifier,
        shape = AuroraShapes.Pill,
        color = background,
        contentColor = color
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AuroraStatusDot(color = color)
            Text(text = text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun AuroraSectionTitle(title: String, subtitle: String? = null) {
    Column {
        Text(
            text = title,
            color = AuroraColors.Ink,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                color = AuroraColors.Muted,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
fun AuroraMessageBubble(
    isOutgoing: Boolean,
    text: String,
    modifier: Modifier = Modifier,
    time: String? = null,
    msgStatus: String = "sent", // "sent", "delivered", "read"
    mentionPubkeys: List<String> = emptyList(),
    resolveName: (String) -> String = { it },
    resolveUsername: (String) -> String = { "" },
    onMentionClick: (String) -> Unit = {}
) {
    val palette = LocalThemePalette.current
    val shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (isOutgoing) 18.dp else 4.dp,
        bottomEnd = if (isOutgoing) 4.dp else 18.dp
    )
    Surface(
        modifier = modifier.widthIn(max = 280.dp),
        shape = shape,
        color = if (isOutgoing) palette.primary else palette.glass2,
        contentColor = if (isOutgoing) Color.White else palette.ink,
        border = BorderStroke(1.dp, if (isOutgoing) Color.Transparent else palette.line)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Column {
                if ((mentionPubkeys.isNotEmpty() || text.contains("@randooomai", ignoreCase = true)) && text.contains("@")) {
                    MentionText(
                        text = text,
                        mentions = mentionPubkeys,
                        resolveName = resolveName,
                        resolveUsername = resolveUsername,
                        mentionColor = if (isOutgoing) Color.White else AuroraColors.Cyan,
                        onMentionClick = onMentionClick,
                        color = if (isOutgoing) Color.White else palette.ink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal
                    )
                } else {
                    Text(
                        text = text,
                        fontSize = 14.sp,
                        color = if (isOutgoing) Color.White else palette.ink,
                        fontWeight = FontWeight.Normal
                    )
                }
                if (time != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        modifier = Modifier.align(Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = time,
                            fontSize = 10.sp,
                            color = if (isOutgoing) Color.White.copy(alpha = 0.75f) else palette.muted.copy(alpha = 0.75f)
                        )
                        if (isOutgoing) {
                            val tickColor = if (msgStatus == "read") Color.White else Color.White.copy(alpha = 0.75f)
                            Icon(
                                imageVector = if (msgStatus == "read" || msgStatus == "delivered") Icons.Default.DoneAll else Icons.Default.Done,
                                contentDescription = when (msgStatus) {
                                    "read" -> "Dibaca"
                                    "delivered" -> "Terkirim"
                                    else -> "Terkirim"
                                },
                                tint = tickColor,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AuroraTypingIndicator(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(AuroraColors.Muted))
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(AuroraColors.Muted))
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(AuroraColors.Muted))
    }
}

@Composable
fun RandooomAppTheme(
    themeMode: AppThemeMode,
    content: @Composable () -> Unit
) {
    val palette = when (themeMode) {
        AppThemeMode.MODS_SOLID -> ModsSolidPalette
        AppThemeMode.AURORA -> AuroraPalette
        AppThemeMode.MIDNIGHT -> MidnightPalette
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            val controller = WindowCompat.getInsetsController(window, view)
            val lightIcons = palette.bg0.luminance() > 0.5f
            controller.isAppearanceLightStatusBars = lightIcons
            controller.isAppearanceLightNavigationBars = lightIcons
        }
    }

    val colorScheme = if (themeMode == AppThemeMode.MODS_SOLID) {
        androidx.compose.material3.lightColorScheme(
            primary = palette.primary,
            onPrimary = Color.White,
            secondary = palette.cyan,
            onSecondary = Color.White,
            background = palette.bg0,
            onBackground = palette.ink,
            surface = palette.bg1,
            onSurface = palette.ink,
            surfaceVariant = palette.bg2,
            onSurfaceVariant = palette.muted,
            outline = palette.line,
            error = palette.red,
            onError = Color.White
        )
    } else {
        androidx.compose.material3.darkColorScheme(
            primary = palette.primary,
            onPrimary = Color.White,
            primaryContainer = palette.primary.copy(alpha = 0.24f),
            onPrimaryContainer = palette.ink,
            secondary = palette.cyan,
            onSecondary = palette.bg0,
            secondaryContainer = palette.cyan.copy(alpha = 0.14f),
            onSecondaryContainer = palette.cyan,
            tertiary = palette.accent,
            onTertiary = Color.White,
            background = palette.bg0,
            onBackground = palette.ink,
            surface = palette.bg1,
            onSurface = palette.ink,
            surfaceVariant = palette.bg2,
            onSurfaceVariant = palette.muted,
            outline = palette.line,
            error = palette.red,
            onError = Color.White
        )
    }

    CompositionLocalProvider(
        LocalThemePalette provides palette,
        LocalAppThemeMode provides themeMode
    ) {
        androidx.compose.material3.MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

@Composable
fun FullScreenImageViewer(
    imageSource: String,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    val context = androidx.compose.ui.platform.LocalContext.current

    val bitmap by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(initialValue = null, imageSource) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                when {
                    imageSource.startsWith("data:image") -> {
                        val base64 = imageSource.substringAfter(",", "")
                        val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                    imageSource.startsWith("content://") || imageSource.startsWith("file://") -> {
                        context.contentResolver.openInputStream(android.net.Uri.parse(imageSource))?.use {
                            android.graphics.BitmapFactory.decodeStream(it)
                        }
                    }
                    imageSource.startsWith("http://") || imageSource.startsWith("https://") -> {
                        val conn = (java.net.URL(imageSource).openConnection() as java.net.HttpURLConnection)
                        try {
                            conn.connectTimeout = 15000
                            conn.readTimeout = 30000
                            conn.inputStream.use { android.graphics.BitmapFactory.decodeStream(it) }
                        } finally {
                            conn.disconnect()
                        }
                    }
                    else -> {
                        val f = java.io.File(imageSource)
                        if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.absolutePath) else null
                    }
                }
            }.getOrNull()
        }
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    if (scale == 1f) {
                        offsetX = 0f
                        offsetY = 0f
                    } else {
                        offsetX += pan.x
                        offsetY += pan.y
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            androidx.compose.foundation.Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Full Image",
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offsetX,
                        translationY = offsetY
                    ),
                contentScale = ContentScale.Fit
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Tutup",
                    tint = Color.White
                )
            }

            IconButton(
                onClick = onSave,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
            ) {
                Icon(
                    Icons.Default.Download,
                    contentDescription = "Simpan",
                    tint = Color.White
                )
            }
        }
    }
    }
}
