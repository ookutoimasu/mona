package com.example.ui.designsystem

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack
import com.example.ui.theme.SlateShadow
import com.example.ui.theme.StudioCoolAsh
import com.example.ui.theme.StudioPureWhite
import com.example.ui.theme.StudioSilverMist
import com.example.ui.theme.StudioSoftWhite
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.random.Random

val LocalHazeState = compositionLocalOf<HazeState?> { null }

val GlassSpringFloat = spring<Float>(
    dampingRatio = 0.72f,
    stiffness = 460f,
)

val GlassSlideSpringDp = spring<Dp>(
    dampingRatio = 0.78f,
    stiffness = 500f,
)

val GlassSlideSpringFloat = spring<Float>(
    dampingRatio = 0.78f,
    stiffness = 500f,
)

val GlassPressSpring = spring<Float>(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = 520f,
)

enum class GlassLevel {
    Base,
    Elevated,
    Menu,
}

/**
 * White-First Studio or OLED Black canvas with radial studio light pools and subtle film grain.
 * Designed so floating Haze optical glass islands visibly refract and blur content beneath them.
 */
@Composable
fun StudioCanvasBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalMonoGlass.current
    val grainOffsets = remember {
        val rng = Random(2026)
        List(220) {
            Triple(rng.nextFloat(), rng.nextFloat(), rng.nextFloat())
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (glass.isOledDark) OledBlack else StudioPureWhite)
            .drawBehind {
                if (glass.isOledDark) {
                    // Pure OLED black with whisper-subtle studio edge halos so dark glass edges read cleanly
                    drawRect(color = OledBlack)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.White.copy(alpha = 0.055f), Color.Transparent),
                            center = Offset(size.width * 0.14f, size.height * 0.08f),
                            radius = size.maxDimension * 0.52f,
                        ),
                        radius = size.maxDimension * 0.52f,
                        center = Offset(size.width * 0.14f, size.height * 0.08f),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFF282D3B).copy(alpha = 0.24f), Color.Transparent),
                            center = Offset(size.width * 0.88f, size.height * 0.82f),
                            radius = size.maxDimension * 0.55f,
                        ),
                        radius = size.maxDimension * 0.55f,
                        center = Offset(size.width * 0.88f, size.height * 0.82f),
                    )
                } else {
                    // White-First Studio Canvas (#FFFFFF / #F7F8FA) with delicate silver-ash corner pools
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                StudioPureWhite,
                                StudioSoftWhite,
                                Color(0xFFF1F3F7),
                            ),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height),
                        ),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(StudioPureWhite, StudioSoftWhite.copy(alpha = 0.5f), Color.Transparent),
                            center = Offset(size.width * 0.12f, size.height * 0.08f),
                            radius = size.maxDimension * 0.58f,
                        ),
                        radius = size.maxDimension * 0.58f,
                        center = Offset(size.width * 0.12f, size.height * 0.08f),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(StudioCoolAsh.copy(alpha = 0.62f), StudioSilverMist.copy(alpha = 0.26f), Color.Transparent),
                            center = Offset(size.width * 0.88f, size.height * 0.84f),
                            radius = size.maxDimension * 0.54f,
                        ),
                        radius = size.maxDimension * 0.54f,
                        center = Offset(size.width * 0.88f, size.height * 0.84f),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(StudioSilverMist.copy(alpha = 0.45f), Color.Transparent),
                            center = Offset(size.width * 0.72f, size.height * 0.22f),
                            radius = size.maxDimension * 0.40f,
                        ),
                        radius = size.maxDimension * 0.40f,
                        center = Offset(size.width * 0.72f, size.height * 0.22f),
                    )
                }

                // Subtle 0.025 optical film micro-grain
                val grainColor = if (glass.isOledDark) Color.White else SlateShadow
                grainOffsets.forEach { (fx, fy, alphaFactor) ->
                    drawCircle(
                        color = grainColor.copy(alpha = 0.024f * (0.5f + alphaFactor)),
                        radius = 1.2f,
                        center = Offset(size.width * fx, size.height * fy),
                    )
                }
            },
        content = content,
    )
}

/**
 * Monochrome Optical Liquid Glass surface backed by real Haze backdrop blur + multi-bevel specular rim.
 * Apply ONLY to floating islands, headers, mini-player, bottom nav, sheets, and menus (never on 500 LazyColumn rows).
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    cornerRadius: Dp = 28.dp,
    level: GlassLevel = GlassLevel.Base,
    hazeState: HazeState? = LocalHazeState.current,
    useBackdropBlur: Boolean = true,
    openBottomEdge: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalMonoGlass.current
    val effectiveShape = if (openBottomEdge) {
        RoundedCornerShape(
            topStart = cornerRadius,
            topEnd = cornerRadius,
            bottomStart = 0.dp,
            bottomEnd = 0.dp,
        )
    } else {
        shape
    }

    val blurRadius = when (level) {
        GlassLevel.Base -> 10.dp
        GlassLevel.Elevated -> 16.dp
        GlassLevel.Menu -> 24.dp
    }

    val tintColor = when (level) {
        GlassLevel.Base -> glass.glassTintBase
        GlassLevel.Elevated -> glass.glassTintElevated
        GlassLevel.Menu -> glass.glassTintMenu
    }

    val borderColor = when (level) {
        GlassLevel.Base -> glass.glassBorderBase
        GlassLevel.Elevated, GlassLevel.Menu -> glass.glassBorderElevated
    }

    val shadowElevation = when (level) {
        GlassLevel.Base -> if (glass.isOledDark) 10.dp else 12.dp
        GlassLevel.Elevated -> if (glass.isOledDark) 16.dp else 20.dp
        GlassLevel.Menu -> if (glass.isOledDark) 20.dp else 24.dp
    }

    val blurStyle = remember(blurRadius, tintColor, glass.isOledDark) {
        HazeBlurStyle {
            blurRadius(blurRadius)
            noiseFactor(if (glass.isOledDark) 0.04f else 0.025f)
            colorEffects(
                listOf(
                    HazeColorEffect.tint(tintColor),
                ),
            )
        }
    }

    val sheenGradient = remember(glass.isOledDark, level, openBottomEdge) {
        if (glass.isOledDark) {
            val topAlpha = when (level) {
                GlassLevel.Base -> 0.14f
                GlassLevel.Elevated -> 0.18f
                GlassLevel.Menu -> 0.22f
            }
            if (openBottomEdge) {
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = topAlpha),
                        Color.White.copy(alpha = 0.03f),
                        Color.Transparent,
                    ),
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = topAlpha),
                        Color.White.copy(alpha = 0.03f),
                        Color.White.copy(alpha = topAlpha * 0.55f),
                    ),
                )
            }
        } else {
            val topAlpha = when (level) {
                GlassLevel.Base -> 0.52f
                GlassLevel.Elevated -> 0.64f
                GlassLevel.Menu -> 0.76f
            }
            if (openBottomEdge) {
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = topAlpha),
                        Color.White.copy(alpha = topAlpha * 0.28f),
                        Color.Transparent,
                    ),
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = topAlpha),
                        Color.White.copy(alpha = topAlpha * 0.32f),
                        Color.White.copy(alpha = topAlpha * 0.58f),
                    ),
                )
            }
        }
    }

    val baseShadowColor = if (glass.isOledDark) Color.Black.copy(alpha = 0.72f) else SlateShadow.copy(alpha = 0.18f)

    val blurModifier = if (useBackdropBlur && hazeState != null) {
        Modifier.hazeBlur(
            input = HazeInput.Sources(hazeState),
            style = blurStyle,
        )
    } else {
        Modifier.background(tintColor, effectiveShape)
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = shadowElevation,
                shape = effectiveShape,
                ambientColor = baseShadowColor,
                spotColor = baseShadowColor,
                clip = false,
            )
            .clip(effectiveShape)
            .then(blurModifier)
            .background(sheenGradient)
            .then(
                if (openBottomEdge) {
                    Modifier
                } else {
                    Modifier.border(width = 1.dp, color = borderColor, shape = effectiveShape)
                },
            )
            .drawWithContent {
                drawContent()
                val radiusPx = cornerRadius.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
                val strokePx = 1.dp.toPx()

                if (openBottomEdge) {
                    fun buildOpenBottomPath(inset: Float): Path {
                        val r = (radiusPx - inset)
                            .coerceAtLeast(0f)
                            .coerceAtMost(((size.width - inset * 2f) / 2f).coerceAtLeast(0f))
                            .coerceAtMost((size.height - inset).coerceAtLeast(0f))
                        return Path().apply {
                            moveTo(inset, size.height)
                            lineTo(inset, inset + r)
                            if (r > 0f) {
                                arcTo(
                                    rect = Rect(inset, inset, inset + r * 2f, inset + r * 2f),
                                    startAngleDegrees = 180f,
                                    sweepAngleDegrees = 90f,
                                    forceMoveTo = false,
                                )
                            }
                            lineTo(size.width - inset - r, inset)
                            if (r > 0f) {
                                arcTo(
                                    rect = Rect(size.width - inset - r * 2f, inset, size.width - inset, inset + r * 2f),
                                    startAngleDegrees = 270f,
                                    sweepAngleDegrees = 90f,
                                    forceMoveTo = false,
                                )
                            }
                            lineTo(size.width - inset, size.height)
                        }
                    }

                    // Outer open-bottom rim fading smoothly to transparent at the screen bottom
                    drawPath(
                        path = buildOpenBottomPath(inset = strokePx * 0.5f),
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                borderColor,
                                borderColor.copy(alpha = borderColor.alpha * 0.45f),
                                Color.Transparent,
                            ),
                        ),
                        style = Stroke(width = strokePx),
                    )

                    // Inner specular top & upper-side highlight with zero bottom stroke
                    drawPath(
                        path = buildOpenBottomPath(inset = strokePx * 1.5f),
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                glass.glassInnerTopHighlight,
                                glass.glassInnerSideHighlight.copy(alpha = 0.18f),
                                Color.Transparent,
                            ),
                        ),
                        style = Stroke(width = strokePx),
                    )
                } else {
                    // Crisp inner optical top & left specular bevel highlight (Crystal Lens rim)
                    val inset = strokePx
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                glass.glassInnerTopHighlight,
                                glass.glassInnerSideHighlight.copy(alpha = 0.18f),
                                Color.Transparent,
                                glass.glassInnerSideHighlight.copy(alpha = 0.35f),
                            ),
                        ),
                        topLeft = Offset(inset, inset),
                        size = Size((size.width - inset * 2).coerceAtLeast(0f), (size.height - inset * 2).coerceAtLeast(0f)),
                        cornerRadius = CornerRadius((radiusPx - inset).coerceAtLeast(0f)),
                        style = Stroke(width = strokePx),
                    )
                }
            },
        content = content,
    )
}

/**
 * High-contrast monochrome confirmation dialog with strong backdrop scrim (0.65 Black / 0.45 White),
 * dense optical glass fill (#16171C @ 0.94 Black / #FFFFFF @ 0.96 White), 24.dp Haze blur, and crisp border.
 */
@Composable
fun MonoConfirmationDialog(
    title: String,
    body: String,
    confirmLabel: String,
    cancelLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dialogTestTag: String = "mono_confirm_dialog",
    cancelTestTag: String = "mono_confirm_cancel",
    confirmTestTag: String = "mono_confirm_action",
    useBackdropBlur: Boolean = true,
) {
    BackHandler(onBack = onDismiss)

    val glass = LocalMonoGlass.current
    val scrimColor = if (glass.isOledDark) {
        Color.Black.copy(alpha = 0.65f)
    } else {
        Color.Black.copy(alpha = 0.45f)
    }
    val denseCardColor = if (glass.isOledDark) {
        Color(0xFF16171C).copy(alpha = 0.94f)
    } else {
        Color(0xFFFFFFFF).copy(alpha = 0.96f)
    }
    val opticalBorder = if (glass.isOledDark) {
        Color.White.copy(alpha = 0.24f)
    } else {
        Color.Black.copy(alpha = 0.12f)
    }
    val shape = RoundedCornerShape(26.dp)
    val shadowColor = if (glass.isOledDark) Color.Black.copy(alpha = 0.85f) else SlateShadow.copy(alpha = 0.28f)
    val backdropInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogView = LocalView.current
        SideEffect {
            (dialogView.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        }

        Box(
            modifier = Modifier
                .testTag(dialogTestTag)
                .zIndex(20f)
                .fillMaxSize()
                .background(scrimColor)
                .clickable(
                    interactionSource = backdropInteraction,
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .fillMaxWidth()
                    .widthIn(max = 400.dp)
                    .shadow(
                        elevation = 24.dp,
                        shape = shape,
                        ambientColor = shadowColor,
                        spotColor = shadowColor,
                        clip = false,
                    )
                    .clip(shape)
                    .background(denseCardColor, shape)
                    .border(width = 1.dp, color = opticalBorder, shape = shape)
                    .clickable(
                        interactionSource = cardInteraction,
                        indication = null,
                        onClick = {},
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = glass.textPrimary,
                    )
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = glass.textSecondary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LiquidPillButton(
                            onClick = onDismiss,
                            useBackdropBlur = false,
                            testTag = cancelTestTag,
                        ) {
                            Text(
                                text = cancelLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = glass.textPrimary,
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        LiquidInkButton(
                            onClick = onConfirm,
                            testTag = confirmTestTag,
                        ) {
                            Text(
                                text = confirmLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (glass.isOledDark) OledBlack else Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

