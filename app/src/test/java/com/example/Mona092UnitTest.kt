package com.example

import com.example.data.artists.ArtistPhotoRepository
import com.example.jam.MonaJamProtocol
import com.example.playback.VinylAudioCurve
import com.example.ui.theme.THEME_REVEAL_DURATION_MS
import com.example.update.APP_VERSION_NAME
import com.example.update.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Mona092UnitTest {

    @Test
    fun appVersion_isAtLeast092AndNewerThan091() {
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.2") >= 0)
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.1") > 0)
    }

    @Test
    fun monaJamProtocol_validatesCodesBuildsRoomKeysAndParsesDeepLinks() {
        assertTrue(MonaJamProtocol.isValidJamCode("482917"))
        assertFalse(MonaJamProtocol.isValidJamCode("12345"))
        assertFalse(MonaJamProtocol.isValidJamCode("abcdef"))
        assertFalse(MonaJamProtocol.isValidJamCode("1234567"))

        val roomKey = MonaJamProtocol.buildJamRoomKey("482917")
        assertEquals("monajam_482917", roomKey)
        assertTrue("Room key must satisfy RTDB >= 11 rule", roomKey.length >= 11)

        assertEquals("482917", MonaJamProtocol.parseJamCodeFromInput("mona://jam?code=482917"))
        assertEquals("482917", MonaJamProtocol.parseJamCodeFromInput("482 917"))
        assertEquals("482917", MonaJamProtocol.parseJamCodeFromInput("482-917"))
        assertNull(MonaJamProtocol.parseJamCodeFromInput("mona://jam?code=12ab"))
        assertNull(MonaJamProtocol.parseJamCodeFromInput("not a code"))

        assertEquals("482 917", MonaJamProtocol.formatCodeForDisplay("482917"))
        assertEquals("mona://jam?code=482917", MonaJamProtocol.buildShareLink("482917"))
    }

    @Test
    fun monaJamProtocol_enforcesTtlAndDriftCorrection() {
        val now = 100_000_000L
        assertFalse(MonaJamProtocol.isSessionExpired(now - MonaJamProtocol.SESSION_TTL_MS, now))
        assertTrue(MonaJamProtocol.isSessionExpired(now - MonaJamProtocol.SESSION_TTL_MS - 1L, now))
        assertTrue(MonaJamProtocol.isSessionExpired(0L, now))

        assertFalse(MonaJamProtocol.shouldCorrectDrift(10_000L, 10_500L))
        assertTrue(MonaJamProtocol.shouldCorrectDrift(10_000L, 10_501L))
        assertTrue(MonaJamProtocol.shouldCorrectDrift(10_501L, 10_000L))

        val expectedPlaying = MonaJamProtocol.computeExpectedHostPositionMs(
            basePositionMs = 20_000L,
            isPlaying = true,
            updatedAtMs = now - 1_200L,
            nowMs = now,
            durationMs = 180_000L,
        )
        assertEquals(21_200L, expectedPlaying)

        val expectedPaused = MonaJamProtocol.computeExpectedHostPositionMs(
            basePositionMs = 20_000L,
            isPlaying = false,
            updatedAtMs = now - 1_200L,
            nowMs = now,
            durationMs = 180_000L,
        )
        assertEquals(20_000L, expectedPaused)
    }

    @Test
    fun vinylAudioCurve_brakeAndSpinUpBoundariesAreAccurate() {
        val (brakeStartSpeed, brakeStartVol) = VinylAudioCurve.brakeSample(0L)
        assertEquals(1.0f, brakeStartSpeed, 0.001f)
        assertEquals(1.0f, brakeStartVol, 0.001f)

        val (brakeMidSpeed, brakeMidVol) = VinylAudioCurve.brakeSample(160L)
        assertTrue(brakeMidSpeed < 1.0f && brakeMidSpeed > 0.25f)
        assertEquals(1.0f, brakeMidVol, 0.001f)

        val (_, brakeFadeHalfVol) = VinylAudioCurve.brakeSample(200L)
        assertEquals(0.5f, brakeFadeHalfVol, 0.001f)

        val (brakeEndSpeed, brakeEndVol) = VinylAudioCurve.brakeSample(240L)
        assertEquals(0.25f, brakeEndSpeed, 0.001f)
        assertEquals(0.0f, brakeEndVol, 0.001f)

        assertEquals(0.45f, VinylAudioCurve.spinUpSample(0L), 0.001f)
        assertTrue(VinylAudioCurve.spinUpSample(100L) in 0.46f..0.99f)
        assertEquals(1.0f, VinylAudioCurve.spinUpSample(200L), 0.001f)

        assertEquals(0.0f, VinylAudioCurve.normalizedPlatterSpeed(0.25f), 0.001f)
        assertEquals(1.0f, VinylAudioCurve.normalizedPlatterSpeed(1.0f), 0.001f)
    }

    @Test
    fun artistPhotoRepository_parsesIndexSanitizesPathsAndFiltersDeezerPlaceholders() {
        val rawIndex = """
            {
              "schemaVersion": 1,
              "artists": {
                "daft punk": {
                  "name": "Daft Punk",
                  "file": "daft_punk.jpg",
                  "source": "deezer"
                },
                "malicious": {
                  "name": "Bad",
                  "file": "../../etc/passwd"
                }
              }
            }
        """.trimIndent()
        val parsed = ArtistPhotoRepository.parseArtistIndexJson(rawIndex)
        assertEquals(2, parsed.size)
        assertEquals("daft_punk.jpg", parsed.first { it.key == "daft punk" }.file)
        assertEquals("passwd", parsed.first { it.key == "malicious" }.file)
        assertNull(ArtistPhotoRepository.sanitizeFileName(".."))
        assertNull(ArtistPhotoRepository.sanitizeFileName("foo..bar"))

        assertTrue(ArtistPhotoRepository.isDeezerPlaceholderUrl("https://e-cdns-images.dzcdn.net/images/artist//500x500-000000-80-0-0.jpg"))
        assertTrue(ArtistPhotoRepository.isDeezerPlaceholderUrl("https://e-cdns-images.dzcdn.net/images/artist/d41d8cd98f00b204e9800998ecf8427e/500x500.jpg"))
        assertFalse(ArtistPhotoRepository.isDeezerPlaceholderUrl("https://e-cdns-images.dzcdn.net/images/artist/f2bc007e9133c946ac3c3907ddc5d2ea/500x500.jpg"))

        val deezerResponse = """
            {
              "data": [
                {
                  "name": "Daft Punk Tribute",
                  "picture_big": "https://e-cdns-images.dzcdn.net/images/artist/11111111111111111111111111111111/500x500.jpg"
                },
                {
                  "name": "Daft Punk",
                  "picture_big": "https://e-cdns-images.dzcdn.net/images/artist/f2bc007e9133c946ac3c3907ddc5d2ea/500x500.jpg"
                }
              ]
            }
        """.trimIndent()
        val selected = ArtistPhotoRepository.selectBestDeezerArtistPhoto("Daft Punk", deezerResponse)
        assertEquals(
            "https://e-cdns-images.dzcdn.net/images/artist/f2bc007e9133c946ac3c3907ddc5d2ea/500x500.jpg",
            selected,
        )
    }

    @Test
    fun themeRevealDuration_isWithinSpec() {
        assertEquals(420, THEME_REVEAL_DURATION_MS)
        assertTrue(THEME_REVEAL_DURATION_MS in 300..500)
    }
}
