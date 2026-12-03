package com.yanxu.android.ui.cooking

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.FarmColors

internal fun Modifier.kitchenSurface(): Modifier {
    val shape = RoundedCornerShape(16.dp)
    return clip(shape).background(FarmColors.Surface).border(1.dp, FarmColors.Border, shape)
}

@Composable
internal fun CounterLip() {
    Spacer(Modifier.fillMaxWidth().height(3.dp).background(
        Brush.verticalGradient(listOf(FarmColors.Border, FarmColors.Paper))))
}

@Composable
internal fun KitchenHob(lit: Boolean, moving: Boolean, modifier: Modifier) {
    val pulse = if (lit && moving) rememberInfiniteTransition(label = "火光").animateFloat(
        .62f, 1f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "炉火",
    ).value else .82f
    Canvas(modifier.semantics { contentDescription = if (lit) "在用炉灶" else "无火炉灶" }) {
        fun at(x: Float, y: Float) = Offset(size.width * x, size.height * y)
        fun area(w: Float, h: Float) = Size(size.width * w, size.height * h)
        val radius = CornerRadius(size.minDimension * .17f)
        val enamel = Color(0xFFE4DCCD)
        val iron = Color(0xFF675D50)
        drawOval(FarmColors.Ink.copy(alpha = .10f), at(.06f, .64f), area(.88f, .25f))
        drawRoundRect(Color(0xFFB6AA97), at(.04f, .28f), area(.92f, .55f), radius)
        drawRoundRect(enamel, at(.04f, .21f), area(.92f, .57f), radius)
        drawRoundRect(Color.White.copy(alpha = .78f), at(.055f, .23f), area(.89f, .53f), radius,
            style = Stroke(.8.dp.toPx()))
        drawOval(iron, at(.22f, .30f), area(.56f, .34f))
        drawOval(Color(0xFFAC9F8A), at(.28f, .34f), area(.44f, .26f), style = Stroke(1.dp.toPx()))
        if (lit) {
            drawOval(Color(0xFFEC9E58).copy(alpha = pulse * .42f), at(.18f, .25f), area(.64f, .44f))
            drawOval(Color(0xFFFFBD72), at(.27f, .32f), area(.46f, .28f), style = Stroke(2.5.dp.toPx()))
        }
        val center = at(.50f, .47f)
        for (foot in listOf(at(.19f, .30f), at(.81f, .30f), at(.19f, .65f), at(.81f, .65f))) {
            val inner = center + (foot - center) * .42f
            drawLine(iron, inner, foot, 2.8.dp.toPx(), StrokeCap.Round)
        }
        drawCircle(iron, 1.8.dp.toPx(), at(.82f, .68f))
    }
}

@Composable
internal fun KitchenSteam(moving: Boolean, modifier: Modifier) {
    val drift = if (moving) rememberInfiniteTransition(label = "热汽").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "升腾",
    ).value else .35f
    Canvas(modifier) {
        repeat(3) { index ->
            val phase = (drift + index / 3f) % 1f
            val x = size.width * (.30f + .20f * index)
            val y = size.height * (1.12f - .62f * phase)
            val path = Path().apply {
                moveTo(x, y)
                cubicTo(x + size.width * .14f, y - size.height * .20f,
                    x - size.width * .14f, y - size.height * .31f, x, y - size.height * .54f)
            }
            val opacity = kotlin.math.sin(phase * Math.PI).toFloat()
            drawPath(path, Color(0xFFA98665).copy(alpha = opacity * .66f),
                style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
internal fun ServingPlate(modifier: Modifier) {
    Canvas(modifier) {
        fun oval(color: Color, x: Float, y: Float, w: Float, h: Float, line: Float = 0f) {
            val origin = Offset(size.width * x, size.height * y)
            val shape = Size(size.width * w, size.height * h)
            if (line == 0f) drawOval(color, origin, shape)
            else drawOval(color, origin, shape, style = Stroke(line.dp.toPx()))
        }
        oval(FarmColors.Ink.copy(alpha = .09f), .08f, .54f, .84f, .30f)
        oval(Color(0xFFCEC6B6), .04f, .31f, .92f, .46f)
        oval(Color(0xFFFEFBF1), .03f, .24f, .94f, .47f)
        oval(Color(0xFFBFBBA3), .03f, .24f, .94f, .47f, 1f)
        oval(Color(0xFFD1CFB7), .13f, .32f, .74f, .30f, .8f)
        oval(Color(0xFFF5F1E4), .17f, .36f, .66f, .23f)
    }
}
