package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Custom monochrome transport & player icons (24.dp viewport, rounded 1.85dp strokes)
 * following clean Spotify-inspired geometry strictly in Mona's monochrome palette.
 */
val MonaShuffleIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaShuffleIcon",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // Upper-left to lower-right smooth S-curve
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(3.2f, 7.2f)
            lineTo(6.4f, 7.2f)
            curveTo(10.2f, 7.2f, 12.6f, 16.8f, 16.8f, 16.8f)
            lineTo(20.2f, 16.8f)
        }
        // Lower-right arrowhead >
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(17.7f, 14.3f)
            lineTo(20.4f, 16.8f)
            lineTo(17.7f, 19.3f)
        }
        // Lower-left to upper-right smooth S-curve
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(3.2f, 16.8f)
            lineTo(6.4f, 16.8f)
            curveTo(10.2f, 16.8f, 12.6f, 7.2f, 16.8f, 7.2f)
            lineTo(20.2f, 7.2f)
        }
        // Upper-right arrowhead >
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(17.7f, 4.7f)
            lineTo(20.4f, 7.2f)
            lineTo(17.7f, 9.7f)
        }
    }.build()
}

val MonaRepeatIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaRepeatIcon",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // Wide rounded rectangle loop with gap before bottom-left arrow
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6.8f, 17.8f)
            curveTo(4.9f, 17.6f, 3.6f, 16.1f, 3.6f, 14.1f)
            lineTo(3.6f, 9.6f)
            curveTo(3.6f, 7.5f, 5.2f, 5.9f, 7.3f, 5.9f)
            lineTo(16.7f, 5.9f)
            curveTo(18.8f, 5.9f, 20.4f, 7.5f, 20.4f, 9.6f)
            lineTo(20.4f, 14.1f)
            curveTo(20.4f, 16.2f, 18.8f, 17.8f, 16.7f, 17.8f)
            lineTo(11.1f, 17.8f)
        }
        // Bottom-bar left-pointing arrowhead <
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(13.4f, 15.4f)
            lineTo(10.8f, 17.8f)
            lineTo(13.4f, 20.2f)
        }
    }.build()
}

val MonaRepeatOneIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaRepeatOneIcon",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // Same wide rounded rectangle loop with gap before bottom-left arrow
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6.8f, 17.8f)
            curveTo(4.9f, 17.6f, 3.6f, 16.1f, 3.6f, 14.1f)
            lineTo(3.6f, 9.6f)
            curveTo(3.6f, 7.5f, 5.2f, 5.9f, 7.3f, 5.9f)
            lineTo(16.7f, 5.9f)
            curveTo(18.8f, 5.9f, 20.4f, 7.5f, 20.4f, 9.6f)
            lineTo(20.4f, 14.1f)
            curveTo(20.4f, 16.2f, 18.8f, 17.8f, 16.7f, 17.8f)
            lineTo(11.1f, 17.8f)
        }
        // Bottom-bar left-pointing arrowhead <
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(13.4f, 15.4f)
            lineTo(10.8f, 17.8f)
            lineTo(13.4f, 20.2f)
        }
        // Clean geometric "1" centered inside the loop
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(11.0f, 10.3f)
            lineTo(12.3f, 9.2f)
            lineTo(12.3f, 14.4f)
        }
    }.build()
}

val MonaQueueIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaQueueIcon",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // Top hollow rounded capsule (current playing track)
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6.2f, 5.4f)
            lineTo(17.8f, 5.4f)
            curveTo(19.0f, 5.4f, 20.0f, 6.4f, 20.0f, 7.6f)
            curveTo(20.0f, 8.8f, 19.0f, 9.8f, 17.8f, 9.8f)
            lineTo(6.2f, 9.8f)
            curveTo(5.0f, 9.8f, 4.0f, 8.8f, 4.0f, 7.6f)
            curveTo(4.0f, 6.4f, 5.0f, 5.4f, 6.2f, 5.4f)
            close()
        }
        // Middle horizontal line
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(4.0f, 14.1f)
            lineTo(20.0f, 14.1f)
        }
        // Bottom horizontal line
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(4.0f, 18.4f)
            lineTo(20.0f, 18.4f)
        }
    }.build()
}

val MonaVinylIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaVinylIcon",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // Outer vinyl rim
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(12f, 2.8f)
            arcTo(9.2f, 9.2f, 0f, true, true, 11.99f, 2.8f)
            close()
        }
        // Subtle groove arc (top-left)
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.3f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(6.6f, 10.6f)
            arcTo(5.6f, 5.6f, 0f, false, true, 10.6f, 6.6f)
        }
        // Inner label circle
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.6f,
        ) {
            moveTo(12f, 8.7f)
            arcTo(3.3f, 3.3f, 0f, true, true, 11.99f, 8.7f)
            close()
        }
        // Center spindle dot
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 11.0f)
            arcTo(1.0f, 1.0f, 0f, true, true, 11.99f, 11.0f)
            close()
        }
    }.build()
}
