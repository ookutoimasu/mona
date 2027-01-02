package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.db.TrackEntity
import com.example.data.drive.TrackDownloadProgress
import com.example.data.metadata.parseTrackArtists
import com.example.playback.PlaybackContextType
import com.example.ui.AlbumGroup
import com.example.ui.ArtistGroup
import com.example.ui.ContextSheetTarget
import com.example.ui.DetailTarget
import com.example.ui.FolderGroup
import com.example.ui.LibraryFilter
import com.example.ui.PlaylistUiModel
import com.example.ui.SearchFilter
import com.example.ui.components.TrackRowItem
import com.example.ui.components.formatSongCount
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.designsystem.PlaylistCollageCover
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack

/**
 * Unified Search screen (B2):
 * - Single floating Haze search bar at top (no double header!)
 * - Filter chips: All · Songs · Artists · Albums · Playlists · Folders
 * - Empty query: Recent searches + Quick category tiles
 * - Mixed Spotify-aligned results when query is non-blank
 */
@Composable
fun SearchScreen(
    query: String,
    filter: SearchFilter,
    recentSearches: List<String>,
    allTracks: List<TrackEntity>,
    albums: List<AlbumGroup>,
    artists: List<ArtistGroup>,
    playlists: List<PlaylistUiModel>,
    folders: List<FolderGroup>,
    savedTrackIds: Set<String> = emptySet(),
    currentTrackId: String?,
    isPlaying: Boolean,
    monochromeCovers: Boolean,
    offlineMode: Boolean,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
    bottomPadding: Dp,
    onQueryChange: (String) -> Unit,
    onCommitSearch: (String) -> Unit,
    onRemoveRecentSearch: (String) -> Unit,
    onClearRecentSearches: () -> Unit,
    onSelectFilter: (SearchFilter) -> Unit,
    onOpenDetail: (DetailTarget) -> Unit,
    onLongPressEntity: (ContextSheetTarget) -> Unit,
    onBrowseLibraryCategory: (LibraryFilter) -> Unit,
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
    val trimmed = query.trim().lowercase()

    val matchedSongs = remember(allTracks, trimmed) {
        if (trimmed.isEmpty()) emptyList()
        else allTracks.filter {
            it.title.lowercase().contains(trimmed) ||
                it.artist.lowercase().contains(trimmed) ||
                parseTrackArtists(it.artist).any { a -> a.lowercase().contains(trimmed) } ||
                it.album.lowercase().contains(trimmed)
        }
    }
    val matchedArtists = remember(artists, trimmed) {
        if (trimmed.isEmpty()) emptyList()
        else artists.filter { it.name.lowercase().contains(trimmed) }
    }
    val matchedAlbums = remember(albums, trimmed) {
        if (trimmed.isEmpty()) emptyList()
        else albums.filter { album ->
            album.name.lowercase().contains(trimmed) ||
                album.artist.lowercase().contains(trimmed) ||
                album.tracks.any { t ->
                    parseTrackArtists(t.artist).any { a -> a.lowercase().contains(trimmed) }
                }
        }
    }
    val matchedPlaylists = remember(playlists, trimmed) {
        if (trimmed.isEmpty()) emptyList()
        else playlists.filter {
            it.name.lowercase().contains(trimmed) || it.description.lowercase().contains(trimmed)
        }
    }
    val matchedFolders = remember(folders, trimmed) {
        if (trimmed.isEmpty()) emptyList()
        else folders.filter { it.name.lowercase().contains(trimmed) }
    }

    val showSongs = filter == SearchFilter.ALL || filter == SearchFilter.SONGS
    val showArtists = filter == SearchFilter.ALL || filter == SearchFilter.ARTISTS
    val showAlbums = filter == SearchFilter.ALL || filter == SearchFilter.ALBUMS
    val showPlaylists = filter == SearchFilter.ALL || filter == SearchFilter.PLAYLISTS
    val showFolders = filter == SearchFilter.ALL || filter == SearchFilter.FOLDERS

    val hasAnyMatches = (showSongs && matchedSongs.isNotEmpty()) ||
        (showArtists && matchedArtists.isNotEmpty()) ||
        (showAlbums && matchedAlbums.isNotEmpty()) ||
        (showPlaylists && matchedPlaylists.isNotEmpty()) ||
        (showFolders && matchedFolders.isNotEmpty())

    LazyColumn(
        modifier = Modifier
            .testTag("search_list")
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(
            top = 88.dp,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Full-bleed filter chips strip
        item(key = "search_filter_chips") {
            val chipLabels = listOf(
                SearchFilter.ALL to stringResource(R.string.filter_all),
                SearchFilter.SONGS to stringResource(R.string.filter_songs),
                SearchFilter.ARTISTS to stringResource(R.string.filter_artists),
                SearchFilter.ALBUMS to stringResource(R.string.filter_albums),
                SearchFilter.PLAYLISTS to stringResource(R.string.filter_playlists),
                SearchFilter.FOLDERS to stringResource(R.string.filter_folders),
            )
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(chipLabels, key = { it.first.name }) { (itemFilter, label) ->
                    FilterGlassChip(
                        label = label,
                        selected = filter == itemFilter,
                        testTag = "search_chip_${itemFilter.name.lowercase()}",
                        onClick = { onSelectFilter(itemFilter) },
                    )
                }
            }
        }

        if (trimmed.isEmpty()) {
            // Recent searches
            if (recentSearches.isNotEmpty()) {
                item(key = "recent_searches_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.search_recent_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = glass.textPrimary,
                        )
                        Text(
                            text = stringResource(R.string.action_clear),
                            style = MaterialTheme.typography.labelLarge,
                            color = glass.textSecondary,
                            modifier = Modifier
                                .testTag("search_clear_recent")
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onClearRecentSearches)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }

                items(recentSearches, key = { "recent_q_$it" }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onQueryChange(item) }
                            .padding(start = 6.dp, end = 0.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = glass.textMuted,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = item,
                            style = MaterialTheme.typography.bodyMedium,
                            color = glass.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        CompactIconButton(
                            onClick = { onRemoveRecentSearch(item) },
                            contentDescription = stringResource(R.string.action_clear),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.action_clear),
                                tint = glass.textMuted,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }

            // Quick category tiles
            item(key = "browse_categories_header") {
                Text(
                    text = stringResource(R.string.search_browse_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = glass.textPrimary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
                )
            }

            item(key = "browse_category_grid") {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SearchCategoryTile(
                            title = stringResource(R.string.library_liked_songs),
                            icon = Icons.Rounded.Favorite,
                            testTag = "search_cat_liked",
                            onClick = { onOpenDetail(DetailTarget.LikedSongsDetail) },
                            modifier = Modifier.weight(1f),
                        )
                        SearchCategoryTile(
                            title = stringResource(R.string.filter_artists),
                            icon = Icons.Rounded.Person,
                            testTag = "search_cat_artists",
                            onClick = { onBrowseLibraryCategory(LibraryFilter.ARTISTS) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SearchCategoryTile(
                            title = stringResource(R.string.filter_albums),
                            icon = Icons.Rounded.Album,
                            testTag = "search_cat_albums",
                            onClick = { onBrowseLibraryCategory(LibraryFilter.ALBUMS) },
                            modifier = Modifier.weight(1f),
                        )
                        SearchCategoryTile(
                            title = stringResource(R.string.filter_folders),
                            icon = Icons.Rounded.Folder,
                            testTag = "search_cat_folders",
                            onClick = { onBrowseLibraryCategory(LibraryFilter.FOLDERS) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        } else if (!hasAnyMatches) {
            item(key = "search_no_matches") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.search_no_results, query.trim()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = glass.textSecondary,
                    )
                }
            }
        } else {
            // Songs
            if (showSongs && matchedSongs.isNotEmpty()) {
                itemsIndexed(
                    if (filter == SearchFilter.ALL) matchedSongs.take(10) else matchedSongs,
                    key = { _, t -> "sr_song_${t.id}" },
                ) { idx, track ->
                    TrackRowItem(
                        track = track,
                        isCurrentTrack = track.id == currentTrackId,
                        isPlaying = isPlaying,
                        monochromeCovers = monochromeCovers,
                        isSaved = track.id in savedTrackIds,
                        searchMode = true,
                        offlineMode = offlineMode,
                        downloadProgress = downloadProgressMap[track.id],
                        onDownloadTrack = { onDownloadTrack(track) },
                        onCancelDownload = { onCancelTrackDownload(track) },
                        onRemoveDownload = { onRemoveTrackDownload(track) },
                        modifier = Modifier.padding(horizontal = 8.dp),
                        onClick = {
                            onCommitSearch(query)
                            val trimmedQuery = query.trim()
                            val searchContextName = if (trimmedQuery.isNotEmpty()) {
                                "\"$trimmedQuery\" in Search"
                            } else {
                                "Search"
                            }
                            onPlayTracks(matchedSongs, idx, false, PlaybackContextType.SEARCH, searchContextName)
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

            // Artists
            if (showArtists && matchedArtists.isNotEmpty()) {
                items(matchedArtists, key = { "sr_artist_${it.name}" }) { artist ->
                    LaunchedEffect(artist.name) {
                        onRequestArtistPhoto(artist.name)
                    }
                    SearchEntityRow(
                        title = artist.name,
                        subtitle = "Artist · ${formatSongCount(artist.tracks.size)}",
                        coverPath = artist.coverPath,
                        circularCover = true,
                        monochromeCovers = monochromeCovers,
                        onClick = {
                            onCommitSearch(query)
                            onOpenDetail(DetailTarget.ArtistDetail(artist.name))
                        },
                    )
                }
            }

            // Albums
            if (showAlbums && matchedAlbums.isNotEmpty()) {
                items(matchedAlbums, key = { "sr_album_${it.albumKey}" }) { album ->
                    SearchEntityRow(
                        title = album.name,
                        subtitle = "Album · ${album.artist}",
                        coverPath = album.coverPath,
                        circularCover = false,
                        monochromeCovers = monochromeCovers,
                        onClick = {
                            onCommitSearch(query)
                            onOpenDetail(DetailTarget.AlbumDetail(album.name, album.artist))
                        },
                        onLongClick = {
                            onLongPressEntity(ContextSheetTarget.Album(album.name, album.artist))
                        },
                    )
                }
            }

            // Playlists
            if (showPlaylists && matchedPlaylists.isNotEmpty()) {
                items(matchedPlaylists, key = { "sr_pl_${it.id}" }) { playlist ->
                    SearchPlaylistRow(
                        playlist = playlist,
                        monochromeCovers = monochromeCovers,
                        onClick = {
                            onCommitSearch(query)
                            onOpenDetail(DetailTarget.PlaylistDetail(playlist.id))
                        },
                        onLongClick = {
                            onLongPressEntity(ContextSheetTarget.Playlist(playlist.id))
                        },
                    )
                }
            }

            // Folders
            if (showFolders && matchedFolders.isNotEmpty()) {
                items(matchedFolders, key = { "sr_folder_${it.name}" }) { folder ->
                    SearchEntityRow(
                        title = folder.name,
                        subtitle = "Folder · ${formatSongCount(folder.tracks.size)}",
                        coverPath = folder.previewCoverPath,
                        circularCover = false,
                        monochromeCovers = monochromeCovers,
                        onClick = {
                            onCommitSearch(query)
                            onOpenDetail(DetailTarget.FolderDetail(folder.name))
                        },
                        onLongClick = {
                            onLongPressEntity(ContextSheetTarget.Folder(folder.name))
                        },
                    )
                }
            }
        }
    }
}

/**
 * Single floating Haze search bar island pinned at top when Search tab is active.
 */
@Composable
fun FloatingSearchTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onCommitSearch: (String) -> Unit,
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
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = CircleShape,
            cornerRadius = 27.dp,
            level = GlassLevel.Base,
            useBackdropBlur = true,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 18.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = glass.textMuted,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = stringResource(R.string.search_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = glass.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onCommitSearch(query) }),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = glass.textPrimary),
                        cursorBrush = SolidColor(glass.textPrimary),
                        modifier = Modifier
                            .testTag("search_input_field")
                            .fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    CompactIconButton(
                        onClick = { onQueryChange("") },
                        contentDescription = stringResource(R.string.action_clear),
                        testTag = "search_clear_button",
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

@Composable
fun FilterGlassChip(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val bgColor = when {
        selected && glass.isOledDark -> Color.White
        selected -> Color(0xFF111111)
        glass.isOledDark -> Color.White.copy(alpha = 0.09f)
        else -> Color.White.copy(alpha = 0.72f)
    }
    val textColor = when {
        selected && glass.isOledDark -> OledBlack
        selected -> Color.White
        else -> glass.textPrimary
    }
    val borderColor = when {
        selected -> Color.Transparent
        glass.isOledDark -> Color.White.copy(alpha = 0.16f)
        else -> Color.Black.copy(alpha = 0.08f)
    }

    Box(
        modifier = Modifier
            .testTag(testTag)
            .height(38.dp)
            .clip(CircleShape)
            .background(bgColor)
            .border(0.5.dp, borderColor, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun SearchCategoryTile(
    title: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current
    val shape = RoundedCornerShape(16.dp)
    val bg = if (glass.isOledDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.75f)
    val border = if (glass.isOledDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.06f)

    Row(
        modifier = modifier
            .testTag(testTag)
            .height(64.dp)
            .clip(shape)
            .background(bg)
            .border(0.5.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = glass.textPrimary,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = glass.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchPlaylistRow(
    playlist: PlaylistUiModel,
    monochromeCovers: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaylistCollageCover(
            coverPaths = playlist.coverPaths,
            contentDescription = playlist.name,
            monochrome = monochromeCovers,
            cornerRadius = 8.dp,
            placeholderIconSize = 18.dp,
            modifier = Modifier.size(48.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = glass.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Playlist · ${formatSongCount(playlist.tracks.size)}",
                style = MaterialTheme.typography.bodySmall,
                color = glass.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchEntityRow(
    title: String,
    subtitle: String,
    coverPath: String?,
    circularCover: Boolean,
    monochromeCovers: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val glass = LocalMonoGlass.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MonoCleanCover(
            coverPath = coverPath,
            contentDescription = title,
            monochrome = monochromeCovers,
            cornerRadius = if (circularCover) 24.dp else 8.dp,
            placeholderIconSize = 20.dp,
            modifier = Modifier.size(48.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = glass.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = glass.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
