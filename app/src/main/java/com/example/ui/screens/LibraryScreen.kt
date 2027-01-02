package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.db.TrackEntity
import com.example.data.drive.TrackDownloadProgress
import com.example.data.prefs.LibrarySortOption
import com.example.playback.PlaybackContextType
import com.example.ui.AlbumGroup
import com.example.ui.ArtistGroup
import com.example.ui.ContextSheetTarget
import com.example.ui.DetailTarget
import com.example.ui.FolderGroup
import com.example.ui.LibraryFilter
import com.example.ui.PlaylistUiModel
import com.example.ui.components.EmptyLibraryHeroCard
import com.example.ui.components.TrackRowItem
import com.example.ui.components.formatSongCount
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.GlassMenuEntry
import com.example.ui.designsystem.LiquidGlassPopoverMenu
import com.example.ui.components.MonaLogoMark
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.designsystem.PlaylistCollageCover
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack

/**
 * Floating Haze header for Your Library (B3):
 * M monogram (-> Settings), Your Library title, and + action (Create playlist / Import files / Import folder).
 */
@Composable
fun FloatingLibraryHeader(
    onOpenSettings: () -> Unit,
    onOpenCreateSheet: () -> Unit,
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
                Box(
                    modifier = Modifier
                        .testTag("library_settings_avatar")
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
                    text = stringResource(R.string.nav_library),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = glass.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                CompactIconButton(
                    onClick = onOpenCreateSheet,
                    contentDescription = stringResource(R.string.library_create_sheet_title),
                    testTag = "library_add_button",
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.library_create_sheet_title),
                        tint = glass.textPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
        }
    }
}

/**
 * Full Spotify-aligned Your Library screen (B3):
 * - Filter chips: Playlists · Artists · Albums · Folders · Downloaded
 * - Sort selector (Recently played / Recently added / Alphabetical) + List/Grid toggle
 * - Pinned Liked Songs + full entity rows/grid cards
 */
@Composable
fun LibraryScreen(
    filter: LibraryFilter,
    sortOption: LibrarySortOption,
    isGridView: Boolean,
    allTracks: List<TrackEntity>,
    favoriteTracks: List<TrackEntity>,
    savedTrackIds: Set<String> = emptySet(),
    likedSongsPinned: Boolean = true,
    likedSongsUpdatedAt: Long = 0L,
    playlists: List<PlaylistUiModel>,
    artists: List<ArtistGroup>,
    albums: List<AlbumGroup>,
    folders: List<FolderGroup>,
    currentTrackId: String?,
    isPlaying: Boolean,
    monochromeCovers: Boolean,
    showIncompleteAlbums: Boolean = false,
    offlineMode: Boolean,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
    bottomPadding: Dp,
    onSelectFilter: (LibraryFilter) -> Unit,
    onSelectSort: (LibrarySortOption) -> Unit,
    onToggleGridView: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenDetail: (DetailTarget) -> Unit,
    onLongPressEntity: (ContextSheetTarget) -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onPlayTracks: (List<TrackEntity>, Int, Boolean, PlaybackContextType, String) -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onPlayNext: (TrackEntity) -> Unit,
    onAddToQueue: (TrackEntity) -> Unit,
    onAddToPlaylist: (TrackEntity) -> Unit,
    onGoToAlbum: (TrackEntity) -> Unit,
    onGoToArtist: (TrackEntity) -> Unit,
    onShowInfo: (TrackEntity) -> Unit,
    onDeleteTrack: (TrackEntity) -> Unit,
    onDownloadTrack: (TrackEntity) -> Unit,
    onCancelTrackDownload: (TrackEntity) -> Unit,
    onRemoveTrackDownload: (TrackEntity) -> Unit,
    onRequestArtistPhoto: (String) -> Unit = {},
) {
    val glass = LocalMonoGlass.current
    var sortMenuExpanded by remember { mutableStateOf(false) }

    val sortedPlaylistCards = remember(playlists, favoriteTracks, likedSongsPinned, likedSongsUpdatedAt, sortOption) {
        val likedLatestPlayed = favoriteTracks.maxOfOrNull { it.lastPlayedAt } ?: 0L
        val likedLatestAdded = maxOf(likedSongsUpdatedAt, favoriteTracks.maxOfOrNull { it.addedAt } ?: 0L)
        data class SortablePlaylistCard(
            val card: LibraryCardData,
            val isPinned: Boolean,
            val latestPlayed: Long,
            val latestAdded: Long,
            val alphaKey: String,
        )
        val combined = buildList {
            add(
                SortablePlaylistCard(
                    card = LibraryCardData(
                        id = "pinned_liked_songs",
                        title = "Liked Songs",
                        subtitle = "Playlist · ${formatSongCount(favoriteTracks.size)}",
                        coverPaths = emptyList(),
                        isLikedSongs = true,
                        isPinned = likedSongsPinned,
                        isCircular = false,
                        target = DetailTarget.LikedSongsDetail,
                        contextTarget = ContextSheetTarget.LikedSongs,
                    ),
                    isPinned = likedSongsPinned,
                    latestPlayed = maxOf(likedLatestPlayed, likedSongsUpdatedAt),
                    latestAdded = likedLatestAdded,
                    alphaKey = "liked songs",
                ),
            )
            playlists.forEach { pl ->
                add(
                    SortablePlaylistCard(
                        card = LibraryCardData(
                            id = "pl_${pl.id}",
                            title = pl.name,
                            subtitle = "Playlist · ${formatSongCount(pl.tracks.size)}",
                            coverPaths = pl.coverPaths,
                            isLikedSongs = false,
                            isPinned = pl.isPinned,
                            isCircular = false,
                            target = DetailTarget.PlaylistDetail(pl.id),
                            contextTarget = ContextSheetTarget.Playlist(pl.id),
                        ),
                        isPinned = pl.isPinned,
                        latestPlayed = maxOf(pl.latestPlayedAt, pl.updatedAt, pl.createdAt),
                        latestAdded = maxOf(pl.updatedAt, pl.createdAt),
                        alphaKey = pl.name.lowercase(),
                    ),
                )
            }
        }
        val base = when (sortOption) {
            LibrarySortOption.RECENTLY_PLAYED -> combined.sortedByDescending { it.latestPlayed }
            LibrarySortOption.RECENTLY_ADDED -> combined.sortedByDescending { it.latestAdded }
            LibrarySortOption.ALPHABETICAL -> combined.sortedBy { it.alphaKey }
        }
        base.sortedByDescending { it.isPinned }.map { it.card }
    }
    val sortedArtists = remember(artists, sortOption) {
        when (sortOption) {
            LibrarySortOption.RECENTLY_PLAYED -> artists.sortedByDescending { it.latestPlayedAt }
            LibrarySortOption.RECENTLY_ADDED -> artists.sortedByDescending { it.latestAddedAt }
            LibrarySortOption.ALPHABETICAL -> artists.sortedBy { it.name.lowercase() }
        }
    }
    val sortedAlbums = remember(albums, sortOption) {
        val base = when (sortOption) {
            LibrarySortOption.RECENTLY_PLAYED -> albums.sortedByDescending { it.latestPlayedAt }
            LibrarySortOption.RECENTLY_ADDED -> albums.sortedByDescending { it.latestAddedAt }
            LibrarySortOption.ALPHABETICAL -> albums.sortedBy { it.name.lowercase() }
        }
        base.sortedByDescending { it.isPinned }
    }
    val visibleAlbums = remember(sortedAlbums, showIncompleteAlbums) {
        if (showIncompleteAlbums) sortedAlbums else sortedAlbums.filter { it.isComplete || it.isPinned }
    }
    val sortedFolders = remember(folders, sortOption) {
        val base = when (sortOption) {
            LibrarySortOption.RECENTLY_PLAYED -> folders.sortedByDescending { it.latestPlayedAt }
            LibrarySortOption.RECENTLY_ADDED -> folders.sortedByDescending { it.latestAddedAt }
            LibrarySortOption.ALPHABETICAL -> folders.sortedBy { it.name.lowercase() }
        }
        base.sortedByDescending { it.isPinned }
    }
    val downloadedTracks = remember(allTracks, sortOption) {
        val base = allTracks.filter { it.isOffline }
        when (sortOption) {
            LibrarySortOption.RECENTLY_PLAYED -> base.sortedByDescending { it.lastPlayedAt }
            LibrarySortOption.RECENTLY_ADDED -> base.sortedByDescending { it.addedAt }
            LibrarySortOption.ALPHABETICAL -> base.sortedBy { it.title.lowercase() }
        }
    }

    val sortLabel = when (sortOption) {
        LibrarySortOption.RECENTLY_PLAYED -> stringResource(R.string.sort_recently_played)
        LibrarySortOption.RECENTLY_ADDED -> stringResource(R.string.sort_recently_added)
        LibrarySortOption.ALPHABETICAL -> stringResource(R.string.sort_alphabetical)
    }

    LazyColumn(
        modifier = Modifier
            .testTag("library_list")
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(
            top = 90.dp,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Full-bleed Horizontal Filter Chips
        item(key = "library_filter_chips") {
            val chips = listOf(
                LibraryFilter.PLAYLISTS to stringResource(R.string.filter_playlists),
                LibraryFilter.ARTISTS to stringResource(R.string.filter_artists),
                LibraryFilter.ALBUMS to stringResource(R.string.filter_albums),
                LibraryFilter.FOLDERS to stringResource(R.string.filter_folders),
                LibraryFilter.DOWNLOADED to stringResource(R.string.filter_downloaded),
            )
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(chips, key = { it.first.name }) { (itemFilter, label) ->
                    FilterGlassChip(
                        label = label,
                        selected = filter == itemFilter,
                        testTag = "library_chip_${itemFilter.name.lowercase()}",
                        onClick = { onSelectFilter(itemFilter) },
                    )
                }
            }
        }

        // Sort + List/Grid bar
        item(key = "library_sort_bar") {
            val sortRecentPlayedLabel = stringResource(R.string.sort_recently_played)
            val sortRecentAddedLabel = stringResource(R.string.sort_recently_added)
            val sortAlphaLabel = stringResource(R.string.sort_alphabetical)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Row(
                        modifier = Modifier
                            .testTag("library_sort_button")
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { sortMenuExpanded = true }
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = stringResource(R.string.library_sort),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = sortLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = glass.textPrimary,
                        )
                    }

                    LiquidGlassPopoverMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                        alignment = Alignment.TopStart,
                        entries = listOf(
                            GlassMenuEntry.Action(
                                label = sortRecentPlayedLabel,
                                icon = if (sortOption == LibrarySortOption.RECENTLY_PLAYED) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.Sort,
                                onClick = { onSelectSort(LibrarySortOption.RECENTLY_PLAYED) },
                            ),
                            GlassMenuEntry.Action(
                                label = sortRecentAddedLabel,
                                icon = if (sortOption == LibrarySortOption.RECENTLY_ADDED) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.Sort,
                                onClick = { onSelectSort(LibrarySortOption.RECENTLY_ADDED) },
                            ),
                            GlassMenuEntry.Action(
                                label = sortAlphaLabel,
                                icon = if (sortOption == LibrarySortOption.ALPHABETICAL) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.Sort,
                                onClick = { onSelectSort(LibrarySortOption.ALPHABETICAL) },
                            ),
                        ),
                    )
                }

                if (filter != LibraryFilter.DOWNLOADED) {
                    CompactIconButton(
                        onClick = onToggleGridView,
                        contentDescription = if (isGridView) "List view" else "Grid view",
                        testTag = "library_view_toggle",
                    ) {
                        Icon(
                            imageVector = if (isGridView) {
                                Icons.AutoMirrored.Rounded.FormatListBulleted
                            } else {
                                Icons.Rounded.GridView
                            },
                            contentDescription = if (isGridView) "List view" else "Grid view",
                            tint = glass.textPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        if (allTracks.isEmpty() && playlists.isEmpty()) {
            item(key = "library_empty_hero") {
                EmptyLibraryHeroCard(
                    onImportFiles = onImportFiles,
                    onImportFolder = onImportFolder,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        } else {
            when (filter) {
                LibraryFilter.PLAYLISTS -> {
                    libraryEntityItems(sortedPlaylistCards, isGridView, monochromeCovers, onOpenDetail, onLongPressEntity)
                }

                LibraryFilter.ARTISTS -> {
                    val entries = sortedArtists.map { artist ->
                        LibraryCardData(
                            id = "artist_${artist.name}",
                            title = artist.name,
                            subtitle = "Artist · ${formatSongCount(artist.tracks.size)}",
                            coverPaths = listOfNotNull(artist.coverPath),
                            isLikedSongs = false,
                            isPinned = false,
                            isCircular = true,
                            target = DetailTarget.ArtistDetail(artist.name),
                            contextTarget = null,
                        )
                    }
                    libraryEntityItems(
                        entries = entries,
                        isGridView = isGridView,
                        monochromeCovers = monochromeCovers,
                        onOpenDetail = onOpenDetail,
                        onLongPressEntity = onLongPressEntity,
                        onRequestArtistPhoto = onRequestArtistPhoto,
                    )
                }

                LibraryFilter.ALBUMS -> {
                    if (albums.isNotEmpty() && visibleAlbums.isEmpty()) {
                        item(key = "incomplete_albums_hidden_hint") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 28.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                LiquidGlassSurface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(24.dp),
                                    cornerRadius = 24.dp,
                                    level = GlassLevel.Base,
                                    useBackdropBlur = false,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.library_incomplete_albums_hidden_title),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = glass.textPrimary,
                                            textAlign = TextAlign.Center,
                                        )
                                        Text(
                                            text = stringResource(R.string.library_incomplete_albums_hidden_subtitle),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = glass.textSecondary,
                                            textAlign = TextAlign.Center,
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        LiquidInkButton(
                                            onClick = onOpenSettings,
                                            minHeight = 48.dp,
                                            horizontalPadding = 22.dp,
                                            testTag = "library_incomplete_albums_open_settings_btn",
                                        ) {
                                            Text(
                                                text = stringResource(R.string.library_open_settings_action),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (glass.isOledDark) OledBlack else Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val entries = visibleAlbums.map { album ->
                            LibraryCardData(
                                id = "album_${album.albumKey}",
                                title = album.name,
                                subtitle = "Album · ${album.artist}",
                                coverPaths = listOfNotNull(album.coverPath),
                                isLikedSongs = false,
                                isPinned = album.isPinned,
                                isCircular = false,
                                target = DetailTarget.AlbumDetail(album.name, album.artist),
                                contextTarget = ContextSheetTarget.Album(album.name, album.artist),
                            )
                        }
                        libraryEntityItems(entries, isGridView, monochromeCovers, onOpenDetail, onLongPressEntity)
                    }
                }

                LibraryFilter.FOLDERS -> {
                    val entries = sortedFolders.map { folder ->
                        LibraryCardData(
                            id = "folder_${folder.name}",
                            title = folder.name,
                            subtitle = "Folder · ${formatSongCount(folder.tracks.size)}",
                            coverPaths = listOfNotNull(folder.previewCoverPath),
                            isLikedSongs = false,
                            isPinned = folder.isPinned,
                            isCircular = false,
                            target = DetailTarget.FolderDetail(folder.name),
                            contextTarget = ContextSheetTarget.Folder(folder.name),
                        )
                    }
                    libraryEntityItems(entries, isGridView, monochromeCovers, onOpenDetail, onLongPressEntity)
                }

                LibraryFilter.DOWNLOADED -> {
                    if (downloadedTracks.isEmpty()) {
                        item(key = "downloaded_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 36.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.library_empty_section),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = glass.textSecondary,
                                )
                            }
                        }
                    } else {
                        itemsIndexed(downloadedTracks, key = { _, t -> "dl_${t.id}" }) { idx, track ->
                            TrackRowItem(
                                track = track,
                                isCurrentTrack = track.id == currentTrackId,
                                isPlaying = isPlaying,
                                monochromeCovers = monochromeCovers,
                                isSaved = track.id in savedTrackIds,
                                offlineMode = offlineMode,
                                downloadProgress = downloadProgressMap[track.id],
                                onDownloadTrack = { onDownloadTrack(track) },
                                onCancelDownload = { onCancelTrackDownload(track) },
                                onRemoveDownload = { onRemoveTrackDownload(track) },
                                modifier = Modifier.padding(horizontal = 8.dp),
                                onClick = {
                                    onPlayTracks(
                                        downloadedTracks,
                                        idx,
                                        false,
                                        PlaybackContextType.PLAY_QUEUE,
                                        "",
                                    )
                                },
                                onToggleFavorite = { onToggleFavorite(track) },
                                onPlayNext = { onPlayNext(track) },
                                onAddToQueue = { onAddToQueue(track) },
                                onAddToPlaylist = { onAddToPlaylist(track) },
                                onGoToAlbum = { onGoToAlbum(track) },
                                onGoToArtist = { onGoToArtist(track) },
                                onShowInfo = { onShowInfo(track) },
                                onDelete = { onDeleteTrack(track) },
                                onOpenTrackMenu = { onLongPressEntity(ContextSheetTarget.LibraryTrack(track)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class LibraryCardData(
    val id: String,
    val title: String,
    val subtitle: String,
    val coverPaths: List<String?>,
    val isLikedSongs: Boolean,
    val isPinned: Boolean,
    val isCircular: Boolean,
    val target: DetailTarget,
    val contextTarget: ContextSheetTarget?,
)

private fun androidx.compose.foundation.lazy.LazyListScope.libraryEntityItems(
    entries: List<LibraryCardData>,
    isGridView: Boolean,
    monochromeCovers: Boolean,
    onOpenDetail: (DetailTarget) -> Unit,
    onLongPressEntity: (ContextSheetTarget) -> Unit,
    onRequestArtistPhoto: ((String) -> Unit)? = null,
) {
    if (isGridView) {
        items(entries.chunked(2), key = { row -> row.joinToString("_") { it.id } }) { pair ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                pair.forEach { item ->
                    if (item.isCircular && onRequestArtistPhoto != null) {
                        LaunchedEffect(item.title) {
                            onRequestArtistPhoto(item.title)
                        }
                    }
                    LibraryGridCard(
                        item = item,
                        monochromeCovers = monochromeCovers,
                        onClick = { onOpenDetail(item.target) },
                        onLongClick = item.contextTarget?.let { target -> { onLongPressEntity(target) } },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    } else {
        items(entries, key = { it.id }) { item ->
            if (item.isCircular && onRequestArtistPhoto != null) {
                LaunchedEffect(item.title) {
                    onRequestArtistPhoto(item.title)
                }
            }
            LibraryListRow(
                item = item,
                monochromeCovers = monochromeCovers,
                onClick = { onOpenDetail(item.target) },
                onLongClick = item.contextTarget?.let { target -> { onLongPressEntity(target) } },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryListRow(
    item: LibraryCardData,
    monochromeCovers: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val glass = LocalMonoGlass.current
    Row(
        modifier = Modifier
            .testTag("lib_item_${item.id}")
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LibraryArtwork(
            item = item,
            monochromeCovers = monochromeCovers,
            modifier = Modifier.size(56.dp),
            cornerRadius = if (item.isCircular) 28.dp else 8.dp,
            iconSize = 22.dp,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = glass.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (item.isPinned) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = null,
                        tint = glass.textPrimary,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryGridCard(
    item: LibraryCardData,
    monochromeCovers: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current
    Column(
        modifier = modifier
            .testTag("lib_grid_${item.id}")
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(bottom = 6.dp),
    ) {
        LibraryArtwork(
            item = item,
            monochromeCovers = monochromeCovers,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            cornerRadius = if (item.isCircular) 120.dp else 12.dp,
            iconSize = 36.dp,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = glass.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (item.isPinned) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = null,
                    tint = glass.textPrimary,
                    modifier = Modifier.size(12.dp),
                )
            }
            Text(
                text = item.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = glass.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LibraryArtwork(
    item: LibraryCardData,
    monochromeCovers: Boolean,
    modifier: Modifier,
    cornerRadius: Dp,
    iconSize: Dp,
) {
    val glass = LocalMonoGlass.current
    if (item.isLikedSongs) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(cornerRadius))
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
                contentDescription = item.title,
                tint = if (glass.isOledDark) OledBlack else Color.White,
                modifier = Modifier.size(iconSize),
            )
        }
    } else if (item.coverPaths.size >= 4 && !item.isCircular) {
        PlaylistCollageCover(
            coverPaths = item.coverPaths,
            contentDescription = item.title,
            monochrome = monochromeCovers,
            cornerRadius = cornerRadius,
            placeholderIconSize = iconSize,
            modifier = modifier,
        )
    } else {
        MonoCleanCover(
            coverPath = item.coverPaths.firstOrNull(),
            contentDescription = item.title,
            monochrome = monochromeCovers,
            cornerRadius = cornerRadius,
            placeholderIconSize = iconSize,
            modifier = modifier,
        )
    }
}
