package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonViolet
import com.example.ui.theme.ObsidianBg

/**
 * Authentic Termux-style app mark: pure black square with sharp white `>_` glyph and neon cyan glow.
 */
@Composable
fun ScxTermuxLogo(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    contentDescriptionText: String = "SCX Termux Logo"
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .semantics { contentDescription = contentDescriptionText }
            .shadow(
                elevation = 10.dp,
                shape = shape,
                ambientColor = NeonCyan,
                spotColor = NeonCyan
            )
            .clip(shape)
            .background(Color(0xFF04060A))
            .border(
                width = 1.5.dp,
                brush = Brush.linearGradient(
                    colors = listOf(NeonCyan, Color(0xFF00B8D4), NeonCyan.copy(alpha = 0.7f))
                ),
                shape = shape
            )
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(NeonCyan.copy(alpha = 0.25f), Color.Transparent),
                        center = Offset(this.size.width / 2f, this.size.height / 2f),
                        radius = this.size.maxDimension * 0.65f
                    )
                )
            }
    ) {
        Canvas(modifier = Modifier.size(size * 0.62f)) {
            val w = this.size.width
            val h = this.size.height
            val strokePx = (w * 0.14f).coerceAtLeast(2.4f)

            val chevron = Path().apply {
                moveTo(w * 0.08f, h * 0.22f)
                lineTo(w * 0.44f, h * 0.50f)
                lineTo(w * 0.08f, h * 0.78f)
            }
            drawPath(
                path = chevron,
                color = Color.White,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            drawLine(
                color = Color.White,
                start = Offset(w * 0.52f, h * 0.78f),
                end = Offset(w * 0.94f, h * 0.78f),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Dark cyber geometric wireframe & ambient neon glow background matching the reference video & screenshot.
 */
fun Modifier.cyberMeshBackground(): Modifier = this.drawBehind {
    // Base midnight gradient
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFF050811), Color(0xFF090E1C), Color(0xFF060812))
        )
    )

    // Subtle top-left cyan ambient glow
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(NeonCyan.copy(alpha = 0.14f), Color.Transparent),
            center = Offset(size.width * 0.12f, size.height * 0.08f),
            radius = size.width * 0.72f
        )
    )

    // Subtle mid-right violet/magenta ambient glow
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(NeonViolet.copy(alpha = 0.14f), Color.Transparent),
            center = Offset(size.width * 0.92f, size.height * 0.48f),
            radius = size.width * 0.65f
        )
    )

    // Subtle bottom-left teal glow
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(NeonMagenta.copy(alpha = 0.09f), Color.Transparent),
            center = Offset(size.width * 0.18f, size.height * 0.92f),
            radius = size.width * 0.6f
        )
    )

    // Low-poly cyber network lines (matching the dark wireframe edges behind the console card)
    val nodes = listOf(
        Offset(size.width * 0.04f, size.height * 0.04f),
        Offset(size.width * 0.36f, size.height * 0.02f),
        Offset(size.width * 0.78f, size.height * 0.05f),
        Offset(size.width * 0.97f, size.height * 0.16f),
        Offset(size.width * 0.02f, size.height * 0.34f),
        Offset(size.width * 0.96f, size.height * 0.44f),
        Offset(size.width * 0.04f, size.height * 0.68f),
        Offset(size.width * 0.95f, size.height * 0.74f),
        Offset(size.width * 0.28f, size.height * 0.96f),
        Offset(size.width * 0.82f, size.height * 0.95f)
    )
    val edges = listOf(
        0 to 1, 1 to 2, 2 to 3, 0 to 4, 1 to 4, 2 to 5, 3 to 5,
        4 to 6, 5 to 7, 6 to 8, 7 to 9, 8 to 9, 4 to 2, 6 to 5
    )
    edges.forEachIndexed { idx, (a, b) ->
        val color = if (idx % 2 == 0) NeonCyan.copy(alpha = 0.13f) else NeonViolet.copy(alpha = 0.14f)
        drawLine(
            color = color,
            start = nodes[a],
            end = nodes[b],
            strokeWidth = 1.dp.toPx()
        )
    }
    nodes.forEachIndexed { idx, pt ->
        drawCircle(
            color = if (idx % 2 == 0) NeonCyan.copy(alpha = 0.25f) else NeonMagenta.copy(alpha = 0.22f),
            radius = 2.dp.toPx(),
            center = pt
        )
    }
}

/**
 * Animated glowing cyan-violet-magenta gradient frame inspired by the reference dark neon console.
 */
@Composable
fun Modifier.neonConsoleFrame(cornerRadius: Dp = 18.dp): Modifier {
    val transition = rememberInfiniteTransition(label = "neon_border")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "neon_phase"
    )

    return this.drawBehind {
        val radiusPx = cornerRadius.toPx()
        val startX = size.width * phase * 0.4f
        val brush = Brush.linearGradient(
            colors = listOf(NeonCyan, NeonViolet, NeonMagenta, NeonCyan),
            start = Offset(startX, 0f),
            end = Offset(size.width - startX, size.height)
        )
        drawRoundRect(
            brush = brush,
            cornerRadius = CornerRadius(radiusPx, radiusPx),
            alpha = 0.28f,
            style = Stroke(width = 5.dp.toPx())
        )
        drawRoundRect(
            brush = brush,
            cornerRadius = CornerRadius(radiusPx, radiusPx),
            style = Stroke(width = 1.6.dp.toPx())
        )
    }
}
