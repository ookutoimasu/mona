package com.example

import com.example.data.drive.DriveRawEntry
import com.example.data.drive.DriveShortcutTreeScanner
import com.example.data.drive.GoogleDriveApiClient
import com.example.data.drive.GoogleDriveShareManager
import com.example.i18n.AppLocaleManager
import com.example.playback.TrackSkipPolicy
import com.example.update.APP_VERSION_NAME
import com.example.update.AppUpdateManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Mona095UnitTest {

    @Test
    fun appVersion_isAtLeast093AndNewerThan092() {
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.3") >= 0)
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.2") > 0)
    }

    @Test
    fun trackSkipPolicy_distinguishesSwipeForcePreviousFromButtonRestart() {
        // Explicit swipe right (forcePrevious=true) always goes to previous track even after 3.5s
        assertEquals(
            TrackSkipPolicy.PreviousAction.GO_TO_PREVIOUS,
            TrackSkipPolicy.decidePreviousAction(
                positionMs = 25_000L,
                currentIndex = 2,
                queueSize = 5,
                hasPreviousMediaItem = true,
                repeatAll = false,
                forcePrevious = true,
            ),
        )

        // Button tap (forcePrevious=false) after 3.5s restarts current track when restartTrackOnPrevious=true
        assertEquals(
            TrackSkipPolicy.PreviousAction.RESTART_CURRENT,
            TrackSkipPolicy.decidePreviousAction(
                positionMs = 25_000L,
                currentIndex = 2,
                queueSize = 5,
                hasPreviousMediaItem = true,
                repeatAll = false,
                forcePrevious = false,
                restartTrackOnPrevious = true,
            ),
        )

        // Button tap within first 3.5s goes to previous track
        assertEquals(
            TrackSkipPolicy.PreviousAction.GO_TO_PREVIOUS,
            TrackSkipPolicy.decidePreviousAction(
                positionMs = 1_000L,
                currentIndex = 2,
                queueSize = 5,
                hasPreviousMediaItem = true,
                repeatAll = false,
                forcePrevious = false,
            ),
        )

        // Index 0 with repeatAll wraps to last track
        assertEquals(
            TrackSkipPolicy.PreviousAction.WRAP_TO_LAST,
            TrackSkipPolicy.decidePreviousAction(
                positionMs = 500L,
                currentIndex = 0,
                queueSize = 4,
                hasPreviousMediaItem = false,
                repeatAll = true,
                forcePrevious = true,
            ),
        )

        // Index 0 without repeatAll restarts current track
        assertEquals(
            TrackSkipPolicy.PreviousAction.RESTART_CURRENT,
            TrackSkipPolicy.decidePreviousAction(
                positionMs = 500L,
                currentIndex = 0,
                queueSize = 4,
                hasPreviousMediaItem = false,
                repeatAll = false,
                forcePrevious = true,
            ),
        )
    }

    @Test
    fun appLocaleManager_normalizesAll10LanguagesAndFallsBackToEnglish() {
        assertEquals(10, AppLocaleManager.SUPPORTED_LANGUAGES.size)
        assertEquals("ru", AppLocaleManager.normalizeSupportedTag("ru_RU"))
        assertEquals("es", AppLocaleManager.normalizeSupportedTag("es-MX"))
        assertEquals("pt", AppLocaleManager.normalizeSupportedTag("pt-BR"))
        assertEquals("zh-CN", AppLocaleManager.normalizeSupportedTag("zh-Hans-CN"))
        assertEquals("zh-CN", AppLocaleManager.normalizeSupportedTag("zh"))
        assertEquals("ja", AppLocaleManager.normalizeSupportedTag("ja-JP"))
        assertEquals("ko", AppLocaleManager.normalizeSupportedTag("ko-KR"))
        assertEquals("hi", AppLocaleManager.normalizeSupportedTag("hi-IN"))
        assertNull(AppLocaleManager.normalizeSupportedTag("ar-EG"))
        assertNull(AppLocaleManager.normalizeSupportedTag(""))

        // Explicit stored tag overrides system locale
        assertEquals(
            "de",
            AppLocaleManager.resolveEffectiveTag("de", listOf(Locale.JAPAN, Locale.US)),
        )

        // System default picks first supported locale
        assertEquals(
            "fr",
            AppLocaleManager.resolveEffectiveTag("", listOf(Locale.forLanguageTag("pl-PL"), Locale.FRANCE)),
        )

        // Unsupported system locales fall back to English
        assertEquals(
            "en",
            AppLocaleManager.resolveEffectiveTag("", listOf(Locale.forLanguageTag("ar-SA"), Locale.forLanguageTag("uk-UA"))),
        )
    }

    @Test
    fun driveShortcutTreeScanner_resolvesFolderFileNestedShortcutsPreventsCyclesAndDeduplicates() {
        val folderMime = GoogleDriveApiClient.FOLDER_MIME
        val shortcutMime = GoogleDriveApiClient.SHORTCUT_MIME_TYPE

        val childrenByFolder = mapOf(
            "root_music" to listOf(
                // Direct audio file
                DriveRawEntry(id = "audio_1", name = "01 Direct.mp3", mimeType = "audio/mpeg", sizeBytes = 1000L),
                // Shortcut to a shared album folder
                DriveRawEntry(
                    id = "sc_folder_shared",
                    name = "Friend Playlist",
                    mimeType = shortcutMime,
                    shortcutTargetId = "shared_folder_1",
                    shortcutTargetMimeType = folderMime,
                ),
                // Shortcut to a single shared audio file
                DriveRawEntry(
                    id = "sc_single_audio",
                    name = "Bonus Track.flac",
                    mimeType = shortcutMime,
                    shortcutTargetId = "audio_2",
                    shortcutTargetMimeType = "audio/flac",
                ),
                // Nested shortcut (shortcut -> shortcut -> audio_3)
                DriveRawEntry(
                    id = "sc_nested_1",
                    name = "Nested Song.m4a",
                    mimeType = shortcutMime,
                    shortcutTargetId = "sc_nested_2",
                    shortcutTargetMimeType = shortcutMime,
                ),
                // Broken / inaccessible shortcut (returns null from fetchEntryById -> skipped gracefully)
                DriveRawEntry(
                    id = "sc_broken",
                    name = "Deleted.mp3",
                    mimeType = shortcutMime,
                    shortcutTargetId = "missing_404",
                    shortcutTargetMimeType = "audio/mpeg",
                ),
            ),
            "shared_folder_1" to listOf(
                // Duplicate of audio_1 (must be deduplicated!)
                DriveRawEntry(id = "audio_1", name = "01 Direct.mp3", mimeType = "audio/mpeg", sizeBytes = 1000L),
                // Unique track inside shared folder
                DriveRawEntry(id = "audio_shared_1", name = "Night Drive.mp3", mimeType = "audio/mpeg", sizeBytes = 2000L),
                // Playlist manifest inside shared folder
                DriveRawEntry(id = "manifest_1", name = "_playlist.mona.json", mimeType = "application/json", sizeBytes = 320L),
                // Cyclic shortcut back to root_music (must NOT infinite loop!)
                DriveRawEntry(
                    id = "sc_cycle_root",
                    name = "Back To Root",
                    mimeType = shortcutMime,
                    shortcutTargetId = "root_music",
                    shortcutTargetMimeType = folderMime,
                ),
                // Inaccessible subfolder (throws exception -> skipped gracefully)
                DriveRawEntry(id = "forbidden_folder", name = "Private", mimeType = folderMime),
            ),
        )

        val entriesById = mapOf(
            "audio_2" to DriveRawEntry(id = "audio_2", name = "Bonus Track.flac", mimeType = "audio/flac", sizeBytes = 5000L),
            "sc_nested_2" to DriveRawEntry(
                id = "sc_nested_2",
                name = "Nested Song.m4a",
                mimeType = shortcutMime,
                shortcutTargetId = "audio_3",
                shortcutTargetMimeType = "audio/mp4",
            ),
            "audio_3" to DriveRawEntry(id = "audio_3", name = "Nested Song.m4a", mimeType = "audio/mp4", sizeBytes = 3000L),
        )

        val result = runBlocking {
            DriveShortcutTreeScanner.scan(
                rootFolderId = "root_music",
                rootFolderName = "Music",
                listChildren = { folderId ->
                    if (folderId == "forbidden_folder") {
                        throw IllegalStateException("403 Forbidden")
                    }
                    childrenByFolder[folderId].orEmpty()
                },
                fetchEntryById = { fileId -> entriesById[fileId] },
            )
        }

        val discoveredIds = result.audioFiles.map { it.id }.toSet()
        assertEquals(setOf("audio_1", "audio_2", "audio_3", "audio_shared_1"), discoveredIds)
        assertEquals(4, result.audioFiles.size)
        assertEquals(listOf("manifest_1"), result.playlistManifestFiles.map { it.id })
        assertTrue(result.folderNodes.any { it.id == "shared_folder_1" && it.isExternalShortcut })
    }

    @Test
    fun formatShareMessage_appendsLocalizedAddToMonaInstructionsCleanly() {
        val header = "Daft Punk — Discovery"
        val url = "https://drive.google.com/file/d/1aBcDeFgHiJkLmNoPqRsTuVwXyZ012345/view?usp=sharing"
        val instructions = "Add to Mona:\n1. Open the link in Google Drive\n2. Tap ⋮ → Organize → Add shortcut\n3. Select your Music folder\n4. In Mona: Settings → Rescan Google Drive"

        val withInstructions = GoogleDriveShareManager.formatShareMessage(header, url, instructions)
        assertEquals("$header\n$url\n\n$instructions", withInstructions)

        val withoutInstructions = GoogleDriveShareManager.formatShareMessage(header, url, null)
        assertEquals("$header\n$url", withoutInstructions)
    }
}
