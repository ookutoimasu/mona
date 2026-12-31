package com.example.ui.player

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.theme.LocalMonoGlass
import kotlinx.coroutines.isActive

/**
 * High-craft graphite vinyl disc for Mona's Vinyl Mode:
 * - Transparent outer corners (no dark square backdrop) for both White and Black OLED themes.
 * - Light-graphite vinyl body (#2B2E35 -> #191B21 -> #111318) with crisp 1.2.dp optical rim
 *   highlight and soft outer contour halo so the disc reads distinctly against #000000 OLED.
 * - 30 subtle concentric grooves (r = 0.48..0.97) rotating with the vinyl texture.
 * - Fixed diagonal SweepGradient specular light streaks (~10:30 and ~4:30) that do NOT rotate.
 * - Clean 46% circular album cover label (honors Monochrome covers) + 7% glass/metallic spindle.
 * - Continuous 18 deg/sec (360 deg / 20s) rotation locked to [motorSpeed] (0f..1f), never
 *   resetting to 0 deg on pause.
 */
@Composable
fun VinylDiscCover(
    trackId: String,
    coverPath: String?,
    contentDescription: String,
    monochrome: Boolean,
    isPlaying: Boolean,
    motorSpeed: Float,
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current
    var angleDegrees by remember { mutableFloatStateOf(0f) }

    val activeSpeed by rememberUpdatedState(
        when {
            motorSpeed > 0.005f -> motorSpeed.coerceIn(0f, 1.2f)
            isPlaying -> 1f
            else -> 0f
        },
    )

    // Continuous frame-accurate angular accumulation without resetting on pause
    LaunchedEffect(Unit) {
        var lastFrameNs = 0L
        while (isActive) {
            withFrameNanos { frameNs ->
                if (lastFrameNs != 0L) {
                    val dtSeconds = ((frameNs - lastFrameNs).coerceAtMost(50_000_000L)) / 1_000_000_000f
                    val speed = activeSpeed
                    if (speed > 0.001f) {
                        angleDegrees = (angleDegrees + (18f * speed * dtSeconds)) % 360f
                    }
                }
                lastFrameNs = frameNs
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .testTag("player_vinyl_disc")
            .fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val discSize = minOf(maxWidth, maxHeight)
        val labelSize = discSize * 0.46f

        // 1. Rotating vinyl body + concentric grooves + micro-grain variation
        Canvas(
            modifier = Modifier
                .size(discSize)
                .graphicsLayer { rotationZ = angleDegrees },
        ) {
            val radius = size.minDimension * 0.485f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)

            // Soft outer contour halo for clear OLED edge separation
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.92f to Color.Transparent,
                        0.965f to if (glass.isOledDark) {
                            Color.White.copy(alpha = 0.09f)
                        } else {
                            Color.Black.copy(alpha = 0.07f)
                        },
                        1.0f to Color.Transparent,
                    ),
                    center = center,
                    radius = size.minDimension * 0.5f,
                ),
                radius = size.minDimension * 0.5f,
                center = center,
            )

            // Graphite vinyl body gradient (distinct from #000000 OLED)
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFF2B2E35),
                        0.52f to Color(0xFF1E2027),
                        0.82f to Color(0xFF191B21),
                        1.0f to Color(0xFF111318),
                    ),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )

            // 30 delicate concentric grooves across r = 0.48..0.97
            val grooveCount = 30
            for (i in 0 until grooveCount) {
                val t = i.toFloat() / (grooveCount - 1).toFloat()
                val grooveRadius = radius * (0.485f + t * 0.485f)
                val alpha = when {
                    i % 5 == 0 -> 0.14f
                    i % 2 == 0 -> 0.075f
                    else -> 0.045f
                }
                drawCircle(
                    color = if (i % 3 == 0) Color.White.copy(alpha = alpha) else Color.Black.copy(alpha = alpha * 1.9f),
                    radius = grooveRadius,
                    center = center,
                    style = Stroke(width = 0.9.dp.toPx()),
                )
            }

            // Subtle run-out groove near inner label
            drawCircle(
                color = Color.White.copy(alpha = 0.12f),
                radius = radius * 0.478f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        // 2. Stationary realistic specular light streaks (fixed light source at ~10:30 & ~4:30)
        Canvas(modifier = Modifier.size(discSize)) {
            val radius = size.minDimension * 0.485f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)

            // Fixed SweepGradient specular reflection cones (~10:30 & ~4:30)
            drawCircle(
                brush = Brush.sweepGradient(
                    colorStops = arrayOf(
                        0.00f to Color.Transparent,
                        0.08f to Color.White.copy(alpha = 0.02f),
                        0.13f to Color.White.copy(alpha = 0.14f), // ~4:30 reflection
                        0.18f to Color.White.copy(alpha = 0.03f),
                        0.26f to Color.Transparent,
                        0.50f to Color.Transparent,
                        0.57f to Color.White.copy(alpha = 0.03f),
                        0.63f to Color.White.copy(alpha = 0.17f), // ~10:30 primary specular
                        0.69f to Color.White.copy(alpha = 0.03f),
                        0.78f to Color.Transparent,
                        1.00f to Color.Transparent,
                    ),
                    center = center,
                ),
                radius = radius,
                center = center,
            )

            // Crisp 1.2.dp optical rim highlight
            drawCircle(
                color = if (glass.isOledDark) {
                    Color.White.copy(alpha = 0.24f)
                } else {
                    Color.Black.copy(alpha = 0.16f)
                },
                radius = radius,
                center = center,
                style = Stroke(width = 1.2.dp.toPx()),
            )
        }

        // 3. Rotating circular central album label (46% diameter, clean artwork, crossfades on track change)
        Box(
            modifier = Modifier
                .size(labelSize)
                .graphicsLayer { rotationZ = angleDegrees }
                .clip(CircleShape)
                .background(Color(0xFF181A20)),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(
                targetState = trackId to coverPath,
                animationSpec = tween(durationMillis = 280),
                label = "vinylLabelCrossfade",
            ) { (_, path) ->
                MonoCleanCover(
                    coverPath = path,
                    contentDescription = contentDescription,
                    monochrome = monochrome,
                    cornerRadius = labelSize / 2f,
                    borderWidth = 0.dp,
                    placeholderIconSize = 36.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // 4. Label separator ring + stationary metallic/glass center spindle (~7% diameter) with micro-highlight
        Canvas(modifier = Modifier.size(discSize)) {
            val radius = size.minDimension * 0.485f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val labelRadius = (size.minDimension * 0.46f) * 0.5f
            val spindleOuterRadius = (size.minDimension * 0.072f) * 0.5f
            val spindleHoleRadius = spindleOuterRadius * 0.48f

            // Fine optical separator ring around the central cover label
            drawCircle(
                color = Color.White.copy(alpha = 0.24f),
                radius = labelRadius,
                center = center,
                style = Stroke(width = 1.1.dp.toPx()),
            )

            // Spindle shadow ring
            drawCircle(
                color = Color.Black.copy(alpha = 0.55f),
                radius = spindleOuterRadius * 1.18f,
                center = center,
            )

            // Metallic / optical glass spindle collar
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFE5E7EC),
                        Color(0xFF8C919C),
                        Color(0xFF2B2E35),
                    ),
                    start = Offset(center.x - spindleOuterRadius, center.y - spindleOuterRadius),
                    end = Offset(center.x + spindleOuterRadius, center.y + spindleOuterRadius),
                ),
                radius = spindleOuterRadius,
                center = center,
            )

            // Inner spindle hole (matches theme canvas feel)
            drawCircle(
                color = if (glass.isOledDark) Color(0xFF0A0B0E) else Color(0xFFE9EBF0),
                radius = spindleHoleRadius,
                center = center,
            )

            // Micro specular dot on top-left of spindle rim
            drawCircle(
                color = Color.White.copy(alpha = 0.72f),
                radius = (spindleOuterRadius * 0.22f).coerceAtLeast(1.2.dp.toPx()),
                center = Offset(
                    center.x - spindleOuterRadius * 0.42f,
                    center.y - spindleOuterRadius * 0.42f,
                ),
            )
        }
    }
}
