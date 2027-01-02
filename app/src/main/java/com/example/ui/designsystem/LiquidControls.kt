package com.example.ui.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.ObsidianBottom
import com.example.ui.theme.ObsidianTop
import com.example.ui.theme.OledBlack
import com.example.ui.theme.SlateShadow
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * Primary glossy obsidian pill CTA / Play-Pause / Active button (.liquid-ink-btn).
 * In OLED Black mode uses high-contrast luminous crystal white ink so primary controls stay unmistakable.
 */
@Composable
fun LiquidInkButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minHeight: Dp = 48.dp,
    horizontalPadding: Dp = 20.dp,
    testTag: String? = null,
    contentDescription: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val glass = LocalMonoGlass.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.945f else 1f,
        animationSpec = GlassPressSpring,
        label = "inkBtnScale",
    )

    val bgBrush = remember(glass.isOledDark) {
        if (glass.isOledDark) {
            Brush.verticalGradient(
                colors = listOf(Color(0xFFFFFFFF), Color(0xFFE7E9EF)),
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(ObsidianTop, ObsidianBottom),
            )
        }
    }
    val borderColor = if (glass.isOledDark) Color.White else Color.White.copy(alpha = 0.28f)
    val shadowColor = if (glass.isOledDark) Color.White.copy(alpha = 0.16f) else Color(0xFF0A0C12).copy(alpha = 0.36f)

    Row(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.38f
            }
            .defaultMinSize(minWidth = 48.dp, minHeight = minHeight)
            .shadow(elevation = 10.dp, shape = CircleShape, ambientColor = shadowColor, spotColor = shadowColor)
            .clip(CircleShape)
            .background(bgBrush, CircleShape)
            .border(1.dp, borderColor, CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(color = if (glass.isOledDark) ObsidianBlack else Color.White),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * Translucent optical glass pill button (.liquid-pill-btn) with real Haze blur and spring press physics.
 */
@Composable
fun LiquidPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    horizontalPadding: Dp = 16.dp,
    hazeState: HazeState? = LocalHazeState.current,
    useBackdropBlur: Boolean = true,
    testTag: String? = null,
    contentDescription: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val glass = LocalMonoGlass.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.945f else 1f,
        animationSpec = GlassPressSpring,
        label = "pillBtnScale",
    )

    val pillTint = when {
        active && glass.isOledDark -> Color.White.copy(alpha = 0.24f)
        active && !glass.isOledDark -> Color.White.copy(alpha = 0.86f)
        glass.isOledDark -> Color.White.copy(alpha = 0.10f)
        else -> Color.White.copy(alpha = 0.56f)
    }

    val borderColor = when {
        active && glass.isOledDark -> Color.White.copy(alpha = 0.72f)
        active && !glass.isOledDark -> ObsidianBlack.copy(alpha = 0.26f)
        glass.isOledDark -> Color.White.copy(alpha = 0.24f)
        else -> Color.White.copy(alpha = 0.92f)
    }

    val blurStyle = remember(pillTint) {
        HazeBlurStyle {
            blurRadius(10.dp)
            colorEffects(listOf(HazeColorEffect.tint(pillTint)))
        }
    }

    val shadowColor = if (glass.isOledDark) Color.Black.copy(alpha = 0.45f) else SlateShadow.copy(alpha = 0.14f)

    Row(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.35f
            }
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .shadow(elevation = 6.dp, shape = CircleShape, ambientColor = shadowColor, spotColor = shadowColor)
            .clip(CircleShape)
            .then(
                if (useBackdropBlur && hazeState != null) {
                    Modifier.hazeBlur(input = HazeInput.Sources(hazeState), style = blurStyle)
                } else {
                    Modifier.background(pillTint, CircleShape)
                },
            )
            .background(
                Brush.verticalGradient(
                    colors = if (glass.isOledDark) {
                        listOf(Color.White.copy(alpha = 0.12f), Color.Transparent, Color.White.copy(alpha = 0.06f))
                    } else {
                        listOf(Color.White.copy(alpha = 0.62f), Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.38f))
                    },
                ),
            )
            .border(1.dp, borderColor, CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(color = glass.textPrimary),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * Circular 48.dp touch-target glass icon button (visual lens 42.dp inside 48.dp interactive bounds).
 */
@Composable
fun LiquidIconCircleButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    visualSize: Dp = 42.dp,
    activeObsidian: Boolean = false,
    activeLens: Boolean = false,
    enabled: Boolean = true,
    hazeState: HazeState? = LocalHazeState.current,
    useBackdropBlur: Boolean = false,
    testTag: String? = null,
    content: @Composable () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.92f else 1f,
        animationSpec = GlassPressSpring,
        label = "iconCircleScale",
    )

    Box(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .minimumInteractiveComponentSize()
            .size(visualSize.coerceAtLeast(48.dp))
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(bounded = false, radius = 24.dp, color = glass.textPrimary),
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val tintColor = when {
            activeObsidian && glass.isOledDark -> Color.White
            activeObsidian && !glass.isOledDark -> ObsidianBlack
            activeLens && glass.isOledDark -> Color.White.copy(alpha = 0.24f)
            activeLens && !glass.isOledDark -> Color.White.copy(alpha = 0.88f)
            glass.isOledDark -> Color.White.copy(alpha = 0.11f)
            else -> Color.White.copy(alpha = 0.56f)
        }
        val borderColor = when {
            activeObsidian && glass.isOledDark -> Color.White
            activeObsidian && !glass.isOledDark -> Color.White.copy(alpha = 0.28f)
            activeLens && glass.isOledDark -> Color.White.copy(alpha = 0.68f)
            activeLens && !glass.isOledDark -> ObsidianBlack.copy(alpha = 0.24f)
            glass.isOledDark -> Color.White.copy(alpha = 0.24f)
            else -> Color.White.copy(alpha = 0.92f)
        }
        val blurStyle = remember(tintColor) {
            HazeBlurStyle {
                blurRadius(8.dp)
                colorEffects(listOf(HazeColorEffect.tint(tintColor)))
            }
        }

        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    alpha = if (enabled) 1f else 0.35f
                }
                .size(visualSize)
                .clip(CircleShape)
                .then(
                    if (useBackdropBlur && hazeState != null && !activeObsidian) {
                        Modifier.hazeBlur(input = HazeInput.Sources(hazeState), style = blurStyle)
                    } else {
                        Modifier.background(tintColor, CircleShape)
                    },
                )
                .border(1.dp, borderColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

/**
 * Signature droplet-thumb optical glass switch (LiquidGlassSwitch).
 */
@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    testTag: String? = null,
) {
    val glass = LocalMonoGlass.current
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 24.dp else 0.dp,
        animationSpec = GlassSlideSpringDp,
        label = "switchThumb",
    )
    val trackColor by animateColorAsState(
        targetValue = when {
            checked && glass.isOledDark -> Color.White.copy(alpha = 0.34f)
            checked && !glass.isOledDark -> Color(0xFF141519).copy(alpha = 0.88f)
            glass.isOledDark -> Color.White.copy(alpha = 0.12f)
            else -> Color.Black.copy(alpha = 0.10f)
        },
        animationSpec = tween(200),
        label = "switchTrack",
    )
    val borderColor = when {
        checked && glass.isOledDark -> Color.White.copy(alpha = 0.60f)
        checked && !glass.isOledDark -> Color.White.copy(alpha = 0.28f)
        glass.isOledDark -> Color.White.copy(alpha = 0.25f)
        else -> Color.White.copy(alpha = 0.86f)
    }

    Box(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .minimumInteractiveComponentSize()
            .height(48.dp)
            .clickable(
                role = Role.Switch,
                onClickLabel = contentDescription,
                onClick = { onCheckedChange(!checked) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(32.dp)
                .clip(CircleShape)
                .background(trackColor, CircleShape)
                .border(1.dp, borderColor, CircleShape)
                .padding(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(24.dp)
                    .shadow(4.dp, CircleShape)
                    .clip(CircleShape)
                    .drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color.White, Color(0xFFEAECEF)),
                                center = Offset(size.width * 0.35f, size.height * 0.30f),
                                radius = size.width * 0.8f,
                            ),
                        )
                    },
            )
        }
    }
}

/**
 * Signature square album cover in soft passe-partout frame (16.dp outer, 4.dp inset, 10.dp inner)
 * with smooth animated Monochrome (grayscale) filter toggle.
 */
@Composable
fun MonoCoverArt(
    coverPath: String?,
    contentDescription: String,
    monochrome: Boolean,
    modifier: Modifier = Modifier,
    outerCorner: Dp = 16.dp,
    innerCorner: Dp = 10.dp,
    framePadding: Dp = 4.dp,
    placeholderIconSize: Dp = 24.dp,
) {
    val glass = LocalMonoGlass.current
    val saturation by animateFloatAsState(
        targetValue = if (monochrome) 0f else 1f,
        animationSpec = tween(durationMillis = 220),
        label = "coverSaturation",
    )
    val colorFilter = remember(saturation) {
        if (saturation >= 0.99f) null
        else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(saturation) })
    }

    val coverFile = remember(coverPath) {
        coverPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(outerCorner))
            .background(glass.coverFrameBg)
            .border(1.dp, glass.coverFrameBorder, RoundedCornerShape(outerCorner))
            .padding(framePadding),
        contentAlignment = Alignment.Center,
    ) {
        if (coverFile != null) {
            AsyncImage(
                model = coverFile,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                colorFilter = colorFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(innerCorner)),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(innerCorner))
                    .background(
                        Brush.linearGradient(
                            colors = if (glass.isOledDark) {
                                listOf(Color(0xFF23252D), Color(0xFF121318))
                            } else {
                                listOf(Color(0xFFECEEF3), Color(0xFFDFE3EC))
                            },
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = contentDescription,
                    tint = glass.textMuted,
                    modifier = Modifier.size(placeholderIconSize),
                )
            }
        }
    }
}

/**
 * Minimalist monochrome droplet scrubber (clean rounded 2.5.dp track + single moving thumb).
 * Maintains full 48.dp touch target height for effortless one-handed seeking.
 */
@Composable
fun MonoDropletScrubber(
    progress: Float,
    onSeekPreview: (Float) -> Unit,
    onSeekCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    trackKey: Any? = null,
    testTag: String = "player_scrubber",
) {
    val glass = LocalMonoGlass.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val currentOnSeekPreview by rememberUpdatedState(onSeekPreview)
    val currentOnSeekCommit by rememberUpdatedState(onSeekCommit)

    val clampedProgress = progress.coerceIn(0f, 1f)
    val visualFraction = remember { Animatable(clampedProgress) }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(clampedProgress) }
    val tapJumpEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }

    // Instant snap without sliding backward when switching to a different track
    LaunchedEffect(trackKey) {
        isDragging = false
        dragFraction = clampedProgress
        visualFraction.snapTo(clampedProgress)
    }

    // Smooth 60/120fps motion between 250ms position ticks and fluid 280ms glide on tap/seek jumps
    LaunchedEffect(clampedProgress, isDragging) {
        if (isDragging) return@LaunchedEffect
        val delta = abs(clampedProgress - visualFraction.value)
        when {
            delta < 0.0005f -> visualFraction.snapTo(clampedProgress)
            delta > 0.03f -> visualFraction.animateTo(
                targetValue = clampedProgress,
                animationSpec = tween(durationMillis = 280, easing = tapJumpEasing),
            )
            else -> visualFraction.animateTo(
                targetValue = clampedProgress,
                animationSpec = tween(durationMillis = 260, easing = LinearEasing),
            )
        }
    }

    val displayFraction = (if (isDragging) dragFraction else visualFraction.value).coerceIn(0f, 1f)
    val animatedThumbRadius by animateDpAsState(
        targetValue = if (isDragging) 7.5.dp else 5.5.dp,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
        label = "scrubberThumbRadius",
    )
    val animatedTrackStroke by animateDpAsState(
        targetValue = if (isDragging) 3.5.dp else 2.5.dp,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
        label = "scrubberTrackStroke",
    )

    Box(
        modifier = modifier
            .testTag(testTag)
            .fillMaxWidth()
            .height(48.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val fraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    scope.launch {
                        visualFraction.animateTo(
                            targetValue = fraction,
                            animationSpec = tween(durationMillis = 280, easing = tapJumpEasing),
                        )
                    }
                    currentOnSeekCommit(fraction)
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        dragFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        scope.launch { visualFraction.snapTo(dragFraction) }
                        currentOnSeekPreview(dragFraction)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        dragFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        scope.launch { visualFraction.snapTo(dragFraction) }
                        currentOnSeekPreview(dragFraction)
                    },
                    onDragEnd = {
                        val finalFraction = dragFraction
                        scope.launch { visualFraction.snapTo(finalFraction) }
                        isDragging = false
                        currentOnSeekCommit(finalFraction)
                    },
                    onDragCancel = {
                        isDragging = false
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp),
        ) {
            val centerY = size.height / 2f
            val pad = 7.dp.toPx()
            val trackStart = pad
            val trackEnd = (size.width - pad).coerceAtLeast(trackStart)
            val trackWidth = (trackEnd - trackStart).coerceAtLeast(1f)
            val thumbX = trackStart + trackWidth * displayFraction
            val strokePx = animatedTrackStroke.toPx()

            // Base rounded track
            drawLine(
                color = glass.scrubberTrack,
                start = Offset(trackStart, centerY),
                end = Offset(trackEnd, centerY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
            )

            // Active progress fill
            drawLine(
                color = glass.scrubberFill,
                start = Offset(trackStart, centerY),
                end = Offset(thumbX, centerY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
            )

            // Single moving droplet thumb with crisp ring
            val dropletRadius = animatedThumbRadius.toPx()
            drawCircle(
                color = glass.scrubberRing,
                radius = dropletRadius + 2.dp.toPx(),
                center = Offset(thumbX, centerY),
            )
            drawCircle(
                color = glass.scrubberFill,
                radius = dropletRadius,
                center = Offset(thumbX, centerY),
            )
        }
    }
}

/**
 * Sliding obsidian segmented tabs (Segmented Control) with spring physics.
 */
@Composable
fun MonoSegmentedTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = LocalHazeState.current,
    useBackdropBlur: Boolean = false,
) {
    if (tabs.isEmpty()) return
    val glass = LocalMonoGlass.current

    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp),
        shape = CircleShape,
        cornerRadius = 24.dp,
        level = GlassLevel.Base,
        hazeState = hazeState,
        useBackdropBlur = useBackdropBlur,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
        ) {
            val tabWidth = maxWidth / tabs.size
            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * selectedIndex.coerceIn(0, tabs.lastIndex),
                animationSpec = GlassSlideSpringDp,
                label = "segmentedPill",
            )

            val indicatorBg = if (glass.isOledDark) {
                Brush.verticalGradient(listOf(Color.White, Color(0xFFE6E8EE)))
            } else {
                Brush.verticalGradient(listOf(ObsidianTop, ObsidianBottom))
            }

            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(indicatorBg, CircleShape)
                    .border(
                        width = 1.dp,
                        color = if (glass.isOledDark) Color.White else Color.White.copy(alpha = 0.24f),
                        shape = CircleShape,
                    ),
            )

            Row(modifier = Modifier.fillMaxSize()) {
                tabs.forEachIndexed { index, label ->
                    val isSelected = index == selectedIndex
                    val textColor by animateColorAsState(
                        targetValue = when {
                            isSelected && glass.isOledDark -> OledBlack
                            isSelected && !glass.isOledDark -> Color.White
                            else -> glass.textSecondary
                        },
                        animationSpec = tween(180),
                        label = "tabTextColor",
                    )

                    Box(
                        modifier = Modifier
                            .testTag("segmented_tab_$index")
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .clickable(
                                role = Role.Tab,
                                onClick = { onSelect(index) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label.uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
