package com.example.ui.player

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.db.LyricsEntity
import com.example.data.db.TrackEntity
import com.example.data.lyrics.LyricsLookupStatus
import com.example.playback.PlaybackContextType
import com.example.playback.PlaybackUiState
import com.example.playback.RepeatModeOption
import com.example.ui.isValidAlbumName
import com.example.ui.components.MonaQueueIcon
import com.example.ui.components.MonaRepeatIcon
import com.example.ui.components.MonaRepeatOneIcon
import com.example.ui.components.MonaShuffleIcon
import com.example.ui.components.formatTimecode
import com.example.ui.components.parseLrcLines
import com.example.ui.components.shareTrackIntent
import com.example.ui.components.toIcon
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassPressSpring
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LocalHazeState
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.designsystem.MonoDropletScrubber
import com.example.ui.designsystem.StudioCanvasBackground
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.MonoTimecodeStyle
import com.example.ui.theme.OledBlack
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

@Composable
fun FullscreenPlayerOverlay(
    playbackState: PlaybackUiState,
    isCurrentTrackSaved: Boolean = playbackState.currentTrack?.isFavorite == true,
    lyricsEntity: LyricsEntity?,
    lyricsStatus: LyricsLookupStatus,
    monochromeCovers: Boolean,
    vinylMode: Boolean = false,
    jamListenerCount: Int = 0,
    artistPhotoPaths: Map<String, String?> = emptyMap(),
    onRequestArtistPhoto: (String) -> Unit = {},
    onOpenJam: () -> Unit = {},
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: (forcePrevious: Boolean) -> Unit,
    onSkipNext: () -> Unit,
    onSeekToFraction: (Float) -> Unit,
    onSeekToMs: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onOpenTrackContextSheet: (TrackEntity) -> Unit,
    onShareTrack: ((TrackEntity) -> Unit)? = null,
    onGoToAlbum: (TrackEntity) -> Unit,
    onGoToArtist: (TrackEntity) -> Unit,
    onOpenArtistByName: (String) -> Unit,
    onOpenDevices: () -> Unit,
    onOpenFullscreenLyrics: () -> Unit,
    onRetryLyrics: () -> Unit,
    onImportLrc: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onCollapse)

    val track = playbackState.currentTrack ?: return
    val glass = LocalMonoGlass.current
    val context = LocalContext.current
    val view = LocalView.current
    val playerHazeState = rememberHazeState()
    val scrollState = rememberScrollState()

    val togglePlayPauseWithHaptic: () -> Unit = {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onTogglePlayPause()
    }

    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 44.dp.toPx() }
    val swipeFlingVelocityPx = with(density) { 420.dp.toPx() }
    val currentOnSkipNext by rememberUpdatedState(onSkipNext)
    val currentOnSkipPrevious by rememberUpdatedState(onSkipPrevious)
    val pauseEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }

    var previewFraction by remember(track.id) { mutableStateOf<Float?>(null) }
    var dragDownAccumulator by remember { mutableFloatStateOf(0f) }

    // AIMP-style cover swipe & directional transition tracking
    var transitionDirection by remember { mutableIntStateOf(1) }
    var coverDragOffset by remember { mutableFloatStateOf(0f) }
    val animatedCoverDrag by animateFloatAsState(
        targetValue = coverDragOffset.coerceIn(-120f, 120f),
        animationSpec = GlassPressSpring,
        label = "coverSwipeDrag",
    )
    // Smooth zero-bounce artwork motion (1.0f <-> 0.95f)
    val playStateScale by animateFloatAsState(
        targetValue = if (playbackState.isPlaying) 1f else 0.95f,
        animationSpec = if (!playbackState.isPlaying) {
            tween(durationMillis = 330, easing = pauseEasing)
        } else {
            tween(durationMillis = 340, easing = pauseEasing)
        },
        label = "coverPlayScale",
    )

    val shownPositionMs = previewFraction?.let { (playbackState.durationMs * it).toLong() }
        ?: playbackState.positionMs

    val matchedLyrics = lyricsEntity?.takeIf { it.trackId == track.id }
    val rawSynced = matchedLyrics?.syncedLrc ?: track.embeddedLyrics
    val lrcLines = remember(track.id, rawSynced) { parseLrcLines(rawSynced) }
    val plainLyrics = matchedLyrics?.plainLyrics ?: track.embeddedLyrics?.takeIf { lrcLines.isEmpty() }

    val activeLineIndex = remember(track.id, lrcLines, playbackState.positionMs) {
        findActiveLyricLineIndex(lrcLines, playbackState.positionMs)
    }
    val liveLyricLine = if (activeLineIndex >= 0) lrcLines.getOrNull(activeLineIndex)?.text else null

    val audioOutput = playbackState.audioOutput

    CompositionLocalProvider(LocalHazeState provides playerHazeState) {
        Box(
            modifier = modifier
                .testTag("fullscreen_player")
                .fillMaxSize()
                .clickable(enabled = false, onClick = {}),
            contentAlignment = Alignment.TopCenter,
        ) {
            StudioCanvasBackground(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(playerHazeState),
            ) {}

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp),
            ) {
                // Keep Lyrics card peeking cleanly (~84.dp) at bottom of the initial viewport,
                // naturally lifting the Play/Pause button slightly higher like Spotify.
                val coverMaxSize = (maxWidth - 48.dp).coerceAtMost(356.dp)

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // 1. Clean Spotify-style Top Bar (swipe-down to collapse)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onVerticalDrag = { _, dragAmount ->
                                        if (dragAmount > 0 && scrollState.value == 0) {
                                            dragDownAccumulator += dragAmount
                                        }
                                    },
                                    onDragEnd = {
                                        if (dragDownAccumulator > 80f) onCollapse()
                                        dragDownAccumulator = 0f
                                    },
                                    onDragCancel = { dragDownAccumulator = 0f },
                                )
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompactIconButton(
                            onClick = onCollapse,
                            contentDescription = stringResource(R.string.action_collapse_player),
                            testTag = "player_collapse_button",
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.action_collapse_player),
                                tint = glass.textPrimary,
                                modifier = Modifier.size(28.dp),
                            )
                        }

                        if (playbackState.contextType == PlaybackContextType.PLAY_QUEUE) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = playbackState.contextType.headerLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        letterSpacing = 0.sp,
                                    ),
                                    color = glass.textPrimary.copy(alpha = 0.9f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = playbackState.contextType.headerLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Normal,
                                        letterSpacing = 0.sp,
                                    ),
                                    color = glass.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(1.dp))
                                Text(
                                    text = playbackState.contextName.ifBlank { track.album.ifBlank { track.title } },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.sp,
                                    ),
                                    color = glass.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        CompactIconButton(
                            onClick = { onOpenTrackContextSheet(track) },
                            contentDescription = stringResource(R.string.action_more_options),
                            testTag = "player_more_button",
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.action_more_options),
                                tint = glass.textPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }

                    if (jamListenerCount > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable(onClick = onOpenJam),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = glass.glassPillTint,
                                border = BorderStroke(0.6.dp, glass.glassBorderBase),
                                modifier = Modifier.testTag("player_jam_pill"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(glass.textPrimary),
                                    )
                                    Text(
                                        text = stringResource(R.string.jam_active_pill, jamListenerCount),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = glass.textPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    } else {
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    // 2. Large Cover Art OR Spinning Vinyl Disc (300ms crossfade, swipe-to-skip + tap vinyl to play/pause)
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 24.dp)
                            .fillMaxWidth()
                            .widthIn(max = coverMaxSize)
                            .aspectRatio(1f)
                            .pointerInput(Unit) {
                                val velocityTracker = VelocityTracker()
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        velocityTracker.resetTracking()
                                    },
                                    onHorizontalDrag = { change, dragAmount ->
                                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                                        coverDragOffset += dragAmount * 0.55f
                                    },
                                    onDragEnd = {
                                        val velocityX = velocityTracker.calculateVelocity().x
                                        when {
                                            coverDragOffset < -swipeThresholdPx ||
                                                (velocityX < -swipeFlingVelocityPx && coverDragOffset < -12f) -> {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                transitionDirection = 1
                                                currentOnSkipNext()
                                            }
                                            coverDragOffset > swipeThresholdPx ||
                                                (velocityX > swipeFlingVelocityPx && coverDragOffset > 12f) -> {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                transitionDirection = -1
                                                currentOnSkipPrevious(true)
                                            }
                                        }
                                        coverDragOffset = 0f
                                    },
                                    onDragCancel = { coverDragOffset = 0f },
                                )
                            }
                            .pointerInput(vinylMode) {
                                if (vinylMode) {
                                    detectTapGestures(
                                        onTap = { togglePlayPauseWithHaptic() },
                                    )
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Crossfade(
                            targetState = vinylMode,
                            animationSpec = tween(durationMillis = 300),
                            label = "playerCoverModeCrossfade",
                        ) { isVinyl ->
                            if (isVinyl) {
                                VinylDiscCover(
                                    trackId = track.id,
                                    coverPath = track.coverPath,
                                    contentDescription = track.title,
                                    monochrome = monochromeCovers,
                                    isPlaying = playbackState.isPlaying,
                                    motorSpeed = playbackState.vinylMotorSpeed,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            translationX = animatedCoverDrag
                                            scaleX = playStateScale
                                            scaleY = playStateScale
                                            rotationZ = (animatedCoverDrag / 120f) * 1.4f
                                        },
                                )
                            } else {
                                AnimatedContent(
                                    targetState = track,
                                    contentKey = { it.id },
                                    transitionSpec = {
                                        val dir = transitionDirection
                                        val enter = slideInHorizontally(
                                            animationSpec = spring(dampingRatio = 0.84f, stiffness = 340f),
                                            initialOffsetX = { fullWidth -> (fullWidth * 0.22f * dir).toInt() },
                                        ) + scaleIn(
                                            initialScale = 0.92f,
                                            animationSpec = tween(300),
                                        ) + fadeIn(animationSpec = tween(260))

                                        val exit = slideOutHorizontally(
                                            animationSpec = tween(260),
                                            targetOffsetX = { fullWidth -> (-fullWidth * 0.20f * dir).toInt() },
                                        ) + scaleOut(
                                            targetScale = 0.92f,
                                            animationSpec = tween(260),
                                        ) + fadeOut(animationSpec = tween(220))

                                        (enter togetherWith exit).using(SizeTransform(clip = false))
                                    },
                                    label = "playerCoverTransition",
                                ) { current ->
                                    MonoCleanCover(
                                        coverPath = current.coverPath,
                                        contentDescription = current.title,
                                        monochrome = monochromeCovers,
                                        cornerRadius = 16.dp,
                                        borderWidth = 0.5.dp,
                                        placeholderIconSize = 60.dp,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                translationX = animatedCoverDrag
                                                scaleX = playStateScale
                                                scaleY = playStateScale
                                                rotationZ = (animatedCoverDrag / 120f) * 1.4f
                                            },
                                    )
                                }
                            }
                        }
                    }

                    // 3. Fixed-height live synced lyric slot (hidden during intro, smooth 420ms glide on line change)
                    if (lrcLines.isNotEmpty()) {
                        val lyricEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
                        Spacer(modifier = Modifier.height(14.dp))
                        Box(
                            modifier = Modifier
                                .testTag("player_live_lyric_line")
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp)
                                .height(44.dp)
                                .clipToBounds()
                                .then(
                                    if (!liveLyricLine.isNullOrBlank()) {
                                        Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable(onClick = onOpenFullscreenLyrics)
                                    } else {
                                        Modifier
                                    },
                                ),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            AnimatedContent(
                                targetState = liveLyricLine,
                                transitionSpec = {
                                    val enter = slideInVertically(
                                        animationSpec = tween(durationMillis = 420, easing = lyricEasing),
                                        initialOffsetY = { (it * 0.65f).toInt() },
                                    ) + fadeIn(
                                        animationSpec = tween(durationMillis = 420, easing = lyricEasing),
                                    ) + scaleIn(
                                        animationSpec = tween(durationMillis = 420, easing = lyricEasing),
                                        initialScale = 0.96f,
                                    )
                                    val exit = slideOutVertically(
                                        animationSpec = tween(durationMillis = 360, easing = lyricEasing),
                                        targetOffsetY = { -(it * 0.65f).toInt() },
                                    ) + fadeOut(
                                        animationSpec = tween(durationMillis = 300, easing = lyricEasing),
                                    ) + scaleOut(
                                        animationSpec = tween(durationMillis = 360, easing = lyricEasing),
                                        targetScale = 0.96f,
                                    )
                                    (enter togetherWith exit).using(SizeTransform(clip = true))
                                },
                                modifier = Modifier.fillMaxSize(),
                                label = "liveLyricLine",
                            ) { line ->
                                if (line.isNullOrBlank()) {
                                    Box(modifier = Modifier.fillMaxSize())
                                } else {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Text(
                                            text = line,
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontSize = 15.5.sp,
                                                lineHeight = 20.sp,
                                            ),
                                            fontWeight = FontWeight.Bold,
                                            color = glass.textPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    } else {
                        Spacer(modifier = Modifier.height(22.dp))
                    }

                    // 4. Title + Artist + Like button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AnimatedContent(
                            targetState = track,
                            contentKey = { "${it.id}|${it.title}|${it.artist}|${it.album}" },
                            transitionSpec = {
                                (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 6 })
                                    .togetherWith(fadeOut(tween(170)) + slideOutVertically(tween(170)) { -it / 6 })
                            },
                            modifier = Modifier.weight(1f),
                            label = "playerMetaTransition",
                        ) { currentTrack ->
                            val canOpenAlbum = isValidAlbumName(currentTrack.album)
                            val titleInteraction = remember(currentTrack.id) { MutableInteractionSource() }
                            val isTitlePressed by titleInteraction.collectIsPressedAsState()
                            val titleAlpha by animateFloatAsState(
                                targetValue = if (canOpenAlbum && isTitlePressed) 0.65f else 1f,
                                animationSpec = tween(durationMillis = 120),
                                label = "playerTitlePressAlpha",
                            )

                            val canOpenArtist = currentTrack.artist.isNotBlank()
                            val artistInteraction = remember(currentTrack.id) { MutableInteractionSource() }
                            val isArtistPressed by artistInteraction.collectIsPressedAsState()
                            val artistAlpha by animateFloatAsState(
                                targetValue = if (canOpenArtist && isArtistPressed) 0.65f else 1f,
                                animationSpec = tween(durationMillis = 120),
                                label = "playerArtistPressAlpha",
                            )

                            Column {
                                Text(
                                    text = currentTrack.title,
                                    style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = glass.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .testTag("player_track_title")
                                        .alpha(titleAlpha)
                                        .then(
                                            if (canOpenAlbum) {
                                                Modifier.clickable(
                                                    interactionSource = titleInteraction,
                                                    indication = null,
                                                    role = Role.Button,
                                                    onClickLabel = stringResource(R.string.menu_go_to_album),
                                                    onClick = { onGoToAlbum(currentTrack) },
                                                )
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(vertical = 2.dp),
                                )
                                Text(
                                    text = currentTrack.artist,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                                    color = glass.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .testTag("player_track_artist")
                                        .alpha(artistAlpha)
                                        .then(
                                            if (canOpenArtist) {
                                                Modifier.clickable(
                                                    interactionSource = artistInteraction,
                                                    indication = null,
                                                    role = Role.Button,
                                                    onClickLabel = stringResource(R.string.menu_go_to_artist),
                                                    onClick = { onGoToArtist(currentTrack) },
                                                )
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(vertical = 2.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        CompactIconButton(
                            onClick = { onToggleFavorite(track) },
                            contentDescription = stringResource(R.string.menu_add_to_playlist),
                            testTag = "player_like_button",
                        ) {
                            Icon(
                                imageVector = if (isCurrentTrackSaved) {
                                    Icons.Rounded.CheckCircle
                                } else {
                                    Icons.Rounded.AddCircleOutline
                                },
                                contentDescription = stringResource(R.string.menu_add_to_playlist),
                                tint = if (isCurrentTrackSaved) glass.textPrimary else glass.textSecondary,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // 5. Monochrome Droplet Scrubber + strictly 2 timecodes
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                    ) {
                        MonoDropletScrubber(
                            progress = previewFraction ?: playbackState.progressFraction,
                            onSeekPreview = { previewFraction = it },
                            onSeekCommit = { fraction ->
                                previewFraction = null
                                onSeekToFraction(fraction)
                            },
                            enabled = playbackState.durationMs > 0L,
                            trackKey = track.id,
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = formatTimecode(shownPositionMs),
                                style = MonoTimecodeStyle,
                                color = glass.textSecondary,
                            )
                            Text(
                                text = formatTimecode(playbackState.durationMs),
                                style = MonoTimecodeStyle,
                                color = glass.textSecondary,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // 6. Frameless Transport Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompactIconButton(
                            onClick = onToggleShuffle,
                            contentDescription = stringResource(R.string.action_shuffle),
                            testTag = "player_shuffle_button",
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = MonaShuffleIcon,
                                    contentDescription = stringResource(R.string.action_shuffle),
                                    tint = if (playbackState.shuffleEnabled) glass.textPrimary else glass.textMuted,
                                    modifier = Modifier.size(23.dp),
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .size(3.5.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (playbackState.shuffleEnabled) glass.textPrimary else Color.Transparent,
                                        ),
                                )
                            }
                        }

                        CompactIconButton(
                            onClick = {
                                transitionDirection = -1
                                onSkipPrevious(false)
                            },
                            contentDescription = stringResource(R.string.action_prev_track),
                            testTag = "player_prev_button",
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = stringResource(R.string.action_prev_track),
                                tint = glass.textPrimary,
                                modifier = Modifier.size(34.dp),
                            )
                        }

                        LiquidInkButton(
                            onClick = togglePlayPauseWithHaptic,
                            modifier = Modifier.size(68.dp),
                            minHeight = 68.dp,
                            horizontalPadding = 0.dp,
                            testTag = "player_play_pause_button",
                            contentDescription = stringResource(R.string.action_play_pause),
                        ) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.action_play_pause),
                                tint = if (glass.isOledDark) OledBlack else Color.White,
                                modifier = Modifier.size(33.dp),
                            )
                        }

                        CompactIconButton(
                            onClick = {
                                transitionDirection = 1
                                onSkipNext()
                            },
                            contentDescription = stringResource(R.string.action_next_track),
                            testTag = "player_next_button",
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = stringResource(R.string.action_next_track),
                                tint = glass.textPrimary,
                                modifier = Modifier.size(34.dp),
                            )
                        }

                        val repeatActive = playbackState.repeatMode != RepeatModeOption.OFF
                        CompactIconButton(
                            onClick = onCycleRepeat,
                            contentDescription = stringResource(R.string.action_repeat),
                            testTag = "player_repeat_button",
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
                                    modifier = Modifier.size(23.dp),
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .size(3.5.dp)
                                        .clip(CircleShape)
                                        .background(if (repeatActive) glass.textPrimary else Color.Transparent),
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // 7. Utility Row (strictly 3 elements: Output Device left, Share + Queue right — NO Lyrics icon)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        if (audioOutput.showLabel) {
                            Row(
                                modifier = Modifier
                                    .testTag("player_devices_button")
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable(onClick = onOpenDevices)
                                    .padding(horizontal = 4.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = audioOutput.kind.toIcon(),
                                    contentDescription = stringResource(R.string.action_devices),
                                    tint = glass.textPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = audioOutput.label,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = glass.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 190.dp),
                                )
                            }
                        } else {
                            // Default Phone Speaker: icon only, no text label
                            CompactIconButton(
                                onClick = onOpenDevices,
                                contentDescription = stringResource(R.string.action_devices),
                                testTag = "player_devices_button",
                            ) {
                                Icon(
                                    imageVector = audioOutput.kind.toIcon(),
                                    contentDescription = stringResource(R.string.action_devices),
                                    tint = glass.textSecondary,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CompactIconButton(
                                onClick = {
                                    if (onShareTrack != null) {
                                        onShareTrack(track)
                                    } else {
                                        shareTrackIntent(context, track)
                                    }
                                },
                                contentDescription = stringResource(R.string.action_share),
                                testTag = "player_share_button",
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Share,
                                    contentDescription = stringResource(R.string.action_share),
                                    tint = glass.textPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            CompactIconButton(
                                onClick = onOpenQueue,
                                contentDescription = stringResource(R.string.action_queue),
                                testTag = "player_queue_button",
                            ) {
                                Icon(
                                    imageVector = MonaQueueIcon,
                                    contentDescription = stringResource(R.string.action_queue),
                                    tint = glass.textPrimary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // 8. Monochrome Glass Lyrics Card peeking at the bottom of the first viewport
                    PlayerLyricsPreviewCard(
                        lrcLines = lrcLines,
                        plainLyrics = plainLyrics,
                        activeLineIndex = activeLineIndex,
                        lyricsStatus = lyricsStatus,
                        onOpenFullscreenLyrics = onOpenFullscreenLyrics,
                        onSeekToMs = onSeekToMs,
                        onRetryLyrics = onRetryLyrics,
                        onImportLrc = onImportLrc,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // 9. Monochrome Glass "About this track" Card on scroll
                    PlayerAboutTrackCard(
                        track = track,
                        monochromeCovers = monochromeCovers,
                        artistPhotoPaths = artistPhotoPaths,
                        onRequestArtistPhoto = onRequestArtistPhoto,
                        onGoToAlbum = { onGoToAlbum(track) },
                        onGoToArtist = { onGoToArtist(track) },
                        onOpenArtistByName = onOpenArtistByName,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        }
    }
}
