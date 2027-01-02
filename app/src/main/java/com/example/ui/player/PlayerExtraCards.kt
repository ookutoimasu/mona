package com.example.ui.player

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import java.util.Locale
import kotlin.math.abs
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.db.LyricsEntity
import com.example.data.db.TrackEntity
import com.example.data.lyrics.LyricsLookupStatus
import com.example.data.metadata.parseTrackArtists
import com.example.playback.PlaybackUiState
import com.example.ui.components.LrcLine
import com.example.ui.components.formatTimecode
import com.example.ui.components.formatTrackFormatSummary
import com.example.ui.components.parseLrcLines
import com.example.ui.components.shareTrackIntent
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.designsystem.MonoDropletScrubber
import com.example.ui.designsystem.StudioCanvasBackground
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.MonoTimecodeStyle
import com.example.ui.theme.OledBlack

/**
 * Returns the active synced lyric line index for [positionMs], or `-1` during instrumental
 * intros before the first lyric line's timestamp (never forced to `0`).
 */
fun findActiveLyricLineIndex(
    lrcLines: List<LrcLine>,
    positionMs: Long,
    lookaheadMs: Long = 150L,
): Int {
    if (lrcLines.isEmpty()) return -1
    return lrcLines.indexOfLast { it.timeMs <= positionMs + lookaheadMs }
}

/**
 * Monochrome Optical Liquid Glass Lyrics preview card peeking at the bottom of the Fullscreen Player.
 */
@Composable
fun PlayerLyricsPreviewCard(
    lrcLines: List<LrcLine>,
    plainLyrics: String?,
    activeLineIndex: Int,
    lyricsStatus: LyricsLookupStatus = LyricsLookupStatus.IDLE,
    onOpenFullscreenLyrics: () -> Unit,
    onSeekToMs: (Long) -> Unit = {},
    onRetryLyrics: () -> Unit = {},
    onImportLrc: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current
    val cardShape = RoundedCornerShape(24.dp)

    LiquidGlassSurface(
        modifier = modifier
            .testTag("player_lyrics_card")
            .fillMaxWidth()
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.action_expand_lyrics),
                onClick = onOpenFullscreenLyrics,
            ),
        shape = cardShape,
        cornerRadius = 24.dp,
        level = GlassLevel.Base,
        useBackdropBlur = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 22.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.lyrics_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                    fontWeight = FontWeight.Bold,
                    color = glass.textPrimary,
                )

                Box(
                    modifier = Modifier
                        .testTag("player_lyrics_expand_button")
                        .minimumInteractiveComponentSize()
                        .size(48.dp)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.action_expand_lyrics),
                            onClick = onOpenFullscreenLyrics,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(
                                if (glass.isOledDark) Color.White.copy(alpha = 0.12f)
                                else Color.Black.copy(alpha = 0.07f),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = stringResource(R.string.action_expand_lyrics),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            when {
                lrcLines.isNotEmpty() -> {
                    val cardListState = rememberLazyListState()
                    LaunchedEffect(activeLineIndex, lrcLines) {
                        if (activeLineIndex >= 0 && lrcLines.isNotEmpty()) {
                            val layoutInfo = cardListState.layoutInfo
                            val targetItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeLineIndex }
                            val viewportHeight = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
                            if (targetItem != null && viewportHeight > 0) {
                                val desiredTop = (viewportHeight * 0.24f).toInt()
                                val deltaPx = (targetItem.offset - desiredTop).toFloat()
                                if (abs(deltaPx) > 2f) {
                                    cardListState.animateScrollBy(
                                        value = deltaPx,
                                        animationSpec = tween(
                                            durationMillis = 550,
                                            easing = FastOutSlowInEasing,
                                        ),
                                    )
                                }
                            } else if (viewportHeight > 0) {
                                val desiredTop = (viewportHeight * 0.24f).toInt()
                                cardListState.scrollToItem(
                                    index = activeLineIndex,
                                    scrollOffset = -desiredTop,
                                )
                            }
                        }
                    }

                    LazyColumn(
                        state = cardListState,
                        userScrollEnabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(216.dp)
                            .padding(end = 8.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(
                            items = lrcLines,
                            key = { idx, line -> "${idx}_${line.timeMs}" },
                        ) { idx, line ->
                            val isActive = activeLineIndex >= 0 && idx == activeLineIndex
                            val lineAlpha by animateFloatAsState(
                                targetValue = if (isActive) 1f else 0.42f,
                                animationSpec = tween(
                                    durationMillis = 320,
                                    easing = FastOutSlowInEasing,
                                ),
                                label = "card_lyric_alpha",
                            )
                            val lineScale by animateFloatAsState(
                                targetValue = if (isActive) 1.0f else 0.97f,
                                animationSpec = tween(
                                    durationMillis = 320,
                                    easing = FastOutSlowInEasing,
                                ),
                                label = "card_lyric_scale",
                            )
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontSize = 20.sp,
                                    lineHeight = 27.sp,
                                ),
                                fontWeight = FontWeight.Bold,
                                color = glass.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        alpha = lineAlpha
                                        scaleX = lineScale
                                        scaleY = lineScale
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                    }
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onSeekToMs(line.timeMs) }
                                    .padding(vertical = 1.dp),
                            )
                        }
                    }
                }
                !plainLyrics.isNullOrBlank() -> {
                    val previewLines = remember(plainLyrics) {
                        plainLyrics.lineSequence()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .take(5)
                            .toList()
                    }
                    Column(
                        modifier = Modifier.padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        previewLines.forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontSize = 20.sp,
                                    lineHeight = 27.sp,
                                ),
                                fontWeight = FontWeight.Bold,
                                color = glass.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                lyricsStatus == LyricsLookupStatus.LOADING -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 8.dp, top = 12.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = glass.textPrimary,
                            trackColor = glass.textPrimary.copy(alpha = 0.16f),
                        )
                        Text(
                            text = stringResource(R.string.lyrics_searching),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = glass.textSecondary,
                        )
                    }
                }
                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 8.dp, top = 8.dp, bottom = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.lyrics_card_empty),
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                            fontWeight = FontWeight.Bold,
                            color = glass.textPrimary.copy(alpha = 0.72f),
                        )
                        Text(
                            text = if (lyricsStatus == LyricsLookupStatus.OFFLINE) {
                                stringResource(R.string.lyrics_offline_hint)
                            } else {
                                stringResource(R.string.lyrics_empty_subtitle)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.textSecondary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        LyricsEmptyActionButtons(
                            onRetry = onRetryLyrics,
                            onImportLrc = onImportLrc,
                            testTagPrefix = "card_lyrics",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsEmptyActionButtons(
    onRetry: () -> Unit,
    onImportLrc: () -> Unit,
    testTagPrefix: String,
    centered: Boolean = false,
) {
    val glass = LocalMonoGlass.current
    val pillBg = if (glass.isOledDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
    val pillBorder = if (glass.isOledDark) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.12f)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (centered) {
            Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
        } else {
            Arrangement.spacedBy(10.dp)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .testTag("${testTagPrefix}_retry_button")
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(999.dp))
                .background(pillBg)
                .border(0.75.dp, pillBorder, RoundedCornerShape(999.dp))
                .clickable(role = Role.Button, onClick = onRetry)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = glass.textPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.action_retry),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = glass.textPrimary,
                )
            }
        }

        Box(
            modifier = Modifier
                .testTag("${testTagPrefix}_import_lrc_button")
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(999.dp))
                .background(pillBg)
                .border(0.75.dp, pillBorder, RoundedCornerShape(999.dp))
                .clickable(role = Role.Button, onClick = onImportLrc)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FileUpload,
                    contentDescription = null,
                    tint = glass.textPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.action_import_lrc),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = glass.textPrimary,
                )
            }
        }
    }
}

/**
 * Monochrome Optical Liquid Glass "About this track" card below Lyrics in the scrollable Fullscreen Player.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerAboutTrackCard(
    track: TrackEntity,
    monochromeCovers: Boolean = false,
    artistPhotoPaths: Map<String, String?> = emptyMap(),
    onRequestArtistPhoto: (String) -> Unit = {},
    onGoToAlbum: () -> Unit,
    onGoToArtist: () -> Unit,
    onOpenArtistByName: (String) -> Unit = { onGoToArtist() },
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current
    val cardShape = RoundedCornerShape(24.dp)

    val parsedArtists = remember(track.artist) { parseTrackArtists(track.artist) }
    val displayArtists = remember(parsedArtists, track.artist) {
        if (parsedArtists.isNotEmpty()) parsedArtists
        else listOf(track.artist.ifBlank { "Unknown Artist" })
    }
    LaunchedEffect(displayArtists) {
        displayArtists.forEach { artistName ->
            if (!artistName.equals("Unknown Artist", ignoreCase = true)) {
                onRequestArtistPhoto(artistName)
            }
        }
    }

    val folderLabel = remember(track.folderName) {
        track.folderName.trim().ifBlank { "Music" }
    }

    LiquidGlassSurface(
        modifier = modifier
            .testTag("player_about_track_card")
            .fillMaxWidth(),
        shape = cardShape,
        cornerRadius = 24.dp,
        level = GlassLevel.Base,
        useBackdropBlur = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Text(
                text = stringResource(R.string.player_about_track),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                fontWeight = FontWeight.Bold,
                color = glass.textPrimary,
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Album row with 22.dp circular cover + name + '>'
            Row(
                modifier = Modifier
                    .testTag("about_track_album_row")
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onGoToAlbum)
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.player_about_album),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                    color = glass.textMuted,
                    modifier = Modifier.width(86.dp),
                )
                MonoCleanCover(
                    coverPath = track.coverPath,
                    contentDescription = track.album.ifBlank { track.title },
                    monochrome = monochromeCovers,
                    modifier = Modifier.size(22.dp),
                    cornerRadius = 11.dp,
                    borderWidth = 0.5.dp,
                    placeholderIconSize = 12.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = track.album.ifBlank { "Unknown Album" },
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = glass.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = glass.textMuted,
                    modifier = Modifier.size(18.dp),
                )
            }

            HorizontalDivider(color = glass.divider)

            // Artists block: clean FlowRow of [22.dp circular avatar] Name, with press-fade (no pills/chevrons)
            Column(
                modifier = Modifier
                    .testTag("about_track_artists_section")
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(
                        if (displayArtists.size > 1) R.string.player_about_artists else R.string.player_about_artist,
                    ),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                    color = glass.textMuted,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    displayArtists.forEachIndexed { idx, artistName ->
                        val artistPhoto = artistPhotoPaths[artistName.lowercase(Locale.ROOT)]
                        val interaction = remember(artistName) { MutableInteractionSource() }
                        val pressed by interaction.collectIsPressedAsState()
                        val itemAlpha by animateFloatAsState(
                            targetValue = if (pressed) 0.6f else 1f,
                            animationSpec = tween(durationMillis = 120),
                            label = "aboutArtistPressAlpha",
                        )
                        val labelWithComma = if (idx < displayArtists.lastIndex) "$artistName," else artistName

                        Row(
                            modifier = Modifier
                                .testTag("about_track_artist_item_$idx")
                                .alpha(itemAlpha)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    role = Role.Button,
                                    onClickLabel = artistName,
                                    onClick = { onOpenArtistByName(artistName) },
                                )
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AboutTrackMiniArtistAvatar(
                                artistName = artistName,
                                photoPath = artistPhoto,
                                monochrome = monochromeCovers,
                            )
                            Text(
                                text = labelWithComma,
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = glass.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = glass.divider)
            AboutTrackRow(
                label = stringResource(R.string.player_about_folder),
                value = folderLabel,
                clickable = false,
                onClick = {},
                testTag = "about_track_folder_row",
            )

            HorizontalDivider(color = glass.divider)
            AboutTrackRow(
                label = stringResource(R.string.player_about_audio),
                value = formatTrackFormatSummary(track),
                clickable = false,
                onClick = {},
                testTag = "about_track_audio_row",
            )
        }
    }
}

@Composable
private fun AboutTrackMiniArtistAvatar(
    artistName: String,
    photoPath: String?,
    monochrome: Boolean,
) {
    val glass = LocalMonoGlass.current
    if (!photoPath.isNullOrBlank()) {
        MonoCleanCover(
            coverPath = photoPath,
            contentDescription = artistName,
            monochrome = monochrome,
            modifier = Modifier.size(22.dp),
            cornerRadius = 11.dp,
            borderWidth = 0.5.dp,
            placeholderIconSize = 12.dp,
        )
    } else {
        val monogram = artistName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(
                    if (glass.isOledDark) Color.White.copy(alpha = 0.14f)
                    else Color.Black.copy(alpha = 0.08f),
                )
                .border(
                    width = 0.5.dp,
                    color = glass.glassBorderBase,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = monogram,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                fontWeight = FontWeight.Bold,
                color = glass.textPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AboutTrackRow(
    label: String,
    value: String,
    clickable: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    val glass = LocalMonoGlass.current
    Row(
        modifier = Modifier
            .testTag(testTag)
            .fillMaxWidth()
            .then(
                if (clickable) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = glass.textMuted,
            modifier = Modifier.width(86.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp),
            fontWeight = FontWeight.SemiBold,
            color = glass.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (clickable) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = glass.textMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * Monochrome White / Black Fullscreen Lyrics overlay (matches Spotify reference structure without flag/Musixmatch).
 */
@Composable
fun FullscreenLyricsOverlay(
    playbackState: PlaybackUiState,
    lyricsEntity: LyricsEntity?,
    lyricsStatus: LyricsLookupStatus = LyricsLookupStatus.IDLE,
    onTogglePlayPause: () -> Unit,
    onSeekToFraction: (Float) -> Unit,
    onSeekToMs: (Long) -> Unit,
    onRetryLyrics: () -> Unit = {},
    onImportLrc: () -> Unit = {},
    onShareTrack: ((TrackEntity) -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)

    val track = playbackState.currentTrack ?: return
    val glass = LocalMonoGlass.current
    val context = LocalContext.current
    val view = LocalView.current
    var previewFraction by remember(track.id) { mutableStateOf<Float?>(null) }

    val rawSynced = lyricsEntity?.syncedLrc ?: track.embeddedLyrics
    val lrcLines = remember(rawSynced) { parseLrcLines(rawSynced) }
    val plainText = lyricsEntity?.plainLyrics ?: track.embeddedLyrics?.takeIf { lrcLines.isEmpty() }

    val activeLineIndex = remember(lrcLines, playbackState.positionMs) {
        findActiveLyricLineIndex(lrcLines, playbackState.positionMs)
    }

    val listState = rememberLazyListState()
    var manualScrollPauseUntilMs by remember(track.id) { mutableLongStateOf(0L) }
    var isUserDragging by remember(track.id) { mutableStateOf(false) }

    // Detect only genuine user touch drags (never programmatic animateScrollBy) to pause auto-scroll
    LaunchedEffect(listState.interactionSource, track.id) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    isUserDragging = true
                    manualScrollPauseUntilMs = System.currentTimeMillis() + 4_000L
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    isUserDragging = false
                    manualScrollPauseUntilMs = System.currentTimeMillis() + 4_000L
                }
            }
        }
    }

    LaunchedEffect(activeLineIndex, lrcLines) {
        if (activeLineIndex >= 0 && lrcLines.isNotEmpty()) {
            val now = System.currentTimeMillis()
            if (!isUserDragging && now >= manualScrollPauseUntilMs) {
                val layoutInfo = listState.layoutInfo
                val targetItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeLineIndex }
                val viewportHeight = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
                if (targetItem != null && viewportHeight > 0) {
                    // Center active line gently in the upper third (~28%) of the screen
                    val desiredTop = (viewportHeight * 0.28f).toInt()
                    val deltaPx = (targetItem.offset - desiredTop).toFloat()
                    if (abs(deltaPx) > 2f) {
                        listState.animateScrollBy(
                            value = deltaPx,
                            animationSpec = tween(
                                durationMillis = 550,
                                easing = FastOutSlowInEasing,
                            ),
                        )
                    }
                } else if (viewportHeight > 0) {
                    val desiredTop = (viewportHeight * 0.28f).toInt()
                    listState.scrollToItem(
                        index = activeLineIndex,
                        scrollOffset = -desiredTop,
                    )
                }
            }
        }
    }

    val shownPositionMs = previewFraction?.let { (playbackState.durationMs * it).toLong() }
        ?: playbackState.positionMs

    Box(
        modifier = modifier
            .testTag("fullscreen_lyrics_overlay")
            .fillMaxSize()
            .clickable(enabled = false, onClick = {}),
        contentAlignment = Alignment.Center,
    ) {
        StudioCanvasBackground(modifier = Modifier.fillMaxSize()) {}

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 580.dp)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Top bar: circular collapse left + centered Title / Artist (no flag icon)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .testTag("fullscreen_lyrics_close")
                        .minimumInteractiveComponentSize()
                        .size(48.dp)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.action_close),
                            onClick = onClose,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (glass.isOledDark) Color.White.copy(alpha = 0.12f)
                                else Color.Black.copy(alpha = 0.07f),
                            )
                            .border(
                                0.5.dp,
                                if (glass.isOledDark) Color.White.copy(alpha = 0.22f)
                                else Color.Black.copy(alpha = 0.08f),
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.action_close),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                        fontWeight = FontWeight.Bold,
                        color = glass.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                        color = glass.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }

                // Balanced spacer so Title/Artist stay centered
                Spacer(modifier = Modifier.size(48.dp))
            }

            // Large bold scrollable lyrics area
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when {
                    lrcLines.isNotEmpty() -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 140.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            itemsIndexed(
                                items = lrcLines,
                                key = { index, line -> "${index}_${line.timeMs}" },
                            ) { index, line ->
                                val isActive = activeLineIndex >= 0 && index == activeLineIndex
                                val lineAlpha by animateFloatAsState(
                                    targetValue = if (isActive) 1f else 0.42f,
                                    animationSpec = tween(
                                        durationMillis = 320,
                                        easing = FastOutSlowInEasing,
                                    ),
                                    label = "full_lyric_alpha",
                                )
                                val lineScale by animateFloatAsState(
                                    targetValue = if (isActive) 1.0f else 0.97f,
                                    animationSpec = tween(
                                        durationMillis = 320,
                                        easing = FastOutSlowInEasing,
                                    ),
                                    label = "full_lyric_scale",
                                )
                                Text(
                                    text = line.text,
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        fontSize = 24.sp,
                                        lineHeight = 32.sp,
                                    ),
                                    fontWeight = FontWeight.Bold,
                                    color = glass.textPrimary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            alpha = lineAlpha
                                            scaleX = lineScale
                                            scaleY = lineScale
                                            transformOrigin = TransformOrigin(0f, 0.5f)
                                        }
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            manualScrollPauseUntilMs = 0L
                                            onSeekToMs(line.timeMs)
                                        }
                                        .padding(vertical = 2.dp),
                                )
                            }
                        }
                    }
                    !plainText.isNullOrBlank() -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 22.dp),
                        ) {
                            item {
                                Text(
                                    text = plainText,
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        fontSize = 22.sp,
                                        lineHeight = 32.sp,
                                    ),
                                    fontWeight = FontWeight.Bold,
                                    color = glass.textPrimary,
                                )
                            }
                        }
                    }
                    lyricsStatus == LyricsLookupStatus.LOADING -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                                color = glass.textPrimary,
                                trackColor = glass.textPrimary.copy(alpha = 0.16f),
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = stringResource(R.string.lyrics_searching),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = glass.textSecondary,
                            )
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lyrics,
                                contentDescription = null,
                                tint = glass.textMuted,
                                modifier = Modifier.size(40.dp),
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = stringResource(R.string.lyrics_card_empty),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = glass.textPrimary,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (lyricsStatus == LyricsLookupStatus.OFFLINE) {
                                    stringResource(R.string.lyrics_offline_hint)
                                } else {
                                    stringResource(R.string.lyrics_empty_subtitle)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = glass.textSecondary,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(18.dp))
                            LyricsEmptyActionButtons(
                                onRetry = onRetryLyrics,
                                onImportLrc = onImportLrc,
                                testTagPrefix = "fullscreen_lyrics",
                                centered = true,
                            )
                        }
                    }
                }
            }

            // Bottom playback controls: Scrubber + timecodes + centered Play/Pause + Share right
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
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
                    testTag = "fullscreen_lyrics_scrubber",
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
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

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Spacer(modifier = Modifier.size(48.dp))

                    LiquidInkButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onTogglePlayPause()
                        },
                        modifier = Modifier.size(64.dp),
                        minHeight = 64.dp,
                        horizontalPadding = 0.dp,
                        testTag = "fullscreen_lyrics_play_pause",
                        contentDescription = stringResource(R.string.action_play_pause),
                    ) {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.action_play_pause),
                            tint = if (glass.isOledDark) OledBlack else Color.White,
                            modifier = Modifier.size(32.dp),
                        )
                    }

                    CompactIconButton(
                        onClick = {
                            if (onShareTrack != null) {
                                onShareTrack(track)
                            } else {
                                shareTrackIntent(context, track)
                            }
                        },
                        contentDescription = stringResource(R.string.action_share),
                        testTag = "fullscreen_lyrics_share",
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = stringResource(R.string.action_share),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}
