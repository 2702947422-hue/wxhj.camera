package com.wxhj.camera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wxhj.camera.composition.Advice
import com.wxhj.camera.composition.AdviceKind
import kotlin.math.abs
import kotlin.math.sqrt

val Good = Color(0xFF4CD964)

/**
 * 叠在取景画面上的九宫格、水平线和提示。
 *
 * 界面锁定竖屏；用户横着拿手机时，整层跟着转，文字始终是正的。
 */
@Composable
fun GuideOverlay(
    advice: Advice?,
    isGridOn: Boolean,
    quarterTurns: Int,
    tilt: () -> Double?,
    modifier: Modifier = Modifier,
    countdown: Int? = null,
    note: String? = null,
) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val isSideways = quarterTurns % 2 == 1
        val width = if (isSideways) maxHeight else maxWidth
        val height = if (isSideways) maxWidth else maxHeight
        Box(Modifier.requiredSize(width, height).rotate(quarterTurns * 90f)) {
            // tilt 在绘制时才读取，手机晃动只重画这一层。
            Canvas(Modifier.fillMaxSize()) {
                if (isGridOn) drawGrid()
                tilt()?.let { drawLevel(it) }
            }
            if (advice != null) {
                AdviceSymbol(advice.kind, Modifier.align(symbolAlignment(advice.kind)).padding(24.dp))
                AdviceBubble(advice, Modifier.align(Alignment.TopCenter).padding(12.dp))
            }
            if (countdown != null) {
                Text(
                    countdown.toString(),
                    Modifier.align(Alignment.Center),
                    color = Color.White,
                    fontSize = 120.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(shadow = Shadow(Color.Black, blurRadius = 24f)),
                )
            }
            if (note != null) {
                Text(
                    note,
                    Modifier
                        .align(Alignment.BottomCenter)
                        // 下面留给变焦按钮。
                        .padding(start = 12.dp, end = 12.dp, bottom = 68.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    color = Color.White,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun DrawScope.drawGrid() {
    val color = Color.White.copy(alpha = 0.35f)
    for (index in 1..2) {
        val x = size.width * index / 3
        val y = size.height * index / 3
        drawLine(color, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        drawLine(color, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
    }
}

private fun DrawScope.drawLevel(tilt: Double) {
    if (abs(tilt) > 25) return
    val isLevel = abs(tilt) < 1
    // 手机向右歪，真实的水平线在屏幕里就向左歪。
    rotate(if (isLevel) 0f else -tilt.toFloat()) {
        drawLine(
            color = if (isLevel) Good else Color.White,
            start = center - Offset(55.dp.toPx(), 0f),
            end = center + Offset(55.dp.toPx(), 0f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun AdviceBubble(advice: Advice, modifier: Modifier) {
    val isPerfect = advice.kind == AdviceKind.PERFECT
    val textColor = if (isPerfect) Color.Black else Color.White
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (isPerfect) Good else Color.Black.copy(alpha = 0.6f))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            advice.spoken,
            color = textColor,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            advice.reason,
            color = textColor.copy(alpha = 0.85f),
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
    }
}

private fun symbolAlignment(kind: AdviceKind) = when (kind) {
    AdviceKind.AIM_LEFT -> Alignment.CenterStart
    AdviceKind.AIM_RIGHT -> Alignment.CenterEnd
    else -> Alignment.Center
}

/** 和提示对应的大图标：箭头、远近、旋转。 */
@Composable
private fun AdviceSymbol(kind: AdviceKind, modifier: Modifier) {
    val hasSymbol = when (kind) {
        AdviceKind.FIND_SUBJECT, AdviceKind.MORE_LIGHT, AdviceKind.TOO_BRIGHT,
        AdviceKind.BACKLIT, AdviceKind.GATHER, AdviceKind.LAY_FLAT,
        AdviceKind.HOLD_STEADY, AdviceKind.PERFECT -> false
        else -> true
    }
    if (!hasSymbol) return
    Canvas(modifier.size(56.dp)) {
        // 先画一圈深色描边，在亮背景上也看得清。
        drawSymbol(kind, Color.Black.copy(alpha = 0.45f), 10.dp.toPx())
        drawSymbol(kind, Accent, 6.dp.toPx())
    }
}

private fun DrawScope.drawSymbol(kind: AdviceKind, color: Color, width: Float) {
    when (kind) {
        AdviceKind.AIM_UP, AdviceKind.RAISE_PHONE -> drawArrow(0f, color, width)
        AdviceKind.AIM_RIGHT -> drawArrow(90f, color, width)
        AdviceKind.AIM_DOWN, AdviceKind.LOWER_PHONE -> drawArrow(180f, color, width)
        AdviceKind.AIM_LEFT -> drawArrow(270f, color, width)
        AdviceKind.MOVE_CLOSER -> drawDistance(isCloser = true, color, width)
        AdviceKind.STEP_BACK -> drawDistance(isCloser = false, color, width)
        AdviceKind.TURN_RIGHT -> drawTurn(color, width)
        AdviceKind.TURN_LEFT -> scale(-1f, 1f) { drawTurn(color, width) }
        else -> Unit
    }
}

private fun stroke(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.drawArrow(degrees: Float, color: Color, width: Float) = rotate(degrees) {
    val path = Path().apply {
        moveTo(size.width * 0.5f, size.height * 0.85f)
        lineTo(size.width * 0.5f, size.height * 0.15f)
        moveTo(size.width * 0.22f, size.height * 0.43f)
        lineTo(size.width * 0.5f, size.height * 0.15f)
        lineTo(size.width * 0.78f, size.height * 0.43f)
    }
    drawPath(path, color, style = stroke(width))
}

/** 走近是加号，退后是减号。 */
private fun DrawScope.drawDistance(isCloser: Boolean, color: Color, width: Float) {
    drawCircle(color, radius = size.width * 0.42f, style = stroke(width))
    val reach = size.width * 0.2f
    drawLine(color, center - Offset(reach, 0f), center + Offset(reach, 0f), width, StrokeCap.Round)
    if (isCloser) {
        drawLine(color, center - Offset(0f, reach), center + Offset(0f, reach), width, StrokeCap.Round)
    }
}

/** 顺时针的弯箭头。 */
private fun DrawScope.drawTurn(color: Color, width: Float) {
    val inset = size.width * 0.15f
    drawArc(
        color = color,
        startAngle = 180f,
        sweepAngle = 270f,
        useCenter = false,
        topLeft = Offset(inset, inset),
        size = Size(size.width - inset * 2, size.height - inset * 2),
        style = stroke(width),
    )
    // 圆弧在正下方结束，此时朝左走。
    val tip = Offset(size.width * 0.5f, size.height - inset)
    val wing = size.width * 0.16f
    val path = Path().apply {
        moveTo(tip.x + wing, tip.y - wing)
        lineTo(tip.x, tip.y)
        lineTo(tip.x + wing, tip.y + wing)
    }
    drawPath(path, color, style = stroke(width))
}

@Composable
fun Histogram(values: List<Float>, modifier: Modifier = Modifier) {
    Canvas(
        modifier
            .size(72.dp, 30.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Color.White.copy(alpha = 0.1f)),
    ) {
        val barWidth = size.width / maxOf(values.size, 1)
        values.forEachIndexed { index, value ->
            // 开方让暗部和亮部的小柱子也看得见。
            val height = size.height * sqrt(value)
            drawRect(
                Color.White.copy(alpha = 0.8f),
                topLeft = Offset(index * barWidth, size.height - height),
                size = Size(barWidth, height),
            )
        }
    }
}
