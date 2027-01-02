package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.connect.MonaConnectUiState
import com.example.data.drive.DriveSyncProgress
import com.example.data.prefs.UserPreferences
import com.example.data.repo.StorageStats
import com.example.playback.SleepTimerOption
import com.example.playback.SleepTimerState
import com.example.update.AppUpdateUiState
import com.example.update.GitHubReleaseInfo
import com.example.ui.components.formatFileSize
import com.example.ui.components.formatSleepRemaining
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidGlassSwitch
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.designsystem.MonoConfirmationDialog
import com.example.ui.designsystem.MonoSegmentedTabs
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.LocalThemeTransitionController
import com.example.ui.theme.OledBlack

/**
 * Full Monochrome Optical Liquid Glass Settings screen (B6):
 * Appearance · Library & Import · Playback (Smooth fade, Crossfade, Offline, Sleep timer) · Storage.
 */
@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    sleepTimerState: SleepTimerState,
    storageStats: StorageStats,
    connectState: MonaConnectUiState,
    updateState: AppUpdateUiState,
    driveSyncProgress: DriveSyncProgress = DriveSyncProgress(),
    activeLanguageLabel: String = "",
    bottomPadding: Dp,
    onBack: () -> Unit,
    onSetOledDark: (Boolean) -> Unit,
    onSetMonochromeCovers: (Boolean) -> Unit,
    onSetShowIncompleteAlbums: (Boolean) -> Unit = {},
    onOpenLanguagePicker: () -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onRescanGoogleDrive: () -> Unit,
    onOpenMonaLoaderGuide: () -> Unit,
    onOpenGoogleDrive: () -> Unit,
    onSetSmoothFade: (Boolean) -> Unit,
    onSetRestartTrackOnPrevious: (Boolean) -> Unit = {},
    onSetCrossfadeSeconds: (Int) -> Unit,
    onToggleOfflineOnly: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onSaveConnectDeviceName: (String) -> Unit,
    onSetConnectEnabled: (Boolean) -> Unit,
    onSaveConnectFirebaseUrl: (String) -> Unit,
    onSaveConnectCode: (String) -> Unit,
    onCopiedFeedback: (String) -> Unit,
    onCheckForUpdates: () -> Unit,
    onSetAutoCheckUpdates: (Boolean) -> Unit,
    onDownloadUpdateApk: (GitHubReleaseInfo) -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onOpenUpdateDownloads: () -> Unit,
    onSaveGithubRepo: (String) -> Unit,
    onOpenReleasesPage: () -> Unit,
    onRemoveAllDownloads: () -> Unit,
    onClearCoversAndLyricsCache: () -> Unit,
    onResetLibrary: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val glass = LocalMonoGlass.current
    var showResetConfirm by remember { mutableStateOf(false) }
    var showRemoveDownloadsConfirm by remember { mutableStateOf(false) }

    val sleepSummary = when (sleepTimerState.option) {
        SleepTimerOption.OFF -> stringResource(R.string.sleep_timer_off)
        SleepTimerOption.END_OF_TRACK -> stringResource(R.string.sleep_timer_end_of_track)
        else -> formatSleepRemaining(sleepTimerState.remainingMs)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .testTag("settings_screen")
                .fillMaxSize()
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
            contentPadding = PaddingValues(
                top = 8.dp,
                bottom = bottomPadding,
                start = 16.dp,
                end = 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            item(key = "settings_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactIconButton(
                        onClick = onBack,
                        contentDescription = stringResource(R.string.action_back),
                        testTag = "settings_back_button",
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = glass.textPrimary,
                    )
                }
            }

            // 1. APPEARANCE
            item(key = "section_appearance") {
                SettingsGlassSection(title = stringResource(R.string.settings_section_appearance)) {
                    Text(
                        text = stringResource(R.string.settings_theme_label),
                        style = MaterialTheme.typography.titleSmall,
                        color = glass.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val themeTransition = LocalThemeTransitionController.current
                    var themeTabsBounds by remember { mutableStateOf<Rect?>(null) }

                    MonoSegmentedTabs(
                        tabs = listOf(
                            stringResource(R.string.settings_theme_white_studio),
                            stringResource(R.string.settings_theme_oled_black),
                        ),
                        selectedIndex = if (preferences.isOledDark) 1 else 0,
                        onSelect = { idx ->
                            val targetDark = idx == 1
                            if (themeTransition != null) {
                                val origin = themeTabsBounds?.let { rect ->
                                    val tabCenterX = rect.left + rect.width * (if (idx == 0) 0.25f else 0.75f)
                                    Offset(tabCenterX, rect.center.y)
                                }
                                themeTransition.requestThemeChange(targetDark, origin)
                            } else {
                                onSetOledDark(targetDark)
                            }
                        },
                        modifier = Modifier.onGloballyPositioned { coords ->
                            themeTabsBounds = coords.boundsInRoot()
                        },
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = glass.divider)
                    SettingsSwitchRow(
                        title = stringResource(R.string.action_monochrome_covers),
                        subtitle = stringResource(R.string.settings_monochrome_subtitle),
                        checked = preferences.monochromeCovers,
                        onCheckedChange = onSetMonochromeCovers,
                        testTag = "settings_monochrome_switch",
                    )
                    HorizontalDivider(color = glass.divider)
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_show_incomplete_albums),
                        subtitle = stringResource(R.string.settings_show_incomplete_albums_subtitle),
                        checked = preferences.showIncompleteAlbums,
                        onCheckedChange = onSetShowIncompleteAlbums,
                        testTag = "settings_show_incomplete_albums_switch",
                    )
                    HorizontalDivider(color = glass.divider)
                    SettingsActionRow(
                        icon = Icons.Outlined.Language,
                        title = stringResource(R.string.settings_language),
                        subtitle = activeLanguageLabel.ifBlank { stringResource(R.string.language_system_default) },
                        testTag = "settings_language_row",
                        onClick = onOpenLanguagePicker,
                    )
                }
            }

            // 2. LIBRARY & IMPORT (0.9.5 exact order)
            item(key = "section_library") {
                val rescanSubtitle = when {
                    driveSyncProgress.isSyncing -> driveSyncProgress.statusText.ifBlank {
                        stringResource(R.string.settings_rescan_drive_syncing)
                    }
                    preferences.driveConnected -> stringResource(R.string.settings_rescan_drive_subtitle)
                    else -> stringResource(R.string.settings_rescan_drive_connect_subtitle)
                }
                SettingsGlassSection(title = stringResource(R.string.settings_section_library)) {
                    SettingsActionRow(
                        icon = Icons.Outlined.CloudQueue,
                        title = stringResource(R.string.settings_google_drive),
                        subtitle = if (preferences.driveConnected) {
                            preferences.driveAccountEmail.ifBlank {
                                "Google Drive / ${preferences.driveRootFolderName.ifBlank { "Music" }}"
                            }
                        } else {
                            stringResource(R.string.settings_google_drive_disconnected)
                        },
                        trailingText = if (preferences.driveConnected) stringResource(R.string.drive_status_connected) else null,
                        enabled = true,
                        testTag = "settings_google_drive",
                        onClick = onOpenGoogleDrive,
                    )
                    HorizontalDivider(color = glass.divider)
                    SettingsActionRow(
                        icon = Icons.Rounded.Refresh,
                        title = stringResource(R.string.settings_rescan_drive),
                        subtitle = rescanSubtitle,
                        enabled = !driveSyncProgress.isSyncing,
                        testTag = "settings_rescan_drive",
                        onClick = onRescanGoogleDrive,
                    )
                    HorizontalDivider(color = glass.divider)
                    SettingsActionRow(
                        icon = Icons.Rounded.Terminal,
                        title = stringResource(R.string.settings_mona_loader_guide),
                        subtitle = stringResource(R.string.settings_mona_loader_guide_subtitle),
                        testTag = "settings_mona_loader_guide",
                        onClick = onOpenMonaLoaderGuide,
                    )
                    HorizontalDivider(color = glass.divider)
                    SettingsActionRow(
                        icon = Icons.Rounded.AudioFile,
                        title = stringResource(R.string.action_import_files),
                        subtitle = stringResource(R.string.library_import_files_subtitle),
                        testTag = "settings_import_files",
                        onClick = onImportFiles,
                    )
                    HorizontalDivider(color = glass.divider)
                    SettingsActionRow(
                        icon = Icons.Rounded.FolderOpen,
                        title = stringResource(R.string.action_import_folder),
                        subtitle = stringResource(R.string.library_import_folder_subtitle),
                        testTag = "settings_import_folder",
                        onClick = onImportFolder,
                    )
                }
            }

            // 3. PLAYBACK
            item(key = "section_playback") {
                SettingsGlassSection(title = stringResource(R.string.settings_section_playback)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_smooth_fade),
                        subtitle = stringResource(R.string.settings_smooth_fade_subtitle),
                        checked = preferences.smoothFadeEnabled,
                        onCheckedChange = onSetSmoothFade,
                        testTag = "settings_smooth_fade_switch",
                    )
                    HorizontalDivider(color = glass.divider)
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_restart_track_on_previous),
                        subtitle = stringResource(R.string.settings_restart_track_on_previous_subtitle),
                        checked = preferences.restartTrackOnPrevious,
                        onCheckedChange = onSetRestartTrackOnPrevious,
                        testTag = "settings_restart_on_previous_switch",
                    )
                    HorizontalDivider(color = glass.divider)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_crossfade),
                            style = MaterialTheme.typography.titleSmall,
                            color = glass.textPrimary,
                        )
                        Text(
                            text = stringResource(R.string.settings_crossfade_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.textSecondary,
                        )
                        val offLabel = stringResource(R.string.settings_crossfade_off)
                        val options = listOf(0 to offLabel, 1 to "1s", 2 to "2s", 3 to "3s", 5 to "5s")
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(options, key = { it.first }) { (sec, label) ->
                                FilterGlassChip(
                                    label = label,
                                    selected = preferences.crossfadeSeconds == sec,
                                    testTag = "settings_crossfade_${sec}s",
                                    onClick = { onSetCrossfadeSeconds(sec) },
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = glass.divider)
                    SettingsSwitchRow(
                        title = stringResource(R.string.action_offline_toggle),
                        subtitle = stringResource(R.string.settings_offline_subtitle),
                        checked = preferences.offlineOnly,
                        onCheckedChange = { onToggleOfflineOnly() },
                        testTag = "settings_offline_switch",
                    )
                    HorizontalDivider(color = glass.divider)
                    SettingsActionRow(
                        icon = Icons.Outlined.Bedtime,
                        title = stringResource(R.string.sleep_timer_title),
                        subtitle = sleepSummary,
                        testTag = "settings_sleep_timer",
                        onClick = onOpenSleepTimer,
                    )
                }
            }

            // 4. MONA CONNECT (Phone <-> Phone / Tablet)
            item(key = "section_mona_connect") {
                MonaConnectSettingsSection(
                    preferences = preferences,
                    connectState = connectState,
                    onSaveDeviceName = onSaveConnectDeviceName,
                    onSetConnectEnabled = onSetConnectEnabled,
                )
            }

            // 5. STORAGE
            item(key = "section_storage") {
                SettingsGlassSection(title = stringResource(R.string.settings_section_storage)) {
                    StorageStatRow(
                        label = stringResource(R.string.settings_storage_offline_downloads),
                        value = formatFileSize(storageStats.offlineDownloadsBytes),
                    )
                    StorageStatRow(
                        label = stringResource(R.string.settings_storage_covers_lyrics),
                        value = formatFileSize(storageStats.coversAndLyricsCacheBytes),
                    )
                    StorageStatRow(
                        label = stringResource(R.string.settings_storage_db),
                        value = formatFileSize(storageStats.databaseBytes),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(color = glass.divider)
                    SettingsActionRow(
                        icon = Icons.Outlined.DownloadDone,
                        title = stringResource(R.string.settings_remove_all_downloads),
                        subtitle = formatFileSize(storageStats.offlineDownloadsBytes),
                        testTag = "settings_remove_all_downloads",
                        onClick = { showRemoveDownloadsConfirm = true },
                    )
                    HorizontalDivider(color = glass.divider)
                    SettingsActionRow(
                        icon = Icons.Outlined.CleaningServices,
                        title = stringResource(R.string.settings_clear_covers_lyrics),
                        subtitle = formatFileSize(storageStats.coversAndLyricsCacheBytes),
                        testTag = "settings_clear_covers_lyrics",
                        onClick = onClearCoversAndLyricsCache,
                    )
                    HorizontalDivider(color = glass.divider)
                    SettingsActionRow(
                        icon = Icons.Outlined.DeleteForever,
                        title = stringResource(R.string.settings_reset_library),
                        subtitle = stringResource(R.string.settings_reset_library_subtitle),
                        testTag = "settings_reset_library",
                        onClick = { showResetConfirm = true },
                    )
                }
            }

            // 6. ABOUT & UPDATES (GitHub Releases via DownloadManager)
            item(key = "section_about_updates") {
                AboutAndUpdatesSettingsSection(
                    preferences = preferences,
                    updateState = updateState,
                    onCheckForUpdates = onCheckForUpdates,
                    onSetAutoCheckUpdates = onSetAutoCheckUpdates,
                    onDownloadApk = onDownloadUpdateApk,
                    onCancelDownload = onCancelUpdateDownload,
                    onOpenDownloads = onOpenUpdateDownloads,
                    onSaveGithubRepo = onSaveGithubRepo,
                    onOpenReleases = onOpenReleasesPage,
                )
            }
        }

        // High-contrast confirmation dialog for Remove all downloads
        if (showRemoveDownloadsConfirm) {
            MonoConfirmationDialog(
                title = stringResource(R.string.settings_remove_downloads_confirm_title),
                body = stringResource(R.string.settings_remove_downloads_confirm_body),
                confirmLabel = stringResource(R.string.action_remove),
                cancelLabel = stringResource(R.string.action_cancel),
                onConfirm = {
                    showRemoveDownloadsConfirm = false
                    onRemoveAllDownloads()
                },
                onDismiss = { showRemoveDownloadsConfirm = false },
                dialogTestTag = "remove_downloads_dialog",
                cancelTestTag = "remove_downloads_cancel_btn",
                confirmTestTag = "remove_downloads_confirm_btn",
                useBackdropBlur = false,
            )
        }

        // High-contrast confirmation dialog for Reset library
        if (showResetConfirm) {
            MonoConfirmationDialog(
                title = stringResource(R.string.settings_reset_confirm_title),
                body = stringResource(R.string.settings_reset_confirm_body),
                confirmLabel = stringResource(R.string.action_reset),
                cancelLabel = stringResource(R.string.action_cancel),
                onConfirm = {
                    showResetConfirm = false
                    onResetLibrary()
                },
                onDismiss = { showResetConfirm = false },
                dialogTestTag = "reset_library_dialog",
                cancelTestTag = "reset_cancel_btn",
                confirmTestTag = "reset_confirm_btn",
                useBackdropBlur = false,
            )
        }
    }
}

@Composable
private fun SettingsGlassSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = LocalMonoGlass.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = glass.textMuted,
            modifier = Modifier.padding(start = 6.dp),
        )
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
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    val glass = LocalMonoGlass.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = glass.textPrimary,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = glass.textSecondary,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        LiquidGlassSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            contentDescription = title,
            testTag = testTag,
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit,
    trailingText: String? = null,
    enabled: Boolean = true,
) {
    val glass = LocalMonoGlass.current
    Row(
        modifier = Modifier
            .testTag(testTag)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) glass.textPrimary else glass.textMuted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) glass.textPrimary else glass.textMuted,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = glass.textSecondary,
            )
        }
        if (trailingText != null) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.labelMedium,
                color = glass.textMuted,
            )
        } else if (enabled) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = glass.textMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun StorageStatRow(
    label: String,
    value: String,
) {
    val glass = LocalMonoGlass.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = glass.textSecondary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = glass.textPrimary,
        )
    }
}
