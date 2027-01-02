package com.example

import com.example.data.drive.GoogleDriveShareManager
import com.example.data.drive.ParsedShareLink
import com.example.ui.components.LrcLine
import com.example.ui.player.findActiveLyricLineIndex
import com.example.update.APP_VERSION_NAME
import com.example.update.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Mona094UnitTest {

    @Test
    fun appVersion_isAtLeast093AndNewerThan092() {
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.3") >= 0)
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.2") > 0)
    }

    @Test
    fun findActiveLyricLineIndex_staysMinusOneDuringInstrumentalIntroThenTracksVocals() {
        val lines = listOf(
            LrcLine(timeMs = 12_000L, text = "First sung line"),
            LrcLine(timeMs = 18_500L, text = "Second sung line"),
            LrcLine(timeMs = 24_000L, text = "Third sung line"),
        )

        // Empty list always returns -1
        assertEquals(-1, findActiveLyricLineIndex(emptyList(), 15_000L))

        // Instrumental intro before first timestamp (even with 150ms lookahead) stays -1
        assertEquals(-1, findActiveLyricLineIndex(lines, 0L))
        assertEquals(-1, findActiveLyricLineIndex(lines, 5_000L))
        assertEquals(-1, findActiveLyricLineIndex(lines, 11_800L))

        // Activates line 0 right as vocals begin (11_850 + 150 = 12_000)
        assertEquals(0, findActiveLyricLineIndex(lines, 11_850L))
        assertEquals(0, findActiveLyricLineIndex(lines, 15_000L))

        // Advances cleanly across subsequent lines
        assertEquals(1, findActiveLyricLineIndex(lines, 18_500L))
        assertEquals(2, findActiveLyricLineIndex(lines, 30_000L))
    }

    @Test
    fun githubWebFallbackParsers_extractTagAndTrustedApkLinks() {
        assertEquals(
            "v0.9.5",
            AppUpdateManager.extractTagFromReleaseUrl("https://github.com/ookutoimasu/mona/releases/tag/v0.9.5"),
        )
        assertEquals(
            "0.9.5-beta1",
            AppUpdateManager.extractTagFromReleaseUrl("https://github.com/ookutoimasu/mona/releases/tag/0.9.5-beta1?foo=bar"),
        )
        assertNull(AppUpdateManager.extractTagFromReleaseUrl("https://github.com/ookutoimasu/mona/releases/latest"))

        val htmlRelative = """
            <ul>
              <li><a href="/ookutoimasu/mona/releases/download/v0.9.5/mona-0.9.5-release.apk">mona-0.9.5-release.apk</a></li>
            </ul>
        """.trimIndent()
        assertEquals(
            "https://github.com/ookutoimasu/mona/releases/download/v0.9.5/mona-0.9.5-release.apk",
            AppUpdateManager.extractApkDownloadUrlFromHtml("ookutoimasu/mona", htmlRelative),
        )

        val htmlUntrustedHost = """
            <a href="https://evil.example.com/releases/download/v0.9.5/bad.apk">bad.apk</a>
        """.trimIndent()
        assertNull(AppUpdateManager.extractApkDownloadUrlFromHtml("ookutoimasu/mona", htmlUntrustedHost))
    }

    @Test
    fun parseShareLink_recognizesDriveFilesFoldersAndLegacyLinks() {
        val fileId = "1aBcDeFgHiJkLmNoPqRsTuVwXyZ012345"
        val folderId = "1ZyXwVuTsRqPoNmLkJiHgFeDcBa987654"

        assertEquals(
            ParsedShareLink.DriveFile(fileId),
            GoogleDriveShareManager.parseShareLink("Daft Punk — Discovery\nhttps://drive.google.com/file/d/$fileId/view?usp=sharing"),
        )
        assertEquals(
            ParsedShareLink.DriveFile(fileId),
            GoogleDriveShareManager.parseShareLink("https://drive.google.com/open?id=$fileId"),
        )
        assertEquals(
            ParsedShareLink.DriveFolder(folderId),
            GoogleDriveShareManager.parseShareLink("Playlist: Night Drive (14 tracks)\nhttps://drive.google.com/drive/folders/$folderId?usp=sharing"),
        )
        assertEquals(
            ParsedShareLink.DriveFolder(folderId),
            GoogleDriveShareManager.parseShareLink("https://drive.google.com/drive/u/0/folders/$folderId"),
        )
        assertEquals(
            ParsedShareLink.LegacyManifest(fileId),
            GoogleDriveShareManager.parseShareLink("mona://share?manifest=$fileId"),
        )
        assertNull(GoogleDriveShareManager.parseShareLink("https://example.com/not-a-share-link"))
        assertNull(GoogleDriveShareManager.parseShareLink("short"))
    }
}
