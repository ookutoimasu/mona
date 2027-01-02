package com.example.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.db.TrackEntity
import com.example.i18n.AppLocaleManager
import com.example.playback.PlaybackContextType
import com.example.ui.components.FloatingBottomDock
import com.example.ui.components.FloatingHomeHeader
import com.example.ui.components.ImportProgressCard
import com.example.ui.components.shareLocalTrackFileIntent
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LocalHazeState
import com.example.ui.designsystem.StudioCanvasBackground
import com.example.ui.player.AddToPlaylistBottomSheet
import com.example.ui.player.AlbumContextBottomSheet
import com.example.ui.player.CreatePlaylistFullscreenOverlay
import com.example.ui.player.DevicesBottomSheet
import com.example.ui.player.EditPlaylistDetailsSheet
import com.example.ui.player.FolderContextBottomSheet
import com.example.ui.player.FullscreenLyricsOverlay
import com.example.ui.player.FullscreenPlayerOverlay
import com.example.ui.player.JoinJamSheet
import com.example.ui.player.LibraryCreateSheet
import com.example.ui.player.LibraryTrackContextBottomSheet
import com.example.ui.player.LikedSongsContextBottomSheet
import com.example.ui.player.LyricsBottomSheet
import com.example.ui.player.MonaJamSessionSheet
import com.example.ui.player.PlayerTrackContextBottomSheet
import com.example.ui.player.PlaylistContextBottomSheet
import com.example.ui.player.QueueBottomSheet
import com.example.ui.player.SleepTimerBottomSheet
import com.example.ui.player.TrackInfoBottomSheet
import com.example.ui.screens.AddSongsToPlaylistScreen
import com.example.ui.screens.DetailScreen
import com.example.ui.screens.EditPlaylistScreen
import com.example.ui.screens.FloatingLibraryHeader
import com.example.ui.screens.FloatingSearchTopBar
import com.example.ui.screens.GoogleDriveModal
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LanguagePickerBottomSheet
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.MonaLoaderGuideOverlay
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SelectArtistBottomSheet
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ShareOperationProgressDialog
import com.example.ui.theme.LocalMonoGlass
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun MonoAppScreen(
    viewModel: MonoViewModel,
) {
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val activeLanguageTag by viewModel.activeLanguageTag.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val castState by viewModel.castState.collectAsStateWithLifecycle()
    val connectState by viewModel.connectState.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val jamState by viewModel.jamState.collectAsStateWithLifecycle()
    val allTracks by viewModel.allTracks.collectAsStateWithLifecycle()
    val favoriteTracks by viewModel.favoriteTracks.collectAsStateWithLifecycle()
    val recentTracks by viewModel.recentTracks.collectAsStateWithLifecycle()
    val recentlyAddedCollections by viewModel.recentlyAddedCollections.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val savedTrackIds by viewModel.savedTrackIds.collectAsStateWithLifecycle()
    val albumGroups by viewModel.albumGroups.collectAsStateWithLifecycle()
    val artistGroups by viewModel.artistGroups.collectAsStateWithLifecycle()
    val folderGroups by viewModel.folderGroups.collectAsStateWithLifecycle()
    val quickAccessItems by viewModel.quickAccessItems.collectAsStateWithLifecycle()

    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val libraryFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()
    val searchFilter by viewModel.searchFilter.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val detailTarget by viewModel.detailTarget.collectAsStateWithLifecycle()
    val isSettingsOpen by viewModel.isSettingsOpen.collectAsStateWithLifecycle()
    val isPlayerExpanded by viewModel.isPlayerExpanded.collectAsStateWithLifecycle()
    val activeSheet by viewModel.activeSheet.collectAsStateWithLifecycle()
    val inspectedTrack by viewModel.inspectedTrack.collectAsStateWithLifecycle()
    val playlistDialog by viewModel.playlistDialog.collectAsStateWithLifecycle()
    val contextSheetTarget by viewModel.contextSheetTarget.collectAsStateWithLifecycle()
    val playlistEditorScreen by viewModel.playlistEditorScreen.collectAsStateWithLifecycle()
    val isFullscreenLyricsOpen by viewModel.isFullscreenLyricsOpen.collectAsStateWithLifecycle()
    val bulkTracksForPlaylist by viewModel.bulkTracksForPlaylist.collectAsStateWithLifecycle()
    val excludePlaylistIdForBulk by viewModel.excludePlaylistIdForBulk.collectAsStateWithLifecycle()
    val storageStats by viewModel.storageStats.collectAsStateWithLifecycle()
    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
    val toastEvent by viewModel.toastEvent.collectAsStateWithLifecycle()
    val currentLyrics by viewModel.currentTrackLyrics.collectAsStateWithLifecycle()
    val currentLyricsStatus by viewModel.currentTrackLyricsStatus.collectAsStateWithLifecycle()
    val isDriveModalOpen by viewModel.isDriveModalOpen.collectAsStateWithLifecycle()
    val driveSyncProgress by viewModel.driveSyncProgress.collectAsStateWithLifecycle()
    val driveFolders by viewModel.driveFolders.collectAsStateWithLifecycle()
    val driveFoldersLoading by viewModel.driveFoldersLoading.collectAsStateWithLifecycle()
    val driveAuthError by viewModel.driveAuthError.collectAsStateWithLifecycle()
    val downloadProgressMap by viewModel.downloadProgressMap.collectAsStateWithLifecycle()
    val artistPickerCandidates by viewModel.artistPickerCandidates.collectAsStateWithLifecycle()
    val shareProgress by viewModel.shareProgress.collectAsStateWithLifecycle()
    val pendingSharePayload by viewModel.pendingSharePayload.collectAsStateWithLifecycle()
    val pendingShareFileTrack by viewModel.pendingShareFileTrack.collectAsStateWithLifecycle()

    var showMonaLoaderGuide by remember { mutableStateOf(false) }
    var showLanguagePicker by remember { mutableStateOf(false) }

    val activeLanguageLabel = AppLocaleManager.nativeNameForTag(activeLanguageTag)
        ?: stringResource(R.string.language_system_default)

    val artistPhotoPaths = remember(artistGroups) {
        artistGroups.associate { it.name.lowercase(Locale.ROOT) to it.coverPath }
    }

    val context = LocalContext.current
    val mainHazeState = rememberHazeState()
    var askedNotificationOnce by remember { mutableStateOf(false) }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { /* Playback runs even if notifications are declined */ }

    val pickFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importFiles(uris)
    }

    val pickFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) viewModel.importFolder(uri)
    }

    val pickLrcLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importLrcForCurrentTrack(uri)
    }

    val launchFilePicker: () -> Unit = {
        pickFilesLauncher.launch(
            arrayOf(
                "audio/*",
                "application/ogg",
                "video/webm",
                "video/mp4",
                "application/octet-stream",
            ),
        )
    }
    val launchFolderPicker: () -> Unit = {
        pickFolderLauncher.launch(null)
    }
    val launchLrcPicker: () -> Unit = {
        pickLrcLauncher.launch(arrayOf("text/*", "application/octet-stream"))
    }

    val playTracksSafe: (List<TrackEntity>, Int, Boolean, PlaybackContextType, String) -> Unit =
        { tracks, index, shuffle, contextType, contextName ->
            if (!askedNotificationOnce && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                askedNotificationOnce = true
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.playFromList(tracks, index, shuffle, contextType, contextName)
        }

    var lastDisplayedToast by remember { mutableStateOf<String?>(null) }
    val activeToastMessage = toastEvent?.message
    if (activeToastMessage != null) {
        lastDisplayedToast = activeToastMessage
    }
    val displayToast = activeToastMessage ?: lastDisplayedToast
    LaunchedEffect(toastEvent?.id) {
        val ev = toastEvent ?: return@LaunchedEffect
        delay(2600L)
        viewModel.dismissToast(ev.id)
    }

    LaunchedEffect(pendingSharePayload) {
        val payload = pendingSharePayload ?: return@LaunchedEffect
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, payload.shareMessage)
        }
        val chooser = Intent.createChooser(sendIntent, context.getString(R.string.share_chooser_title))
        runCatching { context.startActivity(chooser) }
        viewModel.consumePendingSharePayload()
    }

    LaunchedEffect(pendingShareFileTrack) {
        val track = pendingShareFileTrack ?: return@LaunchedEffect
        val shared = withContext(Dispatchers.IO) {
            shareLocalTrackFileIntent(context, track)
        }
        if (!shared) {
            viewModel.showToast("Audio file is not available to share")
        }
        viewModel.consumePendingShareFileTrack()
    }

    // Top-level tab BackHandler when no overlay/sheet/detail/settings is open
    BackHandler(
        enabled = !isPlayerExpanded &&
            !isFullscreenLyricsOpen &&
            !isDriveModalOpen &&
            !showMonaLoaderGuide &&
            !showLanguagePicker &&
            artistPickerCandidates.isEmpty() &&
            contextSheetTarget == null &&
            playlistEditorScreen == PlaylistEditorScreenState.None &&
            activeSheet == PlayerSheet.NONE &&
            playlistDialog == PlaylistDialogState.Hidden &&
            !isSettingsOpen &&
            detailTarget == null &&
            selectedTab != MainNavTab.HOME,
    ) {
        viewModel.selectTab(MainNavTab.HOME)
    }

    val bottomScrollPadding = if (playbackState.currentTrack != null) 168.dp else 96.dp
    val showTabTopHeader = !isSettingsOpen && detailTarget == null

    CompositionLocalProvider(LocalHazeState provides mainHazeState) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            // LAYER 0 [hazeSource]: Studio Canvas + Scrollable Tab / Detail / Settings Content
            StudioCanvasBackground(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(mainHazeState),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 600.dp)
                        .align(Alignment.TopCenter),
                ) {
                    when {
                        isSettingsOpen -> SettingsScreen(
                            preferences = preferences,
                            sleepTimerState = playbackState.sleepTimer,
                            storageStats = storageStats,
                            connectState = connectState,
                            updateState = updateState,
                            driveSyncProgress = driveSyncProgress,
                            activeLanguageLabel = activeLanguageLabel,
                            bottomPadding = bottomScrollPadding,
                            onBack = { viewModel.openSettings(false) },
                            onSetOledDark = viewModel::setOledTheme,
                            onSetMonochromeCovers = viewModel::setMonochromeCovers,
                            onSetShowIncompleteAlbums = viewModel::setShowIncompleteAlbums,
                            onOpenLanguagePicker = { showLanguagePicker = true },
                            onImportFiles = launchFilePicker,
                            onImportFolder = launchFolderPicker,
                            onRescanGoogleDrive = viewModel::rescanGoogleDrive,
                            onOpenMonaLoaderGuide = { showMonaLoaderGuide = true },
                            onOpenGoogleDrive = { viewModel.openDriveModal(true) },
                            onSetSmoothFade = viewModel::setSmoothFadeEnabled,
                            onSetRestartTrackOnPrevious = viewModel::setRestartTrackOnPrevious,
                            onSetCrossfadeSeconds = viewModel::setCrossfadeSeconds,
                            onToggleOfflineOnly = viewModel::toggleOfflineOnly,
                            onOpenSleepTimer = { viewModel.openSheet(PlayerSheet.SLEEP_TIMER) },
                            onSaveConnectDeviceName = viewModel::setMonaConnectDeviceName,
                            onSetConnectEnabled = viewModel::setMonaConnectEnabled,
                            onSaveConnectFirebaseUrl = viewModel::setMonaConnectFirebaseUrl,
                            onSaveConnectCode = viewModel::setMonaConnectCode,
                            onCopiedFeedback = viewModel::showToast,
                            onCheckForUpdates = viewModel::checkForUpdates,
                            onSetAutoCheckUpdates = viewModel::setAutoCheckUpdates,
                            onDownloadUpdateApk = viewModel::downloadUpdateApk,
                            onCancelUpdateDownload = viewModel::cancelUpdateDownload,
                            onOpenUpdateDownloads = viewModel::openUpdateDownloads,
                            onSaveGithubRepo = viewModel::setGithubReleasesRepo,
                            onOpenReleasesPage = viewModel::openReleasesPage,
                            onRemoveAllDownloads = viewModel::removeAllOfflineDownloads,
                            onClearCoversAndLyricsCache = viewModel::clearCoversAndLyricsCache,
                            onResetLibrary = viewModel::resetLibrary,
                        )

                        detailTarget != null -> DetailScreen(
                            target = detailTarget!!,
                            allTracks = allTracks,
                            favoriteTracks = favoriteTracks,
                            savedTrackIds = savedTrackIds,
                            playlists = playlists,
                            albums = albumGroups,
                            artists = artistGroups,
                            folders = folderGroups,
                            playbackState = playbackState,
                            monochromeCovers = preferences.monochromeCovers,
                            offlineMode = preferences.offlineOnly,
                            downloadProgressMap = downloadProgressMap,
                            bottomPadding = bottomScrollPadding,
                            onBack = viewModel::closeDetail,
                            onPlayTracks = playTracksSafe,
                            onTogglePlayPause = viewModel.playbackController::togglePlayPause,
                            onToggleFavorite = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                            onSetAllFavorite = viewModel::setTracksFavorite,
                            onPlayNext = viewModel::playNext,
                            onAddToQueue = viewModel::addToQueue,
                            onAddToPlaylist = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                            onGoToAlbum = viewModel::goToAlbum,
                            onGoToArtist = viewModel::goToArtist,
                            onOpenArtistForAlbum = viewModel::openArtistPickerOrDetail,
                            onShowInfo = { viewModel.openSheet(PlayerSheet.TRACK_INFO, it) },
                            onDeleteTrack = viewModel::deleteTrack,
                            onEditPlaylistDetails = viewModel::showEditPlaylistDetails,
                            onAddSongsToPlaylist = { pl -> viewModel.openAddSongsScreen(pl.id) },
                            onOpenEntityContextSheet = viewModel::openContextSheet,
                            onRemoveFromPlaylist = viewModel::removeTrackFromPlaylist,
                            onDownloadTracks = viewModel::downloadTracks,
                            onCancelDownloads = viewModel::cancelDownloads,
                            onRemoveDownloads = viewModel::removeTracksDownloads,
                            onDownloadTrack = viewModel::downloadTrack,
                            onRemoveTrackDownload = viewModel::removeTrackDownload,
                            onRequestArtistPhoto = viewModel::requestArtistPhoto,
                        )

                        selectedTab == MainNavTab.HOME -> HomeScreen(
                            allTracks = allTracks,
                            recentTracks = recentTracks,
                            recentlyAddedCollections = recentlyAddedCollections,
                            quickAccessItems = quickAccessItems,
                            savedTrackIds = savedTrackIds,
                            currentTrackId = playbackState.currentTrack?.id,
                            isPlaying = playbackState.isPlaying,
                            monochromeCovers = preferences.monochromeCovers,
                            offlineMode = preferences.offlineOnly,
                            downloadProgressMap = downloadProgressMap,
                            bottomPadding = bottomScrollPadding,
                            onImportFiles = launchFilePicker,
                            onImportFolder = launchFolderPicker,
                            onOpenDetail = viewModel::openDetail,
                            onLongPressEntity = viewModel::openContextSheet,
                            onPlayTracks = playTracksSafe,
                            onToggleFavorite = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                            onPlayNext = viewModel::playNext,
                            onAddToQueue = viewModel::addToQueue,
                            onAddToPlaylist = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                            onGoToAlbum = viewModel::goToAlbum,
                            onGoToArtist = viewModel::goToArtist,
                            onShowInfo = { viewModel.openSheet(PlayerSheet.TRACK_INFO, it) },
                            onDeleteTrack = viewModel::deleteTrack,
                            onDownloadTrack = viewModel::downloadTrack,
                            onCancelTrackDownload = { viewModel.cancelDownloads(listOf(it)) },
                            onRemoveTrackDownload = viewModel::removeTrackDownload,
                        )

                        selectedTab == MainNavTab.SEARCH -> SearchScreen(
                            query = searchQuery,
                            filter = searchFilter,
                            recentSearches = preferences.recentSearches,
                            allTracks = allTracks,
                            albums = albumGroups,
                            artists = artistGroups,
                            playlists = playlists,
                            folders = folderGroups,
                            savedTrackIds = savedTrackIds,
                            currentTrackId = playbackState.currentTrack?.id,
                            isPlaying = playbackState.isPlaying,
                            monochromeCovers = preferences.monochromeCovers,
                            offlineMode = preferences.offlineOnly,
                            downloadProgressMap = downloadProgressMap,
                            bottomPadding = bottomScrollPadding,
                            onQueryChange = viewModel::updateSearchQuery,
                            onCommitSearch = viewModel::recordRecentSearch,
                            onRemoveRecentSearch = viewModel::removeRecentSearch,
                            onClearRecentSearches = viewModel::clearRecentSearches,
                            onSelectFilter = viewModel::selectSearchFilter,
                            onOpenDetail = viewModel::openDetail,
                            onLongPressEntity = viewModel::openContextSheet,
                            onBrowseLibraryCategory = { libFilter ->
                                viewModel.selectLibraryFilter(libFilter)
                                viewModel.selectTab(MainNavTab.LIBRARY)
                            },
                            onPlayTracks = playTracksSafe,
                            onToggleFavorite = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                            onPlayNext = viewModel::playNext,
                            onAddToQueue = viewModel::addToQueue,
                            onAddToPlaylist = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                            onGoToAlbum = viewModel::goToAlbum,
                            onGoToArtist = viewModel::goToArtist,
                            onShowInfo = { viewModel.openSheet(PlayerSheet.TRACK_INFO, it) },
                            onDeleteTrack = viewModel::deleteTrack,
                            onDownloadTrack = viewModel::downloadTrack,
                            onCancelTrackDownload = { viewModel.cancelDownloads(listOf(it)) },
                            onRemoveTrackDownload = viewModel::removeTrackDownload,
                            onRequestArtistPhoto = viewModel::requestArtistPhoto,
                        )

                        selectedTab == MainNavTab.LIBRARY -> LibraryScreen(
                            filter = libraryFilter,
                            sortOption = preferences.librarySort,
                            isGridView = preferences.libraryGridView,
                            allTracks = allTracks,
                            favoriteTracks = favoriteTracks,
                            savedTrackIds = savedTrackIds,
                            likedSongsPinned = preferences.likedSongsPinned,
                            likedSongsUpdatedAt = preferences.likedSongsUpdatedAt,
                            playlists = playlists,
                            artists = artistGroups,
                            albums = albumGroups,
                            folders = folderGroups,
                            currentTrackId = playbackState.currentTrack?.id,
                            isPlaying = playbackState.isPlaying,
                            monochromeCovers = preferences.monochromeCovers,
                            showIncompleteAlbums = preferences.showIncompleteAlbums,
                            offlineMode = preferences.offlineOnly,
                            downloadProgressMap = downloadProgressMap,
                            bottomPadding = bottomScrollPadding,
                            onSelectFilter = viewModel::selectLibraryFilter,
                            onSelectSort = viewModel::setLibrarySort,
                            onToggleGridView = viewModel::toggleLibraryGridView,
                            onOpenSettings = { viewModel.openSettings(true) },
                            onOpenDetail = viewModel::openDetail,
                            onLongPressEntity = viewModel::openContextSheet,
                            onImportFiles = launchFilePicker,
                            onImportFolder = launchFolderPicker,
                            onPlayTracks = playTracksSafe,
                            onToggleFavorite = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                            onPlayNext = viewModel::playNext,
                            onAddToQueue = viewModel::addToQueue,
                            onAddToPlaylist = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                            onGoToAlbum = viewModel::goToAlbum,
                            onGoToArtist = viewModel::goToArtist,
                            onShowInfo = { viewModel.openSheet(PlayerSheet.TRACK_INFO, it) },
                            onDeleteTrack = viewModel::deleteTrack,
                            onDownloadTrack = viewModel::downloadTrack,
                            onCancelTrackDownload = { viewModel.cancelDownloads(listOf(it)) },
                            onRemoveTrackDownload = viewModel::removeTrackDownload,
                            onRequestArtistPhoto = viewModel::requestArtistPhoto,
                        )
                    }
                }
            }

            // LAYER 1 [hazeBlur]: Single unified Top Header per tab (zero double headers!)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .align(Alignment.TopCenter),
            ) {
                if (showTabTopHeader) {
                    when (selectedTab) {
                        MainNavTab.HOME -> FloatingHomeHeader(
                            offlineOnly = preferences.offlineOnly,
                            isOledDark = preferences.isOledDark,
                            onOpenSettings = { viewModel.openSettings(true) },
                            onToggleOfflineOnly = viewModel::toggleOfflineOnly,
                            onToggleTheme = viewModel::toggleOledTheme,
                        )
                        MainNavTab.SEARCH -> FloatingSearchTopBar(
                            query = searchQuery,
                            onQueryChange = viewModel::updateSearchQuery,
                            onCommitSearch = viewModel::recordRecentSearch,
                        )
                        MainNavTab.LIBRARY -> FloatingLibraryHeader(
                            onOpenSettings = { viewModel.openSettings(true) },
                            onOpenCreateSheet = { viewModel.openSheet(PlayerSheet.LIBRARY_CREATE) },
                        )
                    }
                }

                AnimatedVisibility(
                    visible = importProgress.isImporting,
                    enter = fadeIn() + slideInVertically(),
                    exit = fadeOut() + slideOutVertically(),
                ) {
                    ImportProgressCard(
                        progress = importProgress,
                        modifier = Modifier
                            .then(if (!showTabTopHeader) Modifier.statusBarsPadding() else Modifier)
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }

            // LAYER 2 [hazeBlur]: One-handed Bottom Thumb Zone (Mini-Player + 58.dp Nav Capsule)
            FloatingBottomDock(
                selectedTab = selectedTab,
                playbackState = playbackState,
                isCurrentTrackSaved = playbackState.currentTrack?.id in savedTrackIds,
                monochromeCovers = preferences.monochromeCovers,
                onSelectTab = viewModel::selectTab,
                onOpenPlayer = { viewModel.expandPlayer(true) },
                onOpenDevices = { viewModel.openSheet(PlayerSheet.DEVICES) },
                onTogglePlayPause = viewModel::togglePlayPauseAction,
                onSkipNext = viewModel::skipNextAction,
                onSkipPrevious = { viewModel.skipPreviousAction(forcePrevious = true) },
                onToggleFavorite = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .align(Alignment.BottomCenter),
            )

            // LAYER 3: Fullscreen Player Overlay
            AnimatedVisibility(
                visible = isPlayerExpanded && playbackState.currentTrack != null,
                enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(280)) + fadeIn(tween(220)),
                exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(240)) + fadeOut(tween(180)),
            ) {
                FullscreenPlayerOverlay(
                    playbackState = playbackState,
                    isCurrentTrackSaved = playbackState.currentTrack?.id in savedTrackIds,
                    lyricsEntity = currentLyrics,
                    lyricsStatus = currentLyricsStatus,
                    monochromeCovers = preferences.monochromeCovers,
                    vinylMode = preferences.vinylMode,
                    jamListenerCount = jamState.listenerCount,
                    artistPhotoPaths = artistPhotoPaths,
                    onRequestArtistPhoto = viewModel::requestArtistPhoto,
                    onOpenJam = { viewModel.openSheet(PlayerSheet.JAM_SESSION) },
                    onCollapse = { viewModel.expandPlayer(false) },
                    onTogglePlayPause = viewModel::togglePlayPauseAction,
                    onSkipPrevious = viewModel::skipPreviousAction,
                    onSkipNext = viewModel::skipNextAction,
                    onSeekToFraction = viewModel::seekToFractionAction,
                    onSeekToMs = viewModel::seekToMsAction,
                    onToggleShuffle = viewModel.playbackController::toggleShuffle,
                    onCycleRepeat = viewModel.playbackController::cycleRepeatMode,
                    onToggleFavorite = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                    onOpenTrackContextSheet = { track ->
                        viewModel.openContextSheet(ContextSheetTarget.PlayerTrack(track))
                    },
                    onGoToAlbum = viewModel::goToAlbum,
                    onGoToArtist = viewModel::goToArtist,
                    onOpenArtistByName = viewModel::openArtistByName,
                    onShareTrack = viewModel::shareTrack,
                    onOpenDevices = { viewModel.openSheet(PlayerSheet.DEVICES) },
                    onOpenFullscreenLyrics = { viewModel.openFullscreenLyrics(true) },
                    onRetryLyrics = viewModel::retryCurrentTrackLyrics,
                    onImportLrc = launchLrcPicker,
                    onOpenQueue = { viewModel.openSheet(PlayerSheet.QUEUE) },
                )
            }

            // LAYER 3B: Monochrome Fullscreen Lyrics Overlay
            AnimatedVisibility(
                visible = isFullscreenLyricsOpen && playbackState.currentTrack != null,
                enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(260)) + fadeIn(tween(200)),
                exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(220)) + fadeOut(tween(160)),
            ) {
                FullscreenLyricsOverlay(
                    playbackState = playbackState,
                    lyricsEntity = currentLyrics,
                    lyricsStatus = currentLyricsStatus,
                    onTogglePlayPause = viewModel.playbackController::togglePlayPause,
                    onSeekToFraction = viewModel.playbackController::seekToFraction,
                    onSeekToMs = viewModel.playbackController::seekToMs,
                    onRetryLyrics = viewModel::retryCurrentTrackLyrics,
                    onImportLrc = launchLrcPicker,
                    onShareTrack = viewModel::shareTrack,
                    onClose = { viewModel.openFullscreenLyrics(false) },
                )
            }

            // LAYER 3C: Dedicated Spotify-style Playlist Editor & Add Songs Screens
            when (val editor = playlistEditorScreen) {
                is PlaylistEditorScreenState.EditPlaylist -> {
                    val livePlaylist = playlists.firstOrNull { it.id == editor.playlistId }
                    if (livePlaylist != null) {
                        EditPlaylistScreen(
                            playlist = livePlaylist,
                            monochromeCovers = preferences.monochromeCovers,
                            onSave = { orderedIds ->
                                viewModel.saveEditedPlaylistTracks(livePlaylist.id, orderedIds)
                            },
                            onClose = viewModel::closePlaylistEditorScreen,
                        )
                    }
                }
                is PlaylistEditorScreenState.AddSongs -> {
                    val livePlaylist = playlists.firstOrNull { it.id == editor.playlistId }
                    if (livePlaylist != null) {
                        AddSongsToPlaylistScreen(
                            playlist = livePlaylist,
                            allTracks = allTracks,
                            recentTracks = recentTracks,
                            favoriteTracks = favoriteTracks,
                            currentPlayingTrackId = playbackState.currentTrack?.id,
                            isPlaying = playbackState.isPlaying,
                            monochromeCovers = preferences.monochromeCovers,
                            onPreviewTrack = { track ->
                                if (playbackState.currentTrack?.id == track.id) {
                                    viewModel.playbackController.togglePlayPause()
                                } else {
                                    playTracksSafe(
                                        listOf(track),
                                        0,
                                        false,
                                        PlaybackContextType.PLAYLIST,
                                        livePlaylist.name,
                                    )
                                }
                            },
                            onToggleTrackInPlaylist = viewModel::toggleTrackInPlaylist,
                            onClose = viewModel::closePlaylistEditorScreen,
                        )
                    }
                }
                PlaylistEditorScreenState.None -> Unit
            }

            // LAYER 4: Haze-blurred Bottom Sheets
            when (activeSheet) {
                PlayerSheet.QUEUE -> QueueBottomSheet(
                    playbackState = playbackState,
                    savedTrackIds = savedTrackIds,
                    monochromeCovers = preferences.monochromeCovers,
                    onDismiss = viewModel::closeSheet,
                    onTogglePlayPause = viewModel.playbackController::togglePlayPause,
                    onToggleShuffle = viewModel.playbackController::toggleShuffle,
                    onCycleRepeat = viewModel.playbackController::cycleRepeatMode,
                    onOpenSleepTimer = { viewModel.openSheet(PlayerSheet.SLEEP_TIMER) },
                    onJumpToIndex = viewModel.playbackController::jumpToQueueIndex,
                    onMoveItem = viewModel.playbackController::moveQueueItem,
                    onRemoveItems = viewModel.playbackController::removeQueueItems,
                    onSwipeRemoveItem = { idx ->
                        viewModel.playbackController.removeQueueItems(setOf(idx))
                        viewModel.showToast("Removed from queue")
                    },
                    onToggleFavorite = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, it) },
                    onClearUpcoming = viewModel.playbackController::clearUpcomingQueue,
                )

                PlayerSheet.SLEEP_TIMER -> SleepTimerBottomSheet(
                    sleepTimerState = playbackState.sleepTimer,
                    onSelectOption = viewModel::setSleepTimer,
                    onDismiss = viewModel::closeSheet,
                )

                PlayerSheet.DEVICES -> DevicesBottomSheet(
                    audioOutput = playbackState.audioOutput,
                    localAudioOutput = viewModel.playbackController.currentLocalAudioOutput(),
                    isPlaying = playbackState.isPlaying,
                    castState = castState,
                    connectState = connectState,
                    jamState = jamState,
                    onStartJam = viewModel::startJamSession,
                    onOpenJoinJam = { viewModel.openJoinJamSheet() },
                    onOpenActiveJam = { viewModel.openSheet(PlayerSheet.JAM_SESSION) },
                    onStartDiscovery = viewModel::startCastDiscovery,
                    onStopDiscovery = viewModel::stopCastDiscovery,
                    onRefreshDiscovery = viewModel::refreshCastDiscovery,
                    onConnectCastDevice = viewModel::connectToCastDevice,
                    onDisconnectCastDevice = viewModel::disconnectFromCastDevice,
                    onSetTvVolume = viewModel::setTvVolume,
                    onConnectMonaPeer = viewModel::connectToMonaPeer,
                    onDisconnectMonaPeer = viewModel::disconnectFromMonaPeer,
                    onSetPeerVolume = viewModel::setPeerVolume,
                    onDismiss = viewModel::closeSheet,
                )

                PlayerSheet.LYRICS -> LyricsBottomSheet(
                    track = playbackState.currentTrack,
                    lyricsEntity = currentLyrics,
                    positionMs = playbackState.positionMs,
                    onSeekToMs = viewModel.playbackController::seekToMs,
                    onDismiss = viewModel::closeSheet,
                )

                PlayerSheet.TRACK_INFO -> {
                    val target = inspectedTrack ?: playbackState.currentTrack
                    if (target != null) {
                        TrackInfoBottomSheet(
                            track = target,
                            onDismiss = viewModel::closeSheet,
                        )
                    }
                }

                PlayerSheet.ADD_TO_PLAYLIST -> {
                    val isBulk = bulkTracksForPlaylist.isNotEmpty()
                    val singleTarget = if (!isBulk) inspectedTrack ?: playbackState.currentTrack else null
                    val liveSingleTarget = singleTarget?.let { target ->
                        allTracks.firstOrNull { it.id == target.id } ?: target
                    }
                    if (isBulk || liveSingleTarget != null) {
                        val isLiked = liveSingleTarget != null && favoriteTracks.any { it.id == liveSingleTarget.id }
                        AddToPlaylistBottomSheet(
                            track = liveSingleTarget,
                            bulkTracks = bulkTracksForPlaylist,
                            excludePlaylistId = excludePlaylistIdForBulk,
                            playlists = playlists,
                            isTrackLiked = isLiked,
                            favoriteTracksCount = favoriteTracks.size,
                            likedSongsPinned = preferences.likedSongsPinned,
                            likedSongsUpdatedAt = preferences.likedSongsUpdatedAt,
                            monochromeCovers = preferences.monochromeCovers,
                            onToggleLikedSongs = { currentlyLiked ->
                                liveSingleTarget?.let { viewModel.setTrackLiked(it, !currentlyLiked) }
                            },
                            onClearAllForTrack = {
                                liveSingleTarget?.let { viewModel.clearTrackFromAllPlaylistsAndLiked(it) }
                            },
                            onToggleTrackInPlaylist = { plId, isIn ->
                                liveSingleTarget?.let { viewModel.toggleTrackInPlaylist(plId, it.id, isIn) }
                            },
                            onAddBulkToPlaylist = viewModel::addBulkTracksToPlaylist,
                            onCreateNewPlaylist = {
                                val bulkIds = bulkTracksForPlaylist.map { it.id }
                                viewModel.closeSheet()
                                if (bulkIds.isNotEmpty()) {
                                    viewModel.showCreatePlaylistDialog(pendingTrackIds = bulkIds)
                                } else if (liveSingleTarget != null) {
                                    viewModel.showCreatePlaylistDialog(pendingTrackId = liveSingleTarget.id)
                                }
                            },
                            onDismiss = viewModel::closeSheet,
                        )
                    }
                }

                PlayerSheet.LIBRARY_CREATE -> LibraryCreateSheet(
                    onCreatePlaylist = { viewModel.showCreatePlaylistDialog() },
                    onImportFiles = launchFilePicker,
                    onImportFolder = launchFolderPicker,
                    onDismiss = viewModel::closeSheet,
                )

                PlayerSheet.JAM_SESSION -> MonaJamSessionSheet(
                    jamState = jamState,
                    onSetAllowGuestControl = viewModel::setJamAllowGuestControl,
                    onSetGuestMode = viewModel::setJamGuestMode,
                    onCopiedFeedback = viewModel::showToast,
                    onEndJam = viewModel::endJamSession,
                    onLeaveJam = viewModel::leaveJamSession,
                    onDismiss = viewModel::closeSheet,
                )

                PlayerSheet.JAM_JOIN -> JoinJamSheet(
                    initialCode = jamState.pendingJoinCode,
                    isBusy = jamState.isBusy,
                    errorMessage = jamState.errorMessage,
                    onJoin = viewModel::joinJamSession,
                    onDismiss = viewModel::closeSheet,
                )

                PlayerSheet.ADD_SONGS_TO_PLAYLIST -> Unit

                PlayerSheet.NONE -> Unit
            }

            // LAYER 4B: Half -> Full Pull-up Context Sheets (Long-press Library/Home/Search & Detail/Player '...')
            when (val ctx = contextSheetTarget) {
                is ContextSheetTarget.Playlist -> {
                    val livePlaylist = playlists.firstOrNull { it.id == ctx.playlistId }
                    if (livePlaylist != null) {
                        PlaylistContextBottomSheet(
                            playlist = livePlaylist,
                            monochromeCovers = preferences.monochromeCovers,
                            downloadProgressMap = downloadProgressMap,
                            onDownloadTracks = { viewModel.downloadTracks(livePlaylist.tracks) },
                            onCancelDownloads = { viewModel.cancelDownloads(livePlaylist.tracks) },
                            onRemoveDownloads = { viewModel.removeTracksDownloads(livePlaylist.tracks) },
                            onPlayNext = { viewModel.playTracksNext(livePlaylist.tracks) },
                            onAddToQueue = { viewModel.addTracksToQueue(livePlaylist.tracks) },
                            onAddSongs = { viewModel.openAddSongsScreen(livePlaylist.id) },
                            onEditPlaylist = { viewModel.openEditPlaylistScreen(livePlaylist.id) },
                            onEditDetails = { viewModel.showEditPlaylistDetails(livePlaylist) },
                            onTogglePin = { viewModel.togglePinPlaylist(livePlaylist) },
                            onAddToOtherPlaylist = {
                                viewModel.openAddCollectionToPlaylist(
                                    tracks = livePlaylist.tracks,
                                    excludePlaylistId = livePlaylist.id,
                                )
                            },
                            onSharePlaylist = { viewModel.sharePlaylist(livePlaylist.id) },
                            onDeletePlaylist = { viewModel.deletePlaylist(livePlaylist) },
                            onDismiss = viewModel::closeContextSheet,
                        )
                    }
                }
                is ContextSheetTarget.LikedSongs -> {
                    LikedSongsContextBottomSheet(
                        tracks = favoriteTracks,
                        isPinned = preferences.likedSongsPinned,
                        downloadProgressMap = downloadProgressMap,
                        onDownloadTracks = { viewModel.downloadTracks(favoriteTracks) },
                        onCancelDownloads = { viewModel.cancelDownloads(favoriteTracks) },
                        onRemoveDownloads = { viewModel.removeTracksDownloads(favoriteTracks) },
                        onPlayNext = { viewModel.playTracksNext(favoriteTracks) },
                        onAddToQueue = { viewModel.addTracksToQueue(favoriteTracks) },
                        onTogglePin = viewModel::togglePinLikedSongs,
                        onAddToOtherPlaylist = {
                            viewModel.openAddCollectionToPlaylist(tracks = favoriteTracks)
                        },
                        onShare = viewModel::shareLikedSongs,
                        onDismiss = viewModel::closeContextSheet,
                    )
                }
                is ContextSheetTarget.Album -> {
                    val liveAlbum = AlbumGrouper.findAlbum(albumGroups, ctx.albumName, ctx.artistName)
                    if (liveAlbum != null) {
                        AlbumContextBottomSheet(
                            album = liveAlbum,
                            monochromeCovers = preferences.monochromeCovers,
                            downloadProgressMap = downloadProgressMap,
                            onDownloadTracks = { viewModel.downloadTracks(liveAlbum.tracks) },
                            onCancelDownloads = { viewModel.cancelDownloads(liveAlbum.tracks) },
                            onRemoveDownloads = { viewModel.removeTracksDownloads(liveAlbum.tracks) },
                            onAddToPlaylist = { viewModel.openAddCollectionToPlaylist(liveAlbum.tracks) },
                            onAddToQueue = { viewModel.addTracksToQueue(liveAlbum.tracks) },
                            onTogglePin = { viewModel.togglePinAlbum(liveAlbum.albumKey, liveAlbum.name) },
                            onShareAlbum = { viewModel.shareAlbum(liveAlbum.name, liveAlbum.artist) },
                            onDismiss = viewModel::closeContextSheet,
                        )
                    }
                }
                is ContextSheetTarget.Folder -> {
                    val liveFolder = folderGroups.firstOrNull { it.name == ctx.folderName }
                    if (liveFolder != null) {
                        FolderContextBottomSheet(
                            folder = liveFolder,
                            downloadProgressMap = downloadProgressMap,
                            onDownloadTracks = { viewModel.downloadTracks(liveFolder.tracks) },
                            onCancelDownloads = { viewModel.cancelDownloads(liveFolder.tracks) },
                            onRemoveDownloads = { viewModel.removeTracksDownloads(liveFolder.tracks) },
                            onAddToPlaylist = { viewModel.openAddCollectionToPlaylist(liveFolder.tracks) },
                            onAddToQueue = { viewModel.addTracksToQueue(liveFolder.tracks) },
                            onTogglePin = { viewModel.togglePinFolder(liveFolder.name) },
                            onDismiss = viewModel::closeContextSheet,
                        )
                    }
                }
                is ContextSheetTarget.PlayerTrack -> {
                    val liveTrack = allTracks.firstOrNull { it.id == ctx.track.id } ?: ctx.track
                    PlayerTrackContextBottomSheet(
                        track = liveTrack,
                        monochromeCovers = preferences.monochromeCovers,
                        vinylMode = preferences.vinylMode,
                        sleepTimerState = playbackState.sleepTimer,
                        downloadProgress = downloadProgressMap[liveTrack.id],
                        onDownloadTrack = { viewModel.downloadTrack(liveTrack) },
                        onCancelDownload = { viewModel.cancelDownloads(listOf(liveTrack)) },
                        onRemoveDownload = { viewModel.removeTrackDownload(liveTrack) },
                        onAddToPlaylist = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, liveTrack) },
                        onAddToQueue = { viewModel.addToQueue(liveTrack) },
                        onGoToAlbum = { viewModel.goToAlbum(liveTrack) },
                        onGoToArtist = { viewModel.goToArtist(liveTrack) },
                        onToggleVinylMode = viewModel::setVinylMode,
                        onToggleMonochromeCovers = viewModel::setMonochromeCovers,
                        onOpenSleepTimer = { viewModel.openSheet(PlayerSheet.SLEEP_TIMER) },
                        onOpenTrackInfo = { viewModel.openSheet(PlayerSheet.TRACK_INFO, liveTrack) },
                        onShareTrack = { viewModel.shareTrack(liveTrack) },
                        onDismiss = viewModel::closeContextSheet,
                    )
                }
                is ContextSheetTarget.LibraryTrack -> {
                    val liveTrack = allTracks.firstOrNull { it.id == ctx.track.id } ?: ctx.track
                    LibraryTrackContextBottomSheet(
                        track = liveTrack,
                        monochromeCovers = preferences.monochromeCovers,
                        downloadProgress = downloadProgressMap[liveTrack.id],
                        onAddToPlaylist = { viewModel.openSheet(PlayerSheet.ADD_TO_PLAYLIST, liveTrack) },
                        onPlayNext = { viewModel.playNext(liveTrack) },
                        onAddToQueue = { viewModel.addToQueue(liveTrack) },
                        onDownloadTrack = { viewModel.downloadTrack(liveTrack) },
                        onCancelDownload = { viewModel.cancelDownloads(listOf(liveTrack)) },
                        onRemoveDownload = { viewModel.removeTrackDownload(liveTrack) },
                        onGoToAlbum = { viewModel.goToAlbum(liveTrack) },
                        onGoToArtist = { viewModel.goToArtist(liveTrack) },
                        onOpenTrackInfo = { viewModel.openSheet(PlayerSheet.TRACK_INFO, liveTrack) },
                        onShareTrack = { viewModel.shareTrack(liveTrack) },
                        onRemoveFromPlaylist = ctx.playlistId?.let { plId ->
                            { viewModel.removeTrackFromPlaylist(plId, liveTrack.id) }
                        },
                        onDeleteFromLibrary = { viewModel.deleteTrack(liveTrack) },
                        onDismiss = viewModel::closeContextSheet,
                    )
                }
                null -> Unit
            }

            // LAYER 5: Spotify-style Fullscreen Playlist Creation & Name/Details Edit Sheet
            when (val dlg = playlistDialog) {
                is PlaylistDialogState.Create -> CreatePlaylistFullscreenOverlay(
                    defaultName = dlg.defaultName,
                    onCreate = viewModel::confirmCreatePlaylist,
                    onDismiss = viewModel::dismissPlaylistDialog,
                )
                is PlaylistDialogState.EditDetails -> {
                    val livePlaylist = playlists.firstOrNull { it.id == dlg.playlist.id } ?: dlg.playlist
                    EditPlaylistDetailsSheet(
                        playlist = livePlaylist,
                        monochromeCovers = preferences.monochromeCovers,
                        onSave = { newName, newDescription, pickedUri ->
                            viewModel.savePlaylistDetails(
                                playlistId = livePlaylist.id,
                                name = newName,
                                description = newDescription,
                                pickedCoverUri = pickedUri,
                                existingCoverPath = livePlaylist.customCoverPath,
                            )
                        },
                        onDeletePlaylist = { viewModel.deletePlaylist(livePlaylist) },
                        onDismiss = viewModel::dismissPlaylistDialog,
                    )
                }
                PlaylistDialogState.Hidden -> Unit
            }

            // LAYER 5B: Monochrome Google Drive Connection & Sync Modal
            AnimatedVisibility(
                visible = isDriveModalOpen,
                enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(260)) + fadeIn(tween(200)),
                exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(220)) + fadeOut(tween(160)),
            ) {
                GoogleDriveModal(
                    preferences = preferences,
                    syncProgress = driveSyncProgress,
                    driveFolders = driveFolders,
                    driveFoldersLoading = driveFoldersLoading,
                    authError = driveAuthError,
                    onClose = { viewModel.openDriveModal(false) },
                    onSaveClientId = viewModel::saveDriveOAuthClientId,
                    onSignIn = viewModel::startDriveSignIn,
                    onSignOut = viewModel::signOutDrive,
                    onLoadFolders = viewModel::loadDriveFolders,
                    onSelectRootFolder = viewModel::selectDriveRootFolder,
                    onSyncWithDrive = viewModel::syncWithGoogleDrive,
                    onLoadLibraryFromDrive = viewModel::loadLibraryFromDrive,
                    onFullRescanDrive = viewModel::fullRescanGoogleDrive,
                    onCopiedFeedback = viewModel::showToast,
                )
            }

            // LAYER 5C: Select Artist Picker Sheet, Language Picker Sheet, Mona Loader Guide & Share Progress Modal
            if (artistPickerCandidates.isNotEmpty()) {
                SelectArtistBottomSheet(
                    artists = artistPickerCandidates,
                    onSelectArtist = viewModel::openArtistByName,
                    onDismiss = viewModel::dismissArtistPicker,
                )
            }

            if (showLanguagePicker) {
                LanguagePickerBottomSheet(
                    selectedTag = activeLanguageTag,
                    onSelectLanguage = { tag ->
                        showLanguagePicker = false
                        viewModel.setAppLanguage(tag)
                    },
                    onDismiss = { showLanguagePicker = false },
                )
            }

            AnimatedVisibility(
                visible = showMonaLoaderGuide,
                enter = slideInVertically(initialOffsetY = { it / 6 }, animationSpec = tween(240)) + fadeIn(tween(180)),
                exit = slideOutVertically(targetOffsetY = { it / 6 }, animationSpec = tween(200)) + fadeOut(tween(150)),
            ) {
                MonaLoaderGuideOverlay(
                    onDismiss = { showMonaLoaderGuide = false },
                    onCopiedFeedback = viewModel::showToast,
                )
            }

            if (shareProgress.isVisible) {
                ShareOperationProgressDialog(state = shareProgress)
            }

            // LAYER 6: Fluid floating optical glass Toast HUD
            val toastEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
            AnimatedVisibility(
                visible = activeToastMessage != null,
                enter = fadeIn(tween(280, easing = toastEasing)) +
                    slideInVertically(tween(300, easing = toastEasing)) { -it / 2 } +
                    scaleIn(tween(280, easing = toastEasing), initialScale = 0.94f),
                exit = fadeOut(tween(260, easing = toastEasing)) +
                    slideOutVertically(tween(280, easing = toastEasing)) { -it / 3 } +
                    scaleOut(tween(260, easing = toastEasing), targetScale = 0.94f),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 74.dp, start = 20.dp, end = 20.dp),
            ) {
                displayToast?.let { msg ->
                    val glass = LocalMonoGlass.current
                    LiquidGlassSurface(
                        shape = CircleShape,
                        cornerRadius = 24.dp,
                        level = GlassLevel.Menu,
                        useBackdropBlur = true,
                    ) {
                        AnimatedContent(
                            targetState = msg,
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.align(Alignment.Center),
                            transitionSpec = {
                                (fadeIn(tween(150, easing = toastEasing))
                                    .togetherWith(fadeOut(tween(110, easing = toastEasing))))
                                    .using(
                                        SizeTransform(clip = true) { _, _ ->
                                            spring(
                                                dampingRatio = 0.9f,
                                                stiffness = 420f,
                                            )
                                        },
                                    )
                            },
                            label = "toastTextTransition",
                        ) { text ->
                            Text(
                                text = text,
                                style = MaterialTheme.typography.labelLarge,
                                color = glass.textPrimary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
