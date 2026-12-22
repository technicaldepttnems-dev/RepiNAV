package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Full-screen pulsing neon-red border & edge glow drawn non-blockingly over the screen
 * whenever current speed exceeds the active speed limit.
 */
@Composable
fun rememberNeonPulse(): Float {
    val transition = rememberInfiniteTransition(label = "neon_overspeed_pulse")
    val pulse by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 280, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "neon_pulse_alpha"
    )
    return pulse
}

@Composable
fun NeonOverspeedOverlay(
    visible: Boolean,
    strongFill: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (!visible) return
    val pulse = rememberNeonPulse()
    val neonCore = Color(0xFFFF1744)
    val neonGlow = Color(0xFFFF5252)

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val edgeDepth = (if (strongFill) 0.28f else 0.19f) * minOf(w, h)

        // Pulsing full-screen subtle crimson wash
        drawRect(
            color = neonCore.copy(alpha = (if (strongFill) 0.22f else 0.11f) * pulse)
        )

        // Top neon edge glow
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(neonCore.copy(alpha = 0.65f * pulse), Color.Transparent),
                startY = 0f,
                endY = edgeDepth
            ),
            topLeft = Offset.Zero,
            size = Size(w, edgeDepth)
        )
        // Bottom neon edge glow
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, neonCore.copy(alpha = 0.65f * pulse)),
                startY = h - edgeDepth,
                endY = h
            ),
            topLeft = Offset(0f, h - edgeDepth),
            size = Size(w, edgeDepth)
        )
        // Left neon edge glow
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(neonCore.copy(alpha = 0.60f * pulse), Color.Transparent),
                startX = 0f,
                endX = edgeDepth
            ),
            topLeft = Offset.Zero,
            size = Size(edgeDepth, h)
        )
        // Right neon edge glow
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, neonCore.copy(alpha = 0.60f * pulse)),
                startX = w - edgeDepth,
                endX = w
            ),
            topLeft = Offset(w - edgeDepth, 0f),
            size = Size(edgeDepth, h)
        )

        // Outer soft neon tube bloom
        val outerStroke = (if (strongFill) 16.dp else 12.dp).toPx()
        drawRoundRect(
            color = neonGlow.copy(alpha = 0.55f * pulse),
            topLeft = Offset(outerStroke / 2f, outerStroke / 2f),
            size = Size(w - outerStroke, h - outerStroke),
            cornerRadius = CornerRadius(22.dp.toPx(), 22.dp.toPx()),
            style = Stroke(width = outerStroke)
        )
        // Crisp hot white-red core tube
        val coreStroke = (if (strongFill) 6.dp else 4.5.dp).toPx()
        drawRoundRect(
            color = Color(0xFFFFD6DF).copy(alpha = 0.45f + 0.50f * pulse),
            topLeft = Offset(coreStroke / 2f + 2.dp.toPx(), coreStroke / 2f + 2.dp.toPx()),
            size = Size(w - coreStroke - 4.dp.toPx(), h - coreStroke - 4.dp.toPx()),
            cornerRadius = CornerRadius(20.dp.toPx(), 20.dp.toPx()),
            style = Stroke(width = coreStroke)
        )
    }
}
