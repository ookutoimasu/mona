package com.example.ui.components

import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.ui.theme.LocalMonoGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs

/**
 * Tactile haptics for continuous drag-and-drop (grab, each swap tick, release).
 */
internal object ReorderHaptics {
    fun grab(view: View) {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.DRAG_START
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(constant)
    }

    fun swap(view: View) {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(constant)
    }

    fun drop(view: View) {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.GESTURE_END
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
        view.performHapticFeedback(constant)
    }
}

/**
 * Outer-LazyColumn continuous drag-and-drop reorder state.
 * Because the pointer gesture lives on the LazyColumn (not inside individual rows),
 * swapping rows or auto-scrolling never cancels the active finger drag.
 */
@Stable
class ReorderableListState(
    val listState: LazyListState,
    private val view: View,
    private val canDragKeyProvider: () -> (Any) -> Boolean,
    private val keyToDataIndexProvider: () -> (Any) -> Int?,
    private val onMoveProvider: () -> (from: Int, to: Int) -> Unit,
) {
    var draggedKey by mutableStateOf<Any?>(null)
        private set

    var draggedOffsetY by mutableFloatStateOf(0f)
        private set

    internal var pointerYInViewport by mutableFloatStateOf(0f)
        private set

    internal var lastDragEndUptimeMs by mutableLongStateOf(0L)
        private set

    val isDragging: Boolean
        get() = draggedKey != null

    /** True while dragging and briefly after release to suppress accidental press/ripple flashes. */
    val suppressRowInteraction: Boolean
        get() = isDragging || (SystemClock.uptimeMillis() - lastDragEndUptimeMs) < 220L

    fun isItemDragged(key: Any): Boolean = draggedKey == key

    internal fun startDrag(key: Any, initialPointerY: Float) {
        draggedKey = key
        draggedOffsetY = 0f
        pointerYInViewport = initialPointerY
        ReorderHaptics.grab(view)
    }

    internal fun onDragDelta(deltaY: Float, pointerY: Float) {
        if (draggedKey == null) return
        pointerYInViewport = pointerY
        draggedOffsetY += deltaY
        checkAndPerformSwaps()
    }

    internal fun onAutoScrolled(consumedPx: Float) {
        if (draggedKey == null || consumedPx == 0f) return
        draggedOffsetY += consumedPx
        checkAndPerformSwaps()
    }

    internal fun endDrag() {
        if (draggedKey != null) {
            lastDragEndUptimeMs = SystemClock.uptimeMillis()
            ReorderHaptics.drop(view)
        }
        draggedKey = null
        draggedOffsetY = 0f
    }

    internal fun cancelDrag() {
        if (draggedKey != null) {
            lastDragEndUptimeMs = SystemClock.uptimeMillis()
        }
        draggedKey = null
        draggedOffsetY = 0f
    }

    internal fun checkAndPerformSwaps() {
        val activeKey = draggedKey ?: return
        val canDrag = canDragKeyProvider()
        val keyToDataIndex = keyToDataIndexProvider()
        val onMove = onMoveProvider()

        val visibleItems = listState.layoutInfo.visibleItemsInfo
        val currentItem = visibleItems.firstOrNull { it.key == activeKey } ?: return
        val fromDataIdx = keyToDataIndex(activeKey) ?: return

        val draggedCenterY = currentItem.offset + draggedOffsetY + currentItem.size * 0.5f

        val draggableVisible = visibleItems.filter { canDrag(it.key) }
        val currentPosInVisible = draggableVisible.indexOfFirst { it.key == activeKey }
        if (currentPosInVisible < 0) return

        // Check downward swap
        if (draggedOffsetY > 0f && currentPosInVisible + 1 < draggableVisible.size) {
            val nextItem = draggableVisible[currentPosInVisible + 1]
            val nextMidpoint = nextItem.offset + nextItem.size * 0.5f
            if (draggedCenterY > nextMidpoint) {
                val toDataIdx = keyToDataIndex(nextItem.key)
                if (toDataIdx != null && toDataIdx != fromDataIdx) {
                    onMove(fromDataIdx, toDataIdx)
                    // Keep the lifted card glued 1:1 under the user's finger
                    draggedOffsetY -= (nextItem.offset - currentItem.offset).toFloat()
                    ReorderHaptics.swap(view)
                    return
                }
            }
        }

        // Check upward swap
        if (draggedOffsetY < 0f && currentPosInVisible - 1 >= 0) {
            val prevItem = draggableVisible[currentPosInVisible - 1]
            val prevMidpoint = prevItem.offset + prevItem.size * 0.5f
            if (draggedCenterY < prevMidpoint) {
                val toDataIdx = keyToDataIndex(prevItem.key)
                if (toDataIdx != null && toDataIdx != fromDataIdx) {
                    onMove(fromDataIdx, toDataIdx)
                    draggedOffsetY += (currentItem.offset - prevItem.offset).toFloat()
                    ReorderHaptics.swap(view)
                    return
                }
            }
        }
    }
}

@Composable
fun rememberReorderableListState(
    listState: LazyListState,
    canDragKey: (Any) -> Boolean,
    keyToDataIndex: (Any) -> Int?,
    onMove: (from: Int, to: Int) -> Unit,
    edgeHotZone: Dp = 72.dp,
    maxAutoScrollSpeed: Dp = 14.dp,
): ReorderableListState {
    val view = LocalView.current
    val density = LocalDensity.current
    val canDragRef by rememberUpdatedState(canDragKey)
    val keyToIndexRef by rememberUpdatedState(keyToDataIndex)
    val onMoveRef by rememberUpdatedState(onMove)

    val state = remember(listState, view) {
        ReorderableListState(
            listState = listState,
            view = view,
            canDragKeyProvider = { canDragRef },
            keyToDataIndexProvider = { keyToIndexRef },
            onMoveProvider = { onMoveRef },
        )
    }

    val hotZonePx = with(density) { edgeHotZone.toPx() }
    val maxStepPx = with(density) { maxAutoScrollSpeed.toPx() }

    // Continuous smooth edge auto-scroll while dragging near top or bottom of LazyColumn
    LaunchedEffect(state.isDragging) {
        if (!state.isDragging) return@LaunchedEffect
        while (isActive && state.isDragging) {
            val viewportHeight = state.listState.layoutInfo.viewportSize.height.toFloat()
            val pointerY = state.pointerYInViewport
            if (viewportHeight > 0f && hotZonePx > 0f) {
                val scrollDelta = when {
                    pointerY < hotZonePx -> {
                        val factor = ((hotZonePx - pointerY) / hotZonePx).coerceIn(0f, 1f)
                        -maxStepPx * factor * factor.coerceAtLeast(0.25f)
                    }
                    pointerY > viewportHeight - hotZonePx -> {
                        val factor = ((pointerY - (viewportHeight - hotZonePx)) / hotZonePx).coerceIn(0f, 1f)
                        maxStepPx * factor * factor.coerceAtLeast(0.25f)
                    }
                    else -> 0f
                }
                if (scrollDelta != 0f) {
                    val consumed = state.listState.scrollBy(scrollDelta)
                    if (consumed != 0f) {
                        state.onAutoScrolled(consumed)
                    }
                }
            }
            delay(16L)
        }
    }

    return state
}

/**
 * Outer-LazyColumn pointer input that initiates continuous drag whenever the user grabs
 * the right-side drag handle zone (`handleWidth`, default 64.dp) of any draggable row.
 * Uses PointerEventPass.Initial inside the handle zone so LazyColumn's own vertical scroll
 * never steals the drag gesture, while leaving normal scrolling and horizontal swipes untouched.
 */
fun Modifier.reorderableListPointerInput(
    state: ReorderableListState,
    enabled: Boolean = true,
    handleWidth: Dp = 64.dp,
    canDragKey: (Any) -> Boolean,
): Modifier = composed {
    val density = LocalDensity.current
    val handleWidthPx = with(density) { handleWidth.toPx() }
    val enabledRef by rememberUpdatedState(enabled)
    val canDragRef by rememberUpdatedState(canDragKey)

    pointerInput(state) {
        val touchSlop = viewConfiguration.touchSlop * 0.65f
        awaitEachGesture {
            val down = awaitFirstDown(
                requireUnconsumed = false,
                pass = PointerEventPass.Initial,
            )
            if (!enabledRef) return@awaitEachGesture

            // Only intercept vertical reorder when touching the right-side drag handle area
            val inHandleZone = down.position.x >= (size.width - handleWidthPx)
            if (!inHandleZone) return@awaitEachGesture

            val layoutInfo = state.listState.layoutInfo
            val touchYWithPadding = down.position.y - layoutInfo.beforeContentPadding
            val hitItem = layoutInfo.visibleItemsInfo.firstOrNull { item ->
                touchYWithPadding >= item.offset &&
                    touchYWithPadding <= item.offset + item.size &&
                    canDragRef(item.key)
            } ?: return@awaitEachGesture

            val pointerId = down.id
            var totalDx = 0f
            var totalDy = 0f
            var dragStarted = false

            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                    if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                        if (dragStarted) {
                            change.consume()
                            state.endDrag()
                        }
                        break
                    }

                    val delta = change.positionChange()
                    if (!dragStarted) {
                        totalDx += delta.x
                        totalDy += delta.y
                        // Horizontal intent -> yield cleanly to SwipeToDismissBox
                        if (abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy)) {
                            break
                        }
                        // Vertical intent on handle -> start continuous drag & consume before LazyColumn scroll
                        if (abs(totalDy) > touchSlop) {
                            dragStarted = true
                            change.consume()
                            state.startDrag(hitItem.key, change.position.y)
                            state.onDragDelta(totalDy, change.position.y)
                        }
                    } else {
                        change.consume()
                        if (delta.y != 0f) {
                            state.onDragDelta(delta.y, change.position.y)
                        }
                    }
                }
            } catch (_: Throwable) {
                if (dragStarted) state.cancelDrag()
            }
        }
    }
}

/**
 * Tactile lift visuals driven by a single synchronized [dragProgress] (`0f..1f`, 150ms):
 * 1.03x scale, soft optical glass fill, and 1.dp rim highlight that all fade out cleanly to
 * Color.Transparent together with ZERO shadowElevation (prevents OLED pale-white bar flash).
 */
fun Modifier.reorderableItemVisuals(
    state: ReorderableListState,
    key: Any,
    shape: Shape = RoundedCornerShape(14.dp),
): Modifier = composed {
    val glass = LocalMonoGlass.current
    val isDragged = state.isItemDragged(key)
    val dragProgress by animateFloatAsState(
        targetValue = if (isDragged) 1f else 0f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "reorderDragProgress",
    )
    val scale = 1f + (0.03f * dragProgress)
    val fillColor = if (dragProgress > 0.005f) {
        if (glass.isOledDark) {
            Color(0xFF22242A).copy(alpha = 0.94f * dragProgress)
        } else {
            Color(0xFFF3F4F6).copy(alpha = 0.96f * dragProgress)
        }
    } else {
        Color.Transparent
    }
    val borderColor = if (dragProgress > 0.005f) {
        if (glass.isOledDark) {
            Color.White.copy(alpha = 0.18f * dragProgress)
        } else {
            Color.Black.copy(alpha = 0.14f * dragProgress)
        }
    } else {
        Color.Transparent
    }

    this
        .zIndex(if (isDragged || dragProgress > 0.01f) 10f else 0f)
        .graphicsLayer {
            translationY = if (isDragged) state.draggedOffsetY else 0f
            scaleX = scale
            scaleY = scale
            clip = false
        }
        .background(color = fillColor, shape = shape)
        .then(
            if (dragProgress > 0.005f) {
                Modifier.border(
                    width = 1.dp,
                    color = borderColor,
                    shape = shape,
                )
            } else {
                Modifier
            },
        )
}
