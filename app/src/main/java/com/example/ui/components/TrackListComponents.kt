package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.db.TrackEntity
import com.example.data.drive.TrackDownloadProgress
import com.example.data.importer.ImportProgress
import com.example.ui.designsystem.AnimatedEqualizerBars
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.GlassMenuEntry
import com.example.ui.designsystem.LiquidGlassPopoverMenu
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.MonoMetadataStyle
import com.example.ui.theme.OledBlack

enum class CollectionDownloadStatus {
    NO_CLOUD_TRACKS,
    NOT_DOWNLOADED,
    DOWNLOADING,
    ALL_DOWNLOADED,
}

data class CollectionDownloadState(
    val status: CollectionDownloadStatus,
    val progress: Float = 0f,
)

fun computeCollectionDownloadState(
    tracks: List<TrackEntity>,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
): CollectionDownloadState {
    val cloudTracks = tracks.filter { it.sourceType == TrackEntity.SOURCE_GDRIVE }
    if (cloudTracks.isEmpty()) {
        return CollectionDownloadState(CollectionDownloadStatus.NO_CLOUD_TRACKS)
    }
    val active = cloudTracks.mapNotNull { downloadProgressMap[it.id] }
    if (active.isNotEmpty()) {
        val doneCount = cloudTracks.count { it.isDownloadedCloud }
        val activeSum = active.sumOf { it.progress.toDouble() }
        val aggregate = ((doneCount + activeSum) / cloudTracks.size.toDouble()).toFloat().coerceIn(0.05f, 0.99f)
        return CollectionDownloadState(CollectionDownloadStatus.DOWNLOADING, aggregate)
    }
    val allDownloaded = cloudTracks.all { it.isDownloadedCloud }
    return if (allDownloaded) {
        CollectionDownloadState(CollectionDownloadStatus.ALL_DOWNLOADED, 1f)
    } else {
        CollectionDownloadState(CollectionDownloadStatus.NOT_DOWNLOADED, 0f)
    }
}

/**
 * Monochrome Spotify-style Collection Download icon button:
 * - Outlined circle arrow when not downloaded
 * - Thin monochrome circular progress ring when downloading (tap cancels)
 * - Filled circle arrow when all cloud tracks are downloaded offline (tap removes downloads)
 */
@Composable
fun CollectionDownloadIconButton(
    tracks: List<TrackEntity>,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    testTag: String = "detail_download_btn",
) {
    val glass = LocalMonoGlass.current
    val state = remember(tracks, downloadProgressMap) {
        computeCollectionDownloadState(tracks, downloadProgressMap)
    }
    if (state.status == CollectionDownloadStatus.NO_CLOUD_TRACKS) return

    when (state.status) {
        CollectionDownloadStatus.NOT_DOWNLOADED -> {
            CompactIconButton(
                onClick = onDownload,
                contentDescription = stringResource(R.string.action_download),
                testTag = testTag,
            ) {
                Icon(
                    imageVector = Icons.Outlined.DownloadForOffline,
                    contentDescription = stringResource(R.string.action_download),
                    tint = glass.textSecondary,
                    modifier = Modifier.size(23.dp),
                )
            }
        }
        CollectionDownloadStatus.DOWNLOADING -> {
            CompactIconButton(
                onClick = onCancel,
                contentDescription = stringResource(R.string.action_cancel_download),
                testTag = testTag,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.size(23.dp),
                        strokeWidth = 2.dp,
                        color = glass.textPrimary,
                        trackColor = glass.textPrimary.copy(alpha = 0.18f),
                    )
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(RoundedCornerShape(1.5.dp))
                            .background(glass.textPrimary),
                    )
                }
            }
        }
        CollectionDownloadStatus.ALL_DOWNLOADED -> {
            CompactIconButton(
                onClick = onRemove,
                contentDescription = stringResource(R.string.action_remove_download),
                testTag = testTag,
            ) {
                Icon(
                    imageVector = Icons.Rounded.DownloadForOffline,
                    contentDescription = stringResource(R.string.action_downloaded),
                    tint = glass.textPrimary,
                    modifier = Modifier.size(23.dp),
                )
            }
        }
        CollectionDownloadStatus.NO_CLOUD_TRACKS -> Unit
    }
}

/**
 * Clean Spotify-aligned 60fps track row (zero per-row blur, zero technical clutter).
 * Displays 48.dp cover (8.dp radius), 1-line title + inline animated 3-bar equalizer when active,
 * clean artist subtitle, and lightweight 20.dp Like/Add + Overflow actions inside 48.dp touch targets.
 */
@Composable
fun TrackRowItem(
    track: TrackEntity,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    monochromeCovers: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlayNext: () -> Unit = {},
    onAddToQueue: () -> Unit = {},
    onAddToPlaylist: () -> Unit = {},
    onGoToAlbum: () -> Unit = {},
    onGoToArtist: () -> Unit = {},
    onShowInfo: () -> Unit = {},
    onDelete: () -> Unit = {},
    modifier: Modifier = Modifier,
    isSaved: Boolean = track.isFavorite,
    albumMode: Boolean = false,
    searchMode: Boolean = false,
    offlineMode: Boolean = false,
    downloadProgress: TrackDownloadProgress? = null,
    onDownloadTrack: (() -> Unit)? = null,
    onCancelDownload: (() -> Unit)? = null,
    onRemoveDownload: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onOpenTrackMenu: () -> Unit = {},
    trailingSlot: (@Composable () -> Unit)? = null,
) {
    val glass = LocalMonoGlass.current

    val isUnavailableOffline = offlineMode && track.isCloudOnly
    val contentAlpha = if (isUnavailableOffline) 0.38f else 1f
    val isDriveTrack = track.sourceType == TrackEntity.SOURCE_GDRIVE
    val isDownloading = downloadProgress != null

    val rowHighlight = if (isCurrentTrack) {
        if (glass.isOledDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
    } else {
        Color.Transparent
    }

    val subtitleText = if (searchMode) {
        "Song · ${track.artist}"
    } else {
        track.artist
    }

    Row(
        modifier = modifier
            .testTag("track_row_${track.id}")
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(rowHighlight)
            .clickable(onClick = onClick)
            .padding(
                start = if (albumMode) 12.dp else 8.dp,
                end = 0.dp,
                top = if (albumMode) 9.dp else 6.dp,
                bottom = if (albumMode) 9.dp else 6.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!albumMode) {
            MonoCleanCover(
                coverPath = track.coverPath,
                contentDescription = track.title,
                monochrome = monochromeCovers,
                modifier = Modifier
                    .size(48.dp)
                    .alpha(contentAlpha),
                cornerRadius = 8.dp,
                placeholderIconSize = 20.dp,
            )

            Spacer(modifier = Modifier.width(12.dp))
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(contentAlpha),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isCurrentTrack) {
                    AnimatedEqualizerBars(
                        isPlaying = isPlaying,
                        color = glass.textPrimary,
                        size = 13.dp,
                    )
                }
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.SemiBold,
                    color = glass.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (isDriveTrack) {
                    if (isDownloading) {
                        CircularProgressIndicator(
                            progress = { downloadProgress!!.progress.coerceIn(0.05f, 1f) },
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.6.dp,
                            color = glass.textPrimary,
                            trackColor = glass.textPrimary.copy(alpha = 0.2f),
                        )
                    } else if (track.isDownloadedCloud) {
                        Icon(
                            imageVector = Icons.Rounded.DownloadForOffline,
                            contentDescription = stringResource(R.string.action_downloaded),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (trailingSlot != null) {
            trailingSlot()
        } else {
            if (!albumMode || isSaved) {
                CompactIconButton(
                    onClick = onToggleFavorite,
                    contentDescription = stringResource(R.string.menu_add_to_playlist),
                    testTag = "track_like_${track.id}",
                ) {
                    Icon(
                        imageVector = if (isSaved) {
                            Icons.Rounded.CheckCircle
                        } else {
                            Icons.Rounded.AddCircleOutline
                        },
                        contentDescription = stringResource(R.string.menu_add_to_playlist),
                        tint = if (isSaved) glass.textPrimary else glass.textMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            CompactIconButton(
                onClick = onOpenTrackMenu,
                contentDescription = stringResource(R.string.action_more_options),
                testTag = "track_menu_${track.id}",
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.action_more_options),
                    tint = glass.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/**
 * First-launch Monochrome Optical Liquid Glass card inviting one-handed SAF local import.
 */
@Composable
fun EmptyLibraryHeroCard(
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current

    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        cornerRadius = 30.dp,
        level = GlassLevel.Base,
        useBackdropBlur = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (glass.isOledDark) Color.White else Color(0xFF111111))
                    .border(
                        width = 1.dp,
                        color = if (glass.isOledDark) Color.White else Color.White.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(20.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "M",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = if (glass.isOledDark) OledBlack else Color.White,
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = stringResource(R.string.empty_library_title),
                style = MaterialTheme.typography.headlineSmall,
                color = glass.textPrimary,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.empty_library_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = glass.textSecondary,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "FLAC · MP3 · M4A · OGG · WAV",
                style = MonoMetadataStyle,
                color = glass.textMuted,
            )

            Spacer(modifier = Modifier.height(24.dp))

            LiquidInkButton(
                onClick = onImportFiles,
                modifier = Modifier.fillMaxWidth(),
                minHeight = 50.dp,
                testTag = "empty_import_files_button",
            ) {
                Icon(
                    imageVector = Icons.Rounded.AudioFile,
                    contentDescription = null,
                    tint = if (glass.isOledDark) OledBlack else Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.action_import_files),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (glass.isOledDark) OledBlack else Color.White,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            LiquidPillButton(
                onClick = onImportFolder,
                modifier = Modifier.fillMaxWidth(),
                useBackdropBlur = false,
                testTag = "empty_import_folder_button",
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    tint = glass.textPrimary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.action_import_folder),
                    style = MaterialTheme.typography.labelLarge,
                    color = glass.textPrimary,
                )
            }
        }
    }
}

@Composable
fun ImportProgressCard(
    progress: ImportProgress,
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        cornerRadius = 22.dp,
        level = GlassLevel.Elevated,
        useBackdropBlur = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.import_reading_tags),
                    style = MaterialTheme.typography.titleSmall,
                    color = glass.textPrimary,
                )
                if (progress.total > 0) {
                    Text(
                        text = "${progress.processed} / ${progress.total}",
                        style = MaterialTheme.typography.labelSmall,
                        color = glass.textSecondary,
                    )
                }
            }
            if (progress.currentFile.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = progress.currentFile,
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            if (progress.total > 0) {
                LinearProgressIndicator(
                    progress = { (progress.processed.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape),
                    color = glass.textPrimary,
                    trackColor = glass.scrubberTrack,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape),
                    color = glass.textPrimary,
                    trackColor = glass.scrubberTrack,
                )
            }
        }
    }
}
