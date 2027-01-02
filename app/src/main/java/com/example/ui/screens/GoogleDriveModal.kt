package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.drive.DriveFolderItem
import com.example.data.drive.DriveSyncProgress
import com.example.data.drive.GoogleDriveAuthManager
import com.example.data.prefs.UserPreferences
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.designsystem.StudioCanvasBackground
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Monochrome Optical Liquid Glass Google Drive Connection & Sync Modal (Iteration 3 Part B).
 */
@Composable
fun GoogleDriveModal(
    preferences: UserPreferences,
    syncProgress: DriveSyncProgress,
    driveFolders: List<DriveFolderItem>,
    driveFoldersLoading: Boolean,
    authError: String?,
    onClose: () -> Unit,
    onSaveClientId: (String) -> Unit,
    onSignIn: (Context, String) -> Unit,
    onSignOut: () -> Unit,
    onLoadFolders: (parentId: String) -> Unit,
    onSelectRootFolder: (DriveFolderItem) -> Unit,
    onSyncWithDrive: () -> Unit,
    onLoadLibraryFromDrive: () -> Unit,
    onFullRescanDrive: () -> Unit = {},
    onCopiedFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current
    val context = LocalContext.current
    var showFolderPicker by remember { mutableStateOf(false) }

    BackHandler {
        if (showFolderPicker) {
            showFolderPicker = false
        } else {
            onClose()
        }
    }

    val apkSha1 = remember(context) {
        GoogleDriveAuthManager.computeApkSha1Fingerprint(context)
    }

    var clientIdInput by remember(preferences.driveOAuthClientId) {
        mutableStateOf(preferences.driveOAuthClientId)
    }
    var advancedExpanded by remember { mutableStateOf(false) }

    // Breadcrumb stack for Drive Folder Picker
    val folderStack = remember {
        mutableStateListOf(DriveFolderItem(id = "root", name = "My Drive"))
    }

    LaunchedEffect(showFolderPicker, folderStack.size) {
        if (showFolderPicker && preferences.driveConnected) {
            val currentParent = folderStack.lastOrNull()?.id ?: "root"
            onLoadFolders(currentParent)
        }
    }

    Box(
        modifier = modifier
            .testTag("google_drive_modal")
            .fillMaxSize()
            .clickable(enabled = false, onClick = {}),
        contentAlignment = Alignment.TopCenter,
    ) {
        StudioCanvasBackground(modifier = Modifier.fillMaxSize()) {}

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showFolderPicker) {
                    CompactIconButton(
                        onClick = {
                            if (folderStack.size > 1) {
                                folderStack.removeAt(folderStack.lastIndex)
                            } else {
                                showFolderPicker = false
                            }
                        },
                        contentDescription = stringResource(R.string.action_back),
                        testTag = "drive_picker_back",
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = glass.textPrimary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(8.dp))
                }

                Text(
                    text = if (showFolderPicker) {
                        stringResource(R.string.drive_choose_folder)
                    } else {
                        stringResource(R.string.settings_google_drive)
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = glass.textPrimary,
                    modifier = Modifier.weight(1f),
                )

                CompactIconButton(
                    onClick = onClose,
                    contentDescription = stringResource(R.string.action_close),
                    testTag = "drive_modal_close",
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = glass.textPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            if (showFolderPicker && preferences.driveConnected) {
                DriveFolderPickerContent(
                    folderStack = folderStack,
                    folders = driveFolders,
                    isLoading = driveFoldersLoading,
                    selectedFolderId = preferences.driveRootFolderId.ifBlank { "root" },
                    onNavigateInto = { folder -> folderStack.add(folder) },
                    onSelectCurrentFolder = {
                        val target = folderStack.lastOrNull() ?: DriveFolderItem("root", "My Drive")
                        onSelectRootFolder(target)
                        showFolderPicker = false
                    },
                    onSelectFolder = { folder ->
                        onSelectRootFolder(folder)
                        showFolderPicker = false
                    },
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (!preferences.driveConnected) {
                        DisconnectedDriveSection(
                            clientIdInput = clientIdInput,
                            onClientIdChange = {
                                clientIdInput = it
                                onSaveClientId(it)
                            },
                            advancedExpanded = advancedExpanded,
                            onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                            apkSha1 = apkSha1,
                            authError = authError,
                            onCopy = { label, value ->
                                copyToClipboard(context, label, value)
                                onCopiedFeedback("$label copied")
                            },
                            onSignIn = { onSignIn(context, clientIdInput) },
                        )
                    } else {
                        ConnectedDriveSection(
                            preferences = preferences,
                            syncProgress = syncProgress,
                            authError = authError,
                            onSignOut = onSignOut,
                            onOpenFolderPicker = {
                                folderStack.clear()
                                folderStack.add(DriveFolderItem("root", "My Drive"))
                                showFolderPicker = true
                            },
                            onOpenInDriveWeb = {
                                val folderId = preferences.driveRootFolderId
                                val url = if (folderId.isNotBlank() && folderId != "root") {
                                    "https://drive.google.com/drive/folders/$folderId"
                                } else {
                                    "https://drive.google.com/drive/my-drive"
                                }
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        },
                                    )
                                }
                            },
                            onSyncWithDrive = onSyncWithDrive,
                            onLoadLibraryFromDrive = onLoadLibraryFromDrive,
                            onFullRescanDrive = onFullRescanDrive,
                        )
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun DisconnectedDriveSection(
    clientIdInput: String,
    onClientIdChange: (String) -> Unit,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    apkSha1: String,
    authError: String?,
    onCopy: (label: String, value: String) -> Unit,
    onSignIn: () -> Unit,
) {
    val glass = LocalMonoGlass.current

    // Clean, minimal 2-click connect card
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
                .padding(horizontal = 22.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (glass.isOledDark) Color.White else Color(0xFF111111)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudQueue,
                    contentDescription = null,
                    tint = if (glass.isOledDark) OledBlack else Color.White,
                    modifier = Modifier.size(30.dp),
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.drive_connect_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = glass.textPrimary,
                )
                Text(
                    text = stringResource(R.string.drive_connect_subtitle),
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                    color = glass.textSecondary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }

            if (!authError.isNullOrBlank()) {
                Text(
                    text = authError,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.testTag("drive_auth_error"),
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            LiquidInkButton(
                onClick = onSignIn,
                enabled = true,
                modifier = Modifier.fillMaxWidth(),
                minHeight = 52.dp,
                testTag = "drive_sign_in_button",
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudQueue,
                    contentDescription = null,
                    tint = if (glass.isOledDark) OledBlack else Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.drive_sign_in_google),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (glass.isOledDark) OledBlack else Color.White,
                )
            }
        }
    }

    // Subtle collapsed-by-default Advanced section (custom Client ID + Setup guide)
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        cornerRadius = 22.dp,
        level = GlassLevel.Base,
        useBackdropBlur = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier
                    .testTag("drive_advanced_toggle")
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onToggleAdvanced)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = null,
                    tint = glass.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.drive_advanced_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = glass.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (advancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = glass.textMuted,
                    modifier = Modifier.size(20.dp),
                )
            }

            AnimatedVisibility(visible = advancedExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HorizontalDivider(color = glass.divider)

                    // Optional custom OAuth Client ID override
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.drive_client_id_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = glass.textPrimary,
                        )
                        Text(
                            text = stringResource(R.string.drive_custom_client_id_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.textMuted,
                        )
                    }

                    val fieldBg = if (glass.isOledDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
                    val fieldBorder = if (glass.isOledDark) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.10f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(fieldBg)
                            .border(0.75.dp, fieldBorder, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                    ) {
                        if (clientIdInput.isEmpty()) {
                            Text(
                                text = stringResource(R.string.drive_client_id_placeholder),
                                style = MaterialTheme.typography.bodyMedium,
                                color = glass.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = clientIdInput,
                            onValueChange = onClientIdChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = glass.textPrimary,
                                fontSize = 13.sp,
                            ),
                            cursorBrush = SolidColor(glass.textPrimary),
                            modifier = Modifier
                                .testTag("drive_client_id_input")
                                .fillMaxWidth(),
                        )
                    }

                    HorizontalDivider(color = glass.divider)

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = glass.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.drive_setup_guide_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = glass.textPrimary,
                        )
                    }

                    Text(
                        text = stringResource(R.string.drive_setup_steps),
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                        color = glass.textSecondary,
                    )

                    val calloutBg = if (glass.isOledDark) {
                        Color.White.copy(alpha = 0.08f)
                    } else {
                        Color.Black.copy(alpha = 0.05f)
                    }
                    val calloutBorder = if (glass.isOledDark) {
                        Color.White.copy(alpha = 0.20f)
                    } else {
                        Color.Black.copy(alpha = 0.12f)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(calloutBg)
                            .border(0.75.dp, calloutBorder, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.drive_setup_custom_uri_reminder),
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                            fontWeight = FontWeight.Medium,
                            color = glass.textPrimary,
                        )
                    }

                    CopyableMonoField(
                        label = stringResource(R.string.drive_field_package_name),
                        value = GoogleDriveAuthManager.APP_PACKAGE_SCHEME,
                        testTag = "drive_copy_package",
                        onCopy = { onCopy("Package name", GoogleDriveAuthManager.APP_PACKAGE_SCHEME) },
                    )

                    CopyableMonoField(
                        label = stringResource(R.string.drive_field_sha1),
                        value = apkSha1,
                        testTag = "drive_copy_sha1",
                        onCopy = { onCopy("SHA-1 fingerprint", apkSha1) },
                    )

                    CopyableMonoField(
                        label = stringResource(R.string.drive_field_redirect_uri),
                        value = GoogleDriveAuthManager.REDIRECT_URI,
                        testTag = "drive_copy_redirect",
                        onCopy = { onCopy("Redirect URI", GoogleDriveAuthManager.REDIRECT_URI) },
                    )

                    CopyableMonoField(
                        label = stringResource(R.string.drive_field_scopes),
                        value = GoogleDriveAuthManager.SCOPE_DRIVE,
                        testTag = "drive_copy_scopes",
                        onCopy = {
                            onCopy(
                                "OAuth scopes",
                                GoogleDriveAuthManager.SCOPE_DRIVE,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CopyableMonoField(
    label: String,
    value: String,
    testTag: String,
    onCopy: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val bg = if (glass.isOledDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = glass.textMuted,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(bg)
                .padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontFeatureSettings = "tnum",
                ),
                color = glass.textPrimary,
                modifier = Modifier.weight(1f),
            )
            CompactIconButton(
                onClick = onCopy,
                contentDescription = stringResource(R.string.action_copy),
                testTag = testTag,
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.action_copy),
                    tint = glass.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun ConnectedDriveSection(
    preferences: UserPreferences,
    syncProgress: DriveSyncProgress,
    authError: String?,
    onSignOut: () -> Unit,
    onOpenFolderPicker: () -> Unit,
    onOpenInDriveWeb: () -> Unit,
    onSyncWithDrive: () -> Unit,
    onLoadLibraryFromDrive: () -> Unit,
    onFullRescanDrive: () -> Unit = {},
) {
    val glass = LocalMonoGlass.current
    val displayName = preferences.driveAccountName.ifBlank { "Google Account" }
    val email = preferences.driveAccountEmail
    val initial = (displayName.firstOrNull() ?: email.firstOrNull() ?: 'G').uppercaseChar().toString()
    val folderName = preferences.driveRootFolderName.ifBlank { "Music" }
    val lastSyncLabel = remember(preferences.driveLastSyncAt) {
        if (preferences.driveLastSyncAt <= 0L) {
            "Not synced yet"
        } else {
            val fmt = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
            "Last synced ${fmt.format(Date(preferences.driveLastSyncAt))}"
        }
    }

    // Account card
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        cornerRadius = 24.dp,
        level = GlassLevel.Base,
        useBackdropBlur = false,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val avatarContext = LocalContext.current
            val photoUrl = preferences.driveAccountPhotoUrl
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (glass.isOledDark) Color.White else Color(0xFF111111)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (glass.isOledDark) OledBlack else Color.White,
                )
                if (photoUrl.isNotBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(avatarContext)
                            .data(photoUrl)
                            .crossfade(true)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .build(),
                        contentDescription = displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .testTag("drive_account_avatar")
                            .fillMaxSize()
                            .clip(CircleShape),
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = glass.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (email.isNotBlank()) {
                    Text(
                        text = email,
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            CompactIconButton(
                onClick = onSignOut,
                contentDescription = stringResource(R.string.drive_sign_out),
                testTag = "drive_sign_out_button",
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                    contentDescription = stringResource(R.string.drive_sign_out),
                    tint = glass.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }

    // Root Folder Card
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
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.drive_music_folder_label).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = glass.textMuted,
            )

            Row(
                modifier = Modifier
                    .testTag("drive_choose_folder_row")
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onOpenFolderPicker)
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Folder,
                    contentDescription = null,
                    tint = glass.textPrimary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Google Drive / $folderName",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = glass.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.drive_change_folder_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.textSecondary,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = glass.textMuted,
                    modifier = Modifier.size(20.dp),
                )
            }

            HorizontalDivider(color = glass.divider)

            Row(
                modifier = Modifier
                    .testTag("drive_open_in_drive_row")
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onOpenInDriveWeb)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    tint = glass.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.drive_open_in_google_drive),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = glass.textPrimary,
                )
            }
        }
    }

    // Sync Actions & Live Progress Card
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
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.drive_library_sync_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = glass.textPrimary,
                )
                Text(
                    text = lastSyncLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = glass.textMuted,
                )
            }

            if (syncProgress.isSyncing) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = syncProgress.statusText.ifBlank { "Syncing…" },
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (syncProgress.total > 0) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${syncProgress.processed}/${syncProgress.total}",
                                style = MaterialTheme.typography.labelSmall,
                                color = glass.textSecondary,
                            )
                        }
                    }
                    if (syncProgress.total > 0) {
                        LinearProgressIndicator(
                            progress = {
                                (syncProgress.processed.toFloat() / syncProgress.total.toFloat()).coerceIn(0f, 1f)
                            },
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

            if (!authError.isNullOrBlank()) {
                Text(
                    text = authError,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            LiquidInkButton(
                onClick = onSyncWithDrive,
                enabled = !syncProgress.isSyncing,
                modifier = Modifier.fillMaxWidth(),
                minHeight = 50.dp,
                testTag = "drive_sync_button",
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = null,
                    tint = if (glass.isOledDark) OledBlack else Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.drive_sync_action),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (glass.isOledDark) OledBlack else Color.White,
                )
            }

            LiquidPillButton(
                onClick = onLoadLibraryFromDrive,
                enabled = !syncProgress.isSyncing,
                modifier = Modifier.fillMaxWidth(),
                useBackdropBlur = false,
                testTag = "drive_load_library_button",
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudDownload,
                    contentDescription = null,
                    tint = glass.textPrimary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.drive_load_library_action),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = glass.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            LiquidPillButton(
                onClick = onFullRescanDrive,
                enabled = !syncProgress.isSyncing,
                modifier = Modifier.fillMaxWidth(),
                useBackdropBlur = false,
                testTag = "drive_full_rescan_button",
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = null,
                    tint = glass.textSecondary,
                    modifier = Modifier.size(17.dp),
                )
                Text(
                    text = stringResource(R.string.drive_full_rescan),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = glass.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Text(
                text = stringResource(R.string.drive_sync_explanation),
                style = MaterialTheme.typography.bodySmall,
                color = glass.textMuted,
            )
        }
    }
}

@Composable
private fun DriveFolderPickerContent(
    folderStack: List<DriveFolderItem>,
    folders: List<DriveFolderItem>,
    isLoading: Boolean,
    selectedFolderId: String,
    onNavigateInto: (DriveFolderItem) -> Unit,
    onSelectCurrentFolder: () -> Unit,
    onSelectFolder: (DriveFolderItem) -> Unit,
) {
    val glass = LocalMonoGlass.current
    val currentBreadcrumb = folderStack.joinToString(" / ") { it.name }
    val currentFolder = folderStack.lastOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = currentBreadcrumb,
            style = MaterialTheme.typography.labelLarge,
            color = glass.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        LiquidInkButton(
            onClick = onSelectCurrentFolder,
            modifier = Modifier.fillMaxWidth(),
            minHeight = 48.dp,
            testTag = "drive_picker_select_current",
        ) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = if (glass.isOledDark) OledBlack else Color.White,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "Use \"${currentFolder?.name ?: "My Drive"}\"",
                style = MaterialTheme.typography.labelLarge,
                color = if (glass.isOledDark) OledBlack else Color.White,
            )
        }

        LiquidGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(24.dp),
            cornerRadius = 24.dp,
            level = GlassLevel.Base,
            useBackdropBlur = false,
        ) {
            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 2.5.dp,
                        color = glass.textPrimary,
                        trackColor = glass.textPrimary.copy(alpha = 0.16f),
                    )
                }
            } else if (folders.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.drive_no_subfolders),
                        style = MaterialTheme.typography.bodyMedium,
                        color = glass.textSecondary,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                ) {
                    folders.forEachIndexed { idx, folder ->
                        val isSelected = folder.id == selectedFolderId
                        Row(
                            modifier = Modifier
                                .testTag("drive_folder_item_${folder.id}")
                                .fillMaxWidth()
                                .clickable { onNavigateInto(folder) }
                                .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Folder,
                                contentDescription = null,
                                tint = glass.textPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = folder.name,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = glass.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            CompactIconButton(
                                onClick = { onSelectFolder(folder) },
                                contentDescription = stringResource(R.string.drive_select_folder),
                                testTag = "drive_folder_pick_${folder.id}",
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = stringResource(R.string.drive_select_folder),
                                    tint = if (isSelected) glass.textPrimary else glass.textMuted,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = glass.textMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (idx < folders.lastIndex) {
                            HorizontalDivider(
                                color = glass.divider,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
