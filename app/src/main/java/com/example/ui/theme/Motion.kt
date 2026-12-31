package com.example.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset

/**
 * Centralized calm motion tokens for Mona 0.9.1.
 * All bottom sheets, context menus, sleep timer highlights, and drag-and-drop transitions
 * share these specs for unified, unhurried 60fps tactile feel without snapping.
 */
object MonaMotion {
    /** ~8–10% calmer than standard 300–320ms M3 modal sheets. */
    const val SHEET_ANIM_DURATION_MS: Int = 350
    const val SHEET_SCRIM_FADE_MS: Int = 310
    const val POPOVER_ANIM_DURATION_MS: Int = 200
    const val SELECTION_ANIM_DURATION_MS: Int = 220

    val SheetEnterEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
    val SheetExitEasing = FastOutSlowInEasing

    val SheetSlideInSpec: FiniteAnimationSpec<IntOffset> =
        tween(durationMillis = SHEET_ANIM_DURATION_MS, easing = SheetEnterEasing)

    val SheetSlideOutSpec: FiniteAnimationSpec<IntOffset> =
        tween(durationMillis = SHEET_ANIM_DURATION_MS, easing = SheetExitEasing)

    val SheetScrimInSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = SHEET_SCRIM_FADE_MS, easing = LinearOutSlowInEasing)

    val SheetScrimOutSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = SHEET_SCRIM_FADE_MS, easing = FastOutLinearInEasing)

    val SheetDragSnapBackSpring: FiniteAnimationSpec<Float> =
        spring(dampingRatio = 0.90f, stiffness = 320f)

    val ReorderPlacementSpring: FiniteAnimationSpec<IntOffset> =
        spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)

    val SelectionColorSpec: FiniteAnimationSpec<Color> =
        tween(durationMillis = SELECTION_ANIM_DURATION_MS, easing = FastOutSlowInEasing)

    val SelectionFloatSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = SELECTION_ANIM_DURATION_MS, easing = FastOutSlowInEasing)
}
