package com.sixcy.randooom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object AuroraColors {
    val Bg0 = Color(0xFF070B1C)
    val Bg1 = Color(0xFF0E1430)
    val Bg2 = Color(0xFF151C42)
    val Violet = Color(0xFF7C5CFC)
    val Violet2 = Color(0xFFA78BFF)
    val Coral = Color(0xFFFF6B81)
    val Coral2 = Color(0xFFFF9A76)
    val Cyan = Color(0xFF38D0F5)
    val Teal = Color(0xFF2DD4BF)
    val Green = Color(0xFF34D399)
    val Red = Color(0xFFFB7185)
    val Ink = Color(0xFFF3F5FF)
    val Muted = Color(0xFF98A1C9)
    val Faint = Color(0xFF6B75A3)
    val Line = Color(0x1AFFFFFF)
    val Glass = Color(0x0EFFFFFF)
    val Glass2 = Color(0x17FFFFFF)
}

object AuroraShapes {
    val Card = RoundedCornerShape(18.dp)
    val LargeCard = RoundedCornerShape(26.dp)
    val Button = RoundedCornerShape(18.dp)
    val Pill = RoundedCornerShape(50)
}

object AuroraGradients {
    val Main = Brush.linearGradient(
        colors = listOf(AuroraColors.Violet, AuroraColors.Coral, AuroraColors.Cyan)
    )
    val VioletCyan = Brush.linearGradient(
        colors = listOf(AuroraColors.Violet, AuroraColors.Cyan)
    )
    val CoralPeach = Brush.linearGradient(
        colors = listOf(AuroraColors.Coral, AuroraColors.Coral2)
    )
    val Hero = Brush.linearGradient(
        colors = listOf(
            AuroraColors.Violet.copy(alpha = 0.32f),
            AuroraColors.Cyan.copy(alpha = 0.14f)
        )
    )
}

@Composable
fun AuroraBackground(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(AuroraColors.Bg0, AuroraColors.Bg1, AuroraColors.Bg0)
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
                            AuroraColors.Violet.copy(alpha = 0.32f),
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
                            AuroraColors.Coral.copy(alpha = 0.24f),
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
                            AuroraColors.Cyan.copy(alpha = 0.20f),
                            Color.Transparent
                        )
                    )
                )
        )
        content()
    }
}

@Composable
fun AuroraCard(
    modifier: Modifier = Modifier,
    shape: Shape = AuroraShapes.Card,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier,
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
    Row(
        modifier = modifier
            .clip(shape)
            .background(
                if (enabled) {
                    AuroraGradients.Main
                } else {
                    Brush.verticalGradient(
                        colors = listOf(AuroraColors.Glass2, AuroraColors.Glass2)
                    )
                }
            )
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
        Text(text = text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

@Composable
fun AuroraStatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(color)
    )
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
    time: String? = null,
    msgStatus: String = "sent", // "sent", "delivered", "read"
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (isOutgoing) 18.dp else 4.dp,
        bottomEnd = if (isOutgoing) 4.dp else 18.dp
    )
    Surface(
        modifier = modifier.widthIn(max = 280.dp),
        shape = shape,
        color = if (isOutgoing) Color.Transparent else AuroraColors.Glass2,
        contentColor = if (isOutgoing) Color.White else AuroraColors.Ink,
        border = BorderStroke(1.dp, if (isOutgoing) Color.Transparent else AuroraColors.Line)
    ) {
        Box(
            modifier = Modifier
                .then(
                    if (isOutgoing) {
                        Modifier.background(AuroraGradients.Main)
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Column {
                Text(
                    text = text,
                    fontSize = 14.sp,
                    color = if (isOutgoing) Color.White else AuroraColors.Ink,
                    fontWeight = FontWeight.Normal
                )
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
                            color = if (isOutgoing) Color.White.copy(alpha = 0.75f) else AuroraColors.Muted.copy(alpha = 0.75f)
                        )
                        if (isOutgoing) {
                            val tickColor = if (msgStatus == "read") Color(0xFF38D0F5) else Color.White.copy(alpha = 0.75f)
                            Text(
                                text = if (msgStatus == "read" || msgStatus == "delivered") "✓✓" else "✓",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = tickColor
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
