package com.example.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.db.TrackEntity
import com.example.ui.PlaylistUiModel
import com.example.ui.components.formatSongCount
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.designsystem.PlaylistCollageCover
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack

data class AddToPlaylistEntry(
    val id: String,
    val name: String,
    val trackCount: Int,
    val isPinned: Boolean,
    val updatedAt: Long,
    val createdAt: Long,
    val isLikedSongs: Boolean,
    val isIncluded: Boolean,
    val coverPaths: List<String?> = emptyList(),
)

/**
 * Pure, testable sorter for the unified Add-to-playlist sheet:
 * Pinned first (including Liked Songs when pinned), then most recently modified (updatedAt DESC).
 */
fun buildSortedAddToPlaylistEntries(
    playlists: List<PlaylistUiModel>,
    trackId: String?,
    isBulk: Boolean,
    isTrackLiked: Boolean,
    favoriteTracksCount: Int,
    likedSongsPinned: Boolean,
    likedSongsUpdatedAt: Long,
    excludePlaylistId: String? = null,
): List<AddToPlaylistEntry> {
    val visiblePlaylists = if (excludePlaylistId != null) {
        playlists.filter { it.id != excludePlaylistId }
    } else {
        playlists
    }
    val raw = buildList {
        if (!isBulk) {
            add(
                AddToPlaylistEntry(
                    id = LIKED_SONGS_ENTRY_ID,
                    name = "Liked Songs",
                    trackCount = favoriteTracksCount,
                    isPinned = likedSongsPinned,
                    updatedAt = likedSongsUpdatedAt,
                    createdAt = 0L,
                    isLikedSongs = true,
                    isIncluded = isTrackLiked,
                ),
            )
        }
        visiblePlaylists.forEach { playlist ->
            add(
                AddToPlaylistEntry(
                    id = playlist.id,
                    name = playlist.name,
                    trackCount = playlist.tracks.size,
                    isPinned = playlist.isPinned,
                    updatedAt = playlist.updatedAt,
                    createdAt = playlist.createdAt,
                    isLikedSongs = false,
                    isIncluded = !isBulk && trackId != null && playlist.tracks.any { it.id == trackId },
                    coverPaths = playlist.coverPaths,
                ),
            )
        }
    }
    return raw.sortedWith(
        compareByDescending<AddToPlaylistEntry> { it.isPinned }
            .thenByDescending { it.updatedAt }
            .thenByDescending { it.createdAt }
            .thenBy { if (it.isLikedSongs) 0 else 1 },
    )
}

const val LIKED_SONGS_ENTRY_ID = "__liked_songs__"

@Composable
fun AddToPlaylistBottomSheet(
    track: TrackEntity?,
    bulkTracks: List<TrackEntity> = emptyList(),
    excludePlaylistId: String? = null,
    playlists: List<PlaylistUiModel>,
    isTrackLiked: Boolean = false,
    favoriteTracksCount: Int = 0,
    likedSongsPinned: Boolean = true,
    likedSongsUpdatedAt: Long = 0L,
    monochromeCovers: Boolean,
    onToggleLikedSongs: (currentlyLiked: Boolean) -> Unit = {},
    onClearAllForTrack: () -> Unit = {},
    onToggleTrackInPlaylist: (playlistId: String, currentlyIn: Boolean) -> Unit,
    onAddBulkToPlaylist: (playlistId: String) -> Unit = {},
    onCreateNewPlaylist: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val isBulk = bulkTracks.isNotEmpty()
    val entries = remember(
        playlists,
        track?.id,
        isBulk,
        isTrackLiked,
        favoriteTracksCount,
        likedSongsPinned,
        likedSongsUpdatedAt,
        excludePlaylistId,
    ) {
        buildSortedAddToPlaylistEntries(
            playlists = playlists,
            trackId = track?.id,
            isBulk = isBulk,
            isTrackLiked = isTrackLiked,
            favoriteTracksCount = favoriteTracksCount,
            likedSongsPinned = likedSongsPinned,
            likedSongsUpdatedAt = likedSongsUpdatedAt,
            excludePlaylistId = excludePlaylistId,
        )
    }
    val subtitleText = if (isBulk) {
        formatSongCount(bulkTracks.size)
    } else {
        track?.let { "${it.title} · ${it.artist}" }
    }

    GlassBottomSheetScaffold(
        title = stringResource(R.string.playlist_add_to_title),
        subtitle = subtitleText,
        onDismiss = onDismiss,
        testTag = "add_to_playlist_sheet",
        headerAction = {
            LiquidPillButton(
                onClick = onCreateNewPlaylist,
                horizontalPadding = 12.dp,
                useBackdropBlur = false,
                testTag = "add_to_playlist_new_btn",
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = glass.textPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.playlist_new),
                    style = MaterialTheme.typography.labelLarge,
                    color = glass.textPrimary,
                )
            }
        },
    ) {
        if (entries.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.playlist_none_yet),
                    style = MaterialTheme.typography.bodyMedium,
                    color = glass.textSecondary,
                )
                LiquidInkButton(
                    onClick = onCreateNewPlaylist,
                    testTag = "empty_create_playlist_btn",
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = if (glass.isOledDark) OledBlack else Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.action_create_playlist),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (glass.isOledDark) OledBlack else Color.White,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(entries, key = { it.id }) { entry ->
                    Row(
                        modifier = Modifier
                            .testTag(if (entry.isLikedSongs) "playlist_pick_liked_songs" else "playlist_pick_${entry.id}")
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                if (entry.isLikedSongs) {
                                    onToggleLikedSongs(entry.isIncluded)
                                } else if (isBulk) {
                                    onAddBulkToPlaylist(entry.id)
                                } else {
                                    onToggleTrackInPlaylist(entry.id, entry.isIncluded)
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (entry.isLikedSongs) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(8.dp))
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
                                    contentDescription = entry.name,
                                    tint = if (glass.isOledDark) OledBlack else Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        } else {
                            PlaylistCollageCover(
                                coverPaths = entry.coverPaths,
                                contentDescription = entry.name,
                                monochrome = monochromeCovers,
                                modifier = Modifier.size(46.dp),
                                cornerRadius = 8.dp,
                                placeholderIconSize = 18.dp,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = glass.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (entry.isPinned) {
                                    Icon(
                                        imageVector = Icons.Rounded.PushPin,
                                        contentDescription = stringResource(R.string.playlist_pinned_label),
                                        tint = glass.textSecondary,
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                                Text(
                                    text = formatSongCount(entry.trackCount),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = glass.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (!isBulk) {
                            Icon(
                                imageVector = if (entry.isIncluded) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (entry.isIncluded) glass.textPrimary else glass.textMuted,
                                modifier = Modifier.size(22.dp),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = glass.textPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Spotify-style Haze-blurred "Create" bottom sheet opened from '+' in Your Library:
 * 44.dp circular monochrome icon badges + 15.sp SemiBold title + 12.5.sp muted 1-line subtitle.
 */
@Composable
fun LibraryCreateSheet(
    onCreatePlaylist: () -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onImportSharedLink: () -> Unit,
    onDismiss: () -> Unit,
) {
    GlassBottomSheetScaffold(
        title = stringResource(R.string.library_create_sheet_title),
        onDismiss = onDismiss,
        testTag = "library_create_sheet",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CreateActionRow(
                icon = Icons.Rounded.MusicNote,
                title = stringResource(R.string.library_create_playlist_title),
                subtitle = stringResource(R.string.library_create_playlist_subtitle),
                testTag = "create_sheet_playlist",
                onClick = {
                    onDismiss()
                    onCreatePlaylist()
                },
            )
            CreateActionRow(
                icon = Icons.Rounded.AudioFile,
                title = stringResource(R.string.library_import_files_title),
                subtitle = stringResource(R.string.library_import_files_subtitle),
                testTag = "create_sheet_import_files",
                onClick = {
                    onDismiss()
                    onImportFiles()
                },
            )
            CreateActionRow(
                icon = Icons.Rounded.FolderOpen,
                title = stringResource(R.string.library_import_folder_title),
                subtitle = stringResource(R.string.library_import_folder_subtitle),
                testTag = "create_sheet_import_folder",
                onClick = {
                    onDismiss()
                    onImportFolder()
                },
            )
            CreateActionRow(
                icon = Icons.Rounded.Link,
                title = stringResource(R.string.library_import_shared_title),
                subtitle = stringResource(R.string.library_import_shared_subtitle),
                testTag = "create_sheet_import_shared",
                onClick = {
                    onDismiss()
                    onImportSharedLink()
                },
            )
        }
    }
}

@Composable
private fun CreateActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    Row(
        modifier = Modifier
            .testTag(testTag)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (glass.isOledDark) Color.White.copy(alpha = 0.11f) else Color.Black.copy(alpha = 0.065f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = glass.textPrimary,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = glass.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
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
