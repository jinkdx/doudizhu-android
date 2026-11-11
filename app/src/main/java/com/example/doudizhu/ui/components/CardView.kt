package com.example.doudizhu.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.doudizhu.domain.Card
import kotlin.math.min

private val RED = Color(0xFFD23232)
private val BLACK = Color(0xFF1A1A1A)
private val WILD_BG = Color(0xFF7C3AED)

/**
 * 单张牌视图。selected 时上移表示选中。
 *
 * 尺寸由 [width] / [height] 指定。此前内部写死 46x64，会覆盖外部传入的 size，
 * 导致底牌与出牌记录被放大到 64dp 高，挤爆中部区域（出牌不显示、底部按钮被裁）。
 */
@Composable
fun CardView(
    card: Card,
    modifier: Modifier = Modifier,
    width: Dp = 46.dp,
    height: Dp = 64.dp,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit = {}
) {
    val (fg, bg) = when {
        card.isWild -> (Color.White to WILD_BG)
        card.isJoker -> (if (card.rank == 17) RED else BLACK) to Color(0xFFFDFDFD)
        card.suit == 1 || card.suit == 3 -> (RED to Color(0xFFFDFDFD)) // 红桃/方块
        else -> (BLACK to Color(0xFFFDFDFD))                            // 黑桃/梅花
    }
    // 牌面：点数在上、花色在下、整体居中（完整展开时清晰可读）
    val labelSize = (height.value * 0.34f).sp
    val suitSize = (height.value * 0.28f).sp
    // 选中上移改为动画，手感更顺滑
    val offsetY by animateDpAsState(
        targetValue = if (selected) (-8).dp else 0.dp,
        label = "cardLift"
    )
    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .offset(y = offsetY)
            .shadow(if (selected) 3.dp else 1.5.dp, RoundedCornerShape(6.dp))
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(0.7.dp, Color(0x1A000000), RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (card.isWild) {
                val label = when (card.rank) {
                    11 -> "J"; 12 -> "Q"; 13 -> "K"; 14 -> "A"; 15 -> "2"
                    else -> card.rank.toString()
                }
                Text(
                    label,
                    color = Color.White,
                    fontSize = labelSize,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "癞",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = (height.value * 0.16f).sp
                )
            } else if (card.isJoker) {
                // 矢量卡通小丑：大王红帽红衣、小王黑帽黑衣，靠颜色区分大小
                val jokerColor = if (card.rank == 17) RED else BLACK
                JokerFace(jokerColor = jokerColor, modifier = Modifier.fillMaxSize())
            } else {
                val label = when (card.rank) {
                    11 -> "J"; 12 -> "Q"; 13 -> "K"; 14 -> "A"; 15 -> "2"
                    else -> card.rank.toString()
                }
                val suitChar = when (card.suit) {
                    0 -> "♠"; 1 -> "♥"; 2 -> "♣"; else -> "♦"
                }
                Text(label, color = fg, fontSize = labelSize, fontWeight = FontWeight.Bold)
                Text(suitChar, color = fg, fontSize = suitSize)
            }
        }
    }
}

/**
 * 矢量卡通小丑：尖顶帽（帽尖绒球）+ 圆脸 + 眼睛 + 红鼻 + 笑嘴 + 波浪衣领。
 * 大王红帽红衣、小王黑帽黑衣，靠颜色区分大小。所有元素按牌面宽高等比缩放，
 * 因此在手牌（40×62）、出牌（30×44）、底牌（18×25）三种尺寸下都能正确显示。
 */
@Composable
private fun JokerFace(jokerColor: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        // 波浪衣领（底部一排绒球）
        val ruffleR = w * 0.082f
        val ruffleY = h * 0.84f
        for (i in 0..5) {
            val cx = w * (0.13f + 0.148f * i)
            drawCircle(jokerColor, radius = ruffleR, center = Offset(cx, ruffleY))
        }
        // 圆脸
        val faceCx = w * 0.5f
        val faceCy = h * 0.55f
        val faceR = min(w, h) * 0.30f
        drawCircle(Color(0xFFF4D7B0), radius = faceR, center = Offset(faceCx, faceCy))
        // 尖顶帽
        val hat = Path().apply {
            moveTo(w * 0.5f, h * 0.04f)
            lineTo(w * 0.16f, h * 0.43f)
            lineTo(w * 0.84f, h * 0.43f)
            close()
        }
        drawPath(hat, jokerColor)
        // 帽尖绒球
        drawCircle(Color.White, radius = w * 0.07f, center = Offset(w * 0.5f, h * 0.045f))
        // 眼睛
        val eyeR = w * 0.045f
        val eyeY = h * 0.51f
        drawCircle(Color(0xFF1A1A1A), radius = eyeR, center = Offset(w * 0.39f, eyeY))
        drawCircle(Color(0xFF1A1A1A), radius = eyeR, center = Offset(w * 0.61f, eyeY))
        // 红鼻
        drawCircle(Color(0xFFD23232), radius = w * 0.055f, center = Offset(w * 0.5f, h * 0.59f))
        // 笑嘴（弧线）
        val mouth = Path().apply {
            moveTo(w * 0.37f, h * 0.63f)
            quadraticTo(w * 0.5f, h * 0.78f, w * 0.63f, h * 0.63f)
        }
        drawPath(mouth, Color(0xFF9B3B2A), style = Stroke(width = w * 0.04f, cap = StrokeCap.Round))
    }
}

/** 牌背（对手手牌占位）。 */
@Composable
fun CardBack(modifier: Modifier = Modifier, size: Dp = 36.dp) {
    Box(
        modifier = modifier
            .width(size)
            .height(size * 1.4f)
            .clip(RoundedCornerShape(5.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f))
            .border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(5.dp))
    )
}
