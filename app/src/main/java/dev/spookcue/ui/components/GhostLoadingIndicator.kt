package dev.spookcue.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spookcue.ui.theme.LunarSlate
import dev.spookcue.ui.theme.LunarSlateMuted
import dev.spookcue.ui.theme.PureBlack
import kotlin.math.PI
import kotlin.math.sin

/**
 * Procedural loading animation that matches the exact SpookCue app ghost geometry
 * with floating motion, soft ambient glow, and an undulating animated bottom skirt wave.
 */
@Composable
fun GhostLoadingIndicator(
    modifier: Modifier = Modifier,
    statusText: String = "Summoning Jump Scare Catalog...",
    subText: String = "Synchronizing horror timestamps"
) {
    val infiniteTransition = rememberInfiniteTransition(label = "GhostMotion")

    // Vertical floating animation
    val floatOffset by infiniteTransition.animateFloat(
        initialValue = -10f,
        targetValue = 10f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "GhostFloat"
    )

    // Undulating bottom wave phase (0 to 2*PI)
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "GhostWave"
    )

    // Ambient glow pulse
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.15f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "GlowPulse"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Canvas(
                modifier = Modifier.size(160.dp)
            ) {
                val scale = size.minDimension / 90f
                val centerX = size.width / 2f
                val centerY = (size.height / 2f) + (floatOffset * scale * 0.8f)

                // 1. Ambient radial glow behind the ghost
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = glowAlpha),
                            Color.White.copy(alpha = glowAlpha * 0.4f),
                            Color.Transparent
                        ),
                        center = Offset(centerX, centerY),
                        radius = size.minDimension * 0.48f
                    ),
                    radius = size.minDimension * 0.48f,
                    center = Offset(centerX, centerY)
                )

                // 2. Exact App Ghost Silhouette with animated bottom skirt
                drawAnimatedGhost(
                    scale = scale,
                    originX = centerX - (54f * scale),
                    originY = centerY - (53f * scale),
                    wavePhase = wavePhase
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = statusText,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = LunarSlate,
                letterSpacing = 0.5.sp
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = subText,
                style = MaterialTheme.typography.bodySmall,
                color = LunarSlateMuted
            )
        }
    }
}

/**
 * Draws the exact Option A tapered ghost vector path from ic_launcher_foreground.xml:
 *   M54,26.5 C39.5,26.5 33,36.5 33.2,48
 *   C33.5,60 36.8,72.5 40.5,78.6
 *   C43.5,83.2 48,71.8 54,71.8
 *   C60,71.8 64.5,83.2 67.5,78.6
 *   C71.2,72.5 74.5,60 74.8,48
 *   C75,36.5 68.5,26.5 54,26.5 Z
 * Eyes:
 *   (46.2, 43.2) rx=3.3, ry=4.2 and (61.8, 43.2) rx=3.3, ry=4.2
 */
private fun DrawScope.drawAnimatedGhost(
    scale: Float,
    originX: Float,
    originY: Float,
    wavePhase: Float
) {
    // Subtle dynamic offsets for the tapered 2-tail bottom hem
    val wave1 = (sin(wavePhase.toDouble()) * 2.4).toFloat()
    val wave2 = (sin((wavePhase + PI * 0.7).toDouble()) * 2.4).toFloat()
    val wave3 = (sin((wavePhase + PI * 1.4).toDouble()) * 2.4).toFloat()

    val path = Path().apply {
        moveTo(originX + 54f * scale, originY + 26.5f * scale)

        // Left upper dome
        cubicTo(
            originX + 39.5f * scale, originY + 26.5f * scale,
            originX + 33f * scale, originY + 36.5f * scale,
            originX + 33.2f * scale, originY + 48f * scale
        )
        // Tapered left lower body into left tail
        cubicTo(
            originX + 33.5f * scale, originY + 60f * scale,
            originX + 36.8f * scale, originY + 72.5f * scale,
            originX + 40.5f * scale, originY + (78.6f + wave1 * 0.45f) * scale
        )
        // Left tail swoop up into central arch
        cubicTo(
            originX + 43.5f * scale, originY + (83.2f + wave1) * scale,
            originX + 48f * scale, originY + (71.8f - wave2 * 0.7f) * scale,
            originX + 54f * scale, originY + (71.8f + wave2 * 0.5f) * scale
        )
        // Central arch down into right tail swoop
        cubicTo(
            originX + 60f * scale, originY + (71.8f - wave3 * 0.7f) * scale,
            originX + 64.5f * scale, originY + (83.2f + wave3) * scale,
            originX + 67.5f * scale, originY + (78.6f - wave1 * 0.45f) * scale
        )
        // Right tail up into right upper dome
        cubicTo(
            originX + 71.2f * scale, originY + 72.5f * scale,
            originX + 74.5f * scale, originY + 60f * scale,
            originX + 74.8f * scale, originY + 48f * scale
        )
        cubicTo(
            originX + 75f * scale, originY + 36.5f * scale,
            originX + 68.5f * scale, originY + 26.5f * scale,
            originX + 54f * scale, originY + 26.5f * scale
        )
        close()
    }

    drawPath(path = path, color = Color.White)

    // Left eye (center 46.2, 43.2, radii rx=3.3, ry=4.2)
    drawOval(
        color = PureBlack,
        topLeft = Offset(originX + 42.9f * scale, originY + 39f * scale),
        size = androidx.compose.ui.geometry.Size(6.6f * scale, 8.4f * scale)
    )

    // Right eye (center 61.8, 43.2, radii rx=3.3, ry=4.2)
    drawOval(
        color = PureBlack,
        topLeft = Offset(originX + 58.5f * scale, originY + 39f * scale),
        size = androidx.compose.ui.geometry.Size(6.6f * scale, 8.4f * scale)
    )
}
