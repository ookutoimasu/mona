package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.db.TrackEntity
import com.example.playback.AudioOutputInfo
import com.example.playback.PlaybackUiState
import com.example.ui.MainNavTab
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.GlassPressSpring
import com.example.ui.designsystem.GlassSlideSpringDp
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.LocalThemeTransitionController
import com.example.ui.theme.ObsidianBottom
import com.example.ui.theme.ObsidianTop
import com.example.ui.theme.OledBlack
import com.example.ui.theme.StudioSoftWhite

/**
 * Reusable circular Mona mini-vinyl logo mark for floating headers (Home & Your Library).
 */
@Composable
fun MonaLogoMark(
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // Disc outer diameter in 108x108 viewport is 65.8 (r=32.5 + 0.4 stroke) -> 108/65.8 ≈ 1.64
                    scaleX = 1.64f
                    scaleY = 1.64f
                },
        )
    }
}

/**
 * Compact floating crystal-glass top header island for Home (Mona vinyl logo -> Settings, Theme, Offline).
 */
@Composable
fun FloatingHomeHeader(
    offlineOnly: Boolean,
    isOledDark: Boolean,
    onOpenSettings: () -> Unit,
    onToggleOfflineOnly: () -> Unit,
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            cornerRadius = 26.dp,
            level = GlassLevel.Base,
            useBackdropBlur = true,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Mona squircle vinyl logo -> opens Settings
                Box(
                    modifier = Modifier
                        .testTag("header_settings_avatar")
                        .minimumInteractiveComponentSize()
                        .size(48.dp)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.settings_title),
                            onClick = onOpenSettings,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    MonaLogoMark(size = 34.dp)
                }

                Spacer(modifier = Modifier.width(6.dp))

                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = glass.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                CompactIconButton(
                    onClick = onToggleOfflineOnly,
                    contentDescription = stringResource(R.string.action_offline_toggle),
                    testTag = "header_offline_toggle",
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.CloudOff,
                            contentDescription = stringResource(R.string.action_offline_toggle),
                            tint = if (offlineOnly) glass.textPrimary else glass.textMuted,
                            modifier = Modifier.size(20.dp),
                        )
                        if (offlineOnly) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Box(
                                modifier = Modifier
                                    .size(3.5.dp)
                                    .clip(CircleShape)
                                    .background(glass.textPrimary),
                            )
                        }
                    }
                }

                val themeTransition = LocalThemeTransitionController.current
                var themeButtonCenter by remember { mutableStateOf<Offset?>(null) }

                CompactIconButton(
                    onClick = {
                        if (themeTransition != null) {
                            themeTransition.requestThemeChange(
                                targetOledDark = !isOledDark,
                                originInRoot = themeButtonCenter,
                            )
                        } else {
                            onToggleTheme()
                        }
                    },
                    contentDescription = stringResource(R.string.action_theme_toggle),
                    testTag = "header_theme_toggle",
                    modifier = Modifier.onGloballyPositioned { coords ->
                        themeButtonCenter = coords.boundsInRoot().center
                    },
                ) {
                    Icon(
                        imageVector = if (isOledDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        contentDescription = stringResource(R.string.action_theme_toggle),
                        tint = glass.textPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/**
 * Lighter hovering Haze-blurred Mini-Player stacked above the compact 58.dp Bottom Navigation capsule.
 */
@Composable
fun FloatingBottomDock(
    selectedTab: MainNavTab,
    playbackState: PlaybackUiState,
    isCurrentTrackSaved: Boolean = playbackState.currentTrack?.isFavorite == true,
    monochromeCovers: Boolean,
    onSelectTab: (MainNavTab) -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenDevices: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current
    val canvasColor = if (glass.isOledDark) OledBlack else StudioSoftWhite

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.22f to canvasColor.copy(alpha = 0.72f),
                    0.52f to canvasColor.copy(alpha = 0.94f),
                    1.0f to canvasColor,
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 20.dp, start = 14.dp, end = 14.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(
                visible = playbackState.currentTrack != null,
                enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(tween(200)),
                exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(tween(160)),
            ) {
                playbackState.currentTrack?.let { track ->
                    HoveringMiniPlayer(
                        track = track,
                        isSaved = isCurrentTrackSaved,
                        audioOutput = playbackState.audioOutput,
                        isPlaying = playbackState.isPlaying,
                        progress = playbackState.progressFraction,
                        monochromeCovers = monochromeCovers,
                        onOpenPlayer = onOpenPlayer,
                        onOpenDevices = onOpenDevices,
                        onTogglePlayPause = onTogglePlayPause,
                        onSkipNext = onSkipNext,
                        onSkipPrevious = onSkipPrevious,
                        onToggleFavorite = { onToggleFavorite(track) },
                    )
                }
            }

            FloatingGlassNavBar(
                selectedTab = selectedTab,
                onSelectTab = onSelectTab,
            )
        }
    }
}

@Composable
private fun HoveringMiniPlayer(
    track: TrackEntity,
    isSaved: Boolean,
    audioOutput: AudioOutputInfo,
    isPlaying: Boolean,
    progress: Float,
    monochromeCovers: Boolean,
    onOpenPlayer: () -> Unit,
    onOpenDevices: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val density = LocalDensity.current
    val view = LocalView.current
    val swipeThresholdPx = with(density) { 28.dp.toPx() }
    val swipeFlingVelocityPx = with(density) { 360.dp.toPx() }
    val currentOnSkipNext by rememberUpdatedState(onSkipNext)
    val currentOnSkipPrevious by rememberUpdatedState(onSkipPrevious)

    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    val animatedOffset by animateFloatAsState(
        targetValue = dragOffsetX.coerceIn(-48f, 48f),
        animationSpec = GlassPressSpring,
        label = "miniPlayerSwipe",
    )

    LiquidGlassSurface(
        modifier = Modifier
            .testTag("mini_player_card")
            .fillMaxWidth()
            .graphicsLayer { translationX = animatedOffset }
            .pointerInput(Unit) {
                val velocityTracker = VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = { velocityTracker.resetTracking() },
                    onHorizontalDrag = { change, dragAmount ->
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        dragOffsetX += dragAmount * 0.45f
                    },
                    onDragEnd = {
                        val velocityX = velocityTracker.calculateVelocity().x
                        when {
                            dragOffsetX < -swipeThresholdPx ||
                                (velocityX < -swipeFlingVelocityPx && dragOffsetX < -10f) -> {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                currentOnSkipNext()
                            }
                            dragOffsetX > swipeThresholdPx ||
                                (velocityX > swipeFlingVelocityPx && dragOffsetX > 10f) -> {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                currentOnSkipPrevious()
                            }
                        }
                        dragOffsetX = 0f
                    },
                    onDragCancel = { dragOffsetX = 0f },
                )
            },
        shape = RoundedCornerShape(18.dp),
        cornerRadius = 18.dp,
        level = GlassLevel.Elevated,
        useBackdropBlur = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenPlayer),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MonoCleanCover(
                    coverPath = track.coverPath,
                    contentDescription = track.title,
                    monochrome = monochromeCovers,
                    modifier = Modifier.size(42.dp),
                    cornerRadius = 8.dp,
                    placeholderIconSize = 18.dp,
                )

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    if (audioOutput.showLabel) {
                        // External device / TV: Line 1 = "Title · Artist", Line 2 = "[badge] Device Name"
                        Text(
                            text = buildAnnotatedString {
                                withStyle(
                                    SpanStyle(
                                        fontWeight = FontWeight.SemiBold,
                                        color = glass.textPrimary,
                                    ),
                                ) {
                                    append(track.title)
                                }
                                if (track.artist.isNotBlank()) {
                                    withStyle(
                                        SpanStyle(
                                            fontWeight = FontWeight.Normal,
                                            color = glass.textSecondary,
                                        ),
                                    ) {
                                        append(" · ")
                                        append(track.artist)
                                    }
                                }
                            },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = audioOutput.kind.toInlineBadgeIcon(),
                                contentDescription = null,
                                tint = glass.textPrimary.copy(alpha = 0.86f),
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = audioOutput.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.5.sp,
                                    letterSpacing = 0.sp,
                                ),
                                fontWeight = FontWeight.Medium,
                                color = glass.textPrimary.copy(alpha = 0.86f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        // Default Phone Speaker: Line 1 = Title, Line 2 = Artist (NO device text label)
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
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
                }

                CompactIconButton(
                    onClick = onOpenDevices,
                    contentDescription = stringResource(R.string.action_devices),
                    testTag = "mini_player_devices_button",
                ) {
                    Icon(
                        imageVector = audioOutput.kind.toIcon(),
                        contentDescription = stringResource(R.string.action_devices),
                        tint = if (audioOutput.isExternalDevice) glass.textPrimary else glass.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                CompactIconButton(
                    onClick = onToggleFavorite,
                    contentDescription = stringResource(R.string.menu_add_to_playlist),
                    testTag = "mini_player_like_button",
                ) {
                    Icon(
                        imageVector = if (isSaved) {
                            Icons.Rounded.CheckCircle
                        } else {
                            Icons.Rounded.AddCircleOutline
                        },
                        contentDescription = stringResource(R.string.menu_add_to_playlist),
                        tint = if (isSaved) glass.textPrimary else glass.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                CompactIconButton(
                    onClick = onTogglePlayPause,
                    contentDescription = stringResource(R.string.action_play_pause),
                    testTag = "mini_player_play_pause_button",
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.action_play_pause),
                        tint = glass.textPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }

            // Hairline monochrome progress line along bottom edge
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .height(2.dp)
                    .clip(CircleShape)
                    .background(glass.scrubberTrack),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(glass.scrubberFill),
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
        }
    }
}

@Composable
private fun FloatingGlassNavBar(
    selectedTab: MainNavTab,
    onSelectTab: (MainNavTab) -> Unit,
) {
    val glass = LocalMonoGlass.current
    val items = listOf(
        Triple(MainNavTab.HOME, stringResource(R.string.nav_home), Icons.Rounded.Home to Icons.Outlined.Home),
        Triple(MainNavTab.SEARCH, stringResource(R.string.nav_search), Icons.Rounded.Search to Icons.Outlined.Search),
        Triple(MainNavTab.LIBRARY, stringResource(R.string.nav_library), Icons.Rounded.LibraryMusic to Icons.Outlined.LibraryMusic),
    )

    LiquidGlassSurface(
        modifier = Modifier
            .testTag("bottom_nav_bar")
            .fillMaxWidth()
            .height(58.dp),
        shape = CircleShape,
        cornerRadius = 29.dp,
        level = GlassLevel.Elevated,
        useBackdropBlur = true,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
        ) {
            val tabWidth = maxWidth / items.size
            val selectedIndex = items.indexOfFirst { it.first == selectedTab }.coerceAtLeast(0)
            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * selectedIndex,
                animationSpec = GlassSlideSpringDp,
                label = "bottomNavCapsule",
            )

            val capsuleBrush = if (glass.isOledDark) {
                Brush.verticalGradient(listOf(Color.White, Color(0xFFE7E9EF)))
            } else {
                Brush.verticalGradient(listOf(ObsidianTop, ObsidianBottom))
            }

            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(capsuleBrush, CircleShape)
                    .border(
                        width = 1.dp,
                        color = if (glass.isOledDark) Color.White else Color.White.copy(alpha = 0.26f),
                        shape = CircleShape,
                    ),
            )

            Row(modifier = Modifier.fillMaxSize()) {
                items.forEach { (tab, label, icons) ->
                    val isSelected = tab == selectedTab
                    val contentColor by animateColorAsState(
                        targetValue = when {
                            isSelected && glass.isOledDark -> OledBlack
                            isSelected && !glass.isOledDark -> Color.White
                            else -> glass.textSecondary
                        },
                        animationSpec = tween(180),
                        label = "navItemColor",
                    )

                    Row(
                        modifier = Modifier
                            .testTag("nav_tab_${tab.name.lowercase()}")
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .clickable(
                                role = Role.Tab,
                                onClick = { onSelectTab(tab) },
                            ),
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isSelected) icons.first else icons.second,
                            contentDescription = label,
                            tint = contentColor,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
