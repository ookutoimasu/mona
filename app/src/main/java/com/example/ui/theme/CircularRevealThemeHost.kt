package com.example.ui.theme

import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Controller provided via [LocalThemeTransitionController] so any theme button (Home header,
 * Library header, or Settings theme selector) triggers a Circular Reveal wave from its exact coordinates.
 */
@Stable
interface ThemeTransitionController {
    val isTransitioning: Boolean
    fun requestThemeChange(targetOledDark: Boolean, originInRoot: Offset?)
}

val LocalThemeTransitionController = staticCompositionLocalOf<ThemeTransitionController?> { null }

/**
 * Wraps the root app hierarchy to animate White <-> Black OLED transitions as a crisp 420ms
 * Circular Reveal wave expanding from the tapped control's center:
 * - Captures a single bitmap snapshot of the old theme via [rememberGraphicsLayer].
 * - Switches the real theme underneath and clips out an expanding circle (ClipOp.Difference) from the snapshot.
 * - Releases the bitmap immediately on finish and ignores overlapping taps mid-animation.
 * - Respects system "Remove animations" (ANIMATOR_DURATION_SCALE == 0f) with an instant switch.
 */
@Composable
fun CircularRevealThemeHost(
    isOledDark: Boolean,
    onCommitTheme: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val graphicsLayer = rememberGraphicsLayer()

    val currentIsDark by rememberUpdatedState(isOledDark)
    val currentCommit by rememberUpdatedState(onCommitTheme)

    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var snapshotBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var revealOrigin by remember { mutableStateOf(Offset.Zero) }
    var isAnimating by remember { mutableStateOf(false) }
    val revealProgress = remember { Animatable(0f) }

    val controller = remember(context, view, scope, graphicsLayer) {
        object : ThemeTransitionController {
            override val isTransitioning: Boolean
                get() = isAnimating

            override fun requestThemeChange(targetOledDark: Boolean, originInRoot: Offset?) {
                if (isAnimating) return
                if (targetOledDark == currentIsDark) return

                val animatorScale = runCatching {
                    Settings.Global.getFloat(
                        context.contentResolver,
                        Settings.Global.ANIMATOR_DURATION_SCALE,
                        1f,
                    )
                }.getOrDefault(1f)

                if (animatorScale <= 0f || rootSize.width <= 0 || rootSize.height <= 0) {
                    currentCommit(targetOledDark)
                    return
                }

                scope.launch {
                    isAnimating = true
                    try {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        val captured = runCatching { graphicsLayer.toImageBitmap() }.getOrNull()
                        if (captured == null) {
                            currentCommit(targetOledDark)
                            return@launch
                        }

                        revealOrigin = originInRoot ?: Offset(
                            x = rootSize.width * 0.9f,
                            y = rootSize.height * 0.08f,
                        )
                        revealProgress.snapTo(0f)
                        snapshotBitmap = captured

                        // Commit the new theme underneath the captured old-theme snapshot
                        currentCommit(targetOledDark)
                        // Let one frame compose the newly themed content underneath before revealing
                        withFrameNanos { }

                        revealProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = THEME_REVEAL_DURATION_MS,
                                easing = FastOutSlowInEasing,
                            ),
                        )
                    } finally {
                        snapshotBitmap = null
                        isAnimating = false
                    }
                }
            }
        }
    }

    CompositionLocalProvider(LocalThemeTransitionController provides controller) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .onSizeChanged { rootSize = it },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        graphicsLayer.record {
                            this@drawWithContent.drawContent()
                        }
                        drawLayer(graphicsLayer)
                    },
            ) {
                content()
            }

            val bmp = snapshotBitmap
            if (bmp != null) {
                val fraction = revealProgress.value
                val origin = revealOrigin
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val cx = origin.x.coerceIn(0f, w)
                    val cy = origin.y.coerceIn(0f, h)
                    val maxRadius = maxOf(
                        hypot(cx, cy),
                        hypot(w - cx, cy),
                        hypot(cx, h - cy),
                        hypot(w - cx, h - cy),
                    )
                    val currentRadius = (maxRadius * fraction).coerceAtLeast(0f)
                    val circlePath = Path().apply {
                        if (currentRadius > 0.5f) {
                            addOval(
                                Rect(
                                    left = cx - currentRadius,
                                    top = cy - currentRadius,
                                    right = cx + currentRadius,
                                    bottom = cy + currentRadius,
                                ),
                            )
                        }
                    }

                    clipPath(path = circlePath, clipOp = ClipOp.Difference) {
                        drawImage(
                            image = bmp,
                            dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
                        )
                    }
                }
            }
        }
    }
}

const val THEME_REVEAL_DURATION_MS: Int = 420
