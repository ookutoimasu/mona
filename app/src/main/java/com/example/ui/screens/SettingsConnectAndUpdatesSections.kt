package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.connect.MonaConnectUiState
import com.example.connect.defaultMonaDeviceName
import com.example.data.prefs.UserPreferences
import com.example.diagnostics.CrashReportStore
import com.example.ui.components.MonaLogoMark
import com.example.ui.components.formatFileSize
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidGlassSwitch
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack
import com.example.update.AppUpdateUiState
import com.example.update.DEFAULT_GITHUB_RELEASES_REPO
import com.example.update.GitHubReleaseInfo
import com.example.update.UpdateDownloadStatus

/**
 * Minimalist monochrome Settings -> Mona Connect section (0.9.1).
 * Uses built-in Firebase RTDB & automatic Google-account pairing under the hood.
 */
@Composable
fun MonaConnectSettingsSection(
    preferences: UserPreferences,
    connectState: MonaConnectUiState,
    onSaveDeviceName: (String) -> Unit,
    onSetConnectEnabled: (Boolean) -> Unit,
) {
    val glass = LocalMonoGlass.current
    val focusManager = LocalFocusManager.current
    val defaultName = remember { defaultMonaDeviceName() }
    val persistedName = preferences.monaConnectDeviceName.ifBlank { defaultName }
    var deviceNameInput by remember(persistedName) {
        mutableStateOf(persistedName)
    }
    var hadFocus by remember { mutableStateOf(false) }

    fun commitDeviceNameIfChanged() {
        val candidate = deviceNameInput.trim().ifBlank { defaultName }
        if (candidate != deviceNameInput) {
            deviceNameInput = candidate
        }
        if (candidate != persistedName) {
            onSaveDeviceName(candidate)
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = glass.textPrimary,
        unfocusedTextColor = glass.textPrimary,
        focusedBorderColor = glass.textPrimary.copy(alpha = 0.65f),
        unfocusedBorderColor = glass.divider,
        cursorColor = glass.textPrimary,
        focusedLabelColor = glass.textSecondary,
        unfocusedLabelColor = glass.textMuted,
        focusedPlaceholderColor = glass.textMuted,
        unfocusedPlaceholderColor = glass.textMuted,
    )

    val statusText = when {
        !preferences.monaConnectEnabled -> stringResource(R.string.settings_connect_status_off)
        !preferences.driveConnected -> stringResource(R.string.settings_connect_status_signin)
        connectState.discoveredPeers.isNotEmpty() -> stringResource(
            R.string.settings_connect_status_ready_peers,
            connectState.discoveredPeers.size,
        )
        else -> stringResource(R.string.settings_connect_status_ready)
    }
    val statusActive = preferences.monaConnectEnabled && preferences.driveConnected

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.settings_section_mona_connect).uppercase(),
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
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Single clean Device name input (auto-saves on Done or focus loss)
                OutlinedTextField(
                    value = deviceNameInput,
                    onValueChange = { deviceNameInput = it.take(48) },
                    label = { Text(stringResource(R.string.settings_connect_device_name)) },
                    placeholder = { Text(stringResource(R.string.settings_connect_device_name_placeholder)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            commitDeviceNameIfChanged()
                            focusManager.clearFocus()
                        },
                    ),
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier
                        .testTag("settings_connect_device_name_input")
                        .fillMaxWidth()
                        .onFocusChanged { state ->
                            if (state.isFocused) {
                                hadFocus = true
                            } else if (hadFocus) {
                                hadFocus = false
                                commitDeviceNameIfChanged()
                            }
                        },
                )

                HorizontalDivider(color = glass.divider)

                // Allow remote control toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_connect_allow_remote),
                            style = MaterialTheme.typography.titleSmall,
                            color = glass.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.settings_connect_allow_remote_subtitle_v2),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    LiquidGlassSwitch(
                        checked = preferences.monaConnectEnabled,
                        onCheckedChange = onSetConnectEnabled,
                        contentDescription = stringResource(R.string.settings_connect_allow_remote),
                        testTag = "settings_connect_enabled_switch",
                    )
                }

                // Compact status line
                Row(
                    modifier = Modifier
                        .testTag("settings_connect_status_row")
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (statusActive) glass.textPrimary else glass.textMuted.copy(alpha = 0.45f),
                            ),
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = if (statusActive) glass.textPrimary else glass.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Monochrome Settings -> About & Updates section (Iteration 5 Part B3).
 * Uses zero-permission Android DownloadManager + Open Releases link.
 */
@Composable
fun AboutAndUpdatesSettingsSection(
    preferences: UserPreferences,
    updateState: AppUpdateUiState,
    onCheckForUpdates: () -> Unit,
    onSetAutoCheckUpdates: (Boolean) -> Unit,
    onDownloadApk: (GitHubReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onOpenDownloads: () -> Unit,
    onSaveGithubRepo: (String) -> Unit,
    onOpenReleases: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val context = LocalContext.current
    var repoInput by remember(preferences.githubReleasesRepo) {
        mutableStateOf(preferences.githubReleasesRepo.ifBlank { DEFAULT_GITHUB_RELEASES_REPO })
    }
    var advancedExpanded by remember { mutableStateOf(false) }
    var lastCrashReport by remember { mutableStateOf(CrashReportStore.readReport(context)) }
    val copiedToastText = stringResource(R.string.settings_last_crash_copied)

    val cardFill = if (glass.isOledDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = glass.textPrimary,
        unfocusedTextColor = glass.textPrimary,
        focusedBorderColor = glass.textPrimary.copy(alpha = 0.65f),
        unfocusedBorderColor = glass.divider,
        cursorColor = glass.textPrimary,
        focusedLabelColor = glass.textSecondary,
        unfocusedLabelColor = glass.textMuted,
        focusedPlaceholderColor = glass.textMuted,
        unfocusedPlaceholderColor = glass.textMuted,
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.settings_section_about_updates).uppercase(),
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
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header with circular Mona vinyl logo + current version + Check button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MonaLogoMark(size = 40.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = glass.textPrimary,
                        )
                        Text(
                            text = stringResource(R.string.settings_version_format, updateState.currentVersion),
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = glass.textSecondary,
                        )
                    }
                    LiquidPillButton(
                        onClick = onCheckForUpdates,
                        enabled = !updateState.isChecking,
                        horizontalPadding = 14.dp,
                        useBackdropBlur = false,
                        testTag = "settings_check_updates_btn",
                    ) {
                        if (updateState.isChecking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.8.dp,
                                color = glass.textPrimary,
                                trackColor = glass.textPrimary.copy(alpha = 0.14f),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.settings_checking_updates),
                                style = MaterialTheme.typography.labelMedium,
                                color = glass.textPrimary,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = glass.textPrimary,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.settings_check_updates),
                                style = MaterialTheme.typography.labelMedium,
                                color = glass.textPrimary,
                            )
                        }
                    }
                }

                // Inline status hint (Up to date / Error)
                if (updateState.isUpToDate && updateState.availableRelease == null) {
                    Text(
                        text = stringResource(R.string.settings_update_up_to_date),
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.textSecondary,
                    )
                }
                if (!updateState.errorMessage.isNullOrBlank()) {
                    Text(
                        text = updateState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.textSecondary,
                    )
                }

                // Available Update Card
                val release = updateState.availableRelease
                AnimatedVisibility(
                    visible = release != null,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    if (release != null) {
                        Column(
                            modifier = Modifier
                                .testTag("settings_update_available_card")
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardFill)
                                .border(0.5.dp, glass.divider, RoundedCornerShape(18.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_update_available, release.versionTag),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = glass.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (release.assetSizeBytes > 0L) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = formatFileSize(release.assetSizeBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = glass.textSecondary,
                                    )
                                }
                            }

                            if (release.releaseNotes.isNotBlank()) {
                                Text(
                                    text = release.releaseNotes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = glass.textSecondary,
                                    maxLines = 8,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            when (updateState.downloadStatus) {
                                UpdateDownloadStatus.DOWNLOADING -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = stringResource(R.string.settings_update_downloading),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = glass.textPrimary,
                                            )
                                            val totalLabel = if (updateState.totalBytes > 0L) {
                                                "${formatFileSize(updateState.downloadedBytes)} / ${formatFileSize(updateState.totalBytes)}"
                                            } else {
                                                formatFileSize(updateState.downloadedBytes)
                                            }
                                            Text(
                                                text = totalLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = glass.textSecondary,
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { updateState.downloadProgressFraction },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(5.dp)
                                                .clip(RoundedCornerShape(999.dp)),
                                            color = glass.textPrimary,
                                            trackColor = glass.textPrimary.copy(alpha = 0.16f),
                                        )
                                        LiquidPillButton(
                                            onClick = onCancelDownload,
                                            modifier = Modifier.fillMaxWidth(),
                                            useBackdropBlur = false,
                                            testTag = "settings_update_cancel_btn",
                                        ) {
                                            Text(
                                                text = stringResource(R.string.settings_update_cancel),
                                                style = MaterialTheme.typography.labelLarge,
                                                color = glass.textPrimary,
                                            )
                                        }
                                    }
                                }
                                UpdateDownloadStatus.COMPLETED -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = stringResource(R.string.settings_update_download_complete_hint),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = glass.textPrimary,
                                        )
                                        LiquidInkButton(
                                            onClick = onOpenDownloads,
                                            modifier = Modifier.fillMaxWidth(),
                                            testTag = "settings_update_open_downloads_btn",
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.FolderOpen,
                                                contentDescription = null,
                                                tint = if (glass.isOledDark) OledBlack else Color.White,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = stringResource(R.string.settings_update_open_downloads),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (glass.isOledDark) OledBlack else Color.White,
                                            )
                                        }
                                    }
                                }
                                UpdateDownloadStatus.IDLE, UpdateDownloadStatus.FAILED -> {
                                    LiquidInkButton(
                                        onClick = { onDownloadApk(release) },
                                        modifier = Modifier.fillMaxWidth(),
                                        testTag = "settings_update_download_btn",
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Download,
                                            contentDescription = null,
                                            tint = if (glass.isOledDark) OledBlack else Color.White,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "${stringResource(R.string.settings_update_download_apk)} (${release.versionTag})",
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

                HorizontalDivider(color = glass.divider)

                // Auto-check toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_auto_check_updates),
                            style = MaterialTheme.typography.titleSmall,
                            color = glass.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.settings_auto_check_updates_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    LiquidGlassSwitch(
                        checked = preferences.autoCheckUpdates,
                        onCheckedChange = onSetAutoCheckUpdates,
                        contentDescription = stringResource(R.string.settings_auto_check_updates),
                        testTag = "settings_auto_check_updates_switch",
                    )
                }

                HorizontalDivider(color = glass.divider)

                // Collapsible Advanced (GitHub repository + Open Releases)
                Row(
                    modifier = Modifier
                        .testTag("settings_updates_advanced_toggle")
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { advancedExpanded = !advancedExpanded }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.settings_connect_advanced),
                        style = MaterialTheme.typography.titleSmall,
                        color = glass.textPrimary,
                    )
                    Icon(
                        imageVector = if (advancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = glass.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                AnimatedVisibility(
                    visible = advancedExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = repoInput,
                                onValueChange = { repoInput = it.trim() },
                                label = { Text(stringResource(R.string.settings_update_repo_label)) },
                                placeholder = { Text(stringResource(R.string.settings_update_repo_placeholder)) },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = fieldColors,
                                modifier = Modifier
                                    .testTag("settings_update_repo_input")
                                    .weight(1f),
                            )
                            LiquidPillButton(
                                onClick = { onSaveGithubRepo(repoInput) },
                                horizontalPadding = 14.dp,
                                useBackdropBlur = false,
                                testTag = "settings_update_save_repo_btn",
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_connect_save),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = glass.textPrimary,
                                )
                            }
                        }

                        LiquidPillButton(
                            onClick = onOpenReleases,
                            modifier = Modifier.fillMaxWidth(),
                            useBackdropBlur = false,
                            testTag = "settings_open_releases_btn",
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                tint = glass.textPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.settings_update_open_releases),
                                style = MaterialTheme.typography.labelLarge,
                                color = glass.textPrimary,
                            )
                        }
                    }
                }

                // Conditional Last crash report row (strictly hidden when no crash file exists)
                val crashText = lastCrashReport
                if (!crashText.isNullOrBlank()) {
                    HorizontalDivider(color = glass.divider)
                    Row(
                        modifier = Modifier
                            .testTag("settings_last_crash_row")
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_last_crash_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = glass.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(R.string.settings_last_crash_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = glass.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        LiquidPillButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Mona Crash Log", crashText))
                                Toast.makeText(context, copiedToastText, Toast.LENGTH_SHORT).show()
                            },
                            horizontalPadding = 12.dp,
                            useBackdropBlur = false,
                            testTag = "settings_crash_copy_btn",
                        ) {
                            Text(
                                text = stringResource(R.string.settings_last_crash_copy),
                                style = MaterialTheme.typography.labelMedium,
                                color = glass.textPrimary,
                            )
                        }
                        LiquidPillButton(
                            onClick = {
                                CrashReportStore.clearReport(context)
                                lastCrashReport = null
                            },
                            horizontalPadding = 12.dp,
                            useBackdropBlur = false,
                            testTag = "settings_crash_clear_btn",
                        ) {
                            Text(
                                text = stringResource(R.string.settings_last_crash_clear),
                                style = MaterialTheme.typography.labelMedium,
                                color = glass.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}
