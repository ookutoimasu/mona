package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.db.TrackEntity
import com.example.ui.PlaylistUiModel
import com.example.ui.components.rememberReorderableListState
import com.example.ui.components.reorderableItemVisuals
import com.example.ui.components.reorderableListPointerInput
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.designsystem.LocalHazeState
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.designsystem.StudioCanvasBackground
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.MonaMotion
import com.example.ui.theme.OledBlack
import com.example.ui.theme.StudioSoftWhite
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/**
 * Dedicated Spotify-aligned "Edit playlist" fullscreen editor:
 * Top bar: <- | Edit playlist | Save
 * Rows: left remove (-) | 48.dp cover + Title/Artist | right drag handle (=)
 * Bottom bar: wide glass "Select" button for batch selection and removal.
 */
@Composable
fun EditPlaylistScreen(
    playlist: PlaylistUiModel,
    monochromeCovers: Boolean,
    onSave: (orderedTrackIds: List<String>) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)

    val glass = LocalMonoGlass.current
    val editorHazeState = rememberHazeState()
    val originalIds = remember(playlist.id, playlist.tracks) { playlist.tracks.map { it.id } }

    var draftTracks by remember(playlist.id, playlist.tracks) { mutableStateOf(playlist.tracks) }
    var isSelectMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val listState = rememberLazyListState()
    val canDragTrackKey: (Any) -> Boolean = remember { { it is String } }
    val reorderState = rememberReorderableListState(
        listState = listState,
        canDragKey = canDragTrackKey,
        keyToDataIndex = { key ->
            draftTracks.indexOfFirst { it.id == key }.takeIf { it >= 0 }
        },
        onMove = { from, to ->
            if (from in draftTracks.indices && to in draftTracks.indices && from != to) {
                val mutable = draftTracks.toMutableList()
                val moved = mutable.removeAt(from)
                mutable.add(to, moved)
                draftTracks = mutable
            }
        },
    )

    val hasChanges = remember(draftTracks, originalIds) {
        draftTracks.map { it.id } != originalIds
    }

    CompositionLocalProvider(LocalHazeState provides editorHazeState) {
        Box(
            modifier = modifier
                .testTag("edit_playlist_screen")
                .fillMaxSize()
                .clickable(enabled = false, onClick = {}),
        ) {
            StudioCanvasBackground(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(editorHazeState),
            ) {}

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .align(Alignment.TopCenter),
            ) {
                // Top App Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactIconButton(
                        onClick = onClose,
                        contentDescription = stringResource(R.string.action_back),
                        testTag = "edit_playlist_back",
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    Text(
                        text = stringResource(R.string.playlist_edit_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                        fontWeight = FontWeight.Bold,
                        color = glass.textPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )

                    Box(
                        modifier = Modifier
                            .testTag("edit_playlist_save")
                            .minimumInteractiveComponentSize()
                            .clip(CircleShape)
                            .clickable(
                                enabled = hasChanges,
                                role = Role.Button,
                                onClick = { onSave(draftTracks.map { it.id }) },
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.action_save),
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                            fontWeight = FontWeight.Bold,
                            color = if (hasChanges) glass.textPrimary else glass.textMuted.copy(alpha = 0.45f),
                        )
                    }
                }

                HorizontalDivider(color = glass.divider)

                if (draftTracks.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.detail_empty_tracks),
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
                            .weight(1f)
                            .reorderableListPointerInput(
                                state = reorderState,
                                enabled = !isSelectMode,
                                handleWidth = 64.dp,
                                canDragKey = canDragTrackKey,
                            ),
                        contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
                    ) {
                        items(
                            items = draftTracks,
                            key = { item -> item.id },
                        ) { track ->
                            val isDragged = reorderState.isItemDragged(track.id)
                            val isSelected = track.id in selectedIds
                            val placementModifier = if (!isDragged) {
                                Modifier.animateItem(
                                    placementSpec = MonaMotion.ReorderPlacementSpring,
                                )
                            } else {
                                Modifier
                            }

                            Row(
                                modifier = Modifier
                                    .testTag("edit_playlist_row_${track.id}")
                                    .then(placementModifier)
                                    .reorderableItemVisuals(
                                        state = reorderState,
                                        key = track.id,
                                        shape = RoundedCornerShape(12.dp),
                                    )
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        when {
                                            isSelected && glass.isOledDark -> Color.White.copy(alpha = 0.08f)
                                            isSelected -> Color.Black.copy(alpha = 0.05f)
                                            else -> Color.Transparent
                                        },
                                    )
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = if (reorderState.suppressRowInteraction) null else LocalIndication.current,
                                        enabled = isSelectMode && !reorderState.suppressRowInteraction,
                                    ) {
                                        selectedIds = if (isSelected) selectedIds - track.id else selectedIds + track.id
                                    }
                                    .padding(start = 6.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (isSelectMode) {
                                    CompactIconButton(
                                        onClick = {
                                            selectedIds = if (isSelected) selectedIds - track.id else selectedIds + track.id
                                        },
                                        contentDescription = track.title,
                                        testTag = "edit_playlist_select_${track.id}",
                                    ) {
                                        Icon(
                                            imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (isSelected) glass.textPrimary else glass.textMuted,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                } else {
                                    CompactIconButton(
                                        onClick = {
                                            draftTracks = draftTracks.filterNot { it.id == track.id }
                                        },
                                        contentDescription = stringResource(R.string.action_remove),
                                        testTag = "edit_playlist_remove_${track.id}",
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.RemoveCircleOutline,
                                            contentDescription = stringResource(R.string.action_remove),
                                            tint = glass.textSecondary,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }

                                MonoCleanCover(
                                    coverPath = track.coverPath,
                                    contentDescription = track.title,
                                    monochrome = monochromeCovers,
                                    modifier = Modifier.size(48.dp),
                                    cornerRadius = 6.dp,
                                    placeholderIconSize = 18.dp,
                                )

                                Spacer(modifier = Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.title,
                                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                                        fontWeight = FontWeight.SemiBold,
                                        color = glass.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = track.artist,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                        color = glass.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                if (!isSelectMode) {
                                    Box(
                                        modifier = Modifier
                                            .testTag("edit_playlist_drag_${track.id}")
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

                // Bottom sticky bar ("Select" button OR batch "Cancel" / "Remove (N)")
                HorizontalDivider(color = glass.divider)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    if (!isSelectMode) {
                        LiquidGlassSurface(
                            modifier = Modifier
                                .testTag("edit_playlist_select_mode")
                                .fillMaxWidth()
                                .height(48.dp)
                                .clickable(
                                    enabled = draftTracks.isNotEmpty(),
                                    role = Role.Button,
                                    onClick = {
                                        isSelectMode = true
                                        selectedIds = emptySet()
                                    },
                                ),
                            shape = CircleShape,
                            cornerRadius = 24.dp,
                            level = GlassLevel.Elevated,
                            useBackdropBlur = false,
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.playlist_select),
                                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (draftTracks.isNotEmpty()) glass.textPrimary else glass.textMuted,
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LiquidPillButton(
                                onClick = {
                                    isSelectMode = false
                                    selectedIds = emptySet()
                                },
                                modifier = Modifier.weight(1f),
                                useBackdropBlur = false,
                                testTag = "edit_playlist_select_cancel",
                            ) {
                                Text(
                                    text = stringResource(R.string.action_cancel),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = glass.textPrimary,
                                )
                            }

                            LiquidInkButton(
                                onClick = {
                                    draftTracks = draftTracks.filterNot { it.id in selectedIds }
                                    selectedIds = emptySet()
                                    isSelectMode = false
                                },
                                enabled = selectedIds.isNotEmpty(),
                                modifier = Modifier.weight(1.2f),
                                testTag = "edit_playlist_remove_selected",
                            ) {
                                Text(
                                    text = stringResource(R.string.action_remove_count, selectedIds.size),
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
}

private enum class AddSongsTab {
    SONGS,
    RECENTLY_PLAYED,
    LIKED,
}

/**
 * Dedicated Spotify-aligned "Add to this playlist" screen with top filter chips,
 * preview-playable covers, (+) / (check) buttons, and a floating Haze search capsule at the bottom.
 */
@Composable
fun AddSongsToPlaylistScreen(
    playlist: PlaylistUiModel,
    allTracks: List<TrackEntity>,
    recentTracks: List<TrackEntity>,
    favoriteTracks: List<TrackEntity>,
    currentPlayingTrackId: String?,
    isPlaying: Boolean,
    monochromeCovers: Boolean,
    onPreviewTrack: (TrackEntity) -> Unit,
    onToggleTrackInPlaylist: (playlistId: String, trackId: String, currentlyIn: Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)

    val glass = LocalMonoGlass.current
    val focusManager = LocalFocusManager.current
    val screenHazeState = rememberHazeState()
    var activeTab by remember { mutableStateOf(AddSongsTab.SONGS) }
    var query by remember { mutableStateOf("") }

    val includedIds = remember(playlist.tracks) { playlist.tracks.map { it.id }.toSet() }

    val sourceTracks = remember(activeTab, allTracks, recentTracks, favoriteTracks) {
        when (activeTab) {
            AddSongsTab.SONGS -> allTracks
            AddSongsTab.RECENTLY_PLAYED -> recentTracks
            AddSongsTab.LIKED -> favoriteTracks
        }
    }

    val filteredTracks = remember(sourceTracks, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) sourceTracks
        else sourceTracks.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q)
        }
    }

    val canvasColor = if (glass.isOledDark) OledBlack else StudioSoftWhite

    CompositionLocalProvider(LocalHazeState provides screenHazeState) {
        Box(
            modifier = modifier
                .testTag("add_songs_screen")
                .fillMaxSize()
                .clickable(enabled = false, onClick = {}),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(screenHazeState),
            ) {
                StudioCanvasBackground(modifier = Modifier.fillMaxSize()) {}

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 600.dp)
                        .align(Alignment.TopCenter),
                ) {
                    // Top App Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompactIconButton(
                            onClick = onClose,
                            contentDescription = stringResource(R.string.action_back),
                            testTag = "add_songs_back",
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                                tint = glass.textPrimary,
                                modifier = Modifier.size(24.dp),
                            )
                        }

                        Text(
                            text = stringResource(R.string.playlist_add_songs_title),
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                            fontWeight = FontWeight.Bold,
                            color = glass.textPrimary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )

                        Spacer(modifier = Modifier.size(48.dp))
                    }

                    // Filter chips: Songs | Recently played | Liked Songs
                    val tabs = listOf(
                        AddSongsTab.SONGS to stringResource(R.string.filter_songs),
                        AddSongsTab.RECENTLY_PLAYED to stringResource(R.string.home_recently_played),
                        AddSongsTab.LIKED to stringResource(R.string.library_liked_songs),
                    )
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(tabs, key = { it.first.name }) { (tab, label) ->
                            val selected = activeTab == tab
                            val bgColor = when {
                                selected && glass.isOledDark -> Color.White
                                selected -> Color(0xFF111111)
                                glass.isOledDark -> Color.White.copy(alpha = 0.11f)
                                else -> Color.Black.copy(alpha = 0.06f)
                            }
                            val textColor = when {
                                selected && glass.isOledDark -> OledBlack
                                selected -> Color.White
                                else -> glass.textPrimary
                            }
                            Box(
                                modifier = Modifier
                                    .testTag("add_songs_chip_${tab.name.lowercase()}")
                                    .minimumInteractiveComponentSize()
                                    .height(36.dp)
                                    .clip(CircleShape)
                                    .background(bgColor)
                                    .clickable(role = Role.Tab) { activeTab = tab }
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = textColor,
                                )
                            }
                        }
                    }

                    if (filteredTracks.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(bottom = 96.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (query.isBlank()) {
                                    stringResource(R.string.library_empty_section)
                                } else {
                                    stringResource(R.string.search_no_results, query.trim())
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = glass.textSecondary,
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 108.dp),
                        ) {
                            items(filteredTracks, key = { it.id }) { track ->
                                val isIncluded = track.id in includedIds
                                val isThisPlaying = currentPlayingTrackId == track.id && isPlaying

                                Row(
                                    modifier = Modifier
                                        .testTag("add_song_row_${track.id}")
                                        .fillMaxWidth()
                                        .clickable {
                                            onToggleTrackInPlaylist(playlist.id, track.id, isIncluded)
                                        }
                                        .padding(start = 16.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    // 48.dp cover with translucent center Play/Pause preview overlay
                                    Box(
                                        modifier = Modifier
                                            .testTag("add_song_preview_${track.id}")
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable(
                                                role = Role.Button,
                                                onClick = { onPreviewTrack(track) },
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        MonoCleanCover(
                                            coverPath = track.coverPath,
                                            contentDescription = track.title,
                                            monochrome = monochromeCovers,
                                            modifier = Modifier.fillMaxSize(),
                                            cornerRadius = 6.dp,
                                            placeholderIconSize = 18.dp,
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.54f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = if (isThisPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                                contentDescription = stringResource(R.string.action_play_pause),
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(12.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = track.title,
                                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                                            fontWeight = FontWeight.SemiBold,
                                            color = glass.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = track.artist,
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                            color = glass.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }

                                    CompactIconButton(
                                        onClick = {
                                            onToggleTrackInPlaylist(playlist.id, track.id, isIncluded)
                                        },
                                        contentDescription = stringResource(R.string.playlist_add_songs_title),
                                        testTag = "add_song_toggle_${track.id}",
                                    ) {
                                        Icon(
                                            imageVector = if (isIncluded) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline,
                                            contentDescription = null,
                                            tint = if (isIncluded) glass.textPrimary else glass.textSecondary,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Floating bottom Haze search capsule with IME + navigation bar awareness
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.35f to canvasColor.copy(alpha = 0.78f),
                            1f to canvasColor,
                        ),
                    )
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                LiquidGlassSurface(
                    modifier = Modifier
                        .testTag("add_songs_bottom_search")
                        .fillMaxWidth()
                        .widthIn(max = 560.dp)
                        .height(52.dp),
                    shape = CircleShape,
                    cornerRadius = 26.dp,
                    level = GlassLevel.Elevated,
                    useBackdropBlur = true,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 16.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = glass.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.playlist_add_songs_search),
                                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                                    color = glass.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 15.sp,
                                    color = glass.textPrimary,
                                ),
                                cursorBrush = SolidColor(glass.textPrimary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                                modifier = Modifier
                                    .testTag("add_songs_search_input")
                                    .fillMaxWidth(),
                            )
                        }
                        if (query.isNotEmpty()) {
                            CompactIconButton(
                                onClick = { query = "" },
                                contentDescription = stringResource(R.string.action_clear),
                                testTag = "add_songs_search_clear",
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.action_clear),
                                    tint = glass.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
