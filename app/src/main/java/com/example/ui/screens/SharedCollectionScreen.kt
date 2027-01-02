package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.QueueMusic
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.drive.SharedCollectionItem
import com.example.data.drive.SharedCollectionKind
import com.example.ui.ShareProgressUiState
import com.example.ui.SharedCollectionPreviewUiState
import com.example.ui.components.formatSongCount
import com.example.ui.components.formatTimecode
import com.example.ui.components.formatTotalDurationLabel
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.designsystem.StudioCanvasBackground
import com.example.ui.player.GlassBottomSheetScaffold
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack

/**
 * Haze-blurred bottom sheet for selecting an individual artist when a track has 2+ artists.
 */
@Composable
fun SelectArtistBottomSheet(
    artists: List<String>,
    onSelectArtist: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    GlassBottomSheetScaffold(
        title = stringResource(R.string.select_artist_title),
        onDismiss = onDismiss,
        testTag = "select_artist_sheet",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            artists.forEachIndexed { idx, artistName ->
                Row(
                    modifier = Modifier
                        .testTag("select_artist_row_$idx")
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(role = Role.Button) { onSelectArtist(artistName) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                if (glass.isOledDark) Color.White.copy(alpha = 0.11f)
                                else Color.Black.copy(alpha = 0.065f),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Person,
                            contentDescription = null,
                            tint = glass.textPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = artistName,
                        style = MaterialTheme.typography.titleSmall,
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
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/**
 * Monochrome high-contrast dialog for pasting a shared `mona://share?manifest=...` or web link.
 */
@Composable
fun ImportSharedLinkDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit,
) {
    val glass = LocalMonoGlass.current
    val clipboard = LocalClipboardManager.current
    var input by remember { mutableStateOf("") }

    val cardFill = if (glass.isOledDark) Color(0xFF16171C).copy(alpha = 0.96f) else Color.White.copy(alpha = 0.98f)
    val fieldFill = if (glass.isOledDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.05f)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .testTag("import_shared_link_dialog")
                .fillMaxWidth()
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .widthIn(max = 460.dp),
            shape = RoundedCornerShape(26.dp),
            color = cardFill,
            border = BorderStroke(1.dp, glass.glassBorderBase),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(fieldFill),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Link,
                            contentDescription = null,
                            tint = glass.textPrimary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.share_import_dialog_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = glass.textPrimary,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(fieldFill)
                        .border(1.dp, glass.glassBorderBase, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (input.isEmpty()) {
                        Text(
                            text = stringResource(R.string.share_import_dialog_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = glass.textMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = glass.textPrimary),
                        cursorBrush = SolidColor(glass.textPrimary),
                        maxLines = 3,
                        modifier = Modifier
                            .testTag("import_shared_link_input")
                            .fillMaxWidth(),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiquidPillButton(
                        onClick = {
                            val pasted = clipboard.getText()?.text?.trim().orEmpty()
                            if (pasted.isNotEmpty()) {
                                input = pasted
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                        horizontalPadding = 14.dp,
                        useBackdropBlur = false,
                        testTag = "import_shared_link_paste",
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentPaste,
                            contentDescription = stringResource(R.string.share_import_paste),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.share_import_paste),
                            style = MaterialTheme.typography.labelLarge,
                            color = glass.textPrimary,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidPillButton(
                            onClick = onDismiss,
                            modifier = Modifier.heightIn(min = 48.dp),
                            horizontalPadding = 16.dp,
                            useBackdropBlur = false,
                            testTag = "import_shared_link_cancel",
                        ) {
                            Text(
                                text = stringResource(R.string.action_cancel),
                                style = MaterialTheme.typography.labelLarge,
                                color = glass.textPrimary,
                            )
                        }

                        LiquidInkButton(
                            onClick = { onImport(input) },
                            enabled = input.isNotBlank(),
                            minHeight = 48.dp,
                            horizontalPadding = 18.dp,
                            testTag = "import_shared_link_open",
                        ) {
                            Text(
                                text = stringResource(R.string.share_import_open),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (glass.isOledDark) OledBlack else Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact monochrome progress modal during batch permission sharing or Drive `files.copy`.
 */
@Composable
fun ShareOperationProgressDialog(
    state: ShareProgressUiState,
) {
    if (!state.isVisible) return
    val glass = LocalMonoGlass.current
    val cardFill = if (glass.isOledDark) Color(0xFF16171C).copy(alpha = 0.96f) else Color.White.copy(alpha = 0.98f)
    val trackFill = if (glass.isOledDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.12f)
    val fraction = if (state.total > 0) (state.processed.toFloat() / state.total.toFloat()).coerceIn(0f, 1f) else 0f

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .testTag("share_progress_dialog")
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
                .widthIn(max = 400.dp),
            shape = RoundedCornerShape(24.dp),
            color = cardFill,
            border = BorderStroke(1.dp, glass.glassBorderBase),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = glass.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.total > 0) {
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "${state.processed}/${state.total}",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            fontWeight = FontWeight.SemiBold,
                            color = glass.textSecondary,
                        )
                    }
                }

                if (state.total > 0) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(CircleShape),
                        color = glass.textPrimary,
                        trackColor = trackFill,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(CircleShape),
                        color = glass.textPrimary,
                        trackColor = trackFill,
                    )
                }
            }
        }
    }
}

/**
 * Fullscreen monochrome preview for a received Shared Playlist or Shared Album.
 * Offers direct streaming ("Listen now") and server-side Google Drive saving ("Save to my Google Drive").
 */
@Composable
fun SharedCollectionPreviewOverlay(
    state: SharedCollectionPreviewUiState,
    currentTrackId: String?,
    isPlaying: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onListenNow: (startIndex: Int) -> Unit,
    onSaveToDrive: () -> Unit,
) {
    BackHandler(onBack = onBack)

    val glass = LocalMonoGlass.current
    val manifest = state.manifest

    StudioCanvasBackground(
        modifier = Modifier
            .testTag("shared_collection_overlay")
            .fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(
                    top = 8.dp,
                    bottom = 128.dp,
                    start = 16.dp,
                    end = 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "shared_top_bar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompactIconButton(
                            onClick = onBack,
                            contentDescription = stringResource(R.string.action_back),
                            testTag = "shared_preview_back",
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                                tint = glass.textPrimary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when (manifest?.kind) {
                                SharedCollectionKind.ALBUM -> stringResource(R.string.share_badge_album)
                                SharedCollectionKind.TRACK -> stringResource(R.string.share_badge_track)
                                else -> stringResource(R.string.share_badge_playlist)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = glass.textPrimary,
                        )
                    }
                }

                when {
                    state.isLoading -> {
                        item(key = "shared_loading") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 72.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                CircularProgressIndicator(
                                    color = glass.textPrimary,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(34.dp),
                                )
                                Text(
                                    text = stringResource(R.string.share_loading_manifest),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = glass.textSecondary,
                                )
                            }
                        }
                    }

                    state.errorMessage != null || manifest == null -> {
                        item(key = "shared_error") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 64.dp, horizontal = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.share_error_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = glass.textPrimary,
                                )
                                Text(
                                    text = state.errorMessage ?: stringResource(R.string.share_error_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = glass.textSecondary,
                                )
                                LiquidInkButton(
                                    onClick = onRetry,
                                    minHeight = 48.dp,
                                    horizontalPadding = 24.dp,
                                    testTag = "shared_preview_retry",
                                ) {
                                    Text(
                                        text = stringResource(R.string.share_retry),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (glass.isOledDark) OledBlack else Color.White,
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        val totalDurationMs = manifest.items.sumOf { it.durationMs.coerceAtLeast(0L) }

                        item(key = "shared_hero") {
                            val badgeLabel = when (manifest.kind) {
                                SharedCollectionKind.ALBUM -> stringResource(R.string.share_badge_album)
                                SharedCollectionKind.TRACK -> stringResource(R.string.share_badge_track)
                                SharedCollectionKind.PLAYLIST -> stringResource(R.string.share_badge_playlist)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp, bottom = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(168.dp)
                                        .clip(RoundedCornerShape(24.dp))
                                        .background(
                                            if (glass.isOledDark) Color.White.copy(alpha = 0.08f)
                                            else Color.Black.copy(alpha = 0.055f),
                                        )
                                        .border(1.dp, glass.glassBorderBase, RoundedCornerShape(24.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = when (manifest.kind) {
                                            SharedCollectionKind.ALBUM -> Icons.Outlined.Album
                                            SharedCollectionKind.TRACK -> Icons.Rounded.MusicNote
                                            SharedCollectionKind.PLAYLIST -> Icons.Outlined.QueueMusic
                                        },
                                        contentDescription = manifest.name,
                                        tint = glass.textPrimary,
                                        modifier = Modifier.size(60.dp),
                                    )
                                }

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = badgeLabel.uppercase(),
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            letterSpacing = 0.9.sp,
                                        ),
                                        fontWeight = FontWeight.SemiBold,
                                        color = glass.textMuted,
                                    )
                                    Text(
                                        text = manifest.name,
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = glass.textPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (manifest.description.isNotBlank()) {
                                        Text(
                                            text = manifest.description,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = glass.textSecondary,
                                            maxLines = 4,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(
                                        text = "${formatSongCount(manifest.items.size)} · ${formatTotalDurationLabel(totalDurationMs)}",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = glass.textSecondary,
                                    )
                                }
                            }
                        }

                        item(key = "shared_actions") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                LiquidInkButton(
                                    onClick = { onListenNow(0) },
                                    enabled = manifest.items.isNotEmpty(),
                                    modifier = Modifier.fillMaxWidth(),
                                    minHeight = 52.dp,
                                    horizontalPadding = 20.dp,
                                    testTag = "shared_preview_listen_now",
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        tint = if (glass.isOledDark) OledBlack else Color.White,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.share_listen_now),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (glass.isOledDark) OledBlack else Color.White,
                                    )
                                }

                                LiquidPillButton(
                                    onClick = onSaveToDrive,
                                    enabled = manifest.items.isNotEmpty(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp),
                                    horizontalPadding = 20.dp,
                                    useBackdropBlur = false,
                                    testTag = "shared_preview_save_to_drive",
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CloudDownload,
                                        contentDescription = null,
                                        tint = glass.textPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.share_save_to_drive),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = glass.textPrimary,
                                    )
                                }
                            }
                        }

                        item(key = "shared_divider") {
                            HorizontalDivider(
                                color = glass.divider,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }

                        if (manifest.items.isEmpty()) {
                            item(key = "shared_empty") {
                                Text(
                                    text = stringResource(R.string.detail_empty_tracks),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = glass.textSecondary,
                                    modifier = Modifier.padding(vertical = 24.dp),
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = manifest.items,
                                key = { idx, item -> "shared_item_${idx}_${item.sourceFileId}" },
                            ) { index, item ->
                                val isActive = currentTrackId == "shared_${manifest.manifestFileId}_${item.sourceFileId}"
                                SharedTrackRow(
                                    index = index,
                                    item = item,
                                    isActive = isActive,
                                    isPlaying = isActive && isPlaying,
                                    onClick = { onListenNow(index) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SharedTrackRow(
    index: Int,
    item: SharedCollectionItem,
    isActive: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val badgeBg = if (isActive) {
        glass.textPrimary
    } else if (glass.isOledDark) {
        Color.White.copy(alpha = 0.09f)
    } else {
        Color.Black.copy(alpha = 0.06f)
    }
    val badgeFg = if (isActive) {
        if (glass.isOledDark) OledBlack else Color.White
    } else {
        glass.textSecondary
    }

    Row(
        modifier = Modifier
            .testTag("shared_track_row_$index")
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            if (isPlaying) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = badgeFg,
                    modifier = Modifier.size(19.dp),
                )
            } else {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = badgeFg,
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title.ifBlank { item.fileName },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                color = glass.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    append(item.artist.ifBlank { "Unknown Artist" })
                    if (item.album.isNotBlank()) {
                        append(" · ")
                        append(item.album)
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = glass.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (item.durationMs > 0L) {
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = formatTimecode(item.durationMs),
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = glass.textMuted,
            )
        }
    }
}
