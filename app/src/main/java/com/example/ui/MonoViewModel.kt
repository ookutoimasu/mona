package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.cast.CastDevice
import com.example.cast.CastUiState
import com.example.connect.MonaConnectConfig
import com.example.connect.MonaConnectUiState
import com.example.connect.MonaPeerDevice
import com.example.connect.defaultMonaDeviceName
import com.example.update.AppUpdateManager
import com.example.update.AppUpdateUiState
import com.example.update.DEFAULT_GITHUB_RELEASES_REPO
import com.example.update.GitHubReleaseInfo
import com.example.data.artists.ArtistPhotoRepository
import com.example.data.db.LyricsEntity
import com.example.data.db.MonoDatabase
import com.example.data.db.TrackEntity
import com.example.data.drive.DriveAuthResult
import com.example.data.drive.DriveFolderItem
import com.example.data.drive.DriveScopeUpgradeException
import com.example.data.drive.DriveSyncProgress
import com.example.data.drive.GoogleDriveApiClient
import com.example.data.drive.GoogleDriveAuthManager
import com.example.data.drive.GoogleDriveShareManager
import com.example.data.drive.GoogleDriveSyncRepository
import com.example.data.drive.OfflineDownloadManager
import com.example.data.drive.PublishedShareResult
import com.example.data.drive.SharedCollectionKind
import com.example.data.drive.SharedCollectionManifest
import com.example.data.drive.TrackDownloadProgress
import com.example.data.importer.ImportProgress
import com.example.data.importer.LocalMusicImporter
import com.example.data.lyrics.LyricsLookupStatus
import com.example.data.lyrics.LyricsRepository
import com.example.data.metadata.parseTrackArtists
import com.example.data.prefs.LibrarySortOption
import com.example.data.prefs.PreferencesRepository
import com.example.data.prefs.UserPreferences
import com.example.data.repo.MusicRepository
import com.example.data.repo.StorageStats
import com.example.jam.MonaJamCommand
import com.example.jam.MonaJamCommandType
import com.example.jam.MonaJamGuestMode
import com.example.jam.MonaJamManager
import com.example.jam.MonaJamProtocol
import com.example.jam.MonaJamRole
import com.example.jam.MonaJamUiState
import com.example.playback.PlaybackContextType
import com.example.playback.PlaybackController
import com.example.playback.PlaybackUiState
import com.example.playback.SleepTimerOption
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class MainNavTab {
    HOME,
    SEARCH,
    LIBRARY,
}

enum class SearchFilter {
    ALL,
    SONGS,
    ARTISTS,
    ALBUMS,
    PLAYLISTS,
    FOLDERS,
}

enum class LibraryFilter {
    PLAYLISTS,
    ARTISTS,
    ALBUMS,
    FOLDERS,
    DOWNLOADED,
}

enum class PlayerSheet {
    NONE,
    QUEUE,
    DEVICES,
    LYRICS,
    TRACK_INFO,
    SLEEP_TIMER,
    ADD_TO_PLAYLIST,
    LIBRARY_CREATE,
    ADD_SONGS_TO_PLAYLIST,
    JAM_SESSION,
    JAM_JOIN,
}

sealed interface DetailTarget {
    data class AlbumDetail(val albumName: String, val artistName: String? = null) : DetailTarget
    data class PlaylistDetail(val playlistId: String) : DetailTarget
    data class FolderDetail(val folderName: String) : DetailTarget
    data class ArtistDetail(val artistName: String) : DetailTarget
    data object LikedSongsDetail : DetailTarget
}

sealed interface ContextSheetTarget {
    data class Playlist(val playlistId: String) : ContextSheetTarget
    data object LikedSongs : ContextSheetTarget
    data class Album(val albumName: String, val artistName: String? = null) : ContextSheetTarget
    data class Folder(val folderName: String) : ContextSheetTarget
    data class PlayerTrack(val track: TrackEntity) : ContextSheetTarget
    data class LibraryTrack(val track: TrackEntity, val playlistId: String? = null) : ContextSheetTarget
}

sealed interface PlaylistEditorScreenState {
    data object None : PlaylistEditorScreenState
    data class EditPlaylist(val playlistId: String) : PlaylistEditorScreenState
    data class AddSongs(val playlistId: String) : PlaylistEditorScreenState
}

sealed interface PlaylistDialogState {
    data object Hidden : PlaylistDialogState
    data class Create(
        val pendingTrackId: String? = null,
        val pendingTrackIds: List<String> = emptyList(),
        val defaultName: String = "My playlist #1",
        val openAfterCreate: Boolean = true,
    ) : PlaylistDialogState

    data class EditDetails(
        val playlist: PlaylistUiModel,
    ) : PlaylistDialogState
}

data class PlaylistUiModel(
    val id: String,
    val name: String,
    val description: String,
    val customCoverPath: String? = null,
    val isPinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val tracks: List<TrackEntity>,
) {
    val coverPaths: List<String?>
        get() {
            val custom = customCoverPath?.takeIf(String::isNotBlank)
            return if (custom != null) {
                listOf(custom)
            } else {
                tracks.mapNotNull { it.coverPath?.takeIf(String::isNotBlank) }.distinct().take(4)
            }
        }

    val totalDurationMs: Long
        get() = tracks.sumOf { it.durationMs }

    val latestPlayedAt: Long
        get() = tracks.maxOfOrNull { it.lastPlayedAt } ?: 0L
}

data class AlbumGroup(
    val name: String,
    val artist: String,
    val year: Int?,
    val tracks: List<TrackEntity>,
    val coverPath: String?,
    val totalDurationMs: Long,
    val latestAddedAt: Long,
    val latestPlayedAt: Long,
    val isPinned: Boolean = false,
)

data class RecentlyAddedCollectionItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val coverPaths: List<String?>,
    val timestamp: Long,
    val target: DetailTarget,
    val contextTarget: ContextSheetTarget,
)

fun isValidAlbumName(albumName: String?): Boolean {
    val trimmed = albumName?.trim().orEmpty()
    return trimmed.isNotBlank() && !trimmed.equals("Unknown Album", ignoreCase = true)
}

fun buildRecentlyAddedCollections(
    albums: List<AlbumGroup>,
    playlists: List<PlaylistUiModel>,
    limit: Int = 16,
): List<RecentlyAddedCollectionItem> {
    val seenAlbumKeys = LinkedHashSet<String>()
    val albumItems = albums.mapNotNull { album ->
        if (!isValidAlbumName(album.name)) return@mapNotNull null
        val key = album.name.trim().lowercase(java.util.Locale.ROOT)
        if (!seenAlbumKeys.add(key)) return@mapNotNull null
        RecentlyAddedCollectionItem(
            id = "recent_album_$key",
            title = album.name,
            subtitle = album.artist,
            coverPaths = listOfNotNull(album.coverPath),
            timestamp = album.latestAddedAt,
            target = DetailTarget.AlbumDetail(album.name, album.artist),
            contextTarget = ContextSheetTarget.Album(album.name, album.artist),
        )
    }
    val playlistItems = playlists.mapNotNull { playlist ->
        if (playlist.tracks.isEmpty()) return@mapNotNull null
        RecentlyAddedCollectionItem(
            id = "recent_playlist_${playlist.id}",
            title = playlist.name,
            subtitle = "Playlist · ${playlist.tracks.size} ${if (playlist.tracks.size == 1) "song" else "songs"}",
            coverPaths = playlist.coverPaths,
            timestamp = playlist.createdAt,
            target = DetailTarget.PlaylistDetail(playlist.id),
            contextTarget = ContextSheetTarget.Playlist(playlist.id),
        )
    }
    return (albumItems + playlistItems)
        .sortedByDescending { it.timestamp }
        .take(limit)
}

data class ArtistGroup(
    val name: String,
    val tracks: List<TrackEntity>,
    val albumCount: Int,
    val coverPath: String?,
    val totalDurationMs: Long,
    val latestAddedAt: Long,
    val latestPlayedAt: Long,
)

data class FolderGroup(
    val name: String,
    val tracks: List<TrackEntity>,
    val totalDurationMs: Long,
    val previewCoverPath: String?,
    val latestAddedAt: Long,
    val latestPlayedAt: Long,
    val isPinned: Boolean = false,
)

data class QuickAccessItem(
    val id: String,
    val title: String,
    val coverPaths: List<String?>,
    val isLikedSongs: Boolean,
    val target: DetailTarget,
)

data class ShareProgressUiState(
    val isVisible: Boolean = false,
    val title: String = "",
    val processed: Int = 0,
    val total: Int = 0,
)

data class SharedCollectionPreviewUiState(
    val isOpen: Boolean = false,
    val isLoading: Boolean = false,
    val manifestFileId: String = "",
    val manifest: SharedCollectionManifest? = null,
    val errorMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class MonoViewModel(application: Application) : AndroidViewModel(application) {

    private val database = MonoDatabase.getInstance(application)
    private val repository = MusicRepository(
        context = application,
        trackDao = database.trackDao(),
        playlistDao = database.playlistDao(),
        lyricsDao = database.lyricsDao(),
        importer = LocalMusicImporter(application),
    )
    private val prefsRepository = PreferencesRepository(application)
    private val lyricsRepository = LyricsRepository(
        context = application,
        lyricsDao = database.lyricsDao(),
    )
    private val artistPhotoRepository = ArtistPhotoRepository(application)
    private val driveAuthManager = GoogleDriveAuthManager.getInstance(application)
    private val driveApiClient = GoogleDriveApiClient(driveAuthManager)
    private val driveSyncRepository = GoogleDriveSyncRepository(
        context = application,
        apiClient = driveApiClient,
        trackDao = database.trackDao(),
        playlistDao = database.playlistDao(),
        lyricsDao = database.lyricsDao(),
        prefsRepository = prefsRepository,
        artistPhotoRepository = artistPhotoRepository,
    )
    private val driveShareManager = GoogleDriveShareManager(
        apiClient = driveApiClient,
        trackDao = database.trackDao(),
        playlistDao = database.playlistDao(),
    )
    private val offlineDownloadManager = OfflineDownloadManager(
        context = application,
        authManager = driveAuthManager,
        trackDao = database.trackDao(),
        onStorageChanged = { refreshStorageStats() },
        onMessage = { msg -> showToast(msg) },
    )

    val playbackController = PlaybackController(
        context = application,
        onTrackStarted = { trackId ->
            viewModelScope.launch { repository.markTrackPlayed(trackId) }
        },
        onDurationDiscovered = { trackId, durationMs ->
            viewModelScope.launch { repository.updateTrackDurationIfMissing(trackId, durationMs) }
        },
        onCheckpoint = { trackId, posMs ->
            viewModelScope.launch { prefsRepository.savePlaybackCheckpoint(trackId, posMs) }
        },
        onModesChanged = { shuffle, repeatCode ->
            viewModelScope.launch { prefsRepository.savePlaybackModes(shuffle, repeatCode) }
        },
        onSleepTimerEnded = {
            showToast("Sleep timer ended")
        },
        onMessage = { msg ->
            showToast(msg)
        },
    )

    private val updateManager = AppUpdateManager(
        context = application,
        onMessage = { msg -> showToast(msg) },
    )

    private val monaJamManager = MonaJamManager(
        getFirebaseBaseUrl = { preferences.value.monaConnectFirebaseUrl },
        ensureDriveFileShared = { fileId ->
            driveApiClient.grantAnyoneReaderPermission(fileId)
        },
        onHostCommandReceived = ::handleJamHostCommand,
        onGuestStateUpdated = ::handleJamGuestStateSync,
        onSessionMessage = { msg -> showToast(msg) },
    )

    val preferences: StateFlow<UserPreferences> = prefsRepository.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserPreferences())

    val playbackState: StateFlow<PlaybackUiState> = playbackController.state
    val castState: StateFlow<CastUiState> = playbackController.castState
    val connectState: StateFlow<MonaConnectUiState> = playbackController.connectState
    val updateState: StateFlow<AppUpdateUiState> = updateManager.state
    val jamState: StateFlow<MonaJamUiState> = monaJamManager.uiState

    // Keep full library visible even in Offline mode; non-downloaded Drive tracks are dimmed & blocked in place
    val allTracks: StateFlow<List<TrackEntity>> = repository.allTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val favoriteTracks: StateFlow<List<TrackEntity>> = repository.favoriteTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentTracks: StateFlow<List<TrackEntity>> = repository.recentTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentlyAddedTracks: StateFlow<List<TrackEntity>> = allTracks
        .map { tracks -> tracks.sortedByDescending { it.addedAt }.take(16) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val playlists: StateFlow<List<PlaylistUiModel>> = combine(
        repository.allPlaylists,
        repository.allPlaylistRefs,
        allTracks,
    ) { entities, crossRefs, tracks ->
        val trackMap = tracks.associateBy { it.id }
        val refsByPlaylist = crossRefs.groupBy { it.playlistId }
        entities.map { entity ->
            val orderedTracks = refsByPlaylist[entity.id]
                .orEmpty()
                .sortedBy { it.position }
                .mapNotNull { trackMap[it.trackId] }
            PlaylistUiModel(
                id = entity.id,
                name = entity.name,
                description = entity.description,
                customCoverPath = entity.customCoverPath,
                isPinned = entity.isPinned,
                createdAt = entity.createdAt,
                updatedAt = entity.updatedAt,
                tracks = orderedTracks,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedTrackIds: StateFlow<Set<String>> = combine(
        favoriteTracks,
        playlists,
    ) { favs, pls ->
        buildSet {
            favs.forEach { add(it.id) }
            pls.forEach { pl -> pl.tracks.forEach { add(it.id) } }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val albumGroups: StateFlow<List<AlbumGroup>> = combine(
        allTracks,
        preferences,
    ) { tracks, prefs ->
        tracks.groupBy { it.album.ifBlank { "Unknown Album" } }
            .entries
            .map { (albumName, items) ->
                val sorted = items.sortedWith(
                    compareBy<TrackEntity> { it.trackNumber ?: Int.MAX_VALUE }
                        .thenBy { it.title.lowercase() },
                )
                val primaryArtist = sorted
                    .map { it.albumArtist.ifBlank { it.artist } }
                    .groupingBy { it }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key ?: "Unknown Artist"
                AlbumGroup(
                    name = albumName,
                    artist = primaryArtist,
                    year = sorted.mapNotNull { it.year }.firstOrNull(),
                    tracks = sorted,
                    coverPath = sorted.firstOrNull { !it.coverPath.isNullOrBlank() }?.coverPath,
                    totalDurationMs = sorted.sumOf { it.durationMs },
                    latestAddedAt = sorted.maxOfOrNull { it.addedAt } ?: 0L,
                    latestPlayedAt = sorted.maxOfOrNull { it.lastPlayedAt } ?: 0L,
                    isPinned = albumName in prefs.pinnedAlbums,
                )
            }
            .sortedBy { it.name.lowercase() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentlyAddedCollections: StateFlow<List<RecentlyAddedCollectionItem>> = combine(
        albumGroups,
        playlists,
    ) { albums, pls ->
        buildRecentlyAddedCollections(albums = albums, playlists = pls, limit = 16)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val artistGroups: StateFlow<List<ArtistGroup>> = combine(
        allTracks,
        artistPhotoRepository.artistPhotos,
    ) { tracks, artistPhotoMap ->
        val displayNames = LinkedHashMap<String, String>()
        val bucketTracks = LinkedHashMap<String, LinkedHashSet<TrackEntity>>()
        for (track in tracks) {
            val parsedArtists = parseTrackArtists(track.artist)
            for (artistName in parsedArtists) {
                val key = artistName.lowercase(java.util.Locale.ROOT)
                displayNames.putIfAbsent(key, artistName)
                bucketTracks.getOrPut(key) { LinkedHashSet() }.add(track)
            }
        }
        bucketTracks.entries
            .map { (key, itemSet) ->
                val items = itemSet.toList()
                val displayName = displayNames[key] ?: key
                val photoKey = ArtistPhotoRepository.normalizeArtistKey(displayName)
                val resolvedPortrait = artistPhotoMap[photoKey]
                    ?: items.firstOrNull { !it.coverPath.isNullOrBlank() }?.coverPath
                ArtistGroup(
                    name = displayName,
                    tracks = items.sortedBy { it.title.lowercase(java.util.Locale.ROOT) },
                    albumCount = items.map { it.album.ifBlank { "Unknown Album" }.lowercase(java.util.Locale.ROOT) }.distinct().size,
                    coverPath = resolvedPortrait,
                    totalDurationMs = items.sumOf { it.durationMs },
                    latestAddedAt = items.maxOfOrNull { it.addedAt } ?: 0L,
                    latestPlayedAt = items.maxOfOrNull { it.lastPlayedAt } ?: 0L,
                )
            }
            .sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val folderGroups: StateFlow<List<FolderGroup>> = combine(
        allTracks,
        preferences,
    ) { tracks, prefs ->
        tracks
            .filterNot { isInternalAppFolderTrack(it) }
            .groupBy { it.folderName.ifBlank { "Device" } }
            .entries
            .filterNot { (name, _) -> isInternalAppFolderName(name) }
            .sortedBy { it.key.lowercase(java.util.Locale.ROOT) }
            .map { (name, items) ->
                FolderGroup(
                    name = name,
                    tracks = items,
                    totalDurationMs = items.sumOf { it.durationMs },
                    previewCoverPath = items.firstOrNull { !it.coverPath.isNullOrBlank() }?.coverPath,
                    latestAddedAt = items.maxOfOrNull { it.addedAt } ?: 0L,
                    latestPlayedAt = items.maxOfOrNull { it.lastPlayedAt } ?: 0L,
                    isPinned = name in prefs.pinnedFolders,
                )
            }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val quickAccessItems: StateFlow<List<QuickAccessItem>> = combine(
        favoriteTracks,
        playlists,
        albumGroups,
        folderGroups,
    ) { favorites, plList, albums, folders ->
        buildList {
            if (favorites.isNotEmpty() || plList.isNotEmpty() || albums.isNotEmpty()) {
                add(
                    QuickAccessItem(
                        id = "quick_liked_songs",
                        title = "Liked Songs",
                        coverPaths = emptyList(),
                        isLikedSongs = true,
                        target = DetailTarget.LikedSongsDetail,
                    ),
                )
            }
            plList.sortedByDescending { maxOf(it.latestPlayedAt, it.createdAt) }.forEach { pl ->
                if (size < 6) {
                    add(
                        QuickAccessItem(
                            id = "quick_pl_${pl.id}",
                            title = pl.name,
                            coverPaths = pl.coverPaths,
                            isLikedSongs = false,
                            target = DetailTarget.PlaylistDetail(pl.id),
                        ),
                    )
                }
            }
            albums.sortedByDescending { maxOf(it.latestPlayedAt, it.latestAddedAt) }.forEach { alb ->
                if (size < 6) {
                    add(
                        QuickAccessItem(
                            id = "quick_alb_${alb.name}",
                            title = alb.name,
                            coverPaths = listOfNotNull(alb.coverPath),
                            isLikedSongs = false,
                            target = DetailTarget.AlbumDetail(alb.name, alb.artist),
                        ),
                    )
                }
            }
            folders.sortedByDescending { maxOf(it.latestPlayedAt, it.latestAddedAt) }.forEach { folder ->
                if (size < 6) {
                    add(
                        QuickAccessItem(
                            id = "quick_dir_${folder.name}",
                            title = folder.name,
                            coverPaths = listOfNotNull(folder.previewCoverPath),
                            isLikedSongs = false,
                            target = DetailTarget.FolderDetail(folder.name),
                        ),
                    )
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selectedTab = MutableStateFlow(MainNavTab.HOME)
    val selectedTab: StateFlow<MainNavTab> = _selectedTab.asStateFlow()

    private val _libraryFilter = MutableStateFlow(LibraryFilter.PLAYLISTS)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    private val _searchFilter = MutableStateFlow(SearchFilter.ALL)
    val searchFilter: StateFlow<SearchFilter> = _searchFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _detailTarget = MutableStateFlow<DetailTarget?>(null)
    val detailTarget: StateFlow<DetailTarget?> = _detailTarget.asStateFlow()

    private val _isSettingsOpen = MutableStateFlow(false)
    val isSettingsOpen: StateFlow<Boolean> = _isSettingsOpen.asStateFlow()

    private val _isPlayerExpanded = MutableStateFlow(false)
    val isPlayerExpanded: StateFlow<Boolean> = _isPlayerExpanded.asStateFlow()

    private val _activeSheet = MutableStateFlow(PlayerSheet.NONE)
    val activeSheet: StateFlow<PlayerSheet> = _activeSheet.asStateFlow()

    private val _inspectedTrack = MutableStateFlow<TrackEntity?>(null)
    val inspectedTrack: StateFlow<TrackEntity?> = _inspectedTrack.asStateFlow()

    private val _playlistDialog = MutableStateFlow<PlaylistDialogState>(PlaylistDialogState.Hidden)
    val playlistDialog: StateFlow<PlaylistDialogState> = _playlistDialog.asStateFlow()

    private val _addSongsPlaylistId = MutableStateFlow<String?>(null)
    val addSongsPlaylistId: StateFlow<String?> = _addSongsPlaylistId.asStateFlow()

    private val _contextSheetTarget = MutableStateFlow<ContextSheetTarget?>(null)
    val contextSheetTarget: StateFlow<ContextSheetTarget?> = _contextSheetTarget.asStateFlow()

    private val _playlistEditorScreen = MutableStateFlow<PlaylistEditorScreenState>(PlaylistEditorScreenState.None)
    val playlistEditorScreen: StateFlow<PlaylistEditorScreenState> = _playlistEditorScreen.asStateFlow()

    private val _isFullscreenLyricsOpen = MutableStateFlow(false)
    val isFullscreenLyricsOpen: StateFlow<Boolean> = _isFullscreenLyricsOpen.asStateFlow()

    private val _bulkTracksForPlaylist = MutableStateFlow<List<TrackEntity>>(emptyList())
    val bulkTracksForPlaylist: StateFlow<List<TrackEntity>> = _bulkTracksForPlaylist.asStateFlow()

    private val _excludePlaylistIdForBulk = MutableStateFlow<String?>(null)
    val excludePlaylistIdForBulk: StateFlow<String?> = _excludePlaylistIdForBulk.asStateFlow()

    private val _storageStats = MutableStateFlow(StorageStats())
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    private val _importProgress = MutableStateFlow(ImportProgress())
    val importProgress: StateFlow<ImportProgress> = _importProgress.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _isDriveModalOpen = MutableStateFlow(false)
    val isDriveModalOpen: StateFlow<Boolean> = _isDriveModalOpen.asStateFlow()

    private val _driveSyncProgress = MutableStateFlow(DriveSyncProgress())
    val driveSyncProgress: StateFlow<DriveSyncProgress> = _driveSyncProgress.asStateFlow()

    private val _driveFolders = MutableStateFlow<List<DriveFolderItem>>(emptyList())
    val driveFolders: StateFlow<List<DriveFolderItem>> = _driveFolders.asStateFlow()

    private val _driveFoldersLoading = MutableStateFlow(false)
    val driveFoldersLoading: StateFlow<Boolean> = _driveFoldersLoading.asStateFlow()

    private val _driveAuthError = MutableStateFlow<String?>(null)
    val driveAuthError: StateFlow<String?> = _driveAuthError.asStateFlow()

    private val _artistPickerCandidates = MutableStateFlow<List<String>>(emptyList())
    val artistPickerCandidates: StateFlow<List<String>> = _artistPickerCandidates.asStateFlow()

    private val _shareProgress = MutableStateFlow(ShareProgressUiState())
    val shareProgress: StateFlow<ShareProgressUiState> = _shareProgress.asStateFlow()

    private val _pendingSharePayload = MutableStateFlow<PublishedShareResult?>(null)
    val pendingSharePayload: StateFlow<PublishedShareResult?> = _pendingSharePayload.asStateFlow()

    private val _isImportShareDialogOpen = MutableStateFlow(false)
    val isImportShareDialogOpen: StateFlow<Boolean> = _isImportShareDialogOpen.asStateFlow()

    private val _sharedPreview = MutableStateFlow(SharedCollectionPreviewUiState())
    val sharedPreview: StateFlow<SharedCollectionPreviewUiState> = _sharedPreview.asStateFlow()

    val downloadProgressMap: StateFlow<Map<String, TrackDownloadProgress>> = offlineDownloadManager.downloads

    val currentTrackLyrics: StateFlow<LyricsEntity?> = playbackState
        .flatMapLatest { state ->
            val id = state.currentTrack?.id
            if (id != null) repository.observeLyrics(id) else flowOf(null)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val currentTrackLyricsStatus: StateFlow<LyricsLookupStatus> = combine(
        playbackState.map { it.currentTrack?.id }.distinctUntilChanged(),
        lyricsRepository.statusByTrack,
    ) { trackId, statuses ->
        if (trackId == null) LyricsLookupStatus.IDLE else (statuses[trackId] ?: LyricsLookupStatus.IDLE)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LyricsLookupStatus.IDLE)

    init {
        viewModelScope.launch {
            repository.normalizeLegacyMetadata()
        }
        viewModelScope.launch {
            repository.allTracks.collect { tracks ->
                playbackController.updateTrackCatalog(tracks)
            }
        }
        viewModelScope.launch {
            preferences
                .map { it.smoothFadeEnabled to it.crossfadeSeconds }
                .distinctUntilChanged()
                .collect { (smoothFade, crossfadeSec) ->
                    playbackController.applyTransitionSettings(smoothFade, crossfadeSec)
                }
        }
        viewModelScope.launch {
            preferences
                .map { it.vinylMode }
                .distinctUntilChanged()
                .collect { vinylEnabled ->
                    playbackController.setVinylMode(vinylEnabled)
                }
        }
        viewModelScope.launch {
            jamState
                .map { it.isActive }
                .distinctUntilChanged()
                .collect { jamActive ->
                    playbackController.setJamSessionActive(jamActive)
                }
        }
        viewModelScope.launch {
            var lastPublishedTrackId: String? = null
            var lastPublishedPlaying: Boolean? = null
            var lastPublishedQueueCount = -1
            var lastPublishedPosMs = -1L
            playbackState.collect { state ->
                if (jamState.value.role != MonaJamRole.HOST) return@collect
                val trackId = state.currentTrack?.id
                val posJump = lastPublishedPosMs >= 0L && kotlin.math.abs(state.positionMs - lastPublishedPosMs) > 2_500L
                val changed = trackId != lastPublishedTrackId ||
                    state.isPlaying != lastPublishedPlaying ||
                    state.queue.size != lastPublishedQueueCount ||
                    posJump
                if (changed) {
                    lastPublishedTrackId = trackId
                    lastPublishedPlaying = state.isPlaying
                    lastPublishedQueueCount = state.queue.size
                    lastPublishedPosMs = state.positionMs
                    monaJamManager.publishHostPlayback(state)
                }
            }
        }
        // Automatically resolve lyrics on track change (offline-first: Room -> embedded -> Drive -> LRCLIB)
        viewModelScope.launch {
            playbackState
                .map { it.currentTrack }
                .distinctUntilChangedBy { it?.id }
                .collect { track ->
                    if (track != null) {
                        resolveLyrics(track, forceRetry = false)
                    }
                }
        }
        viewModelScope.launch {
            val stableDeviceId = prefsRepository.getOrCreateConnectDeviceId()
            preferences
                .map { prefs ->
                    MonaConnectConfig(
                        deviceId = prefs.monaConnectDeviceId.ifBlank { stableDeviceId },
                        deviceName = prefs.monaConnectDeviceName.ifBlank { defaultMonaDeviceName() },
                        enabled = prefs.monaConnectEnabled,
                        firebaseUrl = prefs.monaConnectFirebaseUrl,
                        driveAccountEmail = if (prefs.driveConnected) prefs.driveAccountEmail else "",
                        connectCode = prefs.monaConnectCode,
                    )
                }
                .distinctUntilChanged()
                .collect { cfg ->
                    playbackController.updateMonaConnectConfig(cfg)
                }
        }
        viewModelScope.launch {
            val prefs = prefsRepository.preferencesFlow.first()
            val tracks = repository.getAllSnapshot()
            playbackController.restoreSessionIfIdle(
                tracks = tracks,
                lastTrackId = prefs.lastTrackId,
                lastPositionMs = prefs.lastPositionMs,
                shuffleEnabled = prefs.shuffleEnabled,
                repeatCode = prefs.repeatMode,
            )
            updateManager.maybeAutoCheck(
                configuredRepo = prefs.githubReleasesRepo.ifBlank { DEFAULT_GITHUB_RELEASES_REPO },
                autoCheckEnabled = prefs.autoCheckUpdates,
                lastCheckAtMs = prefs.lastUpdateCheckAt,
                onTimestampRecorded = { ts ->
                    viewModelScope.launch { prefsRepository.setLastUpdateCheckAt(ts) }
                },
            )
        }
    }

    fun selectTab(tab: MainNavTab) {
        _selectedTab.value = tab
        _detailTarget.value = null
        _isSettingsOpen.value = false
    }

    fun selectLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
    }

    fun selectSearchFilter(filter: SearchFilter) {
        _searchFilter.value = filter
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun recordRecentSearch(query: String) {
        viewModelScope.launch { prefsRepository.addRecentSearch(query) }
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch { prefsRepository.removeRecentSearch(query) }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { prefsRepository.clearRecentSearches() }
    }

    fun openDetail(target: DetailTarget) {
        _isPlayerExpanded.value = false
        _isSettingsOpen.value = false
        _detailTarget.value = target
    }

    fun closeDetail() {
        _detailTarget.value = null
    }

    fun goToAlbum(track: TrackEntity) {
        openDetail(DetailTarget.AlbumDetail(track.album.ifBlank { "Unknown Album" }, track.albumArtist.ifBlank { track.artist }))
    }

    fun goToArtist(track: TrackEntity) {
        openArtistPickerOrDetail(track.artist)
    }

    fun openArtistPickerOrDetail(artistString: String) {
        val parsed = parseTrackArtists(artistString)
        if (parsed.size <= 1) {
            openArtistByName(parsed.firstOrNull() ?: "Unknown Artist")
        } else {
            _contextSheetTarget.value = null
            _artistPickerCandidates.value = parsed
        }
    }

    fun openArtistByName(artistName: String) {
        _artistPickerCandidates.value = emptyList()
        openDetail(DetailTarget.ArtistDetail(artistName.trim().ifBlank { "Unknown Artist" }))
    }

    fun dismissArtistPicker() {
        _artistPickerCandidates.value = emptyList()
    }

    fun openSettings(open: Boolean) {
        if (open) {
            refreshStorageStats()
            _isPlayerExpanded.value = false
        }
        _isSettingsOpen.value = open
    }

    fun expandPlayer(expand: Boolean) {
        _isPlayerExpanded.value = expand
        if (!expand) {
            _isFullscreenLyricsOpen.value = false
        }
    }

    fun openFullscreenLyrics(open: Boolean) {
        _isFullscreenLyricsOpen.value = open
    }

    fun openContextSheet(target: ContextSheetTarget) {
        _contextSheetTarget.value = target
    }

    fun closeContextSheet() {
        _contextSheetTarget.value = null
    }

    fun openEditPlaylistScreen(playlistId: String) {
        _contextSheetTarget.value = null
        _playlistEditorScreen.value = PlaylistEditorScreenState.EditPlaylist(playlistId)
    }

    fun openAddSongsScreen(playlistId: String) {
        _contextSheetTarget.value = null
        _addSongsPlaylistId.value = playlistId
        _playlistEditorScreen.value = PlaylistEditorScreenState.AddSongs(playlistId)
    }

    fun closePlaylistEditorScreen() {
        _playlistEditorScreen.value = PlaylistEditorScreenState.None
    }

    fun openSheet(sheet: PlayerSheet, trackForAction: TrackEntity? = null) {
        if (sheet == PlayerSheet.DEVICES) {
            playbackController.refreshAudioOutput()
        }
        if (trackForAction != null) {
            _inspectedTrack.value = trackForAction
            _bulkTracksForPlaylist.value = emptyList()
            _excludePlaylistIdForBulk.value = null
        }
        _activeSheet.value = sheet
    }

    fun openAddSongsToPlaylistSheet(playlistId: String) {
        openAddSongsScreen(playlistId)
    }

    fun openAddCollectionToPlaylist(
        tracks: List<TrackEntity>,
        excludePlaylistId: String? = null,
    ) {
        if (tracks.isEmpty()) {
            showToast("No songs to add")
            return
        }
        _contextSheetTarget.value = null
        _bulkTracksForPlaylist.value = tracks
        _excludePlaylistIdForBulk.value = excludePlaylistId
        _activeSheet.value = PlayerSheet.ADD_TO_PLAYLIST
    }

    fun addBulkTracksToPlaylist(targetPlaylistId: String) {
        val tracksToAdd = _bulkTracksForPlaylist.value
        val playlistName = playlists.value.firstOrNull { it.id == targetPlaylistId }?.name ?: "playlist"
        closeSheet()
        if (tracksToAdd.isEmpty()) return
        viewModelScope.launch {
            repository.addTracksToPlaylist(targetPlaylistId, tracksToAdd.map { it.id })
            val count = tracksToAdd.size
            showToast("Added $count ${if (count == 1) "song" else "songs"} to \"$playlistName\"")
        }
    }

    fun closeSheet() {
        _activeSheet.value = PlayerSheet.NONE
        _bulkTracksForPlaylist.value = emptyList()
        _excludePlaylistIdForBulk.value = null
    }

    // Playlist dialogs & CRUD
    private fun nextDefaultPlaylistName(): String {
        val existingNames = playlists.value.map { it.name.lowercase() }.toSet()
        var index = playlists.value.size + 1
        while ("my playlist #$index" in existingNames) {
            index++
        }
        return "My playlist #$index"
    }

    fun showCreatePlaylistDialog(
        pendingTrackId: String? = null,
        pendingTrackIds: List<String> = emptyList(),
        openAfterCreate: Boolean = pendingTrackId == null && pendingTrackIds.isEmpty(),
    ) {
        _playlistDialog.value = PlaylistDialogState.Create(
            pendingTrackId = pendingTrackId,
            pendingTrackIds = pendingTrackIds,
            defaultName = nextDefaultPlaylistName(),
            openAfterCreate = openAfterCreate,
        )
    }

    fun showEditPlaylistDetails(playlist: PlaylistUiModel) {
        _contextSheetTarget.value = null
        _playlistDialog.value = PlaylistDialogState.EditDetails(playlist = playlist)
    }

    fun dismissPlaylistDialog() {
        _playlistDialog.value = PlaylistDialogState.Hidden
    }

    fun confirmCreatePlaylist(name: String) {
        val state = _playlistDialog.value as? PlaylistDialogState.Create ?: return
        val finalName = name.trim().ifBlank { state.defaultName }
        _playlistDialog.value = PlaylistDialogState.Hidden
        viewModelScope.launch {
            val created = repository.createPlaylist(finalName, "", state.pendingTrackId)
            if (state.pendingTrackIds.isNotEmpty()) {
                repository.addTracksToPlaylist(created.id, state.pendingTrackIds)
                val count = state.pendingTrackIds.size
                showToast("Added $count ${if (count == 1) "song" else "songs"} to \"${created.name}\"")
            } else if (state.pendingTrackId != null) {
                showToast("Added to \"${created.name}\"")
            } else {
                if (state.openAfterCreate) {
                    openDetail(DetailTarget.PlaylistDetail(created.id))
                }
                showToast("Created playlist \"${created.name}\"")
            }
        }
    }

    fun savePlaylistDetails(
        playlistId: String,
        name: String,
        description: String,
        pickedCoverUri: Uri?,
        existingCoverPath: String?,
    ) {
        val finalName = name.trim()
        if (finalName.isBlank()) return
        _playlistDialog.value = PlaylistDialogState.Hidden
        viewModelScope.launch {
            val resolvedCoverPath = if (pickedCoverUri != null) {
                repository.savePlaylistCustomCover(playlistId, pickedCoverUri) ?: existingCoverPath
            } else {
                existingCoverPath
            }
            repository.updatePlaylistDetails(
                playlistId = playlistId,
                name = finalName,
                description = description,
                customCoverPath = resolvedCoverPath,
            )
            refreshStorageStats()
            showToast("Playlist saved")
        }
    }

    fun deletePlaylist(playlist: PlaylistUiModel) {
        _playlistDialog.value = PlaylistDialogState.Hidden
        viewModelScope.launch {
            repository.deletePlaylist(playlist.id)
            if ((_detailTarget.value as? DetailTarget.PlaylistDetail)?.playlistId == playlist.id) {
                _detailTarget.value = null
            }
            refreshStorageStats()
            showToast("Deleted playlist \"${playlist.name}\"")
        }
    }

    fun toggleTrackInPlaylist(playlistId: String, trackId: String, currentlyIncluded: Boolean) {
        viewModelScope.launch {
            repository.setTrackInPlaylist(playlistId, trackId, !currentlyIncluded)
            showToast(if (currentlyIncluded) "Removed from playlist" else "Added to playlist")
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        viewModelScope.launch {
            repository.removeTrackFromPlaylist(playlistId, trackId)
            showToast("Removed from playlist")
        }
    }

    fun reorderPlaylistTracks(playlistId: String, orderedTrackIds: List<String>) {
        viewModelScope.launch {
            repository.reorderPlaylistTracks(playlistId, orderedTrackIds)
        }
    }

    fun saveEditedPlaylistTracks(playlistId: String, orderedTrackIds: List<String>) {
        _playlistEditorScreen.value = PlaylistEditorScreenState.None
        viewModelScope.launch {
            repository.reorderPlaylistTracks(playlistId, orderedTrackIds)
            showToast("Playlist saved")
        }
    }

    fun togglePinPlaylist(playlist: PlaylistUiModel) {
        val nextPinned = !playlist.isPinned
        viewModelScope.launch {
            repository.setPlaylistPinned(playlist.id, nextPinned)
            showToast(if (nextPinned) "Pinned playlist" else "Unpinned playlist")
        }
    }

    fun togglePinLikedSongs() {
        viewModelScope.launch {
            val nowPinned = prefsRepository.toggleLikedSongsPinned()
            showToast(if (nowPinned) "Pinned Liked Songs" else "Unpinned Liked Songs")
        }
    }

    fun togglePinAlbum(albumName: String) {
        viewModelScope.launch {
            val nowPinned = prefsRepository.togglePinnedAlbum(albumName)
            showToast(if (nowPinned) "Pinned album" else "Unpinned album")
        }
    }

    fun togglePinFolder(folderName: String) {
        viewModelScope.launch {
            val nowPinned = prefsRepository.togglePinnedFolder(folderName)
            showToast(if (nowPinned) "Pinned folder" else "Unpinned folder")
        }
    }

    // Preferences
    fun toggleOledTheme() {
        viewModelScope.launch { prefsRepository.setOledDark(!preferences.value.isOledDark) }
    }

    fun setOledTheme(enabled: Boolean) {
        viewModelScope.launch { prefsRepository.setOledDark(enabled) }
    }

    fun setMonochromeCovers(enabled: Boolean) {
        viewModelScope.launch { prefsRepository.setMonochromeCovers(enabled) }
    }

    fun setVinylMode(enabled: Boolean) {
        viewModelScope.launch { prefsRepository.setVinylMode(enabled) }
    }

    fun requestArtistPhoto(artistName: String) {
        viewModelScope.launch {
            artistPhotoRepository.ensureArtistPhoto(
                artistName = artistName,
                offlineOnly = preferences.value.offlineOnly,
            )
        }
    }

    fun toggleOfflineOnly() {
        viewModelScope.launch {
            val next = !preferences.value.offlineOnly
            prefsRepository.setOfflineOnly(next)
            showToast(if (next) "Offline mode enabled" else "Showing full library")
        }
    }

    fun setSmoothFadeEnabled(enabled: Boolean) {
        viewModelScope.launch { prefsRepository.setSmoothFadeEnabled(enabled) }
    }

    fun setCrossfadeSeconds(seconds: Int) {
        viewModelScope.launch { prefsRepository.setCrossfadeSeconds(seconds) }
    }

    fun toggleLibraryGridView() {
        viewModelScope.launch { prefsRepository.setLibraryGridView(!preferences.value.libraryGridView) }
    }

    fun setLibrarySort(sort: LibrarySortOption) {
        viewModelScope.launch { prefsRepository.setLibrarySort(sort) }
    }

    fun setSleepTimer(option: SleepTimerOption) {
        playbackController.setSleepTimer(option)
        val msg = when (option) {
            SleepTimerOption.OFF -> "Sleep timer turned off"
            SleepTimerOption.END_OF_TRACK -> "Sleep timer: End of track"
            else -> "Sleep timer set for ${option.minutes} min"
        }
        showToast(msg)
    }

    // Track actions
    fun toggleFavorite(track: TrackEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(track)
            prefsRepository.touchLikedSongsUpdatedAt()
        }
    }

    fun toggleFavoriteWithToast(track: TrackEntity) {
        val willBeFavorite = !track.isFavorite
        viewModelScope.launch {
            repository.toggleFavorite(track)
            prefsRepository.touchLikedSongsUpdatedAt()
            showToast(if (willBeFavorite) "Added to Liked Songs" else "Removed from Liked Songs")
        }
    }

    fun setTrackLiked(track: TrackEntity, liked: Boolean) {
        viewModelScope.launch {
            repository.setTracksFavorite(listOf(track), liked)
            prefsRepository.touchLikedSongsUpdatedAt()
            showToast(if (liked) "Added to Liked Songs" else "Removed from Liked Songs")
        }
    }

    fun clearTrackFromAllPlaylistsAndLiked(track: TrackEntity) {
        viewModelScope.launch {
            repository.clearTrackFromAllPlaylistsAndLiked(track.id)
            prefsRepository.touchLikedSongsUpdatedAt()
            showToast("Removed from all playlists")
        }
    }

    fun setTracksFavorite(tracks: List<TrackEntity>, favorite: Boolean) {
        viewModelScope.launch {
            repository.setTracksFavorite(tracks, favorite)
            prefsRepository.touchLikedSongsUpdatedAt()
            showToast(if (favorite) "Saved to Liked Songs" else "Removed from Liked Songs")
        }
    }

    fun deleteTrack(track: TrackEntity) {
        viewModelScope.launch {
            repository.deleteTrack(track)
            showToast("Removed from library")
        }
    }

    fun playFromList(
        tracks: List<TrackEntity>,
        index: Int,
        shuffle: Boolean = false,
        contextType: PlaybackContextType = PlaybackContextType.PLAY_QUEUE,
        contextName: String = "",
    ) {
        if (tracks.isEmpty()) return
        val offlineOnly = preferences.value.offlineOnly
        if (offlineOnly) {
            val safeIndex = index.coerceIn(0, tracks.lastIndex)
            val tapped = tracks[safeIndex]
            if (!shuffle && tapped.isCloudOnly) {
                showToast("Offline mode is on — download to play")
                return
            }
            val playable = tracks.filter { it.isOffline }
            if (playable.isEmpty()) {
                showToast("No downloaded songs available in Offline mode")
                return
            }
            val mappedIndex = if (shuffle) {
                0
            } else {
                playable.indexOfFirst { it.id == tapped.id }.takeIf { it >= 0 } ?: 0
            }
            playbackController.playTracks(
                tracks = playable,
                startIndex = mappedIndex,
                shuffle = shuffle,
                contextType = contextType,
                contextName = contextName,
            )
            return
        }
        playbackController.playTracks(
            tracks = tracks,
            startIndex = index,
            shuffle = shuffle,
            contextType = contextType,
            contextName = contextName,
        )
    }

    fun playNext(track: TrackEntity) {
        if (preferences.value.offlineOnly && track.isCloudOnly) {
            showToast("Offline mode is on — download to play")
            return
        }
        playbackController.playNext(track)
        showToast("Playing next: ${track.title}")
    }

    fun addToQueue(track: TrackEntity) {
        if (jamState.value.role == MonaJamRole.GUEST) {
            monaJamManager.sendGuestCommand(MonaJamCommandType.ADD_TO_QUEUE, track = track)
            showToast("Added to Jam queue")
            return
        }
        if (preferences.value.offlineOnly && track.isCloudOnly) {
            showToast("Offline mode is on — download to play")
            return
        }
        playbackController.addToQueue(track)
        showToast("Added to queue")
    }

    fun playTracksNext(tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        val effective = if (preferences.value.offlineOnly) {
            tracks.filter { it.isOffline }
        } else {
            tracks
        }
        if (effective.isEmpty()) {
            showToast("No downloaded songs available in Offline mode")
            return
        }
        playbackController.playTracksNext(effective)
        val count = effective.size
        showToast("Playing next: $count ${if (count == 1) "song" else "songs"}")
    }

    fun addTracksToQueue(tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        val effective = if (preferences.value.offlineOnly) {
            tracks.filter { it.isOffline }
        } else {
            tracks
        }
        if (effective.isEmpty()) {
            showToast("No downloaded songs available in Offline mode")
            return
        }
        playbackController.addTracksToQueue(effective)
        val count = effective.size
        showToast("Added $count ${if (count == 1) "song" else "songs"} to queue")
    }

    // --- Lyrics (Iteration 3 Part A) ---

    private fun resolveLyrics(track: TrackEntity, forceRetry: Boolean) {
        viewModelScope.launch {
            val prefs = preferences.value
            lyricsRepository.resolveLyricsForTrack(
                track = track,
                autoFetchLrclib = prefs.autoFetchLyrics,
                offlineOnly = prefs.offlineOnly,
                forceRetry = forceRetry,
                fetchDriveLyrics = if (prefs.driveConnected) {
                    { t -> driveSyncRepository.fetchLyricsFromDrive(t) }
                } else {
                    null
                },
                uploadLyricsToDrive = if (prefs.driveConnected && prefs.syncLyricsToDrive) {
                    { t, raw -> driveSyncRepository.uploadLyricsToDrive(t, raw) }
                } else {
                    null
                },
            )
            refreshStorageStats()
        }
    }

    fun retryCurrentTrackLyrics() {
        val track = playbackState.value.currentTrack ?: return
        resolveLyrics(track, forceRetry = true)
    }

    fun importLrcForCurrentTrack(uri: Uri?) {
        if (uri == null) return
        val track = playbackState.value.currentTrack ?: return
        viewModelScope.launch {
            val prefs = preferences.value
            val imported = lyricsRepository.importLrcFromUri(
                track = track,
                uri = uri,
                uploadLyricsToDrive = if (prefs.driveConnected && prefs.syncLyricsToDrive) {
                    { t, raw -> driveSyncRepository.uploadLyricsToDrive(t, raw) }
                } else {
                    null
                },
            )
            refreshStorageStats()
            showToast(if (imported != null) "Imported lyrics for \"${track.title}\"" else "Could not read .lrc file")
        }
    }

    fun setAutoFetchLyrics(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setAutoFetchLyrics(enabled)
            if (enabled) {
                playbackState.value.currentTrack?.let { track ->
                    if (currentTrackLyrics.value == null) {
                        lyricsRepository.resetAttemptForTrack(track.id)
                        resolveLyrics(track, forceRetry = false)
                    }
                }
            }
        }
    }

    fun setSyncLyricsToDrive(enabled: Boolean) {
        viewModelScope.launch { prefsRepository.setSyncLyricsToDrive(enabled) }
    }

    fun clearLyricsCache() {
        viewModelScope.launch {
            lyricsRepository.clearAllLyricsCache()
            refreshStorageStats()
            showToast("Lyrics cache cleared")
        }
    }

    // --- Google Drive OAuth, Folder Picker & Sync (Iteration 3 Part B) ---

    fun openDriveModal(open: Boolean) {
        _driveAuthError.value = null
        _isDriveModalOpen.value = open
        if (open) {
            val prefs = preferences.value
            if (prefs.driveConnected && prefs.driveAccountPhotoUrl.isBlank()) {
                viewModelScope.launch {
                    val info = driveAuthManager.fetchConnectedAccountInfo()
                    if (info != null && info.photoUrl.isNotBlank()) {
                        prefsRepository.setDriveAccount(
                            connected = true,
                            name = info.displayName.ifBlank { prefs.driveAccountName },
                            email = info.email.ifBlank { prefs.driveAccountEmail },
                            photoUrl = info.photoUrl,
                        )
                    }
                }
            }
        }
    }

    fun clearDriveAuthError() {
        _driveAuthError.value = null
    }

    fun saveDriveOAuthClientId(clientId: String) {
        viewModelScope.launch { prefsRepository.setDriveOAuthClientId(clientId) }
    }

    fun startDriveSignIn(activityContext: Context, clientId: String) {
        val cleanedCustom = clientId.trim()
        val effectiveClientId = GoogleDriveAuthManager.resolveClientId(cleanedCustom)
        _driveAuthError.value = null
        viewModelScope.launch {
            prefsRepository.setDriveOAuthClientId(cleanedCustom)
            val result = driveAuthManager.launchSignIn(activityContext, effectiveClientId)
            result.onFailure { err ->
                _driveAuthError.value = err.message ?: "Unable to launch Google sign-in"
            }
        }
    }

    fun handleDriveOAuthRedirect(uri: Uri) {
        if (!GoogleDriveAuthManager.isOAuthRedirectUri(uri)) return
        viewModelScope.launch {
            _driveAuthError.value = null
            _isDriveModalOpen.value = true
            when (val res = driveAuthManager.handleAuthRedirect(uri)) {
                is DriveAuthResult.Success -> {
                    prefsRepository.setDriveAccount(
                        connected = true,
                        name = res.account.displayName,
                        email = res.account.email,
                        photoUrl = res.account.photoUrl,
                    )
                    // Resolve default Music folder immediately
                    runCatching {
                        val folder = driveApiClient.resolveDefaultMusicFolder()
                        prefsRepository.setDriveRootFolder(folder.id, folder.name)
                    }
                    showToast("Connected to Google Drive")
                }
                is DriveAuthResult.Error -> {
                    _driveAuthError.value = res.message
                    showToast(res.message)
                }
            }
        }
    }

    fun signOutDrive() {
        viewModelScope.launch {
            driveAuthManager.signOut()
            prefsRepository.clearDriveSessionMeta()
            _driveFolders.value = emptyList()
            showToast("Signed out of Google Drive")
        }
    }

    fun loadDriveFolders(parentId: String = "root") {
        viewModelScope.launch {
            _driveFoldersLoading.value = true
            _driveAuthError.value = null
            runCatching {
                driveApiClient.listFolders(parentId)
            }.onSuccess { folders ->
                _driveFolders.value = folders
            }.onFailure { err ->
                _driveAuthError.value = err.message ?: "Failed to load Drive folders"
            }
            _driveFoldersLoading.value = false
        }
    }

    fun selectDriveRootFolder(folder: DriveFolderItem) {
        viewModelScope.launch {
            prefsRepository.setDriveRootFolder(folder.id, folder.name)
            showToast("Music folder set to \"${folder.name}\"")
        }
    }

    fun syncWithGoogleDrive() {
        runDriveSync(pullOnlyFromDrive = false)
    }

    fun loadLibraryFromDrive() {
        runDriveSync(pullOnlyFromDrive = true)
    }

    private fun runDriveSync(pullOnlyFromDrive: Boolean) {
        if (_driveSyncProgress.value.isSyncing) return
        viewModelScope.launch {
            _driveAuthError.value = null
            _driveSyncProgress.value = DriveSyncProgress(
                isSyncing = true,
                statusText = if (pullOnlyFromDrive) "Loading library from Drive…" else "Syncing with Google Drive…",
            )
            val summary = driveSyncRepository.syncLibrary(
                pullOnlyFromDrive = pullOnlyFromDrive,
                onProgress = { progress -> _driveSyncProgress.value = progress },
            )
            _driveSyncProgress.value = DriveSyncProgress(isSyncing = false)
            refreshStorageStats()
            if (summary.errorMessage != null) {
                _driveAuthError.value = summary.errorMessage
                showToast(summary.errorMessage)
            } else {
                val label = if (pullOnlyFromDrive) "Loaded" else "Synced"
                val baseMsg = "$label ${summary.indexedCount} ${if (summary.indexedCount == 1) "song" else "songs"} from Drive"
                val playlistPart = if (summary.importedPlaylistsCount > 0) {
                    val tracksPart = if (summary.importedMatchedTracks == summary.importedTotalTracks) {
                        "${summary.importedMatchedTracks} tracks"
                    } else {
                        "${summary.importedMatchedTracks}/${summary.importedTotalTracks} tracks"
                    }
                    " · Synced playlists: ${summary.importedPlaylistsCount} ($tracksPart)"
                } else {
                    ""
                }
                showToast(baseMsg + playlistPart)
            }
        }
    }

    // --- Google Drive Playlist & Album Sharing (Iteration 6 Part C) ---

    fun sharePlaylist(playlistId: String) {
        _contextSheetTarget.value = null
        val playlist = playlists.value.firstOrNull { it.id == playlistId } ?: return
        shareCollection(
            kind = SharedCollectionKind.PLAYLIST,
            name = playlist.name,
            description = playlist.description,
            tracks = playlist.tracks,
        )
    }

    fun shareLikedSongs() {
        _contextSheetTarget.value = null
        shareCollection(
            kind = SharedCollectionKind.PLAYLIST,
            name = "Liked Songs",
            description = "",
            tracks = favoriteTracks.value,
        )
    }

    fun shareAlbum(albumName: String, artistName: String?) {
        _contextSheetTarget.value = null
        val album = albumGroups.value.firstOrNull { it.name.equals(albumName, ignoreCase = true) }
        val tracks = album?.tracks ?: allTracks.value.filter { it.album.equals(albumName, ignoreCase = true) }
        shareCollection(
            kind = SharedCollectionKind.ALBUM,
            name = album?.name ?: albumName,
            description = album?.artist ?: artistName.orEmpty(),
            tracks = tracks,
        )
    }

    private fun shareCollection(
        kind: SharedCollectionKind,
        name: String,
        description: String,
        tracks: List<TrackEntity>,
    ) {
        if (_shareProgress.value.isVisible) return
        val prefs = preferences.value
        if (!prefs.driveConnected) {
            showToast("Connect Google Drive to share playlists and albums")
            openDriveModal(true)
            return
        }
        val cloudTracks = tracks.filter { it.sourceType == TrackEntity.SOURCE_GDRIVE && !it.driveFileId.isNullOrBlank() }
        if (cloudTracks.isEmpty()) {
            showToast("Only Google Drive tracks can be shared")
            return
        }

        viewModelScope.launch {
            _shareProgress.value = ShareProgressUiState(
                isVisible = true,
                title = "Preparing share link…",
                processed = 0,
                total = cloudTracks.size,
            )
            runCatching {
                var rootId = preferences.value.driveRootFolderId
                if (rootId.isBlank()) {
                    val resolved = driveApiClient.resolveDefaultMusicFolder()
                    rootId = resolved.id
                    prefsRepository.setDriveRootFolder(resolved.id, resolved.name)
                }
                driveShareManager.publishCollectionShare(
                    kind = kind,
                    name = name,
                    description = description,
                    tracks = tracks,
                    rootFolderId = rootId,
                    onProgress = { done, total ->
                        _shareProgress.value = ShareProgressUiState(
                            isVisible = true,
                            title = "Preparing share link…",
                            processed = done,
                            total = total,
                        )
                    },
                )
            }.onSuccess { result ->
                _shareProgress.value = ShareProgressUiState()
                _pendingSharePayload.value = result
                if (result.skippedLocalCount > 0) {
                    showToast(
                        "Shared ${result.sharedTrackCount} Drive ${if (result.sharedTrackCount == 1) "track" else "tracks"} (${result.skippedLocalCount} local-only skipped)",
                    )
                }
            }.onFailure { err ->
                _shareProgress.value = ShareProgressUiState()
                if (err is DriveScopeUpgradeException) {
                    _driveAuthError.value = err.message
                    openDriveModal(true)
                    showToast(err.message ?: "Sign out and sign in to Google Drive again to enable sharing")
                } else {
                    showToast(err.message ?: "Failed to create share link")
                }
            }
        }
    }

    fun consumePendingSharePayload() {
        _pendingSharePayload.value = null
    }

    fun openImportShareDialog(open: Boolean) {
        if (open) {
            _activeSheet.value = PlayerSheet.NONE
        }
        _isImportShareDialogOpen.value = open
    }

    fun handleIncomingShareUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val manifestId = GoogleDriveShareManager.parseShareManifestId(uri.toString()) ?: return false
        openSharedManifest(manifestId)
        return true
    }

    fun importSharedLink(rawInput: String) {
        val manifestId = GoogleDriveShareManager.parseShareManifestId(rawInput)
        if (manifestId == null) {
            showToast("Enter a valid mona://share or GitHub share link")
            return
        }
        _isImportShareDialogOpen.value = false
        openSharedManifest(manifestId)
    }

    fun openSharedManifest(manifestFileId: String) {
        val cleanId = manifestFileId.trim()
        if (!GoogleDriveApiClient.isValidDriveFileId(cleanId)) {
            showToast("Invalid Mona share link")
            return
        }
        _isPlayerExpanded.value = false
        _isSettingsOpen.value = false
        _sharedPreview.value = SharedCollectionPreviewUiState(
            isOpen = true,
            isLoading = true,
            manifestFileId = cleanId,
            manifest = null,
            errorMessage = null,
        )
        viewModelScope.launch {
            runCatching {
                driveShareManager.fetchSharedManifest(
                    manifestFileId = cleanId,
                    preferAuthenticatedDrive = preferences.value.driveConnected,
                )
            }.onSuccess { manifest ->
                _sharedPreview.value = SharedCollectionPreviewUiState(
                    isOpen = true,
                    isLoading = false,
                    manifestFileId = cleanId,
                    manifest = manifest,
                    errorMessage = null,
                )
            }.onFailure { err ->
                _sharedPreview.value = SharedCollectionPreviewUiState(
                    isOpen = true,
                    isLoading = false,
                    manifestFileId = cleanId,
                    manifest = null,
                    errorMessage = err.message ?: "Failed to load shared collection",
                )
            }
        }
    }

    fun dismissSharedPreview() {
        _sharedPreview.value = SharedCollectionPreviewUiState()
    }

    fun listenToSharedCollection(startIndex: Int = 0) {
        val manifest = _sharedPreview.value.manifest ?: return
        val tracks = driveShareManager.buildEphemeralStreamTracks(
            manifest = manifest,
            useAuthenticatedDriveStream = preferences.value.driveConnected,
        )
        if (tracks.isEmpty()) return
        val ctxType = if (manifest.kind == SharedCollectionKind.ALBUM) {
            PlaybackContextType.ALBUM
        } else {
            PlaybackContextType.PLAYLIST
        }
        playbackController.playTracks(
            tracks = tracks,
            startIndex = startIndex.coerceIn(0, tracks.lastIndex),
            shuffle = false,
            contextType = ctxType,
            contextName = manifest.name,
        )
        showToast("Streaming \"${manifest.name}\"")
    }

    fun saveSharedCollectionToDrive() {
        val manifest = _sharedPreview.value.manifest ?: return
        if (_shareProgress.value.isVisible) return
        val prefs = preferences.value
        if (!prefs.driveConnected) {
            showToast("Connect Google Drive first to save to your Drive")
            openDriveModal(true)
            return
        }

        viewModelScope.launch {
            _shareProgress.value = ShareProgressUiState(
                isVisible = true,
                title = "Saving to Google Drive…",
                processed = 0,
                total = manifest.items.size,
            )
            runCatching {
                var rootId = preferences.value.driveRootFolderId
                if (rootId.isBlank()) {
                    val resolved = driveApiClient.resolveDefaultMusicFolder()
                    rootId = resolved.id
                    prefsRepository.setDriveRootFolder(resolved.id, resolved.name)
                }
                driveShareManager.saveSharedCollectionToDrive(
                    manifest = manifest,
                    rootFolderId = rootId,
                    onProgress = { done, total ->
                        _shareProgress.value = ShareProgressUiState(
                            isVisible = true,
                            title = "Saving to Google Drive…",
                            processed = done,
                            total = total,
                        )
                    },
                )
            }.onSuccess { res ->
                _shareProgress.value = ShareProgressUiState()
                _sharedPreview.value = SharedCollectionPreviewUiState()
                refreshStorageStats()
                val summaryMsg = buildString {
                    append("Saved \"${res.collectionName}\"")
                    val parts = mutableListOf<String>()
                    if (res.copiedCount > 0) parts.add("${res.copiedCount} copied")
                    if (res.reusedCount > 0) parts.add("${res.reusedCount} reused")
                    if (res.failedCount > 0) parts.add("${res.failedCount} failed")
                    if (parts.isNotEmpty()) append(" (${parts.joinToString(", ")})")
                }
                showToast(summaryMsg)
                if (res.createdPlaylistId != null) {
                    openDetail(DetailTarget.PlaylistDetail(res.createdPlaylistId))
                } else if (res.kind == SharedCollectionKind.ALBUM) {
                    openDetail(DetailTarget.AlbumDetail(res.collectionName))
                }
            }.onFailure { err ->
                _shareProgress.value = ShareProgressUiState()
                if (err is DriveScopeUpgradeException) {
                    _driveAuthError.value = err.message
                    openDriveModal(true)
                    showToast(err.message ?: "Sign out and sign in to Google Drive again to save shared tracks")
                } else {
                    showToast(err.message ?: "Failed to save to Google Drive")
                }
            }
        }
    }

    private fun isInternalAppFolderTrack(track: TrackEntity): Boolean {
        if (isInternalAppFolderName(track.folderName)) return true
        val rel = track.driveRelativePath?.replace('\\', '/')?.trimStart('/') ?: return false
        return rel.equals(GoogleDriveApiClient.APP_FOLDER_NAME, ignoreCase = true) ||
            rel.startsWith("${GoogleDriveApiClient.APP_FOLDER_NAME}/", ignoreCase = true)
    }

    private fun isInternalAppFolderName(folderName: String): Boolean {
        val norm = folderName.replace('\\', '/').trim().trimStart('/')
        return norm.equals(GoogleDriveApiClient.APP_FOLDER_NAME, ignoreCase = true) ||
            norm.startsWith("${GoogleDriveApiClient.APP_FOLDER_NAME}/", ignoreCase = true)
    }

    // --- Spotify-Style Offline Downloads (Iteration 3 Part B4) ---

    fun downloadTrack(track: TrackEntity) {
        if (track.sourceType != TrackEntity.SOURCE_GDRIVE) return
        if (track.isDownloadedCloud) return
        offlineDownloadManager.enqueueTracks(listOf(track))
        showToast("Downloading \"${track.title}\"")
    }

    fun downloadTracks(tracks: List<TrackEntity>) {
        val pending = tracks.filter { it.sourceType == TrackEntity.SOURCE_GDRIVE && !it.isDownloadedCloud }
        if (pending.isEmpty()) return
        offlineDownloadManager.enqueueTracks(pending)
        val count = pending.size
        showToast("Downloading $count ${if (count == 1) "song" else "songs"}")
    }

    fun cancelDownloads(tracks: List<TrackEntity>) {
        val ids = tracks.map { it.id }
        offlineDownloadManager.cancelTracks(ids)
        showToast("Download cancelled")
    }

    fun removeTrackDownload(track: TrackEntity) {
        viewModelScope.launch {
            offlineDownloadManager.removeDownload(track)
            showToast("Removed offline download")
        }
    }

    fun removeTracksDownloads(tracks: List<TrackEntity>) {
        viewModelScope.launch {
            val removed = offlineDownloadManager.removeDownloads(tracks)
            if (removed > 0) {
                showToast("Removed $removed offline ${if (removed == 1) "download" else "downloads"}")
            }
        }
    }

    fun removeAllOfflineDownloads() {
        viewModelScope.launch {
            offlineDownloadManager.removeAllDownloads()
            showToast("All offline downloads removed")
        }
    }

    fun clearCoversAndLyricsCache() {
        viewModelScope.launch {
            repository.clearCoversAndLyricsCache()
            lyricsRepository.clearAllLyricsCache()
            artistPhotoRepository.clearCache()
            refreshStorageStats()
            showToast("Covers & lyrics cache cleared")
        }
    }

    // Import & Storage
    fun importFiles(uris: List<Uri>) {
        if (uris.isEmpty() || _importProgress.value.isImporting) return
        viewModelScope.launch {
            _importProgress.value = ImportProgress(isImporting = true, processed = 0, total = uris.size)
            val result = repository.importAudioFiles(uris) { progress ->
                _importProgress.value = progress
            }
            _importProgress.value = ImportProgress(isImporting = false)
            refreshStorageStats()
            val msg = buildString {
                append("Imported ${result.tracks.size} ")
                append(if (result.tracks.size == 1) "song" else "songs")
                if (result.skippedCount > 0) append(" · ${result.skippedCount} skipped")
            }
            showToast(msg)
        }
    }

    fun importFolder(treeUri: Uri?) {
        if (treeUri == null || _importProgress.value.isImporting) return
        viewModelScope.launch {
            _importProgress.value = ImportProgress(isImporting = true, processed = 0, total = 0, currentFile = "Scanning folder…")
            val result = repository.importAudioFolder(treeUri) { progress ->
                _importProgress.value = progress
            }
            _importProgress.value = ImportProgress(isImporting = false)
            refreshStorageStats()
            val msg = if (result.tracks.isEmpty()) {
                "No supported audio files found in folder"
            } else {
                buildString {
                    append("Added ${result.tracks.size} ")
                    append(if (result.tracks.size == 1) "song" else "songs")
                    if (result.skippedCount > 0) append(" · ${result.skippedCount} skipped")
                }
            }
            showToast(msg)
        }
    }

    fun rescanLocalLibrary() {
        if (_importProgress.value.isImporting) return
        viewModelScope.launch {
            _importProgress.value = ImportProgress(isImporting = true, processed = 0, total = 0, currentFile = "Re-scanning library…")
            val updated = repository.rescanLocalLibrary { progress ->
                _importProgress.value = progress
            }
            _importProgress.value = ImportProgress(isImporting = false)
            refreshStorageStats()
            showToast("Re-scanned $updated local ${if (updated == 1) "song" else "songs"}")
        }
    }

    fun refreshStorageStats() {
        viewModelScope.launch {
            val base = repository.calculateStorageStats()
            val artistBytes = artistPhotoRepository.computeCacheSizeBytes()
            _storageStats.value = base.copy(
                coversAndLyricsCacheBytes = base.coversAndLyricsCacheBytes + artistBytes,
            )
        }
    }

    fun clearCoverCache() {
        viewModelScope.launch {
            repository.clearCoverCache()
            refreshStorageStats()
            showToast("Cover cache cleared")
        }
    }

    fun resetLibrary() {
        viewModelScope.launch {
            playbackController.clearAllAndStop()
            repository.resetLibrary()
            _detailTarget.value = null
            refreshStorageStats()
            showToast("Library reset")
        }
    }

    fun startCastDiscovery() = playbackController.startCastDiscovery()

    fun stopCastDiscovery() = playbackController.stopCastDiscovery()

    fun refreshCastDiscovery() = playbackController.refreshCastDiscovery()

    fun connectToCastDevice(device: CastDevice) = playbackController.connectToCastDevice(device)

    fun disconnectFromCastDevice() = playbackController.disconnectFromCastDevice()

    fun setTvVolume(volume01: Float) = playbackController.setTvVolume(volume01)

    fun connectToMonaPeer(peer: MonaPeerDevice) = playbackController.connectToMonaPeer(peer)

    fun disconnectFromMonaPeer() = playbackController.disconnectFromMonaPeer()

    fun setPeerVolume(volume01: Float) = playbackController.setPeerVolume(volume01)

    fun setAppForeground(inForeground: Boolean) = playbackController.setAppForeground(inForeground)

    fun setMonaConnectDeviceName(name: String) {
        viewModelScope.launch {
            prefsRepository.setMonaConnectDeviceName(name)
            showToast("Device name saved")
        }
    }

    fun setMonaConnectEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setMonaConnectEnabled(enabled)
        }
    }

    fun setMonaConnectFirebaseUrl(url: String) {
        viewModelScope.launch {
            prefsRepository.setMonaConnectFirebaseUrl(url)
            showToast(if (url.isBlank()) "Firebase URL cleared" else "Firebase URL saved")
        }
    }

    fun setMonaConnectCode(code: String) {
        viewModelScope.launch {
            prefsRepository.setMonaConnectCode(code)
            val clean = code.filter(Char::isDigit).take(6)
            showToast(if (clean.length == 6) "Connect Code set to $clean" else "Connect Code cleared")
        }
    }

    fun setGithubReleasesRepo(repo: String) {
        viewModelScope.launch {
            prefsRepository.setGithubReleasesRepo(repo)
            showToast(if (repo.isBlank()) "Repository cleared" else "Repository saved")
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setAutoCheckUpdates(enabled)
        }
    }

    fun checkForUpdates() {
        updateManager.checkForUpdates(
            configuredRepo = preferences.value.githubReleasesRepo.ifBlank { DEFAULT_GITHUB_RELEASES_REPO },
            onTimestampRecorded = { ts ->
                viewModelScope.launch { prefsRepository.setLastUpdateCheckAt(ts) }
            },
        )
    }

    fun downloadUpdateApk(release: GitHubReleaseInfo) {
        updateManager.startApkDownload(release)
    }

    fun cancelUpdateDownload() {
        updateManager.cancelDownload()
    }

    fun openUpdateDownloads() {
        updateManager.openDownloadsFolder()
    }

    fun openReleasesPage() {
        updateManager.openReleasesPage(
            preferences.value.githubReleasesRepo.ifBlank { DEFAULT_GITHUB_RELEASES_REPO }
        )
    }

    // --- Mona Jam ---

    private var lastJamSyncedTrackKey: String? = null
    private var lastJamDriftSeekAtMs: Long = 0L

    fun startJamSession() {
        viewModelScope.launch {
            val deviceId = prefsRepository.getOrCreateConnectDeviceId()
            val hostName = preferences.value.monaConnectDeviceName.ifBlank { defaultMonaDeviceName() }
            monaJamManager.startJam(
                hostName = hostName,
                deviceId = deviceId,
                playbackState = playbackState.value,
                allowGuestControl = true,
            )
            _activeSheet.value = PlayerSheet.JAM_SESSION
        }
    }

    fun openJoinJamSheet(prefillCode: String? = null) {
        monaJamManager.setPendingJoinCode(prefillCode)
        _activeSheet.value = PlayerSheet.JAM_JOIN
    }

    fun joinJamSession(codeOrLink: String, mode: MonaJamGuestMode) {
        viewModelScope.launch {
            val deviceId = prefsRepository.getOrCreateConnectDeviceId()
            val guestName = preferences.value.monaConnectDeviceName.ifBlank { defaultMonaDeviceName() }
            lastJamSyncedTrackKey = null
            monaJamManager.joinJam(
                rawCodeOrLink = codeOrLink,
                guestName = guestName,
                deviceId = deviceId,
                mode = mode,
                onJoined = {
                    _activeSheet.value = PlayerSheet.JAM_SESSION
                },
            )
        }
    }

    fun setJamAllowGuestControl(allow: Boolean) = monaJamManager.setAllowGuestControl(allow)

    fun setJamGuestMode(mode: MonaJamGuestMode) {
        lastJamSyncedTrackKey = null
        monaJamManager.setGuestMode(mode)
        if (mode == MonaJamGuestMode.REMOTE_CONTROL) {
            playbackController.pauseLocalDirect()
        }
    }

    fun endJamSession() {
        lastJamSyncedTrackKey = null
        monaJamManager.endJam()
    }

    fun leaveJamSession() {
        lastJamSyncedTrackKey = null
        monaJamManager.leaveJam()
        playbackController.pauseLocalDirect()
    }

    fun handleIncomingJamUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        if (scheme != "mona" || host != "jam") return false
        val code = MonaJamProtocol.parseJamCodeFromInput(uri.toString())
            ?: uri.getQueryParameter("code")?.takeIf { MonaJamProtocol.isValidJamCode(it) }
        openJoinJamSheet(prefillCode = code)
        return true
    }

    fun togglePlayPauseAction() {
        val jam = jamState.value
        if (jam.role == MonaJamRole.GUEST) {
            val nextType = if (jam.playback.isPlaying) MonaJamCommandType.PAUSE else MonaJamCommandType.PLAY
            monaJamManager.sendGuestCommand(nextType)
            return
        }
        playbackController.togglePlayPause()
    }

    fun skipNextAction() {
        if (jamState.value.role == MonaJamRole.GUEST) {
            monaJamManager.sendGuestCommand(MonaJamCommandType.NEXT)
            return
        }
        playbackController.skipNext()
    }

    fun skipPreviousAction() {
        if (jamState.value.role == MonaJamRole.GUEST) {
            monaJamManager.sendGuestCommand(MonaJamCommandType.PREV)
            return
        }
        playbackController.skipPrevious()
    }

    fun seekToMsAction(positionMs: Long) {
        if (jamState.value.role == MonaJamRole.GUEST) {
            monaJamManager.sendGuestCommand(MonaJamCommandType.SEEK, positionMs = positionMs)
            return
        }
        playbackController.seekToMs(positionMs)
    }

    fun seekToFractionAction(fraction: Float) {
        val dur = playbackState.value.durationMs
        if (dur > 0L) {
            seekToMsAction((dur * fraction.coerceIn(0f, 1f)).toLong())
        }
    }

    private fun handleJamHostCommand(cmd: MonaJamCommand) {
        when (cmd.type) {
            MonaJamCommandType.PLAY -> playbackController.playLocalDirect()
            MonaJamCommandType.PAUSE -> playbackController.pauseLocalDirect()
            MonaJamCommandType.NEXT -> playbackController.skipNext()
            MonaJamCommandType.PREV -> playbackController.skipPrevious()
            MonaJamCommandType.SEEK -> playbackController.seekToMs(cmd.positionMs)
            MonaJamCommandType.ADD_TO_QUEUE -> {
                val item = cmd.track ?: return
                val resolved = allTracks.value.firstOrNull {
                    it.id == item.id || (!item.driveFileId.isNullOrBlank() && it.driveFileId == item.driveFileId)
                } ?: item.driveFileId?.let { driveId ->
                    TrackEntity(
                        id = item.id,
                        title = item.title,
                        artist = item.artist,
                        album = item.album,
                        durationMs = item.durationMs,
                        sourceUri = MonaJamProtocol.publicDriveStreamUrl(driveId),
                        driveFileId = driveId,
                        sourceType = TrackEntity.SOURCE_GDRIVE,
                    )
                }
                if (resolved != null) {
                    playbackController.addToQueue(resolved)
                }
            }
        }
    }

    private fun handleJamGuestStateSync(state: MonaJamUiState) {
        if (state.role != MonaJamRole.GUEST) {
            lastJamSyncedTrackKey = null
            return
        }
        if (state.guestMode != MonaJamGuestMode.LISTEN_ON_DEVICE) return

        val pb = state.playback
        if (pb.title.isBlank() && pb.driveFileId.isNullOrBlank()) return

        val matchedLocal = allTracks.value.firstOrNull {
            (!pb.driveFileId.isNullOrBlank() && it.driveFileId == pb.driveFileId) ||
                (pb.trackId.isNotBlank() && it.id == pb.trackId)
        }
        val playableTrack = matchedLocal ?: pb.driveFileId?.let { driveId ->
            TrackEntity(
                id = pb.trackId.ifBlank { "jam_$driveId" },
                title = pb.title.ifBlank { "Jam Track" },
                artist = pb.artist.ifBlank { "Unknown Artist" },
                album = pb.album,
                durationMs = pb.durationMs,
                sourceUri = MonaJamProtocol.publicDriveStreamUrl(driveId),
                driveFileId = driveId,
                sourceType = TrackEntity.SOURCE_GDRIVE,
            )
        } ?: return

        val trackKey = pb.driveFileId ?: pb.trackId
        val expectedPos = MonaJamProtocol.computeExpectedHostPositionMs(
            basePositionMs = pb.positionMs,
            isPlaying = pb.isPlaying,
            updatedAtMs = pb.updatedAtMs,
            durationMs = pb.durationMs,
        )

        if (trackKey != lastJamSyncedTrackKey || playbackState.value.currentTrack?.id != playableTrack.id) {
            lastJamSyncedTrackKey = trackKey
            playbackController.playTracks(
                tracks = listOf(playableTrack),
                startIndex = 0,
                startPositionMs = expectedPos,
                contextType = PlaybackContextType.PLAY_QUEUE,
                contextName = "Mona Jam",
            )
            if (!pb.isPlaying) {
                playbackController.pauseLocalDirect()
            }
            return
        }

        val localState = playbackState.value
        if (pb.isPlaying && !localState.isPlaying) {
            playbackController.playLocalDirect()
        } else if (!pb.isPlaying && localState.isPlaying) {
            playbackController.pauseLocalDirect()
        }

        val now = System.currentTimeMillis()
        if (MonaJamProtocol.shouldCorrectDrift(expectedPos, localState.positionMs) &&
            (now - lastJamDriftSeekAtMs) > 2_500L
        ) {
            lastJamDriftSeekAtMs = now
            playbackController.seekToMs(expectedPos)
        }
    }

    fun handleHardwareVolumeKey(direction: Int): Boolean = playbackController.handleHardwareVolumeKey(direction)

    fun showToast(message: String) {
        _toastMessage.value = message
    }

    fun dismissToast() {
        _toastMessage.value = null
    }

    override fun onCleared() {
        monaJamManager.release()
        updateManager.release()
        offlineDownloadManager.release()
        playbackController.release()
        super.onCleared()
    }
}
