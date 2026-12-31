package com.example.ui.designsystem

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import coil.compose.AsyncImage
import com.example.ui.theme.LocalMonoGlass
import java.io.File

/**
 * Transparent 48.dp touch-target icon button without circular outline,
 * keeping track rows and secondary controls visually clean like Spotify.
 */
@Composable
fun CompactIconButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    testTag: String? = null,
    content: @Composable () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.88f else 1f,
        animationSpec = GlassPressSpring,
        label = "compactIconScale",
    )

    Box(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .minimumInteractiveComponentSize()
            .size(48.dp)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(bounded = false, radius = 22.dp, color = glass.textPrimary),
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.35f
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/**
 * Clean square cover art with crisp corners and delicate 0.5.dp optical edge
 * (no heavy passe-partout border on list rows or OLED dark fullscreen).
 */
@Composable
fun MonoCleanCover(
    coverPath: String?,
    contentDescription: String,
    monochrome: Boolean,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 8.dp,
    borderWidth: Dp = 0.5.dp,
    placeholderIconSize: Dp = 20.dp,
) {
    val glass = LocalMonoGlass.current
    val saturation by animateFloatAsState(
        targetValue = if (monochrome) 0f else 1f,
        animationSpec = tween(durationMillis = 220),
        label = "cleanCoverSat",
    )
    val colorFilter = remember(saturation) {
        if (saturation >= 0.99f) null
        else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(saturation) })
    }
    val coverFile = remember(coverPath) {
        coverPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
    }
    val shape = RoundedCornerShape(cornerRadius)
    val rimColor = if (glass.isOledDark) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.Black.copy(alpha = 0.08f)
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = if (glass.isOledDark) {
                        listOf(Color(0xFF20222A), Color(0xFF121318))
                    } else {
                        listOf(Color(0xFFECEEF3), Color(0xFFE0E3EC))
                    },
                ),
            )
            .then(
                if (borderWidth > 0.dp) Modifier.border(borderWidth, rimColor, shape) else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (coverFile != null) {
            AsyncImage(
                model = coverFile,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                colorFilter = colorFilter,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = contentDescription,
                tint = glass.textMuted,
                modifier = Modifier.size(placeholderIconSize),
            )
        }
    }
}

/**
 * 2x2 square cover collage for Playlists (falls back cleanly to 1 cover or monochrome glyph).
 */
@Composable
fun PlaylistCollageCover(
    coverPaths: List<String?>,
    contentDescription: String,
    monochrome: Boolean,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    placeholderIconSize: Dp = 24.dp,
) {
    val validCovers = remember(coverPaths) {
        coverPaths.filterNotNull().filter { it.isNotBlank() && File(it).exists() }.distinct().take(4)
    }
    if (validCovers.size < 4) {
        MonoCleanCover(
            coverPath = validCovers.firstOrNull(),
            contentDescription = contentDescription,
            monochrome = monochrome,
            modifier = modifier,
            cornerRadius = cornerRadius,
            placeholderIconSize = placeholderIconSize,
        )
        return
    }

    val glass = LocalMonoGlass.current
    val saturation by animateFloatAsState(
        targetValue = if (monochrome) 0f else 1f,
        animationSpec = tween(durationMillis = 220),
        label = "collageSat",
    )
    val colorFilter = remember(saturation) {
        if (saturation >= 0.99f) null
        else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(saturation) })
    }
    val shape = RoundedCornerShape(cornerRadius)
    val rimColor = if (glass.isOledDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)
    // Dark neutral base ensures zero white subpixel bleed even under GPU scaling/scrolling
    val seamSafeBackdrop = if (glass.isOledDark) Color(0xFF14161B) else Color(0xFF1A1B1F)

    Layout(
        content = {
            AsyncImage(
                model = File(validCovers[0]),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                colorFilter = colorFilter,
            )
            AsyncImage(
                model = File(validCovers[1]),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = colorFilter,
            )
            AsyncImage(
                model = File(validCovers[2]),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = colorFilter,
            )
            AsyncImage(
                model = File(validCovers[3]),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = colorFilter,
            )
        },
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(seamSafeBackdrop)
            .border(0.5.dp, rimColor, shape),
    ) { measurables, constraints ->
        val width = constraints.maxWidth.coerceAtLeast(2)
        val height = constraints.maxHeight.coerceAtLeast(2)
        val leftW = width / 2
        val rightW = width - leftW
        val topH = height / 2
        val bottomH = height - topH

        val tl = measurables[0].measure(Constraints.fixed(leftW, topH))
        val tr = measurables[1].measure(Constraints.fixed(rightW, topH))
        val bl = measurables[2].measure(Constraints.fixed(leftW, bottomH))
        val br = measurables[3].measure(Constraints.fixed(rightW, bottomH))

        layout(width, height) {
            tl.place(0, 0)
            tr.place(leftW, 0)
            bl.place(0, topH)
            br.place(leftW, topH)
        }
    }
}

/**
 * Animated 3-bar monochrome equalizer shown inline beside the active track title.
 */
@Composable
fun AnimatedEqualizerBars(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    color: Color = LocalMonoGlass.current.textPrimary,
    size: Dp = 14.dp,
) {
    val transition = rememberInfiniteTransition(label = "eqBars")
    val bar1 by transition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(420, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "eqBar1",
    )
    val bar2 by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.22f,
        animationSpec = infiniteRepeatable(
            animation = tween(540, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "eqBar2",
    )
    val bar3 by transition.animateFloat(
        initialValue = 0.42f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(360, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "eqBar3",
    )

    val h1 = if (isPlaying) bar1 else 0.34f
    val h2 = if (isPlaying) bar2 else 0.62f
    val h3 = if (isPlaying) bar3 else 0.44f

    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = if (isPlaying) "Playing" else "Paused" },
    ) {
        val gap = this.size.width * 0.16f
        val barWidth = (this.size.width - gap * 2f) / 3f
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val heights = listOf(h1, h2, h3)

        heights.forEachIndexed { idx, frac ->
            val barH = (this.size.height * frac).coerceAtLeast(barWidth)
            val left = idx * (barWidth + gap)
            drawRoundRect(
                color = color,
                topLeft = Offset(left, this.size.height - barH),
                size = Size(barWidth, barH),
                cornerRadius = radius,
            )
        }
    }
}

sealed interface GlassMenuEntry {
    data class Action(
        val label: String,
        val icon: ImageVector,
        val trailingText: String? = null,
        val muted: Boolean = false,
        val testTag: String? = null,
        val onClick: () -> Unit,
    ) : GlassMenuEntry

    data class Toggle(
        val label: String,
        val icon: ImageVector,
        val checked: Boolean,
        val testTag: String? = null,
        val onToggle: () -> Unit,
    ) : GlassMenuEntry

    data object Divider : GlassMenuEntry
}

/**
 * Floating Monochrome Optical Liquid Glass popover menu backed by real Haze blur.
 * Replaces flat Material DropdownMenu across track rows, player overflow, and detail screens.
 */
@Composable
fun LiquidGlassPopoverMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    entries: List<GlassMenuEntry>,
    alignment: Alignment = Alignment.TopEnd,
    offset: IntOffset = IntOffset(0, 12),
    width: Dp = 236.dp,
) {
    if (!expanded) return
    val glass = LocalMonoGlass.current
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val enterProgress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(
            durationMillis = com.example.ui.theme.MonaMotion.POPOVER_ANIM_DURATION_MS,
            easing = com.example.ui.theme.MonaMotion.SheetEnterEasing,
        ),
        label = "popoverEnter",
    )

    Popup(
        alignment = alignment,
        offset = offset,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        LiquidGlassSurface(
            modifier = Modifier
                .width(width)
                .padding(4.dp)
                .graphicsLayer {
                    alpha = enterProgress
                    val s = 0.94f + 0.06f * enterProgress
                    scaleX = s
                    scaleY = s
                },
            shape = RoundedCornerShape(22.dp),
            cornerRadius = 22.dp,
            level = GlassLevel.Menu,
            useBackdropBlur = true,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
            ) {
                entries.forEach { entry ->
                    when (entry) {
                        is GlassMenuEntry.Divider -> {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                                color = glass.divider,
                            )
                        }
                        is GlassMenuEntry.Action -> {
                            Row(
                                modifier = Modifier
                                    .then(if (entry.testTag != null) Modifier.testTag(entry.testTag) else Modifier)
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .clickable {
                                        onDismissRequest()
                                        entry.onClick()
                                    }
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = entry.icon,
                                    contentDescription = null,
                                    tint = if (entry.muted) glass.textSecondary else glass.textPrimary,
                                    modifier = Modifier.size(19.dp),
                                )
                                Text(
                                    text = entry.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (entry.muted) glass.textSecondary else glass.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!entry.trailingText.isNullOrBlank()) {
                                    Text(
                                        text = entry.trailingText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = glass.textMuted,
                                    )
                                }
                            }
                        }
                        is GlassMenuEntry.Toggle -> {
                            Row(
                                modifier = Modifier
                                    .then(if (entry.testTag != null) Modifier.testTag(entry.testTag) else Modifier)
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .clickable { entry.onToggle() }
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = entry.icon,
                                    contentDescription = null,
                                    tint = glass.textPrimary,
                                    modifier = Modifier.size(19.dp),
                                )
                                Text(
                                    text = entry.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = glass.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (entry.checked) glass.textPrimary else glass.textMuted.copy(alpha = 0.22f),
                                        )
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        text = if (entry.checked) "ON" else "OFF",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (entry.checked) {
                                            if (glass.isOledDark) Color.Black else Color.White
                                        } else {
                                            glass.textSecondary
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
