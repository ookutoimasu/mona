package com.example.ui.player

import android.content.Intent
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Wifi
import com.example.ui.components.MonaRepeatIcon
import com.example.ui.components.MonaRepeatOneIcon
import com.example.ui.components.MonaShuffleIcon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.cast.CastDevice
import com.example.cast.CastDeviceFormFactor
import com.example.cast.CastProtocol
import com.example.cast.CastUiState
import com.example.connect.MonaConnectUiState
import com.example.connect.MonaPeerDevice
import com.example.data.db.LyricsEntity
import com.example.data.db.TrackEntity
import com.example.playback.AudioOutputInfo
import com.example.playback.PlaybackContextType
import com.example.playback.PlaybackUiState
import com.example.playback.RepeatModeOption
import com.example.playback.SleepTimerOption
import com.example.playback.SleepTimerState
import com.example.ui.components.MonaSmartphoneIcon
import com.example.ui.components.MonaSpeakerIcon
import com.example.ui.components.MonaTvIcon
import com.example.ui.components.formatFileSize
import com.example.ui.components.formatSleepRemaining
import com.example.ui.components.formatTimecode
import com.example.ui.components.formatTrackFormatSummary
import com.example.ui.components.parseLrcLines
import com.example.ui.components.rememberReorderableListState
import com.example.ui.components.reorderableItemVisuals
import com.example.ui.components.reorderableListPointerInput
import com.example.ui.components.toIcon
import com.example.ui.designsystem.AnimatedEqualizerBars
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.MonaMotion
import com.example.ui.theme.MonoMetadataStyle
import com.example.ui.theme.OledBlack
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun GlassBottomSheetScaffold(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    headerAction: (@Composable () -> Unit)? = null,
    testTag: String,
    dismissTrigger: Int = 0,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = LocalMonoGlass.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var visible by remember { mutableStateOf(false) }
    var dismissing by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    val dismissThresholdPx = with(density) { 104.dp.toPx() }

    LaunchedEffect(Unit) {
        visible = true
    }

    fun requestDismiss() {
        if (dismissing) return
        dismissing = true
        visible = false
        scope.launch {
            delay(MonaMotion.SHEET_ANIM_DURATION_MS.toLong())
            onDismiss()
        }
    }

    LaunchedEffect(dismissTrigger) {
        if (dismissTrigger > 0) {
            requestDismiss()
        }
    }

    BackHandler(onBack = ::requestDismiss)

    val animatedDragOffset by animateFloatAsState(
        targetValue = if (isDragging) dragOffsetY else 0f,
        animationSpec = MonaMotion.SheetDragSnapBackSpring,
        label = "glassSheetDragOffset",
    )
    val dragProgress = (animatedDragOffset / (dismissThresholdPx * 3f)).coerceIn(0f, 1f)
    val scrimVisibility by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (visible) MonaMotion.SheetScrimInSpec else MonaMotion.SheetScrimOutSpec,
        label = "glassSheetScrim",
    )

    Box(
        modifier = Modifier
            .testTag(testTag)
            .fillMaxSize()
            .background(
                glass.scrim.copy(
                    alpha = (glass.scrim.alpha * scrimVisibility * (1f - dragProgress * 0.55f)).coerceIn(0f, 1f),
                ),
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = ::requestDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                animationSpec = MonaMotion.SheetSlideInSpec,
                initialOffsetY = { it },
            ),
            exit = slideOutVertically(
                animationSpec = MonaMotion.SheetSlideOutSpec,
                targetOffsetY = { it },
            ),
        ) {
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 580.dp)
                    .statusBarsPadding()
                    .padding(top = 48.dp)
                    .heightIn(max = 680.dp)
                    .graphicsLayer {
                        translationY = animatedDragOffset.coerceAtLeast(0f)
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = true,
                        onClick = {},
                    ),
                shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
                cornerRadius = 30.dp,
                level = GlassLevel.Elevated,
                useBackdropBlur = true,
                openBottomEdge = true,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(top = 10.dp, bottom = 14.dp),
                ) {
                    // Swipe-down dismiss header area (no X button clutter)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(dismissThresholdPx) {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        isDragging = true
                                    },
                                    onVerticalDrag = { _, dragAmount ->
                                        dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                                    },
                                    onDragEnd = {
                                        val shouldDismiss = dragOffsetY > dismissThresholdPx
                                        isDragging = false
                                        if (shouldDismiss) {
                                            requestDismiss()
                                        } else {
                                            dragOffsetY = 0f
                                        }
                                    },
                                    onDragCancel = {
                                        isDragging = false
                                        dragOffsetY = 0f
                                    },
                                )
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(40.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(glass.textMuted.copy(alpha = 0.42f)),
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = glass.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!subtitle.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    AnimatedContent(
                                        targetState = subtitle,
                                        transitionSpec = {
                                            fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                                        },
                                        label = "glassSheetSubtitle",
                                    ) { currentSubtitle ->
                                        Text(
                                            text = currentSubtitle,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = glass.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                            if (headerAction != null) {
                                Spacer(modifier = Modifier.width(8.dp))
                                headerAction()
                            }
                        }
                    }

                    HorizontalDivider(color = glass.divider)

                    content()
                }
            }
        }
    }
}

private data class QueueUpcomingEntry(
    val slotKey: String,
    val queueIndex: Int,
    val track: TrackEntity,
)

/**
 * Spotify-aligned Queue sheet with continuous tactile drag-and-drop via ≡ handle,
 * Edit mode with checkboxes + bulk remove, and bottom Shuffle · Repeat · Sleep Timer row.
 */
@Composable
fun QueueBottomSheet(
    playbackState: PlaybackUiState,
    savedTrackIds: Set<String> = emptySet(),
    monochromeCovers: Boolean,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onJumpToIndex: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItems: (Set<Int>) -> Unit,
    onSwipeRemoveItem: (Int) -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onClearUpcoming: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val queue = playbackState.queue
    val queueItemIds = playbackState.queueItemIds
    val currentIndex = playbackState.currentIndex
    val hasUpcoming = currentIndex >= 0 && currentIndex + 1 < queue.size

    val upcomingEntries = remember(queue, queueItemIds, currentIndex) {
        if (currentIndex >= 0 && currentIndex + 1 < queue.size) {
            (currentIndex + 1 until queue.size).map { idx ->
                val uid = queueItemIds.getOrNull(idx) ?: "${queue[idx].id}_$idx"
                QueueUpcomingEntry(
                    slotKey = "qslot_$uid",
                    queueIndex = idx,
                    track = queue[idx],
                )
            }
        } else {
            emptyList()
        }
    }
    val upcomingIndices = remember(upcomingEntries) { upcomingEntries.map { it.queueIndex } }
    val keyToQueueIndex = remember(upcomingEntries) {
        upcomingEntries.associate { it.slotKey to it.queueIndex }
    }

    var isEditMode by remember { mutableStateOf(false) }
    var selectedIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }

    val listState = rememberLazyListState()
    val canDragQueueKey: (Any) -> Boolean = remember {
        { key -> key is String && key.startsWith("qslot_") }
    }
    val reorderState = rememberReorderableListState(
        listState = listState,
        canDragKey = canDragQueueKey,
        keyToDataIndex = { key -> keyToQueueIndex[key] },
        onMove = { from, to -> onMoveItem(from, to) },
    )

    LaunchedEffect(queue.size) {
        if (upcomingEntries.isEmpty()) {
            isEditMode = false
            selectedIndices = emptySet()
        }
    }

    val subtitle = buildString {
        append(playbackState.contextType.headerLabel)
        if (playbackState.contextType != PlaybackContextType.PLAY_QUEUE &&
            playbackState.contextName.isNotBlank()
        ) {
            append(" · ")
            append(playbackState.contextName)
        }
        if (playbackState.audioOutput.showLabel) {
            append(" · ")
            append(playbackState.audioOutput.label)
        }
    }

    GlassBottomSheetScaffold(
        title = stringResource(R.string.queue_title),
        subtitle = subtitle,
        onDismiss = onDismiss,
        testTag = "queue_sheet",
        headerAction = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasUpcoming && !isEditMode) {
                    LiquidPillButton(
                        onClick = onClearUpcoming,
                        horizontalPadding = 12.dp,
                        useBackdropBlur = false,
                        testTag = "queue_clear_upcoming",
                    ) {
                        Text(
                            text = stringResource(R.string.action_clear),
                            style = MaterialTheme.typography.labelMedium,
                            color = glass.textPrimary,
                        )
                    }
                }
                if (hasUpcoming) {
                    LiquidPillButton(
                        onClick = {
                            isEditMode = !isEditMode
                            if (!isEditMode) selectedIndices = emptySet()
                        },
                        active = isEditMode,
                        horizontalPadding = 12.dp,
                        useBackdropBlur = false,
                        testTag = "queue_edit_toggle",
                    ) {
                        Text(
                            text = stringResource(if (isEditMode) R.string.action_done else R.string.action_edit),
                            style = MaterialTheme.typography.labelMedium,
                            color = glass.textPrimary,
                        )
                    }
                }
            }
        },
    ) {
        if (queue.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.queue_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = glass.textSecondary,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                userScrollEnabled = !reorderState.isDragging,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .reorderableListPointerInput(
                        state = reorderState,
                        enabled = !isEditMode,
                        handleWidth = 64.dp,
                        canDragKey = canDragQueueKey,
                    ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Now Playing section
                val nowTrack = queue.getOrNull(currentIndex)
                if (nowTrack != null) {
                    item(key = "section_now_playing") {
                        Text(
                            text = stringResource(R.string.queue_now_playing).uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = glass.textMuted,
                            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
                        )
                    }

                    item(key = "now_playing_row") {
                        Row(
                            modifier = Modifier
                                .testTag("queue_now_playing_row")
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    if (glass.isOledDark) Color.White.copy(alpha = 0.09f)
                                    else Color.Black.copy(alpha = 0.05f),
                                )
                                .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MonoCleanCover(
                                coverPath = nowTrack.coverPath,
                                contentDescription = nowTrack.title,
                                monochrome = monochromeCovers,
                                modifier = Modifier.size(48.dp),
                                cornerRadius = 8.dp,
                                placeholderIconSize = 18.dp,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    AnimatedEqualizerBars(
                                        isPlaying = playbackState.isPlaying,
                                        color = glass.textPrimary,
                                        size = 13.dp,
                                    )
                                    Text(
                                        text = nowTrack.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = glass.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = nowTrack.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = glass.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            LiquidInkButton(
                                onClick = onTogglePlayPause,
                                modifier = Modifier.size(42.dp),
                                minHeight = 42.dp,
                                horizontalPadding = 0.dp,
                                testTag = "queue_now_play_pause",
                                contentDescription = stringResource(R.string.action_play_pause),
                            ) {
                                Icon(
                                    imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = stringResource(R.string.action_play_pause),
                                    tint = if (glass.isOledDark) OledBlack else Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }

                // Up Next section
                if (upcomingEntries.isNotEmpty()) {
                    item(key = "section_up_next") {
                        Text(
                            text = stringResource(R.string.queue_up_next).uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = glass.textMuted,
                            modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 6.dp),
                        )
                    }

                    items(
                        items = upcomingEntries,
                        key = { it.slotKey },
                    ) { entry ->
                        val track = entry.track
                        val queueIdx = entry.queueIndex
                        val isDragged = reorderState.isItemDragged(entry.slotKey)
                        val isSelected = queueIdx in selectedIndices
                        val isSaved = track.id in savedTrackIds
                        val currentTrackRef by rememberUpdatedState(track)
                        val currentQueueIdxRef by rememberUpdatedState(queueIdx)
                        val swipeEnabled = !isEditMode && !reorderState.isDragging

                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { targetValue ->
                                when (targetValue) {
                                    SwipeToDismissBoxValue.StartToEnd -> {
                                        onToggleFavorite(currentTrackRef)
                                        // Return false so row smoothly springs back to center without removing
                                        false
                                    }
                                    SwipeToDismissBoxValue.EndToStart -> {
                                        onSwipeRemoveItem(currentQueueIdxRef)
                                        false
                                    }
                                    SwipeToDismissBoxValue.Settled -> true
                                }
                            },
                            positionalThreshold = { totalDistance -> totalDistance * 0.28f },
                        )

                        val activeSwipeDirection = dismissState.dismissDirection
                        val isSwipingHorizontally = swipeEnabled &&
                            (activeSwipeDirection != SwipeToDismissBoxValue.Settled ||
                                dismissState.targetValue != SwipeToDismissBoxValue.Settled)

                        val placementModifier = if (!isDragged) {
                            Modifier.animateItem(
                                placementSpec = MonaMotion.ReorderPlacementSpring,
                            )
                        } else {
                            Modifier
                        }

                        SwipeToDismissBox(
                            state = dismissState,
                            modifier = Modifier
                                .testTag("queue_swipe_$queueIdx")
                                .then(placementModifier)
                                .reorderableItemVisuals(
                                    state = reorderState,
                                    key = entry.slotKey,
                                    shape = RoundedCornerShape(14.dp),
                                )
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp)),
                            enableDismissFromStartToEnd = swipeEnabled,
                            enableDismissFromEndToStart = swipeEnabled,
                            backgroundContent = {
                                val bgColor = when (activeSwipeDirection) {
                                    SwipeToDismissBoxValue.StartToEnd,
                                    SwipeToDismissBoxValue.EndToStart -> {
                                        if (glass.isOledDark) Color.White.copy(alpha = 0.14f)
                                        else Color.Black.copy(alpha = 0.08f)
                                    }
                                    SwipeToDismissBoxValue.Settled -> Color.Transparent
                                }
                                val alignment = when (activeSwipeDirection) {
                                    SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                                    SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
                                    SwipeToDismissBoxValue.Settled -> Alignment.Center
                                }

                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(bgColor)
                                        .padding(horizontal = 20.dp),
                                    contentAlignment = alignment,
                                ) {
                                    when (activeSwipeDirection) {
                                        SwipeToDismissBoxValue.StartToEnd -> {
                                            Icon(
                                                imageVector = if (isSaved) {
                                                    Icons.Rounded.CheckCircle
                                                } else {
                                                    Icons.Rounded.AddCircleOutline
                                                },
                                                contentDescription = stringResource(R.string.menu_add_to_playlist),
                                                tint = glass.textPrimary,
                                                modifier = Modifier.size(22.dp),
                                            )
                                        }
                                        SwipeToDismissBoxValue.EndToStart -> {
                                            Icon(
                                                imageVector = Icons.Outlined.DeleteOutline,
                                                contentDescription = stringResource(R.string.action_remove),
                                                tint = glass.textPrimary,
                                                modifier = Modifier.size(22.dp),
                                            )
                                        }
                                        SwipeToDismissBoxValue.Settled -> Unit
                                    }
                                }
                            },
                        ) {
                            Row(
                                modifier = Modifier
                                    .testTag("queue_item_$queueIdx")
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        when {
                                            isSelected && glass.isOledDark -> Color.White.copy(alpha = 0.08f)
                                            isSelected -> Color.Black.copy(alpha = 0.05f)
                                            isSwipingHorizontally && glass.isOledDark -> Color(0xFF1A1B20)
                                            isSwipingHorizontally -> Color(0xFFF3F4F8)
                                            else -> Color.Transparent
                                        },
                                    )
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = if (reorderState.suppressRowInteraction) null else LocalIndication.current,
                                        enabled = !reorderState.suppressRowInteraction,
                                    ) {
                                        if (isEditMode) {
                                            selectedIndices = if (isSelected) {
                                                selectedIndices - queueIdx
                                            } else {
                                                selectedIndices + queueIdx
                                            }
                                        } else {
                                            onJumpToIndex(queueIdx)
                                        }
                                    }
                                    .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (isEditMode) {
                                    Icon(
                                        imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (isSelected) glass.textPrimary else glass.textMuted,
                                        modifier = Modifier
                                            .padding(end = 10.dp)
                                            .size(22.dp),
                                    )
                                }

                                MonoCleanCover(
                                    coverPath = track.coverPath,
                                    contentDescription = track.title,
                                    monochrome = monochromeCovers,
                                    modifier = Modifier.size(44.dp),
                                    cornerRadius = 8.dp,
                                    placeholderIconSize = 16.dp,
                                )

                                Spacer(modifier = Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = glass.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = track.artist,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glass.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                if (!isEditMode) {
                                    Box(
                                        modifier = Modifier
                                            .testTag("queue_drag_$queueIdx")
                                            .size(48.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DragHandle,
                                            contentDescription = stringResource(R.string.action_reorder),
                                            tint = if (isDragged) glass.textPrimary else glass.textMuted,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = glass.divider)

        // Bottom bar: Edit bulk actions OR compact Shuffle · Repeat · Sleep Timer
        if (isEditMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val allSelected = upcomingIndices.isNotEmpty() && selectedIndices.size == upcomingIndices.size
                LiquidPillButton(
                    onClick = {
                        selectedIndices = if (allSelected) emptySet() else upcomingIndices.toSet()
                    },
                    useBackdropBlur = false,
                    testTag = "queue_select_all",
                ) {
                    Text(
                        text = if (allSelected) "Deselect all" else stringResource(R.string.action_select_all),
                        style = MaterialTheme.typography.labelLarge,
                        color = glass.textPrimary,
                    )
                }

                LiquidInkButton(
                    onClick = {
                        onRemoveItems(selectedIndices)
                        selectedIndices = emptySet()
                        isEditMode = false
                    },
                    enabled = selectedIndices.isNotEmpty(),
                    testTag = "queue_remove_selected",
                ) {
                    Text(
                        text = stringResource(R.string.action_remove_count, selectedIndices.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (glass.isOledDark) OledBlack else Color.White,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactIconButton(
                    onClick = onToggleShuffle,
                    contentDescription = stringResource(R.string.action_shuffle),
                    testTag = "queue_shuffle_btn",
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = MonaShuffleIcon,
                            contentDescription = stringResource(R.string.action_shuffle),
                            tint = if (playbackState.shuffleEnabled) glass.textPrimary else glass.textMuted,
                            modifier = Modifier.size(21.dp),
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .size(3.5.dp)
                                .clip(CircleShape)
                                .background(if (playbackState.shuffleEnabled) glass.textPrimary else Color.Transparent),
                        )
                    }
                }

                val repeatActive = playbackState.repeatMode != RepeatModeOption.OFF
                CompactIconButton(
                    onClick = onCycleRepeat,
                    contentDescription = stringResource(R.string.action_repeat),
                    testTag = "queue_repeat_btn",
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = if (playbackState.repeatMode == RepeatModeOption.ONE) {
                                MonaRepeatOneIcon
                            } else {
                                MonaRepeatIcon
                            },
                            contentDescription = stringResource(R.string.action_repeat),
                            tint = if (repeatActive) glass.textPrimary else glass.textMuted,
                            modifier = Modifier.size(21.dp),
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .size(3.5.dp)
                                .clip(CircleShape)
                                .background(if (repeatActive) glass.textPrimary else Color.Transparent),
                        )
                    }
                }

                val timerActive = playbackState.sleepTimer.isActive
                val timerContentTint by animateColorAsState(
                    targetValue = if (timerActive) glass.textPrimary else glass.textSecondary,
                    animationSpec = MonaMotion.SelectionColorSpec,
                    label = "queueTimerTint",
                )
                val timerLabel = when (playbackState.sleepTimer.option) {
                    SleepTimerOption.OFF -> stringResource(R.string.action_timer)
                    SleepTimerOption.END_OF_TRACK -> stringResource(R.string.sleep_timer_end_of_track)
                    else -> formatSleepRemaining(playbackState.sleepTimer.remainingMs)
                }
                LiquidPillButton(
                    onClick = onOpenSleepTimer,
                    active = timerActive,
                    horizontalPadding = 12.dp,
                    useBackdropBlur = false,
                    modifier = Modifier.animateContentSize(),
                    testTag = "queue_sleep_timer_btn",
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Bedtime,
                        contentDescription = stringResource(R.string.sleep_timer_title),
                        tint = timerContentTint,
                        modifier = Modifier.size(17.dp),
                    )
                    AnimatedContent(
                        targetState = timerLabel,
                        transitionSpec = {
                            fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                        },
                        label = "queueTimerLabel",
                    ) { labelText ->
                        Text(
                            text = labelText,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            color = timerContentTint,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SleepTimerBottomSheet(
    sleepTimerState: SleepTimerState,
    onSelectOption: (SleepTimerOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val view = LocalView.current
    var dismissTrigger by remember { mutableIntStateOf(0) }

    val options = listOf(
        SleepTimerOption.OFF to stringResource(R.string.sleep_timer_off),
        SleepTimerOption.MIN_15 to stringResource(R.string.sleep_timer_15m),
        SleepTimerOption.MIN_30 to stringResource(R.string.sleep_timer_30m),
        SleepTimerOption.MIN_45 to stringResource(R.string.sleep_timer_45m),
        SleepTimerOption.MIN_60 to stringResource(R.string.sleep_timer_60m),
        SleepTimerOption.END_OF_TRACK to stringResource(R.string.sleep_timer_end_of_track),
    )

    val subtitle = when (sleepTimerState.option) {
        SleepTimerOption.OFF -> stringResource(R.string.sleep_timer_off)
        SleepTimerOption.END_OF_TRACK -> stringResource(R.string.sleep_timer_end_of_track)
        else -> stringResource(R.string.sleep_timer_active, formatSleepRemaining(sleepTimerState.remainingMs))
    }

    GlassBottomSheetScaffold(
        title = stringResource(R.string.sleep_timer_title),
        subtitle = subtitle,
        onDismiss = onDismiss,
        dismissTrigger = dismissTrigger,
        headerAction = {
            LiquidPillButton(
                onClick = { dismissTrigger++ },
                horizontalPadding = 14.dp,
                useBackdropBlur = false,
                testTag = "sleep_timer_done",
            ) {
                Text(
                    text = stringResource(R.string.action_done),
                    style = MaterialTheme.typography.labelMedium,
                    color = glass.textPrimary,
                )
            }
        },
        testTag = "sleep_timer_sheet",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { (option, label) ->
                val isSelected = sleepTimerState.option == option
                val rowBg by animateColorAsState(
                    targetValue = if (isSelected) {
                        if (glass.isOledDark) Color.White.copy(alpha = 0.12f)
                        else Color.Black.copy(alpha = 0.07f)
                    } else {
                        Color.Transparent
                    },
                    animationSpec = MonaMotion.SelectionColorSpec,
                    label = "sleepRowBg_${option.name}",
                )
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) glass.textPrimary else glass.textSecondary,
                    animationSpec = MonaMotion.SelectionColorSpec,
                    label = "sleepRowText_${option.name}",
                )

                Row(
                    modifier = Modifier
                        .testTag("sleep_option_${option.name.lowercase()}")
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(rowBg)
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSelectOption(option)
                        }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = textColor,
                    )
                    AnimatedVisibility(
                        visible = isSelected,
                        enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.78f, animationSpec = tween(180)),
                        exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.78f, animationSpec = tween(140)),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = glass.textPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DevicesBottomSheet(
    audioOutput: AudioOutputInfo,
    localAudioOutput: AudioOutputInfo,
    isPlaying: Boolean,
    castState: CastUiState,
    connectState: MonaConnectUiState,
    jamState: com.example.jam.MonaJamUiState = com.example.jam.MonaJamUiState(),
    onStartJam: () -> Unit = {},
    onOpenJoinJam: () -> Unit = {},
    onOpenActiveJam: () -> Unit = {},
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onRefreshDiscovery: () -> Unit,
    onConnectCastDevice: (CastDevice) -> Unit,
    onDisconnectCastDevice: () -> Unit,
    onSetTvVolume: (Float) -> Unit,
    onConnectMonaPeer: (MonaPeerDevice) -> Unit,
    onDisconnectMonaPeer: () -> Unit,
    onSetPeerVolume: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val context = LocalContext.current
    val connectedTv = castState.connectedDevice
    val connectedPeer = connectState.connectedPeer
    val isAnyRemoteConnected = connectedTv != null || connectedPeer != null
    var showFallbackOutputSwitcher by remember { mutableStateOf(false) }

    // Start Google Cast + UPnP/DLNA + Mona Connect discovery while sheet is open; clean up on close
    DisposableEffect(Unit) {
        onStartDiscovery()
        onDispose {
            onStopDiscovery()
        }
    }

    val cardFill = if (glass.isOledDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
    val activeCardFill = if (glass.isOledDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.065f)
    val badgeBg = if (glass.isOledDark) Color.White else Color(0xFF111111)
    val badgeTint = if (glass.isOledDark) OledBlack else Color.White

    val headerSubtitle = when {
        connectedPeer != null -> stringResource(R.string.devices_connected_to, connectedPeer.name)
        connectedTv != null -> stringResource(R.string.devices_connected_to, connectedTv.name)
        else -> stringResource(R.string.devices_subtitle)
    }

    GlassBottomSheetScaffold(
        title = stringResource(R.string.devices_title),
        subtitle = headerSubtitle,
        onDismiss = onDismiss,
        testTag = "devices_sheet",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // 1. CURRENT DEVICE (active output + equalizer; when TV or Mona peer connected -> Volume slider + Disconnect)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.devices_section_current).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = glass.textMuted,
                    modifier = Modifier.padding(start = 4.dp),
                )

                Column(
                    modifier = Modifier
                        .testTag("devices_current_card")
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(activeCardFill)
                        .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(20.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(badgeBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            val currentIcon = when {
                                connectedPeer != null -> MonaSmartphoneIcon
                                connectedTv != null && connectedTv.formFactor == CastDeviceFormFactor.SPEAKER -> MonaSpeakerIcon
                                connectedTv != null -> MonaTvIcon
                                else -> audioOutput.kind.toIcon()
                            }
                            Icon(
                                imageVector = currentIcon,
                                contentDescription = null,
                                tint = badgeTint,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    connectedPeer != null -> connectedPeer.name
                                    connectedTv != null -> connectedTv.name
                                    audioOutput.showLabel -> audioOutput.label
                                    else -> stringResource(R.string.devices_this_phone)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = glass.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = when {
                                    connectedPeer != null -> peerConnectionLabel(connectedPeer)
                                    connectedTv?.protocol == CastProtocol.GOOGLE_CAST -> stringResource(R.string.devices_protocol_cast)
                                    connectedTv?.protocol == CastProtocol.UPNP_DLNA -> stringResource(R.string.devices_protocol_dlna)
                                    else -> audioOutput.label
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = glass.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        AnimatedEqualizerBars(isPlaying = isPlaying, color = glass.textPrimary, size = 16.dp)
                    }

                    // Compact Volume Slider + Disconnect pill when connected to a TV or another Mona device
                    if (isAnyRemoteConnected) {
                        val remoteVol = if (connectedPeer != null) connectState.remoteVolume else castState.tvVolume
                        val volumeLabel = if (connectedPeer != null) {
                            stringResource(R.string.devices_peer_volume)
                        } else {
                            stringResource(R.string.devices_tv_volume)
                        }
                        HorizontalDivider(color = glass.divider)

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = volumeLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = glass.textSecondary,
                                )
                                Text(
                                    text = "${(remoteVol * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = glass.textPrimary,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                                    contentDescription = null,
                                    tint = glass.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Slider(
                                    value = remoteVol.coerceIn(0f, 1f),
                                    onValueChange = { v ->
                                        if (connectedPeer != null) onSetPeerVolume(v) else onSetTvVolume(v)
                                    },
                                    modifier = Modifier
                                        .testTag("devices_tv_volume_slider")
                                        .weight(1f),
                                    colors = SliderDefaults.colors(
                                        thumbColor = glass.textPrimary,
                                        activeTrackColor = glass.textPrimary,
                                        inactiveTrackColor = glass.textPrimary.copy(alpha = 0.2f),
                                    ),
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = null,
                                    tint = glass.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        LiquidPillButton(
                            onClick = {
                                if (connectedPeer != null) onDisconnectMonaPeer() else onDisconnectCastDevice()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            useBackdropBlur = false,
                            testTag = "devices_disconnect_button",
                        ) {
                            Text(
                                text = stringResource(R.string.devices_disconnect),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = glass.textPrimary,
                            )
                        }
                    }
                }
            }

            // 1.5 MONA JAM (Listen together & shared queue)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.jam_section_title).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = glass.textMuted,
                    modifier = Modifier.padding(start = 4.dp),
                )

                if (jamState.isActive) {
                    Row(
                        modifier = Modifier
                            .testTag("devices_jam_active_card")
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(activeCardFill)
                            .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp))
                            .clickable(onClick = onOpenActiveJam)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(badgeBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = null,
                                tint = badgeTint,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.jam_active_pill, jamState.listenerCount),
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Bold,
                                color = glass.textPrimary,
                            )
                            Text(
                                text = "Code ${com.example.jam.MonaJamProtocol.formatCodeForDisplay(jamState.code)}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = glass.textSecondary,
                            )
                        }
                        LiquidPillButton(
                            onClick = onOpenActiveJam,
                            horizontalPadding = 12.dp,
                            useBackdropBlur = false,
                            testTag = "devices_jam_manage_button",
                        ) {
                            Text(
                                text = "Open",
                                style = MaterialTheme.typography.labelMedium,
                                color = glass.textPrimary,
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(cardFill)
                            .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.jam_section_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.textSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            LiquidInkButton(
                                onClick = onStartJam,
                                modifier = Modifier.weight(1f),
                                minHeight = 44.dp,
                                horizontalPadding = 12.dp,
                                testTag = "devices_start_jam_button",
                            ) {
                                Text(
                                    text = stringResource(R.string.jam_start),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (glass.isOledDark) OledBlack else Color.White,
                                )
                            }
                            LiquidPillButton(
                                onClick = onOpenJoinJam,
                                modifier = Modifier.weight(1f),
                                useBackdropBlur = false,
                                testTag = "devices_join_jam_button",
                            ) {
                                Text(
                                    text = stringResource(R.string.jam_join),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = glass.textPrimary,
                                )
                            }
                        }
                    }
                }
            }

            // 2. YOUR MONA DEVICES (Mona Connect Phone <-> Phone / Tablet via Firebase RTDB + Local Wi-Fi NSD)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(start = 4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.devices_section_mona_connect).uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = glass.textMuted,
                        )
                        if (connectState.isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.6.dp,
                                color = glass.textSecondary,
                                trackColor = glass.textPrimary.copy(alpha = 0.12f),
                            )
                        }
                    }
                }

                if (!connectState.errorMessage.isNullOrBlank()) {
                    Text(
                        text = connectState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.textSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                val monaPeers = connectState.discoveredPeers
                if (monaPeers.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(cardFill)
                            .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = MonaSmartphoneIcon,
                                contentDescription = null,
                                tint = glass.textSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(R.string.devices_no_mona_peers),
                                style = MaterialTheme.typography.titleSmall,
                                color = glass.textPrimary,
                            )
                        }
                        Text(
                            text = stringResource(R.string.devices_no_mona_peers_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.textSecondary,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(cardFill)
                            .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp)),
                    ) {
                        monaPeers.forEachIndexed { idx, peer ->
                            val isConnected = connectedPeer?.deviceId == peer.deviceId
                            val isConnecting = connectState.connectingPeerId == peer.deviceId
                            val badgeLabel = peerConnectionLabel(peer)
                            val subtitleText = when {
                                isConnecting -> stringResource(R.string.devices_connecting)
                                peer.currentTrackSummary.isNotBlank() -> "$badgeLabel · ${peer.currentTrackSummary}"
                                else -> badgeLabel
                            }

                            Row(
                                modifier = Modifier
                                    .testTag("devices_mona_peer_${peer.deviceId}")
                                    .fillMaxWidth()
                                    .clickable(enabled = !isConnecting && !isConnected) {
                                        onConnectMonaPeer(peer)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = MonaSmartphoneIcon,
                                    contentDescription = null,
                                    tint = if (isConnected) glass.textPrimary else glass.textSecondary,
                                    modifier = Modifier.size(22.dp),
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = peer.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (isConnected) FontWeight.Bold else FontWeight.Medium,
                                        color = glass.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = subtitleText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glass.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                when {
                                    isConnecting -> CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = glass.textPrimary,
                                        trackColor = glass.textPrimary.copy(alpha = 0.14f),
                                    )
                                    isConnected -> Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = glass.textPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    peer.isPlaying -> AnimatedEqualizerBars(
                                        isPlaying = true,
                                        color = glass.textSecondary,
                                        size = 14.dp,
                                    )
                                }
                            }

                            if (idx < monaPeers.lastIndex) {
                                HorizontalDivider(
                                    color = glass.divider,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 2. WI-FI TVS & SPEAKERS (unified Google Cast + Samsung UPnP/DLNA list)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(start = 4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.devices_section_wifi).uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = glass.textMuted,
                        )
                        if (castState.isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.6.dp,
                                color = glass.textSecondary,
                                trackColor = glass.textPrimary.copy(alpha = 0.12f),
                            )
                        }
                    }

                    LiquidPillButton(
                        onClick = onRefreshDiscovery,
                        horizontalPadding = 12.dp,
                        useBackdropBlur = false,
                        testTag = "devices_refresh_button",
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.devices_refresh),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = stringResource(R.string.devices_refresh),
                            style = MaterialTheme.typography.labelMedium,
                            color = glass.textPrimary,
                        )
                    }
                }

                if (!castState.errorMessage.isNullOrBlank()) {
                    Text(
                        text = castState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.textSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                val wifiDevices = castState.discoveredDevices
                if (wifiDevices.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(cardFill)
                            .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = MonaTvIcon,
                                contentDescription = null,
                                tint = glass.textSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(
                                    if (castState.isScanning) R.string.devices_scanning else R.string.devices_none_found,
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                color = glass.textPrimary,
                            )
                        }
                        Text(
                            text = stringResource(R.string.devices_wifi_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.textSecondary,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(cardFill)
                            .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp)),
                    ) {
                        wifiDevices.forEachIndexed { idx, device ->
                            val isConnected = connectedTv?.id == device.id
                            val isConnecting = castState.connectingDeviceId == device.id
                            val protocolLabel = when (device.protocol) {
                                CastProtocol.GOOGLE_CAST -> stringResource(R.string.devices_protocol_cast)
                                CastProtocol.UPNP_DLNA -> stringResource(R.string.devices_protocol_dlna)
                            }
                            val deviceIcon = if (device.formFactor == CastDeviceFormFactor.SPEAKER) {
                                MonaSpeakerIcon
                            } else {
                                MonaTvIcon
                            }

                            Row(
                                modifier = Modifier
                                    .testTag("devices_wifi_item_${device.id}")
                                    .fillMaxWidth()
                                    .clickable(enabled = !isConnecting && !isConnected) {
                                        onConnectCastDevice(device)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = deviceIcon,
                                    contentDescription = null,
                                    tint = if (isConnected) glass.textPrimary else glass.textSecondary,
                                    modifier = Modifier.size(22.dp),
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = device.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (isConnected) FontWeight.Bold else FontWeight.Medium,
                                        color = glass.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (isConnecting) {
                                            stringResource(R.string.devices_connecting)
                                        } else {
                                            protocolLabel
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = glass.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                when {
                                    isConnecting -> CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = glass.textPrimary,
                                        trackColor = glass.textPrimary.copy(alpha = 0.14f),
                                    )
                                    isConnected -> Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = glass.textPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            if (idx < wifiDevices.lastIndex) {
                                HorizontalDivider(
                                    color = glass.divider,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 3. THIS PHONE & BLUETOOTH
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.devices_section_phone_bt).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = glass.textMuted,
                    modifier = Modifier.padding(start = 4.dp),
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardFill)
                        .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp)),
                ) {
                    val isLocalActive = !isAnyRemoteConnected
                    Row(
                        modifier = Modifier
                            .testTag("devices_this_phone_row")
                            .fillMaxWidth()
                            .clickable(enabled = !isLocalActive) {
                                if (connectedPeer != null) onDisconnectMonaPeer() else onDisconnectCastDevice()
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (localAudioOutput.showLabel) localAudioOutput.kind.toIcon() else MonaSmartphoneIcon,
                            contentDescription = null,
                            tint = if (isLocalActive) glass.textPrimary else glass.textSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (localAudioOutput.showLabel) {
                                    localAudioOutput.label
                                } else {
                                    stringResource(R.string.devices_this_phone)
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (isLocalActive) FontWeight.Bold else FontWeight.Medium,
                                color = glass.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (isLocalActive) {
                                    localAudioOutput.label
                                } else {
                                    stringResource(R.string.devices_switch_to_phone)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = glass.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isLocalActive) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = glass.textPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                LiquidPillButton(
                    onClick = {
                        val openedSystem = com.example.playback.AudioOutputSwitcher.openSystemOutputSwitcher(context)
                        if (!openedSystem) {
                            showFallbackOutputSwitcher = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    useBackdropBlur = false,
                    testTag = "devices_system_audio_button",
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Headphones,
                        contentDescription = null,
                        tint = glass.textPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.devices_system_output_switcher),
                        style = MaterialTheme.typography.labelLarge,
                        color = glass.textPrimary,
                    )
                }
            }
        }
    }

    if (showFallbackOutputSwitcher) {
        AudioOutputSwitcherSheet(
            onDismiss = { showFallbackOutputSwitcher = false },
        )
    }
}

@Composable
private fun peerConnectionLabel(peer: MonaPeerDevice): String = when {
    peer.isOnlineCloud && peer.isSameWifi -> stringResource(R.string.devices_peer_online_wifi)
    peer.isSameWifi -> stringResource(R.string.devices_peer_same_wifi)
    else -> stringResource(R.string.devices_peer_online)
}

@Composable
fun LyricsBottomSheet(
    track: TrackEntity?,
    lyricsEntity: LyricsEntity?,
    positionMs: Long,
    onSeekToMs: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val rawSynced = lyricsEntity?.syncedLrc ?: track?.embeddedLyrics
    val lrcLines = remember(rawSynced) { parseLrcLines(rawSynced) }
    val plainText = lyricsEntity?.plainLyrics ?: track?.embeddedLyrics?.takeIf { lrcLines.isEmpty() }

    val activeLineIndex = remember(lrcLines, positionMs) {
        if (lrcLines.isEmpty()) -1
        else lrcLines.indexOfLast { it.timeMs <= positionMs + 150L }.coerceAtLeast(0)
    }
    val listState = rememberLazyListState()

    LaunchedEffect(activeLineIndex) {
        if (activeLineIndex >= 0 && lrcLines.isNotEmpty()) {
            listState.animateScrollToItem((activeLineIndex - 2).coerceAtLeast(0))
        }
    }

    GlassBottomSheetScaffold(
        title = stringResource(R.string.lyrics_title),
        subtitle = track?.let { "${it.title} · ${it.artist}" },
        onDismiss = onDismiss,
        testTag = "lyrics_sheet",
    ) {
        when {
            lrcLines.isNotEmpty() -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    itemsIndexed(lrcLines) { index, line ->
                        val isActive = index == activeLineIndex
                        Text(
                            text = line.text,
                            style = if (isActive) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                            color = glass.textPrimary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (isActive) 1f else 0.35f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSeekToMs(line.timeMs) }
                                .padding(vertical = 4.dp),
                        )
                    }
                }
            }
            !plainText.isNullOrBlank() -> {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 20.dp),
                ) {
                    item {
                        Text(
                            text = plainText,
                            style = MaterialTheme.typography.bodyLarge,
                            color = glass.textPrimary,
                        )
                    }
                }
            }
            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = null,
                        tint = glass.textMuted,
                        modifier = Modifier.size(34.dp),
                    )
                    Text(
                        text = stringResource(R.string.lyrics_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = glass.textPrimary,
                    )
                    Text(
                        text = stringResource(R.string.lyrics_empty_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.textSecondary,
                    )
                }
            }
        }
    }
}

/**
 * Technical metadata (format, bitrate, duration, size, folder, offline status) lives strictly here.
 */
@Composable
fun TrackInfoBottomSheet(
    track: TrackEntity,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val rows = listOf(
        stringResource(R.string.track_info_field_title) to track.title,
        stringResource(R.string.track_info_field_artist) to track.artist,
        stringResource(R.string.track_info_field_album) to track.album.ifBlank { "—" },
        stringResource(R.string.track_info_field_format) to formatTrackFormatSummary(track),
        stringResource(R.string.track_info_field_duration) to formatTimecode(track.durationMs),
        stringResource(R.string.track_info_field_size) to formatFileSize(track.fileSizeBytes),
        stringResource(R.string.track_info_field_folder) to track.folderName,
        stringResource(R.string.track_info_field_file) to track.fileName.ifBlank { "—" },
        stringResource(R.string.track_info_field_status) to if (track.isOffline) {
            stringResource(R.string.track_info_status_offline)
        } else {
            stringResource(R.string.track_info_status_cloud)
        },
    )

    GlassBottomSheetScaffold(
        title = stringResource(R.string.track_info_title),
        subtitle = formatTrackFormatSummary(track),
        onDismiss = onDismiss,
        testTag = "track_info_sheet",
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(rows) { index, (label, value) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.textMuted,
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = value,
                        style = if (index in 3..5) {
                            MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
                        } else {
                            MaterialTheme.typography.bodyMedium
                        },
                        color = glass.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (index < rows.lastIndex) {
                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(color = glass.divider)
                }
            }
        }
    }
}
