package com.example.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SkipNext
import com.example.ui.components.MonaQueueIcon
import com.example.ui.components.MonaVinylIcon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.db.TrackEntity
import com.example.data.drive.TrackDownloadProgress
import com.example.playback.SleepTimerOption
import com.example.playback.SleepTimerState
import com.example.ui.AlbumGroup
import com.example.ui.FolderGroup
import com.example.ui.PlaylistUiModel
import com.example.ui.components.CollectionDownloadStatus
import com.example.ui.components.computeCollectionDownloadState
import com.example.ui.components.formatSleepRemaining
import com.example.ui.components.formatSongCount
import com.example.ui.components.shareTrackIntent
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidGlassSwitch
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.designsystem.MonoConfirmationDialog
import com.example.ui.designsystem.PlaylistCollageCover
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.MonaMotion
import com.example.ui.theme.OledBlack
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Unified calm monochrome optical glass Context Sheet.
 * Uses MonaMotion's 350ms eased slide + synchronized scrim fade + swipe-down gesture
 * so player '...', track/entity context sheets, and all player sheets feel identical.
 */
@Composable
fun HalfToFullGlassModalSheet(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    testTag: String,
    coverContent: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = LocalMonoGlass.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(density) { 88.dp.toPx() }

    var visible by remember { mutableStateOf(false) }
    var isDismissing by remember { mutableStateOf(false) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        visible = true
    }

    fun requestDismiss() {
        if (isDismissing) return
        isDismissing = true
        visible = false
        scope.launch {
            delay(MonaMotion.SHEET_ANIM_DURATION_MS.toLong())
            onDismiss()
        }
    }

    BackHandler(onBack = ::requestDismiss)

    val animatedDragY by animateFloatAsState(
        targetValue = dragOffsetY,
        animationSpec = MonaMotion.SheetDragSnapBackSpring,
        label = "contextSheetDragY",
    )
    val dragDismissProgress = (animatedDragY / (dismissThresholdPx * 2.4f)).coerceIn(0f, 0.65f)
    val scrimAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (visible) MonaMotion.SheetScrimInSpec else MonaMotion.SheetScrimOutSpec,
        label = "contextSheetScrim",
    )
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    Box(
        modifier = Modifier
            .testTag(testTag)
            .fillMaxSize()
            .background(glass.scrim.copy(alpha = glass.scrim.alpha * scrimAlpha * (1f - dragDismissProgress)))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = ::requestDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = MonaMotion.SheetSlideInSpec,
            ),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = MonaMotion.SheetSlideOutSpec,
            ),
        ) {
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 580.dp)
                    .statusBarsPadding()
                    .padding(top = 48.dp)
                    .heightIn(max = 680.dp)
                    .graphicsLayer { translationY = animatedDragY.coerceAtLeast(0f) }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                shape = sheetShape,
                cornerRadius = 28.dp,
                level = GlassLevel.Elevated,
                useBackdropBlur = true,
                openBottomEdge = true,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(top = 10.dp, bottom = 14.dp),
                ) {
                    // Swipe-down header area
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onVerticalDrag = { _, dragAmount ->
                                        dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                                    },
                                    onDragEnd = {
                                        if (dragOffsetY > dismissThresholdPx) {
                                            requestDismiss()
                                        } else {
                                            dragOffsetY = 0f
                                        }
                                    },
                                    onDragCancel = { dragOffsetY = 0f },
                                )
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(40.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(glass.textMuted.copy(alpha = 0.42f)),
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            coverContent()
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = glass.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (subtitle.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                        color = glass.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = glass.divider)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 8.dp),
                        content = content,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContextSheetRow(
    icon: ImageVector,
    label: String,
    testTag: String,
    trailingText: String? = null,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val tint = if (isDestructive) MaterialTheme.colorScheme.error else glass.textPrimary

    Row(
        modifier = Modifier
            .testTag(testTag)
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isDestructive) tint else glass.textSecondary,
            modifier = Modifier.size(23.dp),
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.5.sp),
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!trailingText.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = trailingText,
                style = MaterialTheme.typography.labelMedium,
                color = glass.textSecondary,
            )
        }
    }
}

@Composable
private fun CollectionDownloadContextRow(
    tracks: List<TrackEntity>,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
    testTag: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state = remember(tracks, downloadProgressMap) {
        computeCollectionDownloadState(tracks, downloadProgressMap)
    }
    when (state.status) {
        CollectionDownloadStatus.NO_CLOUD_TRACKS -> Unit
        CollectionDownloadStatus.NOT_DOWNLOADED -> {
            ContextSheetRow(
                icon = Icons.Outlined.DownloadForOffline,
                label = stringResource(R.string.action_download),
                testTag = testTag,
                onClick = {
                    onDismiss()
                    onDownload()
                },
            )
        }
        CollectionDownloadStatus.DOWNLOADING -> {
            ContextSheetRow(
                icon = Icons.Outlined.Cancel,
                label = stringResource(R.string.action_cancel_download),
                trailingText = "${(state.progress * 100).toInt()}%",
                testTag = testTag,
                onClick = {
                    onDismiss()
                    onCancel()
                },
            )
        }
        CollectionDownloadStatus.ALL_DOWNLOADED -> {
            ContextSheetRow(
                icon = Icons.Rounded.DownloadDone,
                label = stringResource(R.string.action_remove_download),
                testTag = testTag,
                onClick = {
                    onDismiss()
                    onRemove()
                },
            )
        }
    }
}

/**
 * Pull-up Context Sheet for Playlists (long-press in Home/Library/Search or '...' in Detail).
 */
@Composable
fun PlaylistContextBottomSheet(
    playlist: PlaylistUiModel,
    monochromeCovers: Boolean,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
    onDownloadTracks: () -> Unit,
    onCancelDownloads: () -> Unit,
    onRemoveDownloads: () -> Unit,
    onPlayNext: () -> Unit = {},
    onAddToQueue: () -> Unit = {},
    onAddSongs: () -> Unit,
    onEditPlaylist: () -> Unit,
    onEditDetails: () -> Unit,
    onTogglePin: () -> Unit,
    onAddToOtherPlaylist: () -> Unit,
    onSharePlaylist: () -> Unit,
    onDeletePlaylist: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    var confirmDelete by remember { mutableStateOf(false) }

    HalfToFullGlassModalSheet(
        title = playlist.name,
        subtitle = "${stringResource(R.string.detail_badge_playlist)} · ${formatSongCount(playlist.tracks.size)}",
        onDismiss = onDismiss,
        testTag = "playlist_context_sheet",
        coverContent = {
            PlaylistCollageCover(
                coverPaths = playlist.coverPaths,
                contentDescription = playlist.name,
                monochrome = monochromeCovers,
                modifier = Modifier.size(48.dp),
                cornerRadius = 6.dp,
                placeholderIconSize = 20.dp,
            )
        },
    ) {
        CollectionDownloadContextRow(
            tracks = playlist.tracks,
            downloadProgressMap = downloadProgressMap,
            testTag = "ctx_playlist_download",
            onDownload = onDownloadTracks,
            onCancel = onCancelDownloads,
            onRemove = onRemoveDownloads,
            onDismiss = onDismiss,
        )
        ContextSheetRow(
            icon = Icons.Rounded.AddCircleOutline,
            label = stringResource(R.string.playlist_add_songs_title),
            testTag = "ctx_playlist_add_songs",
            onClick = onAddSongs,
        )
        ContextSheetRow(
            icon = Icons.Outlined.Edit,
            label = stringResource(R.string.playlist_edit_title),
            testTag = "ctx_playlist_edit",
            onClick = onEditPlaylist,
        )
        ContextSheetRow(
            icon = Icons.Outlined.DriveFileRenameOutline,
            label = stringResource(R.string.playlist_details_title),
            testTag = "ctx_playlist_details",
            onClick = onEditDetails,
        )
        ContextSheetRow(
            icon = if (playlist.isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
            label = stringResource(if (playlist.isPinned) R.string.menu_unpin_playlist else R.string.menu_pin_playlist),
            testTag = "ctx_playlist_pin",
            onClick = {
                onTogglePin()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = Icons.Rounded.SkipNext,
            label = stringResource(R.string.menu_play_next),
            testTag = "ctx_playlist_play_next",
            onClick = {
                onPlayNext()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = MonaQueueIcon,
            label = stringResource(R.string.menu_add_to_queue),
            testTag = "ctx_playlist_add_queue",
            onClick = {
                onAddToQueue()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = Icons.Outlined.PlaylistAdd,
            label = stringResource(R.string.menu_add_to_other_playlist),
            testTag = "ctx_playlist_add_other",
            onClick = onAddToOtherPlaylist,
        )
        ContextSheetRow(
            icon = Icons.Outlined.Share,
            label = stringResource(R.string.action_share),
            testTag = "ctx_playlist_share",
            onClick = {
                onDismiss()
                onSharePlaylist()
            },
        )
        HorizontalDivider(
            color = glass.divider,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        ContextSheetRow(
            icon = Icons.Outlined.Delete,
            label = stringResource(R.string.menu_delete_playlist),
            testTag = "ctx_playlist_delete",
            isDestructive = true,
            onClick = { confirmDelete = true },
        )
    }

    if (confirmDelete) {
        MonoConfirmationDialog(
            title = stringResource(R.string.playlist_delete_confirm, playlist.name),
            body = stringResource(R.string.playlist_delete_confirm_prompt),
            confirmLabel = stringResource(R.string.action_delete),
            cancelLabel = stringResource(R.string.action_cancel),
            onConfirm = {
                confirmDelete = false
                onDeletePlaylist()
                onDismiss()
            },
            onDismiss = { confirmDelete = false },
            dialogTestTag = "ctx_playlist_delete_dialog",
            cancelTestTag = "ctx_playlist_delete_cancel",
            confirmTestTag = "ctx_playlist_delete_confirm",
        )
    }
}

/**
 * Pull-up Context Sheet for Liked Songs (full playlist actions except Edit & Delete).
 */
@Composable
fun LikedSongsContextBottomSheet(
    tracks: List<TrackEntity>,
    isPinned: Boolean,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
    onDownloadTracks: () -> Unit,
    onCancelDownloads: () -> Unit,
    onRemoveDownloads: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onTogglePin: () -> Unit,
    onAddToOtherPlaylist: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current

    HalfToFullGlassModalSheet(
        title = stringResource(R.string.library_liked_songs),
        subtitle = "${stringResource(R.string.detail_badge_playlist)} · ${formatSongCount(tracks.size)}",
        onDismiss = onDismiss,
        testTag = "liked_songs_context_sheet",
        coverContent = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(6.dp))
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
                    contentDescription = stringResource(R.string.library_liked_songs),
                    tint = if (glass.isOledDark) OledBlack else Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        },
    ) {
        CollectionDownloadContextRow(
            tracks = tracks,
            downloadProgressMap = downloadProgressMap,
            testTag = "ctx_liked_download",
            onDownload = onDownloadTracks,
            onCancel = onCancelDownloads,
            onRemove = onRemoveDownloads,
            onDismiss = onDismiss,
        )
        ContextSheetRow(
            icon = Icons.Rounded.SkipNext,
            label = stringResource(R.string.menu_play_next),
            testTag = "ctx_liked_play_next",
            onClick = {
                onPlayNext()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = MonaQueueIcon,
            label = stringResource(R.string.menu_add_to_queue),
            testTag = "ctx_liked_add_queue",
            onClick = {
                onAddToQueue()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = if (isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
            label = stringResource(if (isPinned) R.string.menu_unpin_playlist else R.string.menu_pin_playlist),
            testTag = "ctx_liked_pin",
            onClick = {
                onTogglePin()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = Icons.Outlined.PlaylistAdd,
            label = stringResource(R.string.menu_add_to_other_playlist),
            testTag = "ctx_liked_add_other",
            onClick = onAddToOtherPlaylist,
        )
        ContextSheetRow(
            icon = Icons.Outlined.Share,
            label = stringResource(R.string.action_share),
            testTag = "ctx_liked_share",
            onClick = {
                onDismiss()
                onShare()
            },
        )
    }
}

/**
 * Pull-up Context Sheet for Albums (long-press in Home/Library/Search or '...' in Detail).
 */
@Composable
fun AlbumContextBottomSheet(
    album: AlbumGroup,
    monochromeCovers: Boolean,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
    onDownloadTracks: () -> Unit,
    onCancelDownloads: () -> Unit,
    onRemoveDownloads: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onAddToQueue: () -> Unit,
    onTogglePin: () -> Unit,
    onShareAlbum: () -> Unit,
    onDismiss: () -> Unit,
) {
    HalfToFullGlassModalSheet(
        title = album.name,
        subtitle = "${album.artist} · ${formatSongCount(album.tracks.size)}",
        onDismiss = onDismiss,
        testTag = "album_context_sheet",
        coverContent = {
            MonoCleanCover(
                coverPath = album.coverPath,
                contentDescription = album.name,
                monochrome = monochromeCovers,
                modifier = Modifier.size(48.dp),
                cornerRadius = 6.dp,
                placeholderIconSize = 20.dp,
            )
        },
    ) {
        CollectionDownloadContextRow(
            tracks = album.tracks,
            downloadProgressMap = downloadProgressMap,
            testTag = "ctx_album_download",
            onDownload = onDownloadTracks,
            onCancel = onCancelDownloads,
            onRemove = onRemoveDownloads,
            onDismiss = onDismiss,
        )
        ContextSheetRow(
            icon = Icons.Rounded.AddCircleOutline,
            label = stringResource(R.string.menu_add_to_playlist),
            testTag = "ctx_album_add_playlist",
            onClick = onAddToPlaylist,
        )
        ContextSheetRow(
            icon = MonaQueueIcon,
            label = stringResource(R.string.menu_add_to_queue),
            testTag = "ctx_album_add_queue",
            onClick = {
                onAddToQueue()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = if (album.isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
            label = stringResource(if (album.isPinned) R.string.menu_unpin_album else R.string.menu_pin_album),
            testTag = "ctx_album_pin",
            onClick = {
                onTogglePin()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = Icons.Outlined.Share,
            label = stringResource(R.string.action_share),
            testTag = "ctx_album_share",
            onClick = {
                onDismiss()
                onShareAlbum()
            },
        )
    }
}

/**
 * Pull-up Context Sheet for Folders (long-press in Home/Library/Search or '...' in Detail).
 */
@Composable
fun FolderContextBottomSheet(
    folder: FolderGroup,
    downloadProgressMap: Map<String, TrackDownloadProgress>,
    onDownloadTracks: () -> Unit,
    onCancelDownloads: () -> Unit,
    onRemoveDownloads: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onAddToQueue: () -> Unit,
    onTogglePin: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current

    HalfToFullGlassModalSheet(
        title = folder.name,
        subtitle = "${stringResource(R.string.detail_badge_folder)} · ${formatSongCount(folder.tracks.size)}",
        onDismiss = onDismiss,
        testTag = "folder_context_sheet",
        coverContent = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (glass.isOledDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = glass.textPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        },
    ) {
        CollectionDownloadContextRow(
            tracks = folder.tracks,
            downloadProgressMap = downloadProgressMap,
            testTag = "ctx_folder_download",
            onDownload = onDownloadTracks,
            onCancel = onCancelDownloads,
            onRemove = onRemoveDownloads,
            onDismiss = onDismiss,
        )
        ContextSheetRow(
            icon = Icons.Rounded.AddCircleOutline,
            label = stringResource(R.string.menu_add_to_playlist),
            testTag = "ctx_folder_add_playlist",
            onClick = onAddToPlaylist,
        )
        ContextSheetRow(
            icon = MonaQueueIcon,
            label = stringResource(R.string.menu_add_to_queue),
            testTag = "ctx_folder_add_queue",
            onClick = {
                onAddToQueue()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = if (folder.isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
            label = stringResource(if (folder.isPinned) R.string.menu_unpin_folder else R.string.menu_pin_folder),
            testTag = "ctx_folder_pin",
            onClick = {
                onTogglePin()
                onDismiss()
            },
        )
    }
}

/**
 * Pull-up Context Sheet triggered by '...' in Fullscreen Player.
 */
@Composable
fun PlayerTrackContextBottomSheet(
    track: TrackEntity,
    monochromeCovers: Boolean,
    vinylMode: Boolean = false,
    sleepTimerState: SleepTimerState,
    downloadProgress: TrackDownloadProgress?,
    onDownloadTrack: () -> Unit,
    onCancelDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onAddToQueue: () -> Unit,
    onGoToAlbum: () -> Unit,
    onGoToArtist: () -> Unit,
    onToggleVinylMode: (Boolean) -> Unit = {},
    onToggleMonochromeCovers: (Boolean) -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenTrackInfo: () -> Unit,
    onShareTrack: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val context = LocalContext.current
    val sleepTrailing = when (sleepTimerState.option) {
        SleepTimerOption.OFF -> null
        SleepTimerOption.END_OF_TRACK -> stringResource(R.string.sleep_timer_end_of_track)
        else -> formatSleepRemaining(sleepTimerState.remainingMs)
    }

    HalfToFullGlassModalSheet(
        title = track.title,
        subtitle = track.artist,
        onDismiss = onDismiss,
        testTag = "player_track_context_sheet",
        coverContent = {
            MonoCleanCover(
                coverPath = track.coverPath,
                contentDescription = track.title,
                monochrome = monochromeCovers,
                modifier = Modifier.size(48.dp),
                cornerRadius = 6.dp,
                placeholderIconSize = 20.dp,
            )
        },
    ) {
        if (track.sourceType == TrackEntity.SOURCE_GDRIVE) {
            when {
                downloadProgress != null -> {
                    ContextSheetRow(
                        icon = Icons.Outlined.Cancel,
                        label = stringResource(R.string.action_cancel_download),
                        trailingText = "${(downloadProgress.progress * 100).toInt()}%",
                        testTag = "ctx_player_download",
                        onClick = {
                            onDismiss()
                            onCancelDownload()
                        },
                    )
                }
                track.isDownloadedCloud -> {
                    ContextSheetRow(
                        icon = Icons.Rounded.DownloadDone,
                        label = stringResource(R.string.action_remove_download),
                        testTag = "ctx_player_download",
                        onClick = {
                            onDismiss()
                            onRemoveDownload()
                        },
                    )
                }
                else -> {
                    ContextSheetRow(
                        icon = Icons.Outlined.DownloadForOffline,
                        label = stringResource(R.string.action_download),
                        testTag = "ctx_player_download",
                        onClick = {
                            onDismiss()
                            onDownloadTrack()
                        },
                    )
                }
            }
        }
        ContextSheetRow(
            icon = Icons.Rounded.AddCircleOutline,
            label = stringResource(R.string.menu_add_to_playlist),
            testTag = "ctx_player_add_playlist",
            onClick = {
                onDismiss()
                onAddToPlaylist()
            },
        )
        ContextSheetRow(
            icon = MonaQueueIcon,
            label = stringResource(R.string.menu_add_to_queue),
            testTag = "ctx_player_add_queue",
            onClick = {
                onAddToQueue()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = Icons.Outlined.Album,
            label = stringResource(R.string.menu_go_to_album),
            testTag = "ctx_player_go_album",
            onClick = {
                onDismiss()
                onGoToAlbum()
            },
        )
        ContextSheetRow(
            icon = Icons.Outlined.Person,
            label = stringResource(R.string.menu_go_to_artist),
            testTag = "ctx_player_go_artist",
            onClick = {
                onDismiss()
                onGoToArtist()
            },
        )

        // Vinyl mode toggle directly below Go to artist
        Row(
            modifier = Modifier
                .testTag("ctx_player_vinyl_mode")
                .fillMaxWidth()
                .clickable(role = Role.Switch) { onToggleVinylMode(!vinylMode) }
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MonaVinylIcon,
                contentDescription = null,
                tint = glass.textSecondary,
                modifier = Modifier.size(23.dp),
            )
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = stringResource(R.string.action_vinyl_mode),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.5.sp),
                fontWeight = FontWeight.Medium,
                color = glass.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            LiquidGlassSwitch(
                checked = vinylMode,
                onCheckedChange = onToggleVinylMode,
                contentDescription = stringResource(R.string.action_vinyl_mode),
            )
        }

        ContextSheetRow(
            icon = Icons.Outlined.Bedtime,
            label = stringResource(R.string.menu_sleep_timer),
            trailingText = sleepTrailing,
            testTag = "ctx_player_sleep_timer",
            onClick = {
                onDismiss()
                onOpenSleepTimer()
            },
        )
        ContextSheetRow(
            icon = Icons.Outlined.Share,
            label = stringResource(R.string.action_share),
            testTag = "ctx_player_share",
            onClick = {
                onDismiss()
                if (onShareTrack != null) onShareTrack() else shareTrackIntent(context, track)
            },
        )

        // Monochrome covers toggle placed strictly above Track info (second from bottom)
        Row(
            modifier = Modifier
                .testTag("ctx_player_monochrome")
                .fillMaxWidth()
                .clickable(role = Role.Switch) { onToggleMonochromeCovers(!monochromeCovers) }
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Contrast,
                contentDescription = null,
                tint = glass.textSecondary,
                modifier = Modifier.size(23.dp),
            )
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = stringResource(R.string.action_monochrome_covers),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.5.sp),
                fontWeight = FontWeight.Medium,
                color = glass.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            LiquidGlassSwitch(
                checked = monochromeCovers,
                onCheckedChange = onToggleMonochromeCovers,
                contentDescription = stringResource(R.string.action_monochrome_covers),
            )
        }

        ContextSheetRow(
            icon = Icons.Outlined.Info,
            label = stringResource(R.string.menu_track_info),
            testTag = "ctx_player_track_info",
            onClick = {
                onDismiss()
                onOpenTrackInfo()
            },
        )
    }
}

/**
 * Unified full-width glass BottomSheet for track overflow ('⋮') outside the fullscreen player
 * (Home, Search, Library/Downloaded, Playlists, Liked Songs, Albums, Artists, Folders).
 * Intentionally omits player-only toggles (Vinyl mode, Sleep timer, Monochrome covers).
 */
@Composable
fun LibraryTrackContextBottomSheet(
    track: TrackEntity,
    monochromeCovers: Boolean,
    downloadProgress: TrackDownloadProgress?,
    onAddToPlaylist: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onDownloadTrack: () -> Unit,
    onCancelDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onGoToAlbum: () -> Unit,
    onGoToArtist: () -> Unit,
    onOpenTrackInfo: () -> Unit,
    onShareTrack: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onDeleteFromLibrary: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val glass = LocalMonoGlass.current

    HalfToFullGlassModalSheet(
        title = track.title,
        subtitle = track.artist,
        onDismiss = onDismiss,
        testTag = "library_track_context_sheet",
        coverContent = {
            MonoCleanCover(
                coverPath = track.coverPath,
                contentDescription = track.title,
                monochrome = monochromeCovers,
                modifier = Modifier.size(48.dp),
                cornerRadius = 6.dp,
                placeholderIconSize = 20.dp,
            )
        },
    ) {
        ContextSheetRow(
            icon = Icons.Outlined.PlaylistAdd,
            label = stringResource(R.string.menu_add_to_playlist),
            testTag = "ctx_track_add_playlist",
            onClick = {
                onDismiss()
                onAddToPlaylist()
            },
        )
        ContextSheetRow(
            icon = Icons.Rounded.SkipNext,
            label = stringResource(R.string.menu_play_next),
            testTag = "ctx_track_play_next",
            onClick = {
                onPlayNext()
                onDismiss()
            },
        )
        ContextSheetRow(
            icon = MonaQueueIcon,
            label = stringResource(R.string.menu_add_to_queue),
            testTag = "ctx_track_add_queue",
            onClick = {
                onAddToQueue()
                onDismiss()
            },
        )
        if (track.sourceType == TrackEntity.SOURCE_GDRIVE) {
            when {
                downloadProgress != null -> {
                    ContextSheetRow(
                        icon = Icons.Outlined.Cancel,
                        label = stringResource(R.string.action_cancel_download),
                        trailingText = "${(downloadProgress.progress * 100).toInt()}%",
                        testTag = "ctx_track_download",
                        onClick = {
                            onDismiss()
                            onCancelDownload()
                        },
                    )
                }
                track.isDownloadedCloud -> {
                    ContextSheetRow(
                        icon = Icons.Rounded.DownloadDone,
                        label = stringResource(R.string.action_remove_download),
                        testTag = "ctx_track_download",
                        onClick = {
                            onDismiss()
                            onRemoveDownload()
                        },
                    )
                }
                else -> {
                    ContextSheetRow(
                        icon = Icons.Outlined.DownloadForOffline,
                        label = stringResource(R.string.action_download),
                        testTag = "ctx_track_download",
                        onClick = {
                            onDismiss()
                            onDownloadTrack()
                        },
                    )
                }
            }
        }

        HorizontalDivider(
            color = glass.divider,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )

        ContextSheetRow(
            icon = Icons.Outlined.Album,
            label = stringResource(R.string.menu_go_to_album),
            testTag = "ctx_track_go_album",
            onClick = {
                onDismiss()
                onGoToAlbum()
            },
        )
        ContextSheetRow(
            icon = Icons.Outlined.Person,
            label = stringResource(R.string.menu_go_to_artist),
            testTag = "ctx_track_go_artist",
            onClick = {
                onDismiss()
                onGoToArtist()
            },
        )
        ContextSheetRow(
            icon = Icons.Outlined.Share,
            label = stringResource(R.string.action_share),
            testTag = "ctx_track_share",
            onClick = {
                onDismiss()
                if (onShareTrack != null) onShareTrack() else shareTrackIntent(context, track)
            },
        )
        ContextSheetRow(
            icon = Icons.Outlined.Info,
            label = stringResource(R.string.menu_track_info),
            testTag = "ctx_track_info",
            onClick = {
                onDismiss()
                onOpenTrackInfo()
            },
        )

        HorizontalDivider(
            color = glass.divider,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )

        if (onRemoveFromPlaylist != null) {
            ContextSheetRow(
                icon = Icons.Outlined.Delete,
                label = stringResource(R.string.menu_remove_from_playlist),
                testTag = "ctx_track_remove_playlist",
                onClick = {
                    onRemoveFromPlaylist()
                    onDismiss()
                },
            )
        }

        ContextSheetRow(
            icon = Icons.Outlined.Delete,
            label = stringResource(R.string.menu_remove_from_library),
            testTag = "ctx_track_remove_library",
            isDestructive = true,
            onClick = {
                onDeleteFromLibrary()
                onDismiss()
            },
        )
    }
}

