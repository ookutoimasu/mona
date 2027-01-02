package com.example.ui.player

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.db.TrackEntity
import com.example.ui.PlaylistUiModel
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.designsystem.LocalHazeState
import com.example.ui.designsystem.MonoCleanCover
import com.example.ui.designsystem.MonoConfirmationDialog
import com.example.ui.designsystem.PlaylistCollageCover
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.MonaMotion
import com.example.ui.theme.OledBlack
import com.example.ui.theme.StudioSoftWhite
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Fullscreen frosted-glass Spotify-style playlist naming overlay ("Give your playlist a name"):
 * - Real Haze backdrop blur across the whole viewport
 * - Centered large 26.sp Bold input with crisp bottom underline
 * - Auto-focused with defaultName ("My playlist #N") pre-selected
 * - Centered Cancel (glass pill) & Create (contrasting ink pill) buttons
 */
@Composable
fun CreatePlaylistFullscreenOverlay(
    defaultName: String,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val glass = LocalMonoGlass.current
    val hazeState = LocalHazeState.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    var nameField by remember(defaultName) {
        mutableStateOf(
            TextFieldValue(
                text = defaultName,
                selection = TextRange(0, defaultName.length),
            ),
        )
    }

    LaunchedEffect(Unit) {
        delay(80L)
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }

    val backdropTint = if (glass.isOledDark) {
        OledBlack.copy(alpha = 0.84f)
    } else {
        StudioSoftWhite.copy(alpha = 0.86f)
    }

    val overlayBlurStyle = remember(backdropTint, glass.isOledDark) {
        HazeBlurStyle {
            blurRadius(30.dp)
            noiseFactor(if (glass.isOledDark) 0.04f else 0.025f)
            colorEffects(listOf(HazeColorEffect.tint(backdropTint)))
        }
    }

    val blurModifier = if (hazeState != null) {
        Modifier.hazeBlur(
            input = HazeInput.Sources(hazeState),
            style = overlayBlurStyle,
        )
    } else {
        Modifier.background(backdropTint)
    }

    Box(
        modifier = Modifier
            .testTag("create_playlist_overlay")
            .fillMaxSize()
            .then(blurModifier)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.playlist_create_title),
                style = MaterialTheme.typography.headlineSmall,
                color = glass.textPrimary,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(34.dp))

            BasicTextField(
                value = nameField,
                onValueChange = { nameField = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = glass.textPrimary,
                    textAlign = TextAlign.Center,
                ),
                cursorBrush = SolidColor(glass.textPrimary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (nameField.text.isNotBlank()) {
                            keyboardController?.hide()
                            onCreate(nameField.text.trim())
                        }
                    },
                ),
                modifier = Modifier
                    .testTag("playlist_name_input")
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
                decorationBox = { innerTextField ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (nameField.text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.playlist_name_hint),
                                    style = MaterialTheme.typography.displaySmall.copy(
                                        fontSize = 26.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                    ),
                                    color = glass.textMuted,
                                )
                            }
                            innerTextField()
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.5.dp)
                                .background(glass.textPrimary.copy(alpha = 0.55f)),
                        )
                    }
                },
            )

            Spacer(modifier = Modifier.height(36.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiquidPillButton(
                    onClick = {
                        keyboardController?.hide()
                        onDismiss()
                    },
                    useBackdropBlur = false,
                    horizontalPadding = 24.dp,
                    testTag = "playlist_dialog_cancel",
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        style = MaterialTheme.typography.labelLarge,
                        color = glass.textPrimary,
                    )
                }

                LiquidInkButton(
                    onClick = {
                        if (nameField.text.isNotBlank()) {
                            keyboardController?.hide()
                            onCreate(nameField.text.trim())
                        }
                    },
                    enabled = nameField.text.isNotBlank(),
                    minHeight = 48.dp,
                    horizontalPadding = 28.dp,
                    testTag = "playlist_dialog_confirm",
                ) {
                    Text(
                        text = stringResource(R.string.action_create),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (glass.isOledDark) OledBlack else Color.White,
                    )
                }
            }
        }
    }
}

/**
 * Spotify-style "Name & details" Haze bottom sheet for editing playlist cover, name, description, and deletion.
 * Uses Android's zero-permission Photo Picker (PickVisualMedia.ImageOnly) for custom cover selection.
 */
@Composable
fun EditPlaylistDetailsSheet(
    playlist: PlaylistUiModel,
    monochromeCovers: Boolean,
    onSave: (name: String, description: String, pickedCoverUri: Uri?) -> Unit,
    onDeletePlaylist: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val dismissThresholdPx = with(density) { 88.dp.toPx() }

    var visible by remember { mutableStateOf(false) }
    var isDismissing by remember { mutableStateOf(false) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) { visible = true }

    fun requestDismiss() {
        if (isDismissing) return
        isDismissing = true
        keyboardController?.hide()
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
        label = "editDetailsDragY",
    )
    val dragDismissProgress = (animatedDragY / (dismissThresholdPx * 2.4f)).coerceIn(0f, 0.65f)
    val scrimAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (visible) MonaMotion.SheetScrimInSpec else MonaMotion.SheetScrimOutSpec,
        label = "editDetailsScrim",
    )

    var name by remember(playlist.id) { mutableStateOf(playlist.name) }
    var description by remember(playlist.id) { mutableStateOf(playlist.description) }
    var pickedCoverUri by remember(playlist.id) { mutableStateOf<Uri?>(null) }
    var confirmDelete by remember(playlist.id) { mutableStateOf(false) }

    val coverPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            pickedCoverUri = uri
        }
    }

    val canSave = name.isNotBlank()
    val fieldBg = if (glass.isOledDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
    val fieldBorder = if (glass.isOledDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.09f)

    val previewColorFilter = remember(monochromeCovers) {
        if (!monochromeCovers) null
        else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    }

    Box(
        modifier = Modifier
            .testTag("edit_playlist_details_sheet")
            .fillMaxSize()
            .background(glass.scrim.copy(alpha = glass.scrim.alpha * scrimAlpha * (1f - dragDismissProgress)))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = ::requestDismiss,
            )
            .statusBarsPadding()
            .padding(top = 8.dp)
            .windowInsetsPadding(WindowInsets.ime),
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
                    .widthIn(max = 600.dp)
                    .graphicsLayer { translationY = animatedDragY.coerceAtLeast(0f) }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                cornerRadius = 28.dp,
                level = GlassLevel.Menu,
                useBackdropBlur = true,
                openBottomEdge = true,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(bottom = 14.dp),
                ) {
                    // Drag handle + pinned Top bar: Cancel · Name & details · Save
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
                                .fillMaxWidth()
                                .padding(top = 10.dp, bottom = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(38.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(glass.textMuted.copy(alpha = 0.45f)),
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .testTag("edit_details_cancel")
                                    .minimumInteractiveComponentSize()
                                    .clip(CircleShape)
                                    .clickable(onClick = ::requestDismiss)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.action_cancel),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = glass.textSecondary,
                                )
                            }

                            Text(
                                text = stringResource(R.string.playlist_details_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = glass.textPrimary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )

                            Box(
                                modifier = Modifier
                                    .testTag("edit_details_save")
                                    .minimumInteractiveComponentSize()
                                    .clip(CircleShape)
                                    .clickable(enabled = canSave) {
                                        keyboardController?.hide()
                                        onSave(name.trim(), description.trim(), pickedCoverUri)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.action_save),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (canSave) glass.textPrimary else glass.textMuted,
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = glass.divider)

                    // Scrollable form body so header never gets pushed off screen when keyboard opens
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        // Body: Left cover picker (96.dp with pencil badge) | Right Name & Description fields
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                    // Editable 96.dp cover art with circular pencil badge
                    Box(
                        modifier = Modifier
                            .testTag("edit_playlist_cover_btn")
                            .size(96.dp)
                            .clickable {
                                coverPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                    ) {
                        if (pickedCoverUri != null) {
                            AsyncImage(
                                model = pickedCoverUri,
                                contentDescription = stringResource(R.string.playlist_change_cover),
                                contentScale = ContentScale.Crop,
                                colorFilter = previewColorFilter,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(
                                        0.5.dp,
                                        if (glass.isOledDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.09f),
                                        RoundedCornerShape(12.dp),
                                    ),
                            )
                        } else {
                            PlaylistCollageCover(
                                coverPaths = playlist.coverPaths,
                                contentDescription = stringResource(R.string.playlist_change_cover),
                                monochrome = monochromeCovers,
                                cornerRadius = 12.dp,
                                placeholderIconSize = 32.dp,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        // Circular pencil badge at bottom-right
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(5.dp)
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(if (glass.isOledDark) Color.White else Color(0xFF111111))
                                .border(
                                    1.5.dp,
                                    if (glass.isOledDark) OledBlack else Color.White,
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.playlist_change_cover),
                                tint = if (glass.isOledDark) OledBlack else Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }

                    // Right side inputs: Name (1-line) & Description (multiline)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.playlist_name_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = glass.textSecondary,
                            )
                            BasicTextField(
                                value = name,
                                onValueChange = { name = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.titleSmall.copy(color = glass.textPrimary),
                                cursorBrush = SolidColor(glass.textPrimary),
                                modifier = Modifier
                                    .testTag("edit_details_name_input")
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(fieldBg)
                                    .border(0.5.dp, fieldBorder, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                decorationBox = { inner ->
                                    if (name.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.playlist_name_hint),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = glass.textMuted,
                                        )
                                    }
                                    inner()
                                },
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.playlist_description_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = glass.textSecondary,
                            )
                            BasicTextField(
                                value = description,
                                onValueChange = { description = it },
                                minLines = 2,
                                maxLines = 4,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = glass.textPrimary),
                                cursorBrush = SolidColor(glass.textPrimary),
                                modifier = Modifier
                                    .testTag("edit_details_desc_input")
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(fieldBg)
                                    .border(0.5.dp, fieldBorder, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                decorationBox = { inner ->
                                    if (description.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.playlist_description_hint),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = glass.textMuted,
                                        )
                                    }
                                    inner()
                                },
                            )
                        }
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    color = glass.divider,
                )

                // Delete playlist row -> high-contrast confirmation dialog
                Row(
                    modifier = Modifier
                        .testTag("edit_details_delete_row")
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { confirmDelete = true }
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = glass.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.menu_delete_playlist),
                        style = MaterialTheme.typography.titleSmall,
                        color = glass.textSecondary,
                    )
                }
                    }
                }
            }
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
                },
                onDismiss = { confirmDelete = false },
                dialogTestTag = "edit_details_delete_dialog",
                cancelTestTag = "edit_details_delete_cancel",
                confirmTestTag = "edit_details_delete_confirm",
            )
        }
    }
}

/**
 * Haze bottom sheet for "+ Add to this playlist" on Playlist Detail:
 * lets users search their library and toggle songs into the playlist with 1 tap.
 */
@Composable
fun AddSongsToPlaylistSheet(
    playlist: PlaylistUiModel,
    allTracks: List<TrackEntity>,
    monochromeCovers: Boolean,
    onToggleTrack: (trackId: String, currentlyIncluded: Boolean) -> Unit,
    onImportFiles: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    var searchQuery by remember { mutableStateOf("") }
    val includedIds = remember(playlist.tracks) { playlist.tracks.map { it.id }.toSet() }
    val filteredTracks = remember(allTracks, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) allTracks
        else allTracks.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q)
        }
    }

    val searchBg = if (glass.isOledDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)

    GlassBottomSheetScaffold(
        title = stringResource(R.string.playlist_add_songs_title),
        subtitle = playlist.name,
        onDismiss = onDismiss,
        testTag = "add_songs_to_playlist_sheet",
    ) {
        if (allTracks.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.empty_library_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = glass.textPrimary,
                )
                LiquidInkButton(
                    onClick = {
                        onDismiss()
                        onImportFiles()
                    },
                    testTag = "add_songs_import_btn",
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
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Inline search pill
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .height(44.dp)
                        .clip(CircleShape)
                        .background(searchBg)
                        .padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = glass.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.playlist_add_songs_search),
                                style = MaterialTheme.typography.bodyMedium,
                                color = glass.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = glass.textPrimary),
                            cursorBrush = SolidColor(glass.textPrimary),
                            modifier = Modifier
                                .testTag("add_songs_search_input")
                                .fillMaxWidth(),
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        CompactIconButton(
                            onClick = { searchQuery = "" },
                            contentDescription = stringResource(R.string.action_clear),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.action_clear),
                                tint = glass.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.75f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filteredTracks, key = { it.id }) { track ->
                        val isIncluded = track.id in includedIds
                        Row(
                            modifier = Modifier
                                .testTag("add_song_row_${track.id}")
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onToggleTrack(track.id, isIncluded) }
                                .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MonoCleanCover(
                                coverPath = track.coverPath,
                                contentDescription = track.title,
                                monochrome = monochromeCovers,
                                cornerRadius = 8.dp,
                                placeholderIconSize = 18.dp,
                                modifier = Modifier.size(46.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = glass.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = track.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = glass.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            CompactIconButton(
                                onClick = { onToggleTrack(track.id, isIncluded) },
                                contentDescription = if (isIncluded) "Remove from playlist" else "Add to playlist",
                                testTag = "add_song_toggle_${track.id}",
                            ) {
                                Icon(
                                    imageVector = if (isIncluded) {
                                        Icons.Rounded.CheckCircle
                                    } else {
                                        Icons.Rounded.AddCircleOutline
                                    },
                                    contentDescription = null,
                                    tint = if (isIncluded) glass.textPrimary else glass.textSecondary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
