package com.example.data.lyrics

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import com.example.data.db.LyricsDao
import com.example.data.db.LyricsEntity
import com.example.data.db.TrackEntity
import com.example.data.importer.AudioMetadataParser
import com.example.ui.components.isSyncedLrc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.abs

enum class LyricsLookupStatus {
    IDLE,
    LOADING,
    FOUND,
    NOT_FOUND,
    OFFLINE,
}

/**
 * Offline-first synchronized lyrics engine implementing the strict Iteration 3 lookup chain:
 * 1. Local Room cache (instant, 100% offline)
 * 2. Embedded audio tags (ID3v2 USLT/SYLT, FLAC/Vorbis LYRICS, M4A ©lyr)
 * 3. Sibling .lrc file (SAF import or Google Drive sibling / _app/lyrics/)
 * 4. LRCLIB API (/api/get -> fuzzy /api/search fallback with +/-5s duration & synced priority)
 */
class LyricsRepository(
    private val context: Context,
    private val lyricsDao: LyricsDao,
    private val okHttpClient: OkHttpClient = defaultHttpClient(),
) {
    private val _statusByTrack = MutableStateFlow<Map<String, LyricsLookupStatus>>(emptyMap())
    val statusByTrack: StateFlow<Map<String, LyricsLookupStatus>> = _statusByTrack.asStateFlow()

    private val attemptedInSession = mutableSetOf<String>()

    /**
     * Resolves lyrics for [track] following the offline-first chain.
     * Pass [forceRetry] = true when the user taps Retry so negative memoization is bypassed.
     */
    suspend fun resolveLyricsForTrack(
        track: TrackEntity,
        autoFetchLrclib: Boolean,
        offlineOnly: Boolean,
        forceRetry: Boolean = false,
        fetchDriveLyrics: (suspend (TrackEntity) -> String?)? = null,
        uploadLyricsToDrive: (suspend (TrackEntity, String) -> Unit)? = null,
    ): LyricsEntity? = withContext(Dispatchers.IO) {
        // 1. Local Room cache — instant & 100% offline
        val cached = lyricsDao.getByTrackId(track.id)
        if (cached != null && (!cached.syncedLrc.isNullOrBlank() || !cached.plainLyrics.isNullOrBlank())) {
            setStatus(track.id, LyricsLookupStatus.FOUND)
            return@withContext cached
        }

        if (!forceRetry && track.id in attemptedInSession) {
            return@withContext null
        }
        attemptedInSession.add(track.id)
        setStatus(track.id, LyricsLookupStatus.LOADING)

        // 2. Embedded audio tags (in TrackEntity or direct re-read from local file)
        val embeddedText = track.embeddedLyrics?.takeIf { it.isNotBlank() }
            ?: readEmbeddedLyricsFromLocalTrack(track)
        if (!embeddedText.isNullOrBlank()) {
            val entity = buildEntity(track.id, embeddedText, "EMBEDDED")
            lyricsDao.upsert(entity)
            setStatus(track.id, LyricsLookupStatus.FOUND)
            return@withContext entity
        }

        val hasNetwork = isNetworkAvailable()

        // 3. Google Drive sibling .lrc or _app/lyrics/<trackId>.lrc (if connected & online)
        if (!offlineOnly && hasNetwork && fetchDriveLyrics != null) {
            val driveLrc = runCatching { fetchDriveLyrics(track) }.getOrNull()
            if (!driveLrc.isNullOrBlank()) {
                val entity = buildEntity(track.id, driveLrc, "DRIVE_LRC")
                lyricsDao.upsert(entity)
                setStatus(track.id, LyricsLookupStatus.FOUND)
                return@withContext entity
            }
        }

        // 4. Online auto-fetch via LRCLIB API (free, no API key required)
        if (autoFetchLrclib || forceRetry) {
            if (offlineOnly || !hasNetwork) {
                setStatus(track.id, LyricsLookupStatus.OFFLINE)
                return@withContext null
            }

            val fetched = fetchFromLrclib(track)
            if (fetched != null) {
                lyricsDao.upsert(fetched)
                setStatus(track.id, LyricsLookupStatus.FOUND)
                val rawToSync = fetched.syncedLrc ?: fetched.plainLyrics
                if (!rawToSync.isNullOrBlank() && uploadLyricsToDrive != null) {
                    runCatching { uploadLyricsToDrive(track, rawToSync) }
                }
                return@withContext fetched
            }
        }

        setStatus(track.id, LyricsLookupStatus.NOT_FOUND)
        null
    }

    suspend fun importLrcFromUri(
        track: TrackEntity,
        uri: Uri,
        uploadLyricsToDrive: (suspend (TrackEntity, String) -> Unit)? = null,
    ): LyricsEntity? = withContext(Dispatchers.IO) {
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()?.trim()

        if (raw.isNullOrBlank()) return@withContext null
        val entity = buildEntity(track.id, raw, "IMPORTED")
        lyricsDao.upsert(entity)
        attemptedInSession.add(track.id)
        setStatus(track.id, LyricsLookupStatus.FOUND)
        if (uploadLyricsToDrive != null && isNetworkAvailable()) {
            runCatching { uploadLyricsToDrive(track, raw) }
        }
        entity
    }

    suspend fun clearAllLyricsCache() = withContext(Dispatchers.IO) {
        lyricsDao.deleteAll()
        attemptedInSession.clear()
        _statusByTrack.value = emptyMap()
    }

    fun resetAttemptForTrack(trackId: String) {
        attemptedInSession.remove(trackId)
    }

    private fun readEmbeddedLyricsFromLocalTrack(track: TrackEntity): String? {
        if (track.sourceType != TrackEntity.SOURCE_LOCAL) return null
        return runCatching {
            val uri = Uri.parse(track.sourceUri)
            AudioMetadataParser.parseLocalContainerTags(context, uri, track.format).lyrics
        }.getOrNull()
    }

    private fun fetchFromLrclib(track: TrackEntity): LyricsEntity? {
        val cleanTitle = cleanTrackQuery(track.title)
        val cleanArtist = cleanArtistQuery(track.artist)
        val cleanAlbum = track.album
            .takeIf { it.isNotBlank() && !it.equals("Unknown Album", ignoreCase = true) }
            .orEmpty()
        val durationSec = if (track.durationMs > 0L) (track.durationMs / 1000.0) else 0.0

        if (cleanTitle.isBlank()) return null

        // Primary: GET https://lrclib.net/api/get
        val exactMatch = queryLrclibExact(
            artist = cleanArtist,
            title = cleanTitle,
            album = cleanAlbum,
            durationSec = durationSec,
        )
        if (exactMatch != null) {
            return exactMatch.copy(trackId = track.id)
        }

        // Fallback fuzzy search: GET https://lrclib.net/api/search?q=<artist> <title>
        val query = listOf(cleanArtist, cleanTitle).filter { it.isNotBlank() }.joinToString(" ")
        val fuzzyMatch = queryLrclibSearch(query = query, targetDurationSec = durationSec)
        return fuzzyMatch?.copy(trackId = track.id)
    }

    private fun queryLrclibExact(
        artist: String,
        title: String,
        album: String,
        durationSec: Double,
    ): LyricsEntity? {
        if (artist.isBlank()) return null
        val urlBuilder = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("artist_name", artist)
            .addQueryParameter("track_name", title)
        if (album.isNotBlank()) {
            urlBuilder.addQueryParameter("album_name", album)
        }
        if (durationSec >= 5.0) {
            urlBuilder.addQueryParameter("duration", durationSec.toInt().toString())
        }

        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", LRCLIB_USER_AGENT)
            .get()
            .build()

        return runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                parseLrclibRecord(JSONObject(body))
            }
        }.getOrNull()
    }

    private fun queryLrclibSearch(
        query: String,
        targetDurationSec: Double,
    ): LyricsEntity? {
        if (query.isBlank()) return null
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", LRCLIB_USER_AGENT)
            .get()
            .build()

        return runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                val array = JSONArray(body)
                if (array.length() == 0) return@use null

                data class Candidate(
                    val entity: LyricsEntity,
                    val hasSynced: Boolean,
                    val durationDiff: Double,
                )

                val candidates = mutableListOf<Candidate>()
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val entity = parseLrclibRecord(obj) ?: continue
                    val dur = obj.optDouble("duration", -1.0)
                    val diff = if (targetDurationSec >= 5.0 && dur > 0.0) {
                        abs(dur - targetDurationSec)
                    } else {
                        0.0
                    }
                    candidates.add(
                        Candidate(
                            entity = entity,
                            hasSynced = !entity.syncedLrc.isNullOrBlank(),
                            durationDiff = diff,
                        ),
                    )
                }

                if (candidates.isEmpty()) return@use null

                // Prioritize syncedLyrics != null AND duration within +/-5 seconds
                val withinTolerance = if (targetDurationSec >= 5.0) {
                    candidates.filter { it.durationDiff <= 5.0 }
                } else {
                    candidates
                }
                val pool = withinTolerance.ifEmpty { candidates }
                pool.sortedWith(
                    compareByDescending<Candidate> { it.hasSynced }
                        .thenBy { it.durationDiff },
                ).firstOrNull()?.entity
            }
        }.getOrNull()
    }

    private fun parseLrclibRecord(obj: JSONObject): LyricsEntity? {
        if (obj.optBoolean("instrumental", false)) return null
        val synced = obj.optString("syncedLyrics", "").takeIf { it.isNotBlank() && it != "null" }
        val plain = obj.optString("plainLyrics", "").takeIf { it.isNotBlank() && it != "null" }
        if (synced == null && plain == null) return null
        return LyricsEntity(
            trackId = "",
            syncedLrc = synced,
            plainLyrics = plain,
            source = "LRCLIB",
            updatedAt = System.currentTimeMillis(),
        )
    }

    private fun cleanTrackQuery(raw: String): String = raw
        .replace(Regex("""\s*\((?:feat\.|ft\.|official|lyric|audio|video|remaster)[^)]*\)""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s*\[(?:feat\.|ft\.|official|lyric|audio|video|remaster)[^]]*]""", RegexOption.IGNORE_CASE), "")
        .trim()

    private fun cleanArtistQuery(raw: String): String {
        if (raw.equals("Unknown Artist", ignoreCase = true)) return ""
        return raw.substringBefore(",").substringBefore(" feat.").substringBefore(" ft.").trim()
    }

    private fun buildEntity(trackId: String, rawText: String, source: String): LyricsEntity {
        val synced = isSyncedLrc(rawText)
        return LyricsEntity(
            trackId = trackId,
            syncedLrc = if (synced) rawText else null,
            plainLyrics = if (!synced) rawText else null,
            source = source,
            updatedAt = System.currentTimeMillis(),
        )
    }

    private fun setStatus(trackId: String, status: LyricsLookupStatus) {
        _statusByTrack.update { current -> current + (trackId to status) }
    }

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        const val LRCLIB_USER_AGENT = "Mona/1.0 (Android)"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
