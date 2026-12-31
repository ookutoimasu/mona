package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.monoDataStore: DataStore<Preferences> by preferencesDataStore(name = "mono_prefs")

enum class LibrarySortOption(val code: Int) {
    RECENTLY_PLAYED(0),
    RECENTLY_ADDED(1),
    ALPHABETICAL(2);

    companion object {
        fun fromCode(code: Int): LibrarySortOption = entries.firstOrNull { it.code == code } ?: RECENTLY_ADDED
    }
}

data class UserPreferences(
    val isOledDark: Boolean = false,
    val monochromeCovers: Boolean = false,
    val vinylMode: Boolean = false,
    val offlineOnly: Boolean = false,
    val smoothFadeEnabled: Boolean = true,
    val crossfadeSeconds: Int = 0, // 0, 1, 2, 3, 5
    val libraryGridView: Boolean = false,
    val librarySort: LibrarySortOption = LibrarySortOption.RECENTLY_ADDED,
    val recentSearches: List<String> = emptyList(),
    val lastTrackId: String? = null,
    val lastPositionMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = 0, // 0 = OFF, 1 = ALL, 2 = ONE
    val pinnedAlbums: Set<String> = emptySet(),
    val pinnedFolders: Set<String> = emptySet(),
    val likedSongsPinned: Boolean = true,
    val likedSongsUpdatedAt: Long = 0L,
    val autoFetchLyrics: Boolean = true,
    val syncLyricsToDrive: Boolean = true,
    val driveOAuthClientId: String = "",
    val driveRootFolderId: String = "",
    val driveRootFolderName: String = "Music",
    val driveAccountName: String = "",
    val driveAccountEmail: String = "",
    val driveAccountPhotoUrl: String = "",
    val driveLastSyncAt: Long = 0L,
    val driveConnected: Boolean = false,
    val monaConnectDeviceId: String = "",
    val monaConnectDeviceName: String = "",
    val monaConnectEnabled: Boolean = true,
    val monaConnectFirebaseUrl: String = "",
    val monaConnectCode: String = "",
    val githubReleasesRepo: String = "",
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckAt: Long = 0L,
)

class PreferencesRepository(private val context: Context) {
    private object Keys {
        val IS_OLED_DARK = booleanPreferencesKey("is_oled_dark")
        val MONOCHROME_COVERS = booleanPreferencesKey("monochrome_covers")
        val VINYL_MODE = booleanPreferencesKey("vinyl_mode")
        val OFFLINE_ONLY = booleanPreferencesKey("offline_only")
        val SMOOTH_FADE = booleanPreferencesKey("smooth_fade_enabled")
        val CROSSFADE_SECONDS = intPreferencesKey("crossfade_seconds")
        val LIBRARY_GRID_VIEW = booleanPreferencesKey("library_grid_view")
        val LIBRARY_SORT = intPreferencesKey("library_sort")
        val RECENT_SEARCHES = stringPreferencesKey("recent_searches_delim")
        val LAST_TRACK_ID = stringPreferencesKey("last_track_id")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
        val SHUFFLE_ENABLED = booleanPreferencesKey("shuffle_enabled")
        val REPEAT_MODE = intPreferencesKey("repeat_mode")
        val PINNED_ALBUMS = stringPreferencesKey("pinned_albums_delim")
        val PINNED_FOLDERS = stringPreferencesKey("pinned_folders_delim")
        val LIKED_SONGS_PINNED = booleanPreferencesKey("liked_songs_pinned")
        val LIKED_SONGS_UPDATED_AT = longPreferencesKey("liked_songs_updated_at")
        val AUTO_FETCH_LYRICS = booleanPreferencesKey("auto_fetch_lyrics")
        val SYNC_LYRICS_TO_DRIVE = booleanPreferencesKey("sync_lyrics_to_drive")
        val DRIVE_OAUTH_CLIENT_ID = stringPreferencesKey("drive_oauth_client_id")
        val DRIVE_ROOT_FOLDER_ID = stringPreferencesKey("drive_root_folder_id")
        val DRIVE_ROOT_FOLDER_NAME = stringPreferencesKey("drive_root_folder_name")
        val DRIVE_ACCOUNT_NAME = stringPreferencesKey("drive_account_name")
        val DRIVE_ACCOUNT_EMAIL = stringPreferencesKey("drive_account_email")
        val DRIVE_ACCOUNT_PHOTO_URL = stringPreferencesKey("drive_account_photo_url")
        val DRIVE_LAST_SYNC_AT = longPreferencesKey("drive_last_sync_at")
        val DRIVE_CONNECTED = booleanPreferencesKey("drive_connected")
        val CONNECT_DEVICE_ID = stringPreferencesKey("connect_device_id")
        val CONNECT_DEVICE_NAME = stringPreferencesKey("connect_device_name")
        val CONNECT_ENABLED = booleanPreferencesKey("connect_enabled")
        val CONNECT_FIREBASE_URL = stringPreferencesKey("connect_firebase_url")
        val CONNECT_CODE = stringPreferencesKey("connect_code")
        val GITHUB_RELEASES_REPO = stringPreferencesKey("github_releases_repo")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val LAST_UPDATE_CHECK_AT = longPreferencesKey("last_update_check_at")
    }

    val preferencesFlow: Flow<UserPreferences> = context.monoDataStore.data.map { prefs ->
        val rawSearches = prefs[Keys.RECENT_SEARCHES].orEmpty()
        val searches = if (rawSearches.isBlank()) {
            emptyList()
        } else {
            rawSearches.split("\u001F").filter { it.isNotBlank() }
        }
        val pinnedAlbums = prefs[Keys.PINNED_ALBUMS]
            ?.split("\u001F")
            ?.filter { it.isNotBlank() }
            ?.toSet()
            .orEmpty()
        val pinnedFolders = prefs[Keys.PINNED_FOLDERS]
            ?.split("\u001F")
            ?.filter { it.isNotBlank() }
            ?.toSet()
            .orEmpty()
        UserPreferences(
            isOledDark = prefs[Keys.IS_OLED_DARK] ?: false,
            monochromeCovers = prefs[Keys.MONOCHROME_COVERS] ?: false,
            vinylMode = prefs[Keys.VINYL_MODE] ?: false,
            offlineOnly = prefs[Keys.OFFLINE_ONLY] ?: false,
            smoothFadeEnabled = prefs[Keys.SMOOTH_FADE] ?: true,
            crossfadeSeconds = prefs[Keys.CROSSFADE_SECONDS] ?: 0,
            libraryGridView = prefs[Keys.LIBRARY_GRID_VIEW] ?: false,
            librarySort = LibrarySortOption.fromCode(prefs[Keys.LIBRARY_SORT] ?: LibrarySortOption.RECENTLY_ADDED.code),
            recentSearches = searches,
            lastTrackId = prefs[Keys.LAST_TRACK_ID],
            lastPositionMs = prefs[Keys.LAST_POSITION_MS] ?: 0L,
            shuffleEnabled = prefs[Keys.SHUFFLE_ENABLED] ?: false,
            repeatMode = prefs[Keys.REPEAT_MODE] ?: 0,
            pinnedAlbums = pinnedAlbums,
            pinnedFolders = pinnedFolders,
            likedSongsPinned = prefs[Keys.LIKED_SONGS_PINNED] ?: true,
            likedSongsUpdatedAt = prefs[Keys.LIKED_SONGS_UPDATED_AT] ?: 0L,
            autoFetchLyrics = prefs[Keys.AUTO_FETCH_LYRICS] ?: true,
            syncLyricsToDrive = prefs[Keys.SYNC_LYRICS_TO_DRIVE] ?: true,
            driveOAuthClientId = prefs[Keys.DRIVE_OAUTH_CLIENT_ID].orEmpty(),
            driveRootFolderId = prefs[Keys.DRIVE_ROOT_FOLDER_ID].orEmpty(),
            driveRootFolderName = prefs[Keys.DRIVE_ROOT_FOLDER_NAME]?.takeIf { it.isNotBlank() } ?: "Music",
            driveAccountName = prefs[Keys.DRIVE_ACCOUNT_NAME].orEmpty(),
            driveAccountEmail = prefs[Keys.DRIVE_ACCOUNT_EMAIL].orEmpty(),
            driveAccountPhotoUrl = prefs[Keys.DRIVE_ACCOUNT_PHOTO_URL].orEmpty(),
            driveLastSyncAt = prefs[Keys.DRIVE_LAST_SYNC_AT] ?: 0L,
            driveConnected = prefs[Keys.DRIVE_CONNECTED] ?: false,
            monaConnectDeviceId = prefs[Keys.CONNECT_DEVICE_ID].orEmpty(),
            monaConnectDeviceName = prefs[Keys.CONNECT_DEVICE_NAME].orEmpty(),
            monaConnectEnabled = prefs[Keys.CONNECT_ENABLED] ?: true,
            monaConnectFirebaseUrl = prefs[Keys.CONNECT_FIREBASE_URL].orEmpty(),
            monaConnectCode = prefs[Keys.CONNECT_CODE].orEmpty(),
            githubReleasesRepo = prefs[Keys.GITHUB_RELEASES_REPO].orEmpty(),
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            lastUpdateCheckAt = prefs[Keys.LAST_UPDATE_CHECK_AT] ?: 0L,
        )
    }

    suspend fun setOledDark(enabled: Boolean) {
        context.monoDataStore.edit { it[Keys.IS_OLED_DARK] = enabled }
    }

    suspend fun setMonochromeCovers(enabled: Boolean) {
        context.monoDataStore.edit { it[Keys.MONOCHROME_COVERS] = enabled }
    }

    suspend fun setVinylMode(enabled: Boolean) {
        context.monoDataStore.edit { it[Keys.VINYL_MODE] = enabled }
    }

    suspend fun setOfflineOnly(enabled: Boolean) {
        context.monoDataStore.edit { it[Keys.OFFLINE_ONLY] = enabled }
    }

    suspend fun setSmoothFadeEnabled(enabled: Boolean) {
        context.monoDataStore.edit { it[Keys.SMOOTH_FADE] = enabled }
    }

    suspend fun setCrossfadeSeconds(seconds: Int) {
        context.monoDataStore.edit { it[Keys.CROSSFADE_SECONDS] = seconds.coerceIn(0, 5) }
    }

    suspend fun setLibraryGridView(grid: Boolean) {
        context.monoDataStore.edit { it[Keys.LIBRARY_GRID_VIEW] = grid }
    }

    suspend fun setLibrarySort(sort: LibrarySortOption) {
        context.monoDataStore.edit { it[Keys.LIBRARY_SORT] = sort.code }
    }

    suspend fun addRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return
        context.monoDataStore.edit { prefs ->
            val current = prefs[Keys.RECENT_SEARCHES]
                ?.split("\u001F")
                ?.filter { it.isNotBlank() }
                .orEmpty()
            val updated = (listOf(trimmed) + current.filterNot { it.equals(trimmed, ignoreCase = true) })
                .take(8)
            prefs[Keys.RECENT_SEARCHES] = updated.joinToString("\u001F")
        }
    }

    suspend fun removeRecentSearch(query: String) {
        context.monoDataStore.edit { prefs ->
            val current = prefs[Keys.RECENT_SEARCHES]
                ?.split("\u001F")
                ?.filter { it.isNotBlank() && !it.equals(query, ignoreCase = true) }
                .orEmpty()
            prefs[Keys.RECENT_SEARCHES] = current.joinToString("\u001F")
        }
    }

    suspend fun clearRecentSearches() {
        context.monoDataStore.edit { it[Keys.RECENT_SEARCHES] = "" }
    }

    suspend fun savePlaybackCheckpoint(trackId: String?, positionMs: Long) {
        context.monoDataStore.edit { prefs ->
            if (trackId != null) {
                prefs[Keys.LAST_TRACK_ID] = trackId
            }
            prefs[Keys.LAST_POSITION_MS] = positionMs.coerceAtLeast(0L)
        }
    }

    suspend fun savePlaybackModes(shuffleEnabled: Boolean, repeatMode: Int) {
        context.monoDataStore.edit { prefs ->
            prefs[Keys.SHUFFLE_ENABLED] = shuffleEnabled
            prefs[Keys.REPEAT_MODE] = repeatMode
        }
    }

    suspend fun togglePinnedAlbum(albumName: String): Boolean {
        var nowPinned = false
        context.monoDataStore.edit { prefs ->
            val current = prefs[Keys.PINNED_ALBUMS]
                ?.split("\u001F")
                ?.filter { it.isNotBlank() }
                ?.toMutableSet()
                ?: mutableSetOf()
            nowPinned = if (current.contains(albumName)) {
                current.remove(albumName)
                false
            } else {
                current.add(albumName)
                true
            }
            prefs[Keys.PINNED_ALBUMS] = current.joinToString("\u001F")
        }
        return nowPinned
    }

    suspend fun togglePinnedFolder(folderName: String): Boolean {
        var nowPinned = false
        context.monoDataStore.edit { prefs ->
            val current = prefs[Keys.PINNED_FOLDERS]
                ?.split("\u001F")
                ?.filter { it.isNotBlank() }
                ?.toMutableSet()
                ?: mutableSetOf()
            nowPinned = if (current.contains(folderName)) {
                current.remove(folderName)
                false
            } else {
                current.add(folderName)
                true
            }
            prefs[Keys.PINNED_FOLDERS] = current.joinToString("\u001F")
        }
        return nowPinned
    }

    suspend fun toggleLikedSongsPinned(): Boolean {
        var nowPinned = true
        context.monoDataStore.edit { prefs ->
            val current = prefs[Keys.LIKED_SONGS_PINNED] ?: true
            nowPinned = !current
            prefs[Keys.LIKED_SONGS_PINNED] = nowPinned
        }
        return nowPinned
    }

    suspend fun setLikedSongsPinned(pinned: Boolean) {
        context.monoDataStore.edit { it[Keys.LIKED_SONGS_PINNED] = pinned }
    }

    suspend fun touchLikedSongsUpdatedAt(timestampMs: Long = System.currentTimeMillis()) {
        context.monoDataStore.edit { it[Keys.LIKED_SONGS_UPDATED_AT] = timestampMs }
    }

    suspend fun setAutoFetchLyrics(enabled: Boolean) {
        context.monoDataStore.edit { it[Keys.AUTO_FETCH_LYRICS] = enabled }
    }

    suspend fun setSyncLyricsToDrive(enabled: Boolean) {
        context.monoDataStore.edit { it[Keys.SYNC_LYRICS_TO_DRIVE] = enabled }
    }

    suspend fun setDriveOAuthClientId(clientId: String) {
        context.monoDataStore.edit { it[Keys.DRIVE_OAUTH_CLIENT_ID] = clientId.trim() }
    }

    suspend fun setDriveRootFolder(folderId: String, folderName: String) {
        context.monoDataStore.edit { prefs ->
            prefs[Keys.DRIVE_ROOT_FOLDER_ID] = folderId.trim()
            prefs[Keys.DRIVE_ROOT_FOLDER_NAME] = folderName.trim().ifBlank { "Music" }
        }
    }

    suspend fun setDriveAccount(
        connected: Boolean,
        name: String,
        email: String,
        photoUrl: String = "",
    ) {
        context.monoDataStore.edit { prefs ->
            prefs[Keys.DRIVE_CONNECTED] = connected
            prefs[Keys.DRIVE_ACCOUNT_NAME] = name
            prefs[Keys.DRIVE_ACCOUNT_EMAIL] = email
            prefs[Keys.DRIVE_ACCOUNT_PHOTO_URL] = photoUrl
        }
    }

    suspend fun setDriveLastSyncAt(timestampMs: Long) {
        context.monoDataStore.edit { it[Keys.DRIVE_LAST_SYNC_AT] = timestampMs }
    }

    suspend fun setPinnedSets(albums: Set<String>, folders: Set<String>) {
        context.monoDataStore.edit { prefs ->
            prefs[Keys.PINNED_ALBUMS] = albums.filter { it.isNotBlank() }.joinToString("\u001F")
            prefs[Keys.PINNED_FOLDERS] = folders.filter { it.isNotBlank() }.joinToString("\u001F")
        }
    }

    suspend fun clearDriveSessionMeta() {
        context.monoDataStore.edit { prefs ->
            prefs[Keys.DRIVE_CONNECTED] = false
            prefs[Keys.DRIVE_ACCOUNT_NAME] = ""
            prefs[Keys.DRIVE_ACCOUNT_EMAIL] = ""
            prefs[Keys.DRIVE_ACCOUNT_PHOTO_URL] = ""
            prefs[Keys.DRIVE_ROOT_FOLDER_ID] = ""
            prefs[Keys.DRIVE_LAST_SYNC_AT] = 0L
        }
    }

    suspend fun getOrCreateConnectDeviceId(): String {
        var resolved = ""
        context.monoDataStore.edit { prefs ->
            val existing = prefs[Keys.CONNECT_DEVICE_ID].orEmpty().trim()
            if (existing.isNotBlank()) {
                resolved = existing
            } else {
                val created = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
                prefs[Keys.CONNECT_DEVICE_ID] = created
                resolved = created
            }
        }
        return resolved
    }

    suspend fun setMonaConnectDeviceName(name: String) {
        context.monoDataStore.edit { it[Keys.CONNECT_DEVICE_NAME] = name.trim().take(48) }
    }

    suspend fun setMonaConnectEnabled(enabled: Boolean) {
        context.monoDataStore.edit { it[Keys.CONNECT_ENABLED] = enabled }
    }

    suspend fun setMonaConnectFirebaseUrl(url: String) {
        context.monoDataStore.edit { it[Keys.CONNECT_FIREBASE_URL] = url.trim().trimEnd('/') }
    }

    suspend fun setMonaConnectCode(code: String) {
        val digitsOnly = code.filter(Char::isDigit).take(6)
        context.monoDataStore.edit { it[Keys.CONNECT_CODE] = digitsOnly }
    }

    suspend fun setGithubReleasesRepo(repo: String) {
        context.monoDataStore.edit { it[Keys.GITHUB_RELEASES_REPO] = repo.trim().trim('/') }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.monoDataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }

    suspend fun setLastUpdateCheckAt(timestampMs: Long) {
        context.monoDataStore.edit { it[Keys.LAST_UPDATE_CHECK_AT] = timestampMs }
    }
}
