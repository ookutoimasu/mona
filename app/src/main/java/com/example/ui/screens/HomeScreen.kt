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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.db.TrackEntity
import com.example.data.drive.TrackDownloadProgress
import com.example.playback.PlaybackContextType
import com.example.ui.ContextSheetTarget
import com.example.ui.DetailTarget
import com.example.ui.QuickAccessItem
import com.example.ui.RecentlyAddedCollectionItem
import com.example.ui.components.EmptyLibraryHeroCard
import com.example.ui.components.TrackRowItem
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.designsystem.PlaylistCollageCover
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack

/**
 * Clean Spotify-aligned Home screen (Iteration 2.5 polished):
 * - Generous top clearance below floating Haze header (92.dp)
 * - 2x3 Quick Access glass grid (56.dp tiles, 2-line SemiBold titles)
 * - Full-bleed edge-to-edge horizontal carousels (160.dp square covers, fixed 226.dp height, tight 2.dp title->artist gap)
 * - Clean All Songs list below
 */
@Composable
fun HomeScreen(
    allTracks: List<TrackEntity>,
    recentTracks: List<TrackEntity>,
    recentlyAddedCollections: List<RecentlyAddedCollectionItem>,
    quickAccessItems: List<QuickAccessItem>,
    savedTrackIds: Set<String> = emptySet(),
    currentTrackId: String?,
    isPlaying: Boolean,
    monochromeCovers: Boolean,
    offlineMode: Boolean,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
    bottomPadding: Dp,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onOpenDetail: (DetailTarget) -> Unit,
    onLongPressEntity: (ContextSheetTarget) -> Unit,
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
) {
    val glass = LocalMonoGlass.current

    LazyColumn(
        modifier = Modifier
            .testTag("home_list")
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(
            top = 92.dp,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (allTracks.isEmpty()) {
            item(key = "empty_hero") {
                EmptyLibraryHeroCard(
                    onImportFiles = onImportFiles,
                    onImportFolder = onImportFolder,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        } else {
            // 2x3 Quick Access compact glass grid
            if (quickAccessItems.isNotEmpty()) {
                item(key = "quick_access_grid") {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        quickAccessItems.chunked(2).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowItems.forEach { item ->
                                    val contextTarget = when (val t = item.target) {
                                        is DetailTarget.PlaylistDetail -> ContextSheetTarget.Playlist(t.playlistId)
                                        is DetailTarget.AlbumDetail -> ContextSheetTarget.Album(t.albumName, t.artistName)
                                        is DetailTarget.FolderDetail -> ContextSheetTarget.Folder(t.folderName)
                                        else -> null
                                    }
                                    QuickAccessTile(
                                        item = item,
                                        monochromeCovers = monochromeCovers,
                                        onClick = { onOpenDetail(item.target) },
                                        onLongClick = contextTarget?.let { target -> { onLongPressEntity(target) } },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (rowItems.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // Full-bleed horizontal Recently played carousel
            if (recentTracks.isNotEmpty()) {
                item(key = "recent_played_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = stringResource(R.string.home_recently_played),
                            style = MaterialTheme.typography.titleLarge,
                            color = glass.textPrimary,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(HOME_CAROUSEL_CARD_HEIGHT),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(recentTracks.take(12), key = { _, t -> "recent_${t.id}" }) { idx, track ->
                                CarouselTrackCard(
                                    track = track,
                                    monochromeCovers = monochromeCovers,
                                    dimmedOffline = offlineMode && track.isCloudOnly,
                                    onClick = {
                                        onPlayTracks(
                                            recentTracks,
                                            idx,
                                            false,
                                            PlaybackContextType.PLAY_QUEUE,
                                            "",
                                        )
                                    },
                                    onLongClick = {
                                        onLongPressEntity(ContextSheetTarget.LibraryTrack(track))
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Full-bleed horizontal Recently added carousel (deduplicated Albums & Playlists only)
            if (recentlyAddedCollections.isNotEmpty()) {
                item(key = "recent_added_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = stringResource(R.string.home_recently_added),
                            style = MaterialTheme.typography.titleLarge,
                            color = glass.textPrimary,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(HOME_CAROUSEL_CARD_HEIGHT),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(recentlyAddedCollections.take(12), key = { _, item -> item.id }) { _, item ->
                                CarouselCollectionCard(
                                    item = item,
                                    monochromeCovers = monochromeCovers,
                                    onClick = { onOpenDetail(item.target) },
                                    onLongClick = { onLongPressEntity(item.contextTarget) },
                                )
                            }
                        }
                    }
                }
            }

            // Clean All Songs list
            item(key = "all_songs_header") {
                Text(
                    text = stringResource(R.string.home_all_songs),
                    style = MaterialTheme.typography.titleLarge,
                    color = glass.textPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            itemsIndexed(allTracks, key = { _, t -> "home_all_${t.id}" }) { index, track ->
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
                            allTracks,
                            index,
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickAccessTile(
    item: QuickAccessItem,
    monochromeCovers: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current
    val shape = RoundedCornerShape(8.dp)
    val tileBg = if (glass.isOledDark) {
        Color.White.copy(alpha = 0.085f)
    } else {
        Color.White.copy(alpha = 0.78f)
    }
    val tileBorder = if (glass.isOledDark) {
        Color.White.copy(alpha = 0.12f)
    } else {
        Color.Black.copy(alpha = 0.06f)
    }

    Row(
        modifier = modifier
            .testTag("quick_tile_${item.id}")
            .height(56.dp)
            .clip(shape)
            .background(tileBg)
            .border(0.5.dp, tileBorder, shape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.isLikedSongs) {
            Box(
                modifier = Modifier
                    .size(56.dp)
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
                    modifier = Modifier.size(22.dp),
                )
            }
        } else {
            PlaylistCollageCover(
                coverPaths = item.coverPaths,
                contentDescription = item.title,
                monochrome = monochromeCovers,
                cornerRadius = 0.dp,
                placeholderIconSize = 18.dp,
                modifier = Modifier.size(56.dp),
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = item.title,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 13.5.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.15).sp,
            ),
            color = glass.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val HOME_CAROUSEL_CARD_HEIGHT = 226.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CarouselTrackCard(
    track: TrackEntity,
    monochromeCovers: Boolean,
    dimmedOffline: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val glass = LocalMonoGlass.current
    Column(
        modifier = Modifier
            .testTag("carousel_track_${track.id}")
            .width(160.dp)
            .height(HOME_CAROUSEL_CARD_HEIGHT)
            .alpha(if (dimmedOffline) 0.38f else 1f)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        MonoCleanCover(
            coverPath = track.coverPath,
            contentDescription = track.title,
            monochrome = monochromeCovers,
            cornerRadius = 10.dp,
            placeholderIconSize = 38.dp,
            modifier = Modifier.size(160.dp),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = track.title,
            style = MaterialTheme.typography.titleSmall.copy(
                fontSize = 14.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
            ),
            color = glass.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = track.artist,
            style = MaterialTheme.typography.bodySmall,
            color = glass.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CarouselCollectionCard(
    item: RecentlyAddedCollectionItem,
    monochromeCovers: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    Column(
        modifier = Modifier
            .testTag("carousel_collection_${item.id}")
            .width(160.dp)
            .height(HOME_CAROUSEL_CARD_HEIGHT)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        if (item.target is DetailTarget.PlaylistDetail) {
            PlaylistCollageCover(
                coverPaths = item.coverPaths,
                contentDescription = item.title,
                monochrome = monochromeCovers,
                cornerRadius = 10.dp,
                placeholderIconSize = 38.dp,
                modifier = Modifier.size(160.dp),
            )
        } else {
            MonoCleanCover(
                coverPath = item.coverPaths.firstOrNull(),
                contentDescription = item.title,
                monochrome = monochromeCovers,
                cornerRadius = 10.dp,
                placeholderIconSize = 38.dp,
                modifier = Modifier.size(160.dp),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall.copy(
                fontSize = 14.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
            ),
            color = glass.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = item.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = glass.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
