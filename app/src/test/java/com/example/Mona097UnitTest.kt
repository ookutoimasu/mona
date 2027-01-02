package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.artists.ArtistPhotoRepository
import com.example.data.db.TrackEntity
import com.example.data.drive.shouldRefetchCloudTrackTags
import com.example.data.importer.AudioMetadataParser
import com.example.data.importer.Mp4AtomMetadataParser
import com.example.data.importer.Mp4RangePlan
import com.example.data.importer.OggWavMetadataParser
import com.example.data.prefs.UserPreferences
import com.example.i18n.AppLocaleManager
import com.example.playback.TrackSkipPolicy
import com.example.ui.AlbumGrouper
import com.example.update.APP_VERSION_NAME
import com.example.update.AppUpdateManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Mona097UnitTest {

    @Test
    fun appVersion_is093AndNewerThan092() {
        assertEquals("0.9.3", APP_VERSION_NAME)
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.2") > 0)
    }

    @Test
    fun userPreferences_097DefaultsAreOff() {
        val defaults = UserPreferences()
        assertFalse(defaults.showIncompleteAlbums)
        assertFalse(defaults.restartTrackOnPrevious)
    }

    @Test
    fun artistPhotoRepository_singleListCallSkipsCachedDownloadsMissingInParallelAndReportsProgress(): Unit = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val artistsDir = File(context.filesDir, "artists").apply {
            deleteRecursively()
            mkdirs()
        }

        // Pre-cache 2 artist portraits on disk -> must be skipped with 0 download calls
        File(artistsDir, "burial.jpg").writeBytes(ByteArray(1024) { 0x42 })
        File(artistsDir, "aphex_twin.jpg").writeBytes(ByteArray(1024) { 0x43 })

        val repo = ArtistPhotoRepository(context)
        val listCalls = AtomicInteger(0)
        val downloadedFileIds = CopyOnWriteArrayList<String>()
        val progressEvents = CopyOnWriteArrayList<Pair<Int, Int>>()

        val indexJson = """
            {
              "schemaVersion": 1,
              "artists": {
                "burial": {"name": "Burial", "file": "burial.jpg", "source": "deezer"},
                "aphex twin": {"name": "Aphex Twin", "file": "aphex_twin.jpg", "source": "deezer"},
                "four tet": {"name": "Four Tet", "file": "four_tet.jpg", "source": "deezer"},
                "bonobo": {"name": "Bonobo", "file": "bonobo.jpg", "source": "deezer"},
                "bicep": {"name": "Bicep", "file": "bicep.jpg", "source": "deezer"}
              }
            }
        """.trimIndent()

        val downloadedCount = repo.syncFromDriveWithProvider(
            listFiles = {
                listCalls.incrementAndGet()
                mapOf(
                    "index.json" to "id_index",
                    "burial.jpg" to "id_burial",
                    "aphex_twin.jpg" to "id_aphex",
                    "four_tet.jpg" to "id_four_tet",
                    "bonobo.jpg" to "id_bonobo",
                    "bicep.jpg" to "id_bicep",
                )
            },
            downloadText = { fileId ->
                assertEquals("id_index", fileId)
                indexJson
            },
            downloadBytes = { fileId, _ ->
                downloadedFileIds.add(fileId)
                ByteArray(1024) { 0x7F }
            },
            onProgress = { processed, total ->
                progressEvents.add(processed to total)
            },
        )

        assertEquals(1, listCalls.get())
        assertEquals(3, downloadedCount)
        assertEquals(setOf("id_four_tet", "id_bonobo", "id_bicep"), downloadedFileIds.toSet())
        assertFalse("id_burial" in downloadedFileIds)
        assertFalse("id_aphex" in downloadedFileIds)

        assertTrue(progressEvents.isNotEmpty())
        assertEquals(0 to 3, progressEvents.first())
        assertEquals(3 to 3, progressEvents.last())
        assertEquals(setOf(0, 1, 2, 3), progressEvents.map { it.first }.toSet())

        assertTrue(File(artistsDir, "four_tet.jpg").exists())
        assertTrue(File(artistsDir, "bonobo.jpg").exists())
        assertTrue(File(artistsDir, "bicep.jpg").exists())

        artistsDir.deleteRecursively()
        return@runBlocking
    }

    @Test
    fun metadataParsers_extractTrackTotalFromMp4Id3AndOggAndIgnoreGarbageTotals() {
        // 1. MP4 trkn atom: valid track 3/14
        val validMp4 = buildSyntheticMp4WithTrkn(trackNumber = 3, trackTotal = 14)
        val validPlan = Mp4AtomMetadataParser.inspectAndParsePrefix(validMp4, validMp4.size.toLong())
        assertTrue(validPlan is Mp4RangePlan.Parsed)
        val validTags = (validPlan as Mp4RangePlan.Parsed).tags
        assertEquals(3, validTags.trackNumber)
        assertEquals(14, validTags.trackTotal)

        // 2. MP4 trkn atom: garbage trackTotal 1011 (>= 100) must be ignored
        val garbageMp4 = buildSyntheticMp4WithTrkn(trackNumber = 1, trackTotal = 1011)
        val garbagePlan = Mp4AtomMetadataParser.inspectAndParsePrefix(garbageMp4, garbageMp4.size.toLong())
        assertTrue(garbagePlan is Mp4RangePlan.Parsed)
        val garbageTags = (garbagePlan as Mp4RangePlan.Parsed).tags
        assertEquals(1, garbageTags.trackNumber)
        assertNull(garbageTags.trackTotal)

        // 3. ID3v2 TRCK frame: "7/16"
        val id3Valid = buildSyntheticId3v2WithTrck("7/16")
        val id3Tags = AudioMetadataParser.parseId3v2Bytes(id3Valid)
        assertEquals(7, id3Tags.trackNumber)
        assertEquals(16, id3Tags.trackTotal)

        // 4. ID3v2 TRCK frame: "1/1011" -> garbage total ignored
        val id3Garbage = buildSyntheticId3v2WithTrck("1/1011")
        val id3GarbageTags = AudioMetadataParser.parseId3v2Bytes(id3Garbage)
        assertEquals(1, id3GarbageTags.trackNumber)
        assertNull(id3GarbageTags.trackTotal)

        // 5. Ogg Opus Vorbis comments: TRACKNUMBER + TRACKTOTAL
        val oggBytes = buildSyntheticOggOpusWithComments(
            listOf("TITLE=Test", "TRACKNUMBER=4/12", "TRACKTOTAL=12"),
        )
        val oggResult = OggWavMetadataParser.parseOggPrefix(oggBytes)
        assertEquals(4, oggResult.tags.trackNumber)
        assertEquals(12, oggResult.tags.trackTotal)
    }

    @Test
    fun shouldRefetchCloudTrackTags_backfillsTrackTotalOnlyDuringFullRescanWhenNull() {
        val legacyNullTotal = sampleTrack(
            id = "t1",
            album = "Discovery",
            artist = "Daft Punk",
            trackNumber = 3,
            trackTotal = null,
            driveMd5 = "md5_1",
        )
        // Incremental sync (backfillTrackTotal = false) -> does NOT refetch
        assertFalse(
            shouldRefetchCloudTrackTags(
                existing = legacyNullTotal,
                remoteMd5 = "md5_1",
                folderCoverFileId = null,
                backfillTrackTotal = false,
            ),
        )
        // Full rescan (backfillTrackTotal = true) -> DOES refetch legacy null trackTotal
        assertTrue(
            shouldRefetchCloudTrackTags(
                existing = legacyNullTotal,
                remoteMd5 = "md5_1",
                folderCoverFileId = null,
                backfillTrackTotal = true,
            ),
        )
        // Full rescan ALSO refetches trackTotal == null regardless of trackNumber (0 or > 99)
        val zeroTrackNumNullTotal = legacyNullTotal.copy(trackNumber = 0, trackTotal = null)
        val largeTrackNumNullTotal = legacyNullTotal.copy(trackNumber = 150, trackTotal = null)
        assertFalse(
            shouldRefetchCloudTrackTags(
                existing = zeroTrackNumNullTotal,
                remoteMd5 = "md5_1",
                folderCoverFileId = null,
                backfillTrackTotal = false,
            ),
        )
        assertTrue(
            shouldRefetchCloudTrackTags(
                existing = zeroTrackNumNullTotal,
                remoteMd5 = "md5_1",
                folderCoverFileId = null,
                backfillTrackTotal = true,
            ),
        )
        assertTrue(
            shouldRefetchCloudTrackTags(
                existing = largeTrackNumNullTotal,
                remoteMd5 = "md5_1",
                folderCoverFileId = null,
                backfillTrackTotal = true,
            ),
        )
        // Already checked with sentinel 0 or populated value -> does NOT refetch even on full rescan
        assertFalse(
            shouldRefetchCloudTrackTags(
                existing = legacyNullTotal.copy(trackTotal = 0),
                remoteMd5 = "md5_1",
                folderCoverFileId = null,
                backfillTrackTotal = true,
            ),
        )
        assertFalse(
            shouldRefetchCloudTrackTags(
                existing = legacyNullTotal.copy(trackTotal = 14),
                remoteMd5 = "md5_1",
                folderCoverFileId = null,
                backfillTrackTotal = true,
            ),
        )
    }

    @Test
    fun albumGrouper_splitsHomonymAlbumsKeepsCollabsMergedAndEvaluatesCompleteness() {
        val xxxTracks = (1..11).map { i ->
            sampleTrack(
                id = "xxx_$i",
                album = "17",
                artist = "XXXTentacion",
                albumArtist = "XXXTentacion",
                year = 2017,
                trackNumber = i,
                trackTotal = 11,
            )
        }
        val tarabTracks = (1..5).map { i ->
            sampleTrack(
                id = "tarab_$i",
                album = "17",
                artist = "tarab",
                albumArtist = "tarab",
                year = 2026,
                trackNumber = i,
                trackTotal = 5,
            )
        }
        // Collab album where albumArtist is missing, tracks share primary artist & year
        val collabTracks = listOf(
            sampleTrack(id = "c1", album = "For All The Dogs", artist = "Drake, 21 Savage", albumArtist = "", year = 2023, trackNumber = 1, trackTotal = 4),
            sampleTrack(id = "c2", album = "For All The Dogs", artist = "Drake, SZA", albumArtist = "", year = 2023, trackNumber = 2, trackTotal = 4),
            sampleTrack(id = "c3", album = "For All The Dogs", artist = "Drake, J. Cole", albumArtist = "", year = 2023, trackNumber = 3, trackTotal = 4),
            sampleTrack(id = "c4", album = "For All The Dogs", artist = "Drake", albumArtist = "", year = 2023, trackNumber = 4, trackTotal = 4),
        )

        val groups = AlbumGrouper.buildAlbumGroups(
            tracks = xxxTracks + tarabTracks + collabTracks,
            pinnedAlbums = emptySet(),
        )

        // Two homonym "17" albums must remain strictly separated with distinct albumKeys
        val seventeenAlbums = groups.filter { it.name == "17" }
        assertEquals(2, seventeenAlbums.size)
        assertNotEquals(seventeenAlbums[0].albumKey, seventeenAlbums[1].albumKey)

        val xxxAlbum = AlbumGrouper.findAlbum(groups, "17", "XXXTentacion")
        val tarabAlbum = AlbumGrouper.findAlbum(groups, "17", "tarab")
        assertNotNull(xxxAlbum)
        assertNotNull(tarabAlbum)
        assertEquals(11, xxxAlbum!!.tracks.size)
        assertEquals(5, tarabAlbum!!.tracks.size)
        assertTrue(xxxAlbum.isComplete)
        assertTrue(tarabAlbum.isComplete)

        // Collab album must stay merged into 1 complete group
        val collabAlbums = groups.filter { it.name == "For All The Dogs" }
        assertEquals(1, collabAlbums.size)
        assertEquals(4, collabAlbums.first().tracks.size)
        assertTrue(collabAlbums.first().isComplete)

        // Strict completeness rules (0.9.3: no tracks.size >= 4 fallback without valid trackTotal)
        val full22 = (1..22).map { sampleTrack(id = "f22_$it", album = "Full22", artist = "A", trackNumber = it, trackTotal = 22) }
        val partial20of22 = (1..20).map { sampleTrack(id = "p20_$it", album = "Part22", artist = "A", trackNumber = it, trackTotal = 22) }
        val threeTrackEp = (1..3).map { sampleTrack(id = "ep3_$it", album = "RealEP3", artist = "A", trackNumber = it, trackTotal = 3) }
        val singleGarbageTotal = listOf(sampleTrack(id = "sg1", album = "SingleBad", artist = "A", trackNumber = 1, trackTotal = 0))
        val threeNoTotal = (1..3).map { sampleTrack(id = "t3_$it", album = "EP3", artist = "A", trackNumber = it, trackTotal = 0) }
        val fourContiguousNoTotal = (1..4).map { sampleTrack(id = "t4_$it", album = "EP4", artist = "A", trackNumber = it, trackTotal = 0) }
        val elevenNoTotal = (1..11).map { sampleTrack(id = "t11_$it", album = "Playlist11", artist = "A", trackNumber = it, trackTotal = null) }
        val gappedNoTotal = listOf(1, 2, 3, 4, 8).map { sampleTrack(id = "g_$it", album = "Gapped", artist = "A", trackNumber = it, trackTotal = 0) }

        assertTrue(AlbumGrouper.isAlbumComplete("Full22", full22))
        assertTrue(AlbumGrouper.isAlbumComplete("RealEP3", threeTrackEp))
        assertFalse(AlbumGrouper.isAlbumComplete("Part22", partial20of22))
        assertFalse(AlbumGrouper.isAlbumComplete("SingleBad", singleGarbageTotal))
        assertFalse(AlbumGrouper.isAlbumComplete("EP3", threeNoTotal))
        assertFalse(AlbumGrouper.isAlbumComplete("EP4", fourContiguousNoTotal))
        assertFalse(AlbumGrouper.isAlbumComplete("Playlist11", elevenNoTotal))
        assertFalse(AlbumGrouper.isAlbumComplete("Gapped", gappedNoTotal))

        // Pinned incomplete album retains isPinned = true so UI filter (isComplete || isPinned) keeps it visible
        val pinnedKey = AlbumGrouper.buildAlbumKey("Part22", "A")
        val pinnedGroups = AlbumGrouper.buildAlbumGroups(partial20of22, pinnedAlbums = setOf(pinnedKey))
        assertEquals(1, pinnedGroups.size)
        assertFalse(pinnedGroups.first().isComplete)
        assertTrue(pinnedGroups.first().isPinned)
    }

    @Test
    fun trackSkipPolicy_defaultsToImmediatePreviousAndRespectsRestartToggle() {
        // Default (restartTrackOnPrevious = false): skips straight to previous track even at 45s
        assertEquals(
            TrackSkipPolicy.PreviousAction.GO_TO_PREVIOUS,
            TrackSkipPolicy.decidePreviousAction(
                positionMs = 45_000L,
                currentIndex = 2,
                queueSize = 5,
                hasPreviousMediaItem = true,
                repeatAll = false,
                forcePrevious = false,
                restartTrackOnPrevious = false,
            ),
        )

        // With restartTrackOnPrevious = true: restarts current track when > 3.5s
        assertEquals(
            TrackSkipPolicy.PreviousAction.RESTART_CURRENT,
            TrackSkipPolicy.decidePreviousAction(
                positionMs = 45_000L,
                currentIndex = 2,
                queueSize = 5,
                hasPreviousMediaItem = true,
                repeatAll = false,
                forcePrevious = false,
                restartTrackOnPrevious = true,
            ),
        )

        // With restartTrackOnPrevious = true and forcePrevious = true (cover swipe): skips immediately
        assertEquals(
            TrackSkipPolicy.PreviousAction.GO_TO_PREVIOUS,
            TrackSkipPolicy.decidePreviousAction(
                positionMs = 45_000L,
                currentIndex = 2,
                queueSize = 5,
                hasPreviousMediaItem = true,
                repeatAll = false,
                forcePrevious = true,
                restartTrackOnPrevious = true,
            ),
        )

        // With restartTrackOnPrevious = true and <= 3.5s: goes to previous track
        assertEquals(
            TrackSkipPolicy.PreviousAction.GO_TO_PREVIOUS,
            TrackSkipPolicy.decidePreviousAction(
                positionMs = 2_000L,
                currentIndex = 2,
                queueSize = 5,
                hasPreviousMediaItem = true,
                repeatAll = false,
                forcePrevious = false,
                restartTrackOnPrevious = true,
            ),
        )

        // At first track without repeatAll: always restarts current track
        assertEquals(
            TrackSkipPolicy.PreviousAction.RESTART_CURRENT,
            TrackSkipPolicy.decidePreviousAction(
                positionMs = 2_000L,
                currentIndex = 0,
                queueSize = 5,
                hasPreviousMediaItem = false,
                repeatAll = false,
                forcePrevious = false,
                restartTrackOnPrevious = false,
            ),
        )
    }

    @Test
    fun localization_all10LocalesResolveNonEnglishStringsAndHaveKeyParity() {
        val context: Context = ApplicationProvider.getApplicationContext()
        AppLocaleManager.applyLocale(context, "en")
        val enCtx = AppLocaleManager.localizedContext(context)
        val enTitle = enCtx.getString(R.string.settings_show_incomplete_albums)
        val enRestart = enCtx.getString(R.string.settings_restart_track_on_previous)
        assertTrue(enTitle.isNotBlank())
        assertTrue(enRestart.isNotBlank())

        val nonEnglishTags = listOf("ru", "es", "de", "fr", "pt", "zh-CN", "ja", "ko", "hi")
        for (tag in nonEnglishTags) {
            AppLocaleManager.applyLocale(context, tag)
            val locCtx = AppLocaleManager.localizedContext(context)
            val localizedIncomplete = locCtx.getString(R.string.settings_show_incomplete_albums)
            val localizedRestart = locCtx.getString(R.string.settings_restart_track_on_previous)
            val localizedPortraits = locCtx.getString(R.string.drive_sync_artist_portraits)
            assertNotEquals("Locale $tag fell back to English for settings_show_incomplete_albums", enTitle, localizedIncomplete)
            assertNotEquals("Locale $tag fell back to English for settings_restart_track_on_previous", enRestart, localizedRestart)
            assertTrue("Locale $tag has blank drive_sync_artist_portraits", localizedPortraits.isNotBlank())
        }
        AppLocaleManager.applyLocale(context, AppLocaleManager.SYSTEM_DEFAULT_TAG)

        // Verify 100% <string name="..."> key parity across all 10 res/values*/strings.xml files
        val resRoot = listOf(File("src/main/res"), File("app/src/main/res")).firstOrNull { it.isDirectory }
        assertNotNull("Could not locate src/main/res for XML parity test", resRoot)
        val localeDirs = listOf(
            "values", "values-ru", "values-es", "values-de", "values-fr",
            "values-pt", "values-zh-rCN", "values-ja", "values-ko", "values-hi",
        )
        val keyRegex = Regex("""<string\s+name="([^"]+)"""")
        val baseKeys = keyRegex.findAll(File(resRoot, "values/strings.xml").readText())
            .map { it.groupValues[1] }
            .toSet()
        assertTrue("Expected at least 400 string keys in base strings.xml", baseKeys.size >= 400)

        val slide1Regex = Regex("""<string\s+name="guide_slide1_body">([^<]+)</string>""")
        for (dir in localeDirs) {
            val file = File(resRoot, "$dir/strings.xml")
            assertTrue("Missing $dir/strings.xml", file.exists())
            val content = file.readText()
            val keys = keyRegex.findAll(content).map { it.groupValues[1] }.toSet()
            assertEquals("Key mismatch in $dir/strings.xml", baseKeys, keys)
            val slide1Body = slide1Regex.find(content)?.groupValues?.get(1).orEmpty()
            assertTrue("Missing guide_slide1_body in $dir/strings.xml", slide1Body.isNotBlank())
            assertFalse("Unexpected _app/artists/ in $dir/strings.xml", slide1Body.contains("_app/artists/"))
            assertFalse("Unexpected _app/playlists/ in $dir/strings.xml", slide1Body.contains("_app/playlists/"))
        }
    }

    // -------------------------------------------------------------------------
    // Synthetic binary container helpers
    // -------------------------------------------------------------------------

    private fun mp4Box(type: String, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        val bb = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(total)
        bb.put(type.toByteArray(Charsets.ISO_8859_1))
        bb.put(payload)
        return bb.array()
    }

    private fun buildSyntheticMp4WithTrkn(trackNumber: Int, trackTotal: Int): ByteArray {
        val ftyp = mp4Box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A mp42".toByteArray(Charsets.ISO_8859_1))
        val trknPayload = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0) // type = binary
            putInt(0) // locale
            putShort(0) // padding
            putShort(trackNumber.toShort())
            putShort(trackTotal.toShort())
            putShort(0)
        }.array()
        val dataAtom = mp4Box("data", trknPayload)
        val trknAtom = mp4Box("trkn", dataAtom)
        val ilstAtom = mp4Box("ilst", trknAtom)
        val metaPayload = ByteArray(4) + ilstAtom // 4-byte version + flags
        val metaAtom = mp4Box("meta", metaPayload)
        val udtaAtom = mp4Box("udta", metaAtom)
        val moovAtom = mp4Box("moov", udtaAtom)
        return ftyp + moovAtom
    }

    private fun buildSyntheticId3v2WithTrck(trckValue: String): ByteArray {
        val textBytes = byteArrayOf(0x03) + trckValue.toByteArray(Charsets.UTF_8) // UTF-8 encoding
        val frame = ByteBuffer.allocate(10 + textBytes.size).order(ByteOrder.BIG_ENDIAN).apply {
            put("TRCK".toByteArray(Charsets.ISO_8859_1))
            putInt(textBytes.size)
            putShort(0)
            put(textBytes)
        }.array()
        val size = frame.size
        val header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
            3, 0, 0,
            ((size shr 21) and 0x7F).toByte(),
            ((size shr 14) and 0x7F).toByte(),
            ((size shr 7) and 0x7F).toByte(),
            (size and 0x7F).toByte(),
        )
        return header + frame
    }

    private fun buildSyntheticOggOpusWithComments(comments: List<String>): ByteArray {
        val opusHead = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("OpusHead".toByteArray(Charsets.US_ASCII))
            put(1) // version
            put(2) // channels
            putShort(312) // pre-skip
            putInt(48000) // sample rate
            putShort(0)
            put(0)
        }.array()

        val vendor = "mona"
        val tagsBuf = ByteArrayOutputStream().apply {
            write("OpusTags".toByteArray(Charsets.US_ASCII))
            write(int32LE(vendor.length))
            write(vendor.toByteArray(Charsets.UTF_8))
            write(int32LE(comments.size))
            for (c in comments) {
                val b = c.toByteArray(Charsets.UTF_8)
                write(int32LE(b.size))
                write(b)
            }
        }.toByteArray()

        return oggPage(opusHead, headerType = 0x02, granule = 0L, seq = 0) +
            oggPage(tagsBuf, headerType = 0x00, granule = 0L, seq = 1)
    }

    private fun int32LE(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

    private fun oggPage(packet: ByteArray, headerType: Int, granule: Long, seq: Int): ByteArray {
        require(packet.size < 255)
        return ByteBuffer.allocate(28 + packet.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("OggS".toByteArray(Charsets.US_ASCII))
            put(0) // version
            put(headerType.toByte())
            putLong(granule)
            putInt(1) // serial
            putInt(seq)
            putInt(0) // crc
            put(1) // 1 segment
            put(packet.size.toByte())
            put(packet)
        }.array()
    }

    private fun sampleTrack(
        id: String,
        album: String,
        artist: String,
        albumArtist: String = artist,
        year: Int? = 2020,
        trackNumber: Int? = 1,
        trackTotal: Int? = null,
        driveMd5: String? = "md5_$id",
    ): TrackEntity = TrackEntity(
        id = id,
        title = "Track $id",
        artist = artist,
        album = album,
        albumArtist = albumArtist,
        trackNumber = trackNumber,
        trackTotal = trackTotal,
        year = year,
        durationMs = 200_000L,
        format = "MP3",
        bitrateKbps = 320,
        sourceUri = "https://www.googleapis.com/drive/v3/files/$id?alt=media",
        localCachePath = null,
        coverPath = null,
        folderName = album,
        fileName = "$id.mp3",
        fileSizeBytes = 5_000_000L,
        embeddedLyrics = null,
        isFavorite = false,
        isOffline = false,
        sourceType = TrackEntity.SOURCE_GDRIVE,
        driveFileId = id,
        driveMd5 = driveMd5,
        driveModifiedTime = "2026-01-01T00:00:00Z",
        driveParentFolderId = "folder_$album",
        driveLrcFileId = null,
        downloadState = TrackEntity.DOWNLOAD_NONE,
        addedAt = 1_000L,
        lastPlayedAt = 0L,
    )
}
