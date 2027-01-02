package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.cast.UpnpDlnaController
import com.example.data.db.TrackEntity
import com.example.diagnostics.CrashReportStore
import com.example.ui.AlbumGroup
import com.example.ui.ContextSheetTarget
import com.example.ui.DetailTarget
import com.example.ui.PlaylistUiModel
import com.example.ui.buildRecentlyAddedCollections
import com.example.ui.isValidAlbumName
import com.example.update.APP_VERSION_NAME
import com.example.update.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Mona093UnitTest {

    @Test
    fun appVersion_is093AndNewerThan092() {
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.3") >= 0)
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.2") > 0)
    }

    @Test
    fun isValidAlbumName_filtersEmptyAndUnknownAlbum() {
        assertFalse(isValidAlbumName(null))
        assertFalse(isValidAlbumName(""))
        assertFalse(isValidAlbumName("   "))
        assertFalse(isValidAlbumName("Unknown Album"))
        assertFalse(isValidAlbumName("unknown album"))
        assertTrue(isValidAlbumName("Discovery"))
        assertTrue(isValidAlbumName("Midnight Single"))
    }

    @Test
    fun buildRecentlyAddedCollections_mergesDeduplicatesAndSortsAlbumsAndPlaylists() {
        val t1 = TrackEntity(
            id = "t1",
            title = "One More Time",
            artist = "Daft Punk",
            album = "Discovery",
            sourceUri = "file:///t1.mp3",
            addedAt = 1_000L,
        )
        val t2 = TrackEntity(
            id = "t2",
            title = "Single Cut",
            artist = "Solo Artist",
            album = "Solo Single",
            sourceUri = "file:///t2.mp3",
            addedAt = 3_000L,
        )
        val t3 = TrackEntity(
            id = "t3",
            title = "Loose Track",
            artist = "Misc",
            album = "Unknown Album",
            sourceUri = "file:///t3.mp3",
            addedAt = 9_000L,
        )

        val albums = listOf(
            AlbumGroup(
                name = "Discovery",
                artist = "Daft Punk",
                year = 2001,
                tracks = listOf(t1),
                coverPath = "/cover/discovery.jpg",
                totalDurationMs = 300_000L,
                latestAddedAt = 1_000L,
                latestPlayedAt = 0L,
            ),
            AlbumGroup(
                name = "discovery", // case-insensitive duplicate
                artist = "Daft Punk",
                year = 2001,
                tracks = listOf(t1),
                coverPath = "/cover/discovery2.jpg",
                totalDurationMs = 300_000L,
                latestAddedAt = 500L,
                latestPlayedAt = 0L,
            ),
            AlbumGroup(
                name = "Solo Single",
                artist = "Solo Artist",
                year = 2024,
                tracks = listOf(t2),
                coverPath = "/cover/single.jpg",
                totalDurationMs = 190_000L,
                latestAddedAt = 3_000L,
                latestPlayedAt = 0L,
            ),
            AlbumGroup(
                name = "Unknown Album",
                artist = "Misc",
                year = null,
                tracks = listOf(t3),
                coverPath = null,
                totalDurationMs = 120_000L,
                latestAddedAt = 9_000L,
                latestPlayedAt = 0L,
            ),
        )

        val playlists = listOf(
            PlaylistUiModel(
                id = "pl_empty",
                name = "Empty Playlist",
                description = "",
                createdAt = 8_000L,
                tracks = emptyList(),
            ),
            PlaylistUiModel(
                id = "pl_night",
                name = "Night Drive",
                description = "",
                createdAt = 2_000L,
                tracks = listOf(t1, t2),
            ),
        )

        val result = buildRecentlyAddedCollections(albums, playlists)
        assertEquals(3, result.size)
        // Sorted DESC by timestamp: Solo Single (3000) -> Night Drive (2000) -> Discovery (1000)
        assertEquals("Solo Single", result[0].title)
        assertEquals(DetailTarget.AlbumDetail("Solo Single", "Solo Artist"), result[0].target)
        assertEquals(ContextSheetTarget.Album("Solo Single", "Solo Artist"), result[0].contextTarget)

        assertEquals("Night Drive", result[1].title)
        assertEquals("Playlist · 2 songs", result[1].subtitle)
        assertEquals(DetailTarget.PlaylistDetail("pl_night"), result[1].target)
        assertEquals(ContextSheetTarget.Playlist("pl_night"), result[1].contextTarget)

        assertEquals("Discovery", result[2].title)
        assertEquals(DetailTarget.AlbumDetail("Discovery", "Daft Punk"), result[2].target)
    }

    @Test
    fun upnpDlnaParsers_handleValidAndMalformedXmlAndTimeStringsSafely() {
        val soapXml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body>
                <u:GetPositionInfoResponse xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <RelTime>00:03:25</RelTime>
                  <TrackDuration>00:04:10.500</TrackDuration>
                  <CurrentTransportState>PLAYING</CurrentTransportState>
                </u:GetPositionInfoResponse>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        assertEquals("00:03:25", UpnpDlnaController.extractXmlTagValue(soapXml, "RelTime"))
        assertEquals("PLAYING", UpnpDlnaController.extractXmlTagValue(soapXml, "CurrentTransportState"))
        assertNull(UpnpDlnaController.extractXmlTagValue("", "RelTime"))
        assertNull(UpnpDlnaController.extractXmlTagValue("<broken", "RelTime"))

        assertEquals(205_000L, UpnpDlnaController.parseUpnpTimeToMs("00:03:25"))
        assertEquals(250_000L, UpnpDlnaController.parseUpnpTimeToMs("00:04:10.500"))
        assertEquals(-1L, UpnpDlnaController.parseUpnpTimeToMs("NOT_IMPLEMENTED"))
        assertEquals(-1L, UpnpDlnaController.parseUpnpTimeToMs(""))
        assertEquals(-1L, UpnpDlnaController.parseUpnpTimeToMs(null))
        assertEquals(-1L, UpnpDlnaController.parseUpnpTimeToMs("bad:data"))
    }

    @Test
    fun crashReportStore_formatsPersistsReadsAndClearsReports() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        CrashReportStore.clearReport(context)
        assertNull(CrashReportStore.readReport(context))

        val formatted = CrashReportStore.formatCrashReport(
            throwable = IllegalStateException("Test TV handoff failure"),
            threadName = "DefaultDispatcher-worker-1",
            appVersion = APP_VERSION_NAME,
            deviceModel = "Pixel Test",
            sdkInt = 36,
            timestampMs = 1_700_000_000_000L,
        )
        assertTrue(formatted.contains("Version: $APP_VERSION_NAME"))
        assertTrue(formatted.contains("Thread: DefaultDispatcher-worker-1"))
        assertTrue(formatted.contains("IllegalStateException: Test TV handoff failure"))

        CrashReportStore.writeReport(context, formatted)
        val stored = CrashReportStore.readReport(context)
        assertNotNull(stored)
        assertEquals(formatted, stored)

        assertTrue(CrashReportStore.clearReport(context))
        assertNull(CrashReportStore.readReport(context))
    }
}
