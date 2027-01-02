package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Reorder
import com.example.ui.components.MonaShuffleIcon
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.R
import com.example.data.db.TrackEntity
import com.example.data.drive.TrackDownloadProgress
import com.example.data.metadata.parseTrackArtists
import com.example.playback.PlaybackContextType
import com.example.playback.PlaybackUiState
import com.example.ui.AlbumGroup
import com.example.ui.ArtistGroup
import com.example.ui.ContextSheetTarget
import com.example.ui.DetailTarget
import com.example.ui.FolderGroup
import com.example.ui.PlaylistUiModel
import com.example.ui.components.CollectionDownloadIconButton
import com.example.ui.components.TrackRowItem
import com.example.ui.components.formatSongCount
import com.example.ui.components.formatTotalDurationLabel
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassMenuEntry
import com.example.ui.designsystem.LiquidGlassPopoverMenu
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.designsystem.PlaylistCollageCover
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack

/**
 * Unified Spotify-style Detail Screen (B4) for Album, Playlist, Folder, Artist, and Liked Songs.
 * Supports full Playlist management (rename, delete, remove track, drag-to-reorder tracks).
 */
@Composable
fun DetailScreen(
    target: DetailTarget,
    allTracks: List<TrackEntity>,
    favoriteTracks: List<TrackEntity>,
    savedTrackIds: Set<String> = emptySet(),
    playlists: List<PlaylistUiModel>,
    albums: List<AlbumGroup>,
    artists: List<ArtistGroup>,
    folders: List<FolderGroup>,
    playbackState: PlaybackUiState,
    monochromeCovers: Boolean,
    offlineMode: Boolean,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onPlayTracks: (List<TrackEntity>, Int, Boolean, PlaybackContextType, String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onSetAllFavorite: (List<TrackEntity>, Boolean) -> Unit,
    onPlayNext: (TrackEntity) -> Unit,
    onAddToQueue: (TrackEntity) -> Unit,
    onAddToPlaylist: (TrackEntity) -> Unit,
    onGoToAlbum: (TrackEntity) -> Unit,
    onGoToArtist: (TrackEntity) -> Unit,
    onOpenArtistForAlbum: (String) -> Unit = {},
    onShowInfo: (TrackEntity) -> Unit,
    onDeleteTrack: (TrackEntity) -> Unit,
    onEditPlaylistDetails: (PlaylistUiModel) -> Unit,
    onAddSongsToPlaylist: (PlaylistUiModel) -> Unit,
    onOpenEntityContextSheet: (ContextSheetTarget) -> Unit,
    onRemoveFromPlaylist: (playlistId: String, trackId: String) -> Unit,
    onDownloadTracks: (List<TrackEntity>) -> Unit,
    onCancelDownloads: (List<TrackEntity>) -> Unit,
    onRemoveDownloads: (List<TrackEntity>) -> Unit,
    onDownloadTrack: (TrackEntity) -> Unit,
    onRemoveTrackDownload: (TrackEntity) -> Unit,
    onRequestArtistPhoto: (String) -> Unit = {},
) {
    BackHandler(onBack = onBack)

    val glass = LocalMonoGlass.current

    val resolvedPlaylist = remember(target, playlists) {
        (target as? DetailTarget.PlaylistDetail)?.let { t -> playlists.firstOrNull { it.id == t.playlistId } }
    }
    val resolvedAlbum = remember(target, albums) {
        (target as? DetailTarget.AlbumDetail)?.let { t ->
            com.example.ui.AlbumGrouper.findAlbum(albums, t.albumName, t.artistName)
        }
    }
    val resolvedArtist = remember(target, artists) {
        (target as? DetailTarget.ArtistDetail)?.let { t -> artists.firstOrNull { it.name.equals(t.artistName, ignoreCase = true) } }
    }
    val resolvedFolder = remember(target, folders) {
        (target as? DetailTarget.FolderDetail)?.let { t -> folders.firstOrNull { it.name == t.folderName } }
    }

    val title: String
    val subtitlePrimary: String?
    val metaLine: String
    val tracks: List<TrackEntity>
    val coverPaths: List<String?>
    val contextType: PlaybackContextType
    val isLikedSongs = target is DetailTarget.LikedSongsDetail
    val isArtist = target is DetailTarget.ArtistDetail

    when (target) {
        is DetailTarget.LikedSongsDetail -> {
            title = stringResource(R.string.library_liked_songs)
            subtitlePrimary = null
            tracks = favoriteTracks
            val totalDur = tracks.sumOf { it.durationMs }
            metaLine = "Playlist · ${formatSongCount(tracks.size)} · ${formatTotalDurationLabel(totalDur)}"
            coverPaths = emptyList()
            contextType = PlaybackContextType.PLAYLIST
        }
        is DetailTarget.PlaylistDetail -> {
            title = resolvedPlaylist?.name ?: "Playlist"
            subtitlePrimary = resolvedPlaylist?.description?.takeIf { it.isNotBlank() }
            tracks = resolvedPlaylist?.tracks ?: emptyList()
            val totalDur = tracks.sumOf { it.durationMs }
            metaLine = "Playlist · ${formatSongCount(tracks.size)} · ${formatTotalDurationLabel(totalDur)}"
            coverPaths = resolvedPlaylist?.coverPaths ?: emptyList()
            contextType = PlaybackContextType.PLAYLIST
        }
        is DetailTarget.AlbumDetail -> {
            title = resolvedAlbum?.name ?: target.albumName
            subtitlePrimary = resolvedAlbum?.artist ?: target.artistName
            tracks = resolvedAlbum?.tracks ?: allTracks.filter { track ->
                track.album.equals(target.albumName, ignoreCase = true) &&
                    (target.artistName.isNullOrBlank() ||
                        track.albumArtist.equals(target.artistName, ignoreCase = true) ||
                        track.artist.equals(target.artistName, ignoreCase = true))
            }
            val totalDur = tracks.sumOf { it.durationMs }
            val yearPart = resolvedAlbum?.year?.let { " · $it" } ?: ""
            metaLine = "Album$yearPart · ${formatSongCount(tracks.size)} · ${formatTotalDurationLabel(totalDur)}"
            coverPaths = listOfNotNull(resolvedAlbum?.coverPath ?: tracks.firstOrNull { !it.coverPath.isNullOrBlank() }?.coverPath)
            contextType = PlaybackContextType.ALBUM
        }
        is DetailTarget.ArtistDetail -> {
            title = resolvedArtist?.name ?: target.artistName
            subtitlePrimary = null
            tracks = resolvedArtist?.tracks ?: allTracks.filter { track ->
                parseTrackArtists(track.artist).any { it.equals(target.artistName, ignoreCase = true) }
            }
            val totalDur = tracks.sumOf { it.durationMs }
            val albumCount = resolvedArtist?.albumCount
                ?: tracks.map { it.album.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().size
            val albumLabel = if (albumCount == 1) "1 album" else "$albumCount albums"
            metaLine = if (albumCount > 0) {
                "Artist · $albumLabel · ${formatSongCount(tracks.size)} · ${formatTotalDurationLabel(totalDur)}"
            } else {
                "Artist · ${formatSongCount(tracks.size)} · ${formatTotalDurationLabel(totalDur)}"
            }
            coverPaths = listOfNotNull(resolvedArtist?.coverPath ?: tracks.firstOrNull { !it.coverPath.isNullOrBlank() }?.coverPath)
            contextType = PlaybackContextType.PLAY_QUEUE
        }
        is DetailTarget.FolderDetail -> {
            title = resolvedFolder?.name ?: target.folderName
            subtitlePrimary = null
            tracks = resolvedFolder?.tracks ?: allTracks.filter { it.folderName == target.folderName }
            val totalDur = tracks.sumOf { it.durationMs }
            metaLine = "Folder · ${formatSongCount(tracks.size)} · ${formatTotalDurationLabel(totalDur)}"
            coverPaths = listOfNotNull(resolvedFolder?.previewCoverPath)
            contextType = PlaybackContextType.PLAYLIST
        }
    }

    val lazyArtistName = remember(target, subtitlePrimary, title) {
        when (target) {
            is DetailTarget.ArtistDetail -> title
            is DetailTarget.AlbumDetail -> parseTrackArtists(subtitlePrimary.orEmpty()).firstOrNull()
                ?: subtitlePrimary
            else -> null
        }
    }
    androidx.compose.runtime.LaunchedEffect(lazyArtistName) {
        if (!lazyArtistName.isNullOrBlank()) {
            onRequestArtistPhoto(lazyArtistName)
        }
    }

    val allLiked = remember(tracks) { tracks.isNotEmpty() && tracks.all { it.isFavorite } }
    val isCurrentContextPlaying = playbackState.isPlaying &&
        playbackState.contextType == contextType &&
        playbackState.contextName == title

    val contextSheetTarget: ContextSheetTarget? = remember(target, resolvedPlaylist, resolvedAlbum, resolvedFolder) {
        when (target) {
            is DetailTarget.PlaylistDetail -> resolvedPlaylist?.let { ContextSheetTarget.Playlist(it.id) }
            is DetailTarget.LikedSongsDetail -> ContextSheetTarget.LikedSongs
            is DetailTarget.AlbumDetail -> ContextSheetTarget.Album(
                albumName = resolvedAlbum?.name ?: target.albumName,
                artistName = resolvedAlbum?.artist ?: target.artistName,
            )
            is DetailTarget.FolderDetail -> ContextSheetTarget.Folder(resolvedFolder?.name ?: target.folderName)
            else -> null
        }
    }

    var headerMenuExpanded by remember { mutableStateOf(false) }
    var actionMenuExpanded by remember { mutableStateOf(false) }

    val fallbackMenuEntries: List<GlassMenuEntry> = listOf(
        GlassMenuEntry.Action(
            label = if (allLiked) "Remove all from Liked" else "Save all to Liked Songs",
            icon = if (allLiked) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline,
            onClick = { onSetAllFavorite(tracks, !allLiked) },
        ),
    )

    val displayedTracks = tracks

    LazyColumn(
        modifier = Modifier
            .testTag("detail_screen")
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(
            top = 8.dp,
            bottom = bottomPadding,
            start = 16.dp,
            end = 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Top navigation bar: Back <- and Overflow
        item(key = "detail_top_bar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactIconButton(
                    onClick = onBack,
                    contentDescription = stringResource(R.string.action_back),
                    testTag = "detail_back_button",
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        tint = glass.textPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                }

                Box {
                    CompactIconButton(
                        onClick = {
                            if (contextSheetTarget != null) {
                                onOpenEntityContextSheet(contextSheetTarget)
                            } else {
                                headerMenuExpanded = true
                            }
                        },
                        contentDescription = stringResource(R.string.action_more_options),
                        testTag = "detail_header_more",
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.action_more_options),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    if (contextSheetTarget == null) {
                        LiquidGlassPopoverMenu(
                            expanded = headerMenuExpanded,
                            onDismissRequest = { headerMenuExpanded = false },
                            entries = fallbackMenuEntries,
                        )
                    }
                }
            }
        }

        // Centered 220.dp Hero Cover
        item(key = "detail_hero_cover") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    isLikedSongs -> {
                        Box(
                            modifier = Modifier
                                .size(220.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    Brush.linearGradient(
                                        colors = if (glass.isOledDark) {
                                            listOf(Color(0xFFFFFFFF), Color(0xFFB5B9C4))
                                        } else {
                                            listOf(Color(0xFF1F2127), Color(0xFF0A0B0E))
                                        },
                                    ),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Favorite,
                                contentDescription = title,
                                tint = if (glass.isOledDark) OledBlack else Color.White,
                                modifier = Modifier.size(72.dp),
                            )
                        }
                    }
                    target is DetailTarget.PlaylistDetail -> {
                        PlaylistCollageCover(
                            coverPaths = coverPaths,
                            contentDescription = title,
                            monochrome = monochromeCovers,
                            cornerRadius = 16.dp,
                            placeholderIconSize = 60.dp,
                            modifier = Modifier.size(220.dp),
                        )
                    }
                    else -> {
                        MonoCleanCover(
                            coverPath = coverPaths.firstOrNull(),
                            contentDescription = title,
                            monochrome = monochromeCovers,
                            cornerRadius = if (isArtist) 110.dp else 16.dp,
                            placeholderIconSize = 60.dp,
                            modifier = Modifier.size(220.dp),
                        )
                    }
                }
            }
        }

        // Left-aligned Title + Expandable Description/Artist + Meta Line
        item(key = "detail_metadata") {
            var descriptionExpanded by remember(target, subtitlePrimary) { mutableStateOf(false) }
            var descriptionOverflows by remember(target, subtitlePrimary) { mutableStateOf(false) }
            val isPlaylistTarget = target is DetailTarget.PlaylistDetail

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = glass.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitlePrimary.isNullOrBlank()) {
                    if (isPlaylistTarget) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = subtitlePrimary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = glass.textSecondary,
                                maxLines = if (descriptionExpanded) Int.MAX_VALUE else 2,
                                overflow = TextOverflow.Ellipsis,
                                onTextLayout = { result ->
                                    if (!descriptionExpanded) {
                                        descriptionOverflows = result.hasVisualOverflow
                                    }
                                },
                            )
                            if (descriptionOverflows || descriptionExpanded) {
                                Text(
                                    text = stringResource(
                                        if (descriptionExpanded) R.string.action_show_less else R.string.action_see_more,
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = glass.textPrimary,
                                    modifier = Modifier
                                        .testTag("detail_description_toggle")
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { descriptionExpanded = !descriptionExpanded }
                                        .padding(vertical = 2.dp),
                                )
                            }
                        }
                    } else if (target is DetailTarget.AlbumDetail) {
                        val primaryArtistName = remember(subtitlePrimary) {
                            parseTrackArtists(subtitlePrimary).firstOrNull() ?: subtitlePrimary
                        }
                        val artistAvatarPath = remember(artists, primaryArtistName) {
                            artists.firstOrNull { it.name.equals(primaryArtistName, ignoreCase = true) }?.coverPath
                        }
                        Row(
                            modifier = Modifier
                                .testTag("detail_album_artist_row")
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onOpenArtistForAlbum(subtitlePrimary) }
                                .padding(vertical = 4.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!artistAvatarPath.isNullOrBlank()) {
                                MonoCleanCover(
                                    coverPath = artistAvatarPath,
                                    contentDescription = primaryArtistName,
                                    monochrome = monochromeCovers,
                                    modifier = Modifier.size(22.dp),
                                    cornerRadius = 11.dp,
                                    placeholderIconSize = 12.dp,
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (glass.isOledDark) {
                                                Color.White.copy(alpha = 0.14f)
                                            } else {
                                                Color.Black.copy(alpha = 0.08f)
                                            },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Person,
                                        contentDescription = primaryArtistName,
                                        tint = glass.textPrimary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                            Text(
                                text = subtitlePrimary,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = glass.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = subtitlePrimary,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = glass.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.textSecondary,
                )
            }
        }

        // Spotify-style Action Bar: Left (Add/Edit/Download/More) | Right (Shuffle + 56.dp Play)
        item(key = "detail_action_bar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (resolvedPlaylist != null) {
                    CompactIconButton(
                        onClick = { onAddSongsToPlaylist(resolvedPlaylist) },
                        contentDescription = stringResource(R.string.playlist_add_songs_title),
                        testTag = "detail_playlist_add_btn",
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddCircleOutline,
                            contentDescription = stringResource(R.string.playlist_add_songs_title),
                            tint = glass.textSecondary,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    CompactIconButton(
                        onClick = { onEditPlaylistDetails(resolvedPlaylist) },
                        contentDescription = stringResource(R.string.playlist_details_title),
                        testTag = "detail_playlist_edit_btn",
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = stringResource(R.string.playlist_details_title),
                            tint = glass.textSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                } else if (!isLikedSongs && tracks.isNotEmpty()) {
                    CompactIconButton(
                        onClick = { onSetAllFavorite(tracks, !allLiked) },
                        contentDescription = stringResource(R.string.action_like),
                        testTag = "detail_like_all_btn",
                    ) {
                        Icon(
                            imageVector = if (allLiked) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline,
                            contentDescription = stringResource(R.string.action_like),
                            tint = if (allLiked) glass.textPrimary else glass.textSecondary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                CollectionDownloadIconButton(
                    tracks = tracks,
                    downloadProgressMap = downloadProgressMap,
                    onDownload = { onDownloadTracks(tracks) },
                    onCancel = { onCancelDownloads(tracks) },
                    onRemove = { onRemoveDownloads(tracks) },
                    testTag = "detail_download_btn",
                )

                Box {
                    CompactIconButton(
                        onClick = {
                            if (contextSheetTarget != null) {
                                onOpenEntityContextSheet(contextSheetTarget)
                            } else {
                                actionMenuExpanded = true
                            }
                        },
                        contentDescription = stringResource(R.string.action_more_options),
                        testTag = "detail_action_more",
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.action_more_options),
                            tint = glass.textSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    if (contextSheetTarget == null) {
                        LiquidGlassPopoverMenu(
                            expanded = actionMenuExpanded,
                            onDismissRequest = { actionMenuExpanded = false },
                            alignment = Alignment.TopStart,
                            entries = fallbackMenuEntries,
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                CompactIconButton(
                    onClick = {
                        if (tracks.isNotEmpty()) {
                            onPlayTracks(tracks, tracks.indices.random(), true, contextType, title)
                        }
                    },
                    enabled = tracks.isNotEmpty(),
                    contentDescription = stringResource(R.string.action_shuffle),
                    testTag = "detail_shuffle_btn",
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = MonaShuffleIcon,
                            contentDescription = stringResource(R.string.action_shuffle),
                            tint = if (playbackState.shuffleEnabled) glass.textPrimary else glass.textSecondary,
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

                Spacer(modifier = Modifier.width(6.dp))

                LiquidInkButton(
                    onClick = {
                        if (isCurrentContextPlaying) {
                            onTogglePlayPause()
                        } else if (tracks.isNotEmpty()) {
                            onPlayTracks(tracks, 0, false, contextType, title)
                        }
                    },
                    enabled = tracks.isNotEmpty(),
                    modifier = Modifier.size(56.dp),
                    minHeight = 56.dp,
                    horizontalPadding = 0.dp,
                    testTag = "detail_play_button",
                    contentDescription = stringResource(R.string.action_play_pause),
                ) {
                    Icon(
                        imageVector = if (isCurrentContextPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.action_play_pause),
                        tint = if (glass.isOledDark) OledBlack else Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
        }

        if (displayedTracks.isEmpty()) {
            item(key = "detail_empty_state") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.detail_empty_tracks),
                        style = MaterialTheme.typography.bodyMedium,
                        color = glass.textSecondary,
                    )
                    if (resolvedPlaylist != null) {
                        LiquidInkButton(
                            onClick = { onAddSongsToPlaylist(resolvedPlaylist) },
                            minHeight = 48.dp,
                            horizontalPadding = 24.dp,
                            testTag = "detail_add_songs_btn",
                        ) {
                            Text(
                                text = stringResource(R.string.playlist_add_songs_cta),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (glass.isOledDark) OledBlack else Color.White,
                            )
                        }
                    }
                }
            }
        } else {
            itemsIndexed(displayedTracks, key = { _, t -> "detail_${t.id}" }) { index, track ->
                TrackRowItem(
                    track = track,
                    isCurrentTrack = track.id == playbackState.currentTrack?.id,
                    isPlaying = playbackState.isPlaying,
                    monochromeCovers = monochromeCovers,
                    isSaved = track.id in savedTrackIds,
                    albumMode = target is DetailTarget.AlbumDetail,
                    offlineMode = offlineMode,
                    downloadProgress = downloadProgressMap[track.id],
                    onDownloadTrack = { onDownloadTrack(track) },
                    onCancelDownload = { onCancelDownloads(listOf(track)) },
                    onRemoveDownload = { onRemoveTrackDownload(track) },
                    onClick = {
                        onPlayTracks(displayedTracks, index, false, contextType, title)
                    },
                    onToggleFavorite = { onToggleFavorite(track) },
                    onPlayNext = { onPlayNext(track) },
                    onAddToQueue = { onAddToQueue(track) },
                    onAddToPlaylist = { onAddToPlaylist(track) },
                    onGoToAlbum = { onGoToAlbum(track) },
                    onGoToArtist = { onGoToArtist(track) },
                    onShowInfo = { onShowInfo(track) },
                    onDelete = { onDeleteTrack(track) },
                    onRemoveFromPlaylist = if (resolvedPlaylist != null) {
                        { onRemoveFromPlaylist(resolvedPlaylist.id, track.id) }
                    } else null,
                    onOpenTrackMenu = {
                        onOpenEntityContextSheet(
                            ContextSheetTarget.LibraryTrack(
                                track = track,
                                playlistId = resolvedPlaylist?.id,
                            ),
                        )
                    },
                )
            }
        }
    }
}
