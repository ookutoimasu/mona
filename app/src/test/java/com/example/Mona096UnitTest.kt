package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.TrackEntity
import com.example.data.drive.DriveChangeItem
import com.example.data.drive.DriveFileMetadata
import com.example.data.drive.DriveFolderNode
import com.example.data.drive.DriveFolderTree
import com.example.data.drive.DriveIncrementalDeltaPlanner
import com.example.data.drive.DriveRawEntry
import com.example.data.drive.DriveShortcutTreeScanner
import com.example.data.drive.GoogleDriveApiClient
import com.example.data.drive.shouldRefetchCloudTrackTags
import com.example.data.prefs.UserPreferences
import com.example.i18n.AppLocaleManager
import com.example.playback.PlayPauseStateGuard
import com.example.update.APP_VERSION_NAME
import com.example.update.AppUpdateManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Mona096UnitTest {

    @Test
    fun appVersion_isAtLeast093AndNewerThan092() {
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.3") >= 0)
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.2") > 0)
    }

    @Test
    fun userPreferences_lyricsDefaultsKeepAutoFetchOnAndDriveSyncOff() {
        val defaults = UserPreferences()
        assertTrue(defaults.autoFetchLyrics)
        assertFalse(defaults.syncLyricsToDrive)
    }

    @Test
    fun shouldRefetchCloudTrackTags_reusesHealthyCoverlessTrackWithoutDownloading() {
        val healthyCoverless = sampleCloudTrack(
            driveFileId = "file_1",
            driveMd5 = "abc123",
            durationMs = 210_000L,
            artist = "Burial",
            coverPath = null,
        )

        // Healthy coverless track with matching MD5 and no folder cover -> NO re-fetch!
        assertFalse(
            shouldRefetchCloudTrackTags(
                existing = healthyCoverless,
                remoteMd5 = "abc123",
                folderCoverFileId = null,
                coverFileExists = { false },
            ),
        )

        // Same coverless track when a folder cover becomes available -> DO re-fetch
        assertTrue(
            shouldRefetchCloudTrackTags(
                existing = healthyCoverless,
                remoteMd5 = "abc123",
                folderCoverFileId = "cover_img_1",
                coverFileExists = { false },
            ),
        )

        // Track with cached cover that still exists on disk -> NO re-fetch
        val withExistingCover = healthyCoverless.copy(coverPath = "/cache/cover.jpg")
        assertFalse(
            shouldRefetchCloudTrackTags(
                existing = withExistingCover,
                remoteMd5 = "abc123",
                folderCoverFileId = null,
                coverFileExists = { true },
            ),
        )

        // Track with cached cover whose file was cleared from disk -> DO re-fetch
        assertTrue(
            shouldRefetchCloudTrackTags(
                existing = withExistingCover,
                remoteMd5 = "abc123",
                folderCoverFileId = null,
                coverFileExists = { false },
            ),
        )

        // Track with changed MD5 or missing duration -> DO re-fetch
        assertTrue(
            shouldRefetchCloudTrackTags(
                existing = healthyCoverless,
                remoteMd5 = "different_md5",
                folderCoverFileId = null,
            ),
        )
        assertTrue(
            shouldRefetchCloudTrackTags(
                existing = healthyCoverless.copy(durationMs = 0L),
                remoteMd5 = "abc123",
                folderCoverFileId = null,
            ),
        )
    }

    @Test
    fun driveFolderTree_roundTripsJsonHandlesAncestryCyclesAndSubtreeRemoval() {
        val tree = DriveFolderTree(
            rootFolderId = "music_root",
            rootFolderName = "Music",
            initialNodes = mapOf(
                "album_a" to DriveFolderNode("album_a", "Discovery", "music_root", isExternalShortcut = false),
                "disc_2" to DriveFolderNode("disc_2", "Disc 2", "album_a", isExternalShortcut = false),
                "friend_sc" to DriveFolderNode("friend_sc", "Friend Mix", "music_root", isExternalShortcut = true),
            ),
        )

        assertTrue(tree.isInsideRoot("music_root"))
        assertTrue(tree.isInsideRoot("album_a"))
        assertTrue(tree.isInsideRoot("disc_2"))
        assertTrue(tree.isInsideRoot("friend_sc"))
        assertFalse(tree.isInsideRoot("unrelated_folder"))

        assertEquals("Discovery/Disc 2", tree.relativePathForFolder("disc_2"))
        assertEquals("Disc 2", tree.folderDisplayName("disc_2"))

        val serialized = tree.toJson()
        val restored = DriveFolderTree.fromJson(serialized)
        assertNotNull(restored)
        assertTrue(restored!!.isInsideRoot("disc_2"))
        assertEquals(listOf("friend_sc"), restored.externalShortcutNodes().map { it.id })

        // Removing album_a removes both album_a and its child disc_2
        val removed = restored.removeSubtree("album_a")
        assertEquals(setOf("album_a", "disc_2"), removed)
        assertFalse(restored.isInsideRoot("album_a"))
        assertFalse(restored.isInsideRoot("disc_2"))
        assertTrue(restored.isInsideRoot("friend_sc"))
    }

    @Test
    fun driveIncrementalDeltaPlanner_handlesAddRemoveMoveOutAndFolderMoveIn() = runBlocking {
        val tree = DriveFolderTree(
            rootFolderId = "music_root",
            rootFolderName = "Music",
            initialNodes = mapOf(
                "album_1" to DriveFolderNode("album_1", "Album One", "music_root"),
                "album_2" to DriveFolderNode("album_2", "Album Two", "music_root"),
            ),
        )

        val existingTrackIds = setOf("track_keep", "track_trash", "track_moved_out", "track_in_removed_folder")
        val existingParentById = mapOf(
            "track_keep" to "album_1",
            "track_trash" to "album_1",
            "track_moved_out" to "album_1",
            "track_in_removed_folder" to "album_2",
        )

        val changes = listOf(
            // New track added inside album_1
            DriveChangeItem(
                fileId = "track_new",
                removed = false,
                name = "03 New Song.mp3",
                mimeType = "audio/mpeg",
                parents = listOf("album_1"),
                sizeBytes = 4_200_000L,
                md5Checksum = "md5_new",
            ),
            // Existing track trashed
            DriveChangeItem(
                fileId = "track_trash",
                removed = false,
                name = "02 Old.mp3",
                mimeType = "audio/mpeg",
                trashed = true,
                parents = listOf("album_1"),
            ),
            // Existing track moved outside Music/
            DriveChangeItem(
                fileId = "track_moved_out",
                removed = false,
                name = "04 Moved.flac",
                mimeType = "audio/flac",
                parents = listOf("outside_folder"),
            ),
            // album_2 moved outside Music/
            DriveChangeItem(
                fileId = "album_2",
                removed = false,
                name = "Album Two",
                mimeType = GoogleDriveApiClient.FOLDER_MIME,
                parents = listOf("outside_folder"),
            ),
            // Brand new folder moved into Music/
            DriveChangeItem(
                fileId = "album_3_new",
                removed = false,
                name = "Album Three",
                mimeType = GoogleDriveApiClient.FOLDER_MIME,
                parents = listOf("music_root"),
            ),
        )

        val plan = DriveIncrementalDeltaPlanner.plan(
            tree = tree,
            changes = changes,
            existingDriveTrackIds = existingTrackIds,
            existingTrackParentByDriveId = existingParentById,
            fetchFolderMetadata = { id ->
                if (id == "outside_folder") {
                    DriveFileMetadata(
                        id = "outside_folder",
                        name = "Archive",
                        mimeType = GoogleDriveApiClient.FOLDER_MIME,
                        sizeBytes = 0L,
                        parents = listOf("root"),
                        shortcutTargetId = null,
                        shortcutTargetMimeType = null,
                    )
                } else {
                    null
                }
            },
        )

        // Only track_new is scheduled to index; track_keep is completely untouched!
        assertEquals(listOf("track_new"), plan.changedAudioFiles.map { it.id })
        assertEquals("Album One/03 New Song.mp3", plan.changedAudioFiles.first().relativePath)

        // Only trashed, moved-out, and tracks inside removed album_2 are deleted
        assertEquals(
            setOf("track_trash", "track_moved_out", "track_in_removed_folder"),
            plan.driveFileIdsToDelete,
        )
        assertFalse("track_keep" in plan.driveFileIdsToDelete)

        // Newly moved-in folder is scheduled for targeted parallel scan
        assertEquals(listOf("album_3_new"), plan.newlyEnteredFolders.map { it.id })
        assertTrue(tree.isInsideRoot("album_3_new"))
        assertFalse(tree.isInsideRoot("album_2"))
    }

    @Test
    fun parallelTreeScanner_handlesMultipleSubfoldersAndBuildsFolderNodes() = runBlocking {
        val folderMime = GoogleDriveApiClient.FOLDER_MIME
        val children = mapOf(
            "root_m" to (1..12).map { i ->
                DriveRawEntry(id = "sub_$i", name = "Folder $i", mimeType = folderMime)
            },
        ) + (1..12).associate { i ->
            "sub_$i" to listOf(
                DriveRawEntry(id = "track_$i", name = "Track $i.mp3", mimeType = "audio/mpeg", sizeBytes = 1000L),
            )
        }

        val result = DriveShortcutTreeScanner.scan(
            rootFolderId = "root_m",
            rootFolderName = "Music",
            listChildren = { folderId -> children[folderId].orEmpty() },
            fetchEntryById = { null },
            maxConcurrency = 10,
        )

        assertEquals(12, result.audioFiles.size)
        assertEquals(13, result.folderNodes.size) // root + 12 subfolders
    }

    @Test
    fun playPauseStateGuard_preventsJitterAcrossRapidSixTapSequence() {
        val guard = PlayPauseStateGuard(windowMs = 500L)
        var now = 1_000L

        // Initially playing = true
        assertTrue(guard.resolveIsPlaying(actualPlaying = true, nowMs = now))

        // Tap 1: Pause -> UI must immediately read false even while ExoPlayer fade-out reports true
        guard.recordUserIntent(targetPlaying = false, nowMs = now)
        assertFalse(guard.resolveIsPlaying(actualPlaying = true, nowMs = now + 40L))
        assertFalse(guard.resolveIsPlaying(actualPlaying = true, nowMs = now + 120L))

        // Tap 2: Rapid Play before fade finishes -> UI must read true even if stale pause arrives
        now += 140L
        guard.recordUserIntent(targetPlaying = true, nowMs = now)
        assertTrue(guard.resolveIsPlaying(actualPlaying = false, nowMs = now + 20L))

        // Tap 3..6: Rapid alternating taps never bounce backward
        val sequence = listOf(false, true, false, true)
        for (target in sequence) {
            now += 60L
            guard.recordUserIntent(targetPlaying = target, nowMs = now)
            // Opposite stale callback arrives 15ms later -> guard holds user's intent
            assertEquals(target, guard.resolveIsPlaying(actualPlaying = !target, nowMs = now + 15L))
        }

        // Confirmation arrives (actualPlaying == true) -> clears immediately
        assertTrue(guard.resolveIsPlaying(actualPlaying = true, nowMs = now + 40L))
        assertEquals(null, guard.pendingState)

        // Window expiry falls back to actual player state
        guard.recordUserIntent(targetPlaying = false, nowMs = 5_000L)
        assertTrue(guard.resolveIsPlaying(actualPlaying = true, nowMs = 5_600L))
        assertEquals(null, guard.pendingState)
    }

    @Test
    fun appLocaleManager_switchesSynchronouslyWithoutRecreateAcrossLanguages() {
        val context: Context = ApplicationProvider.getApplicationContext()

        // Switching to Russian saves synchronously, never requests recreate, and resolves Russian strings immediately
        assertFalse(AppLocaleManager.applyLocale(context, "ru"))
        assertEquals("ru", AppLocaleManager.getSavedTagSync(context))
        val ruCtx = AppLocaleManager.localizedContext(context)
        assertEquals("Библиотека актуальна", ruCtx.getString(R.string.drive_sync_up_to_date))

        // Switching to English updates immediately in-place
        assertFalse(AppLocaleManager.applyLocale(context, "en"))
        assertEquals("en", AppLocaleManager.getSavedTagSync(context))
        val enCtx = AppLocaleManager.localizedContext(context)
        assertEquals("Library up to date", enCtx.getString(R.string.drive_sync_up_to_date))

        // Switching to Japanese updates immediately in-place
        assertFalse(AppLocaleManager.applyLocale(context, "ja"))
        assertEquals("ja", AppLocaleManager.getSavedTagSync(context))
        val jaCtx = AppLocaleManager.localizedContext(context)
        assertEquals("ライブラリは最新です", jaCtx.getString(R.string.drive_sync_up_to_date))

        // Reset back to System default cleanly
        assertFalse(AppLocaleManager.applyLocale(context, AppLocaleManager.SYSTEM_DEFAULT_TAG))
        assertEquals("", AppLocaleManager.getSavedTagSync(context))
    }

    private fun sampleCloudTrack(
        driveFileId: String,
        driveMd5: String?,
        durationMs: Long,
        artist: String,
        coverPath: String?,
    ): TrackEntity = TrackEntity(
        id = "id_$driveFileId",
        title = "Archangel",
        artist = artist,
        album = "Untrue",
        albumArtist = artist,
        trackNumber = 1,
        year = 2007,
        durationMs = durationMs,
        format = "MP3",
        bitrateKbps = 320,
        sourceUri = "https://www.googleapis.com/drive/v3/files/$driveFileId?alt=media",
        localCachePath = null,
        coverPath = coverPath,
        folderName = "Untrue",
        fileName = "01 Archangel.mp3",
        fileSizeBytes = 6_000_000L,
        embeddedLyrics = null,
        isFavorite = false,
        isOffline = false,
        sourceType = TrackEntity.SOURCE_GDRIVE,
        driveFileId = driveFileId,
        driveMd5 = driveMd5,
        driveModifiedTime = "2026-01-01T00:00:00Z",
        driveParentFolderId = "album_1",
        driveLrcFileId = null,
        downloadState = TrackEntity.DOWNLOAD_NONE,
        addedAt = 1_000L,
        lastPlayedAt = 0L,
    )
}
