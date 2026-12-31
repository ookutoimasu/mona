package com.example.data.drive

import android.content.Context
import com.example.data.artists.ArtistPhotoRepository
import com.example.data.db.LyricsDao
import com.example.data.db.LyricsEntity
import com.example.data.db.PlaylistDao
import com.example.data.db.PlaylistEntity
import com.example.data.db.PlaylistTrackCrossRef
import com.example.data.db.TrackDao
import com.example.data.db.TrackEntity
import com.example.data.importer.AudioMetadataParser
import com.example.data.importer.Mp4AtomMetadataParser
import com.example.data.importer.Mp4RangePlan
import com.example.data.importer.OggWavMetadataParser
import com.example.data.importer.ParsedAudioTags
import com.example.data.prefs.PreferencesRepository
import com.example.ui.components.isSyncedLrc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

data class DriveSyncProgress(
    val isSyncing: Boolean = false,
    val statusText: String = "",
    val processed: Int = 0,
    val total: Int = 0,
)

data class DriveSyncSummary(
    val indexedCount: Int,
    val reusedFromCache: Int,
    val playlistsSynced: Int,
    val importedPlaylistsCount: Int = 0,
    val importedMatchedTracks: Int = 0,
    val importedTotalTracks: Int = 0,
    val errorMessage: String? = null,
)

private data class ImportedPlaylistsStats(
    val playlistsCount: Int = 0,
    val matchedTracks: Int = 0,
    val totalTracks: Int = 0,
)

/**
 * Coordinates fast Google Drive library indexing (MD5 skip + 256 KB HTTP Range tag reading),
 * smart two-way sync / explicit pull of `_app/library.json`, and `_app/lyrics/` cloud cache.
 */
class GoogleDriveSyncRepository(
    private val context: Context,
    private val apiClient: GoogleDriveApiClient,
    private val trackDao: TrackDao,
    private val playlistDao: PlaylistDao,
    private val lyricsDao: LyricsDao,
    private val prefsRepository: PreferencesRepository,
    private val artistPhotoRepository: ArtistPhotoRepository? = null,
) {
    /**
     * Two-way smart sync (`Sync with Google Drive`) or Drive-authoritative pull (`Load library from Drive`).
     */
    suspend fun syncLibrary(
        pullOnlyFromDrive: Boolean,
        onProgress: (DriveSyncProgress) -> Unit,
    ): DriveSyncSummary = withContext(Dispatchers.IO) {
        try {
            val prefs = prefsRepository.preferencesFlow.first()
            var rootId = prefs.driveRootFolderId
            var rootName = prefs.driveRootFolderName

            if (rootId.isBlank()) {
                onProgress(DriveSyncProgress(true, "Locating Music folder…"))
                val resolved = apiClient.resolveDefaultMusicFolder()
                rootId = resolved.id
                rootName = resolved.name
                prefsRepository.setDriveRootFolder(rootId, rootName)
            }

            onProgress(DriveSyncProgress(true, "Reading cloud index…"))
            val remoteJsonRaw = apiClient.readAppLibraryJson(rootId)
            val remoteDoc = remoteJsonRaw?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?.takeIf { doc ->
                    val appField = doc.optString("app", "").trim()
                    appField.isEmpty() ||
                        appField.equals("Mona", ignoreCase = true) ||
                        appField.equals("Mono", ignoreCase = true)
                }
            val remoteTagCache = parseRemoteTagCache(remoteDoc)

            onProgress(DriveSyncProgress(true, "Scanning $rootName…"))
            val scannedFiles = apiClient.scanAudioRecursive(
                rootFolderId = rootId,
                rootFolderName = rootName,
                onFolderScanning = { folder ->
                    onProgress(DriveSyncProgress(true, "Scanning $folder…"))
                },
            )

            val existingLocalSnapshot = trackDao.getAllSnapshot()
            val existingByDriveId = existingLocalSnapshot
                .filter { !it.driveFileId.isNullOrBlank() }
                .associateBy { it.driveFileId!! }

            val coverBytesCache = mutableMapOf<String, ByteArray?>()
            val coverCacheMutex = Mutex()
            val rangeSemaphore = Semaphore(permits = 5)
            val processedCounter = AtomicInteger(0)
            val reusedCounter = AtomicInteger(0)

            val indexedResults: List<Pair<TrackEntity, LyricsEntity?>> = coroutineScope {
                scannedFiles.map { file ->
                    async(Dispatchers.IO) {
                        rangeSemaphore.withPermit {
                            val existing = existingByDriveId[file.id]
                            val trackId = existing?.id ?: AudioMetadataParser.computeStableTrackId("gdrive:${file.id}")
                            val cachedEntry = remoteTagCache[file.id]
                            val format = AudioMetadataParser.formatFromFileName(file.name)

                            val existingCoverValid = existing?.coverPath?.let { it.isNotBlank() && File(it).exists() } == true
                            val existingHealthy = existing != null &&
                                existing.durationMs > 0L &&
                                existingCoverValid &&
                                !AudioMetadataParser.isNumericOnlyArtist(existing.artist)

                            val sameExistingMd5 = existingHealthy &&
                                !file.md5Checksum.isNullOrBlank() &&
                                existing!!.driveMd5 == file.md5Checksum

                            val cachedDurationMs = cachedEntry?.optLong("durationMs", 0L) ?: 0L
                            val cachedArtist = cachedEntry?.optString("artist", "").orEmpty()
                            val remoteCacheHealthy = cachedEntry != null &&
                                cachedDurationMs > 0L &&
                                !AudioMetadataParser.isNumericOnlyArtist(cachedArtist) &&
                                (existingCoverValid || !file.folderCoverFileId.isNullOrBlank())

                            val sameRemoteCacheMd5 = remoteCacheHealthy &&
                                !file.md5Checksum.isNullOrBlank() &&
                                cachedEntry!!.optString("md5Checksum") == file.md5Checksum

                            var pendingLyrics: LyricsEntity? = null
                            val resolvedTrack: TrackEntity = when {
                                sameExistingMd5 -> {
                                    reusedCounter.incrementAndGet()
                                    existing!!.copy(
                                        format = format,
                                        folderName = file.folderName,
                                        fileName = file.name,
                                        fileSizeBytes = file.sizeBytes,
                                        driveModifiedTime = file.modifiedTime,
                                        driveParentFolderId = file.parentFolderId,
                                        driveLrcFileId = file.siblingLrcFileId,
                                        monaId = existing.monaId ?: cachedEntry?.optString("monaId", "")?.takeIf { it.isNotBlank() },
                                        driveRelativePath = file.relativePath,
                                    )
                                }
                                sameRemoteCacheMd5 -> {
                                    reusedCounter.incrementAndGet()
                                    val coverPath = existing?.coverPath?.takeIf { File(it).exists() }
                                        ?: fetchFolderCoverPath(file.folderCoverFileId, trackId, coverBytesCache, coverCacheMutex)
                                    val fallbackMeta = AudioMetadataParser.parseFileNameMetadata(file.name)
                                    val title = cachedEntry!!.optString("title", "").ifBlank { fallbackMeta.second }
                                    val artist = cachedArtist.ifBlank { fallbackMeta.first ?: "Unknown Artist" }
                                    val album = cachedEntry.optString("album", "").ifBlank { file.folderName }
                                    val trackNum = cachedEntry.optInt("trackNumber", 0).takeIf { it > 0 }
                                    val year = cachedEntry.optInt("year", 0).takeIf { it > 0 }
                                    val cachedMonaId = cachedEntry.optString("monaId", "").takeIf { it.isNotBlank() }
                                        ?: existing?.monaId

                                    buildCloudTrackEntity(
                                        trackId = trackId,
                                        existing = existing,
                                        file = file,
                                        format = format,
                                        title = title,
                                        artist = artist,
                                        album = album,
                                        albumArtist = artist,
                                        durationMs = cachedDurationMs,
                                        bitrateKbps = 0,
                                        trackNumber = trackNum,
                                        year = year,
                                        coverPath = coverPath,
                                        embeddedLyrics = existing?.embeddedLyrics,
                                        monaId = cachedMonaId,
                                    )
                                }
                                else -> {
                                    val parsedTags = fetchCloudAudioTags(file, format)
                                    val fallbackMeta = AudioMetadataParser.parseFileNameMetadata(file.name)
                                    val title = parsedTags.title?.takeIf { it.isNotBlank() } ?: fallbackMeta.second
                                    val artist = parsedTags.artist?.takeIf { it.isNotBlank() }
                                        ?: parsedTags.albumArtist?.takeIf { it.isNotBlank() }
                                        ?: fallbackMeta.first
                                        ?: "Unknown Artist"
                                    val album = parsedTags.album?.takeIf { it.isNotBlank() } ?: file.folderName
                                    val albumArtist = parsedTags.albumArtist?.takeIf { it.isNotBlank() } ?: artist

                                    val savedCoverPath = parsedTags.coverBytes?.let {
                                        AudioMetadataParser.saveCoverBytes(context, trackId, it)
                                    } ?: existing?.coverPath?.takeIf { File(it).exists() }
                                        ?: fetchFolderCoverPath(file.folderCoverFileId, trackId, coverBytesCache, coverCacheMutex)

                                    val embeddedLyrics = parsedTags.lyrics?.takeIf { it.isNotBlank() }
                                        ?: existing?.embeddedLyrics
                                    if (!parsedTags.lyrics.isNullOrBlank()) {
                                        val synced = isSyncedLrc(parsedTags.lyrics)
                                        pendingLyrics = LyricsEntity(
                                            trackId = trackId,
                                            syncedLrc = if (synced) parsedTags.lyrics else null,
                                            plainLyrics = if (!synced) parsedTags.lyrics else null,
                                            source = "EMBEDDED",
                                        )
                                    }

                                    val resolvedDurationMs = when {
                                        parsedTags.durationMs > 0L -> parsedTags.durationMs
                                        (existing?.durationMs ?: 0L) > 0L -> existing!!.durationMs
                                        else -> 0L
                                    }

                                    buildCloudTrackEntity(
                                        trackId = trackId,
                                        existing = existing,
                                        file = file,
                                        format = format,
                                        title = title,
                                        artist = artist,
                                        album = album,
                                        albumArtist = albumArtist,
                                        durationMs = resolvedDurationMs,
                                        bitrateKbps = parsedTags.bitrateKbps,
                                        trackNumber = parsedTags.trackNumber ?: existing?.trackNumber,
                                        year = parsedTags.year ?: existing?.year,
                                        coverPath = savedCoverPath,
                                        embeddedLyrics = embeddedLyrics,
                                        monaId = parsedTags.monaId?.takeIf { it.isNotBlank() } ?: existing?.monaId,
                                    )
                                }
                            }

                            val doneCount = processedCounter.incrementAndGet()
                            onProgress(
                                DriveSyncProgress(
                                    isSyncing = true,
                                    statusText = file.name,
                                    processed = doneCount,
                                    total = scannedFiles.size,
                                ),
                            )
                            resolvedTrack to pendingLyrics
                        }
                    }
                }.awaitAll()
            }

            val tracksToUpsert = indexedResults.map { it.first }
            val lyricsToUpsert = indexedResults.mapNotNull { it.second }

            if (tracksToUpsert.isNotEmpty()) {
                trackDao.upsertAll(tracksToUpsert)
            }
            lyricsToUpsert.forEach { lyricsDao.upsert(it) }

            // Remove stale Drive tracks that were deleted from the Drive folder
            val scannedDriveIds = scannedFiles.map { it.id }.toSet()
            existingLocalSnapshot
                .filter { it.sourceType == TrackEntity.SOURCE_GDRIVE && it.driveFileId != null && it.driveFileId !in scannedDriveIds }
                .forEach { stale ->
                    stale.localCachePath?.let { runCatching { File(it).delete() } }
                    trackDao.deleteById(stale.id)
                }

            onProgress(DriveSyncProgress(true, "Importing Drive playlists…", scannedFiles.size, scannedFiles.size))
            val importedStats = importAppPlaylistsFromDrive(rootId)

            onProgress(DriveSyncProgress(true, "Syncing playlists & favorites…", scannedFiles.size, scannedFiles.size))
            val playlistsSynced = syncLibraryMetadataJson(
                rootId = rootId,
                remoteDoc = remoteDoc,
                pullOnlyFromDrive = pullOnlyFromDrive,
            )

            artistPhotoRepository?.let { repo ->
                onProgress(DriveSyncProgress(true, "Syncing artist portraits…", scannedFiles.size, scannedFiles.size))
                runCatching { repo.syncFromDrive(apiClient, rootId) }
            }

            prefsRepository.setDriveLastSyncAt(System.currentTimeMillis())

            DriveSyncSummary(
                indexedCount = tracksToUpsert.size,
                reusedFromCache = reusedCounter.get(),
                playlistsSynced = playlistsSynced,
                importedPlaylistsCount = importedStats.playlistsCount,
                importedMatchedTracks = importedStats.matchedTracks,
                importedTotalTracks = importedStats.totalTracks,
            )
        } catch (e: Throwable) {
            DriveSyncSummary(
                indexedCount = 0,
                reusedFromCache = 0,
                playlistsSynced = 0,
                errorMessage = e.message ?: "Google Drive sync failed",
            )
        }
    }

    /**
     * Fetches lyrics for a track from Google Drive: first sibling `.lrc` file (`driveLrcFileId`),
     * then cloud cache `_app/lyrics/<trackId>.lrc`.
     */
    suspend fun fetchLyricsFromDrive(track: TrackEntity): String? = withContext(Dispatchers.IO) {
        if (!track.driveLrcFileId.isNullOrBlank()) {
            val sibling = apiClient.downloadTextFile(track.driveLrcFileId)
            if (!sibling.isNullOrBlank()) return@withContext sibling
        }
        val prefs = prefsRepository.preferencesFlow.first()
        if (!prefs.driveConnected) return@withContext null
        val rootId = prefs.driveRootFolderId.ifBlank { "root" }
        apiClient.readCloudLyrics(rootId, "${safeLyricsFileName(track.id)}.lrc")
    }

    /**
     * Uploads lyrics to `_app/lyrics/<trackId>.lrc` on Google Drive when sync is enabled.
     */
    suspend fun uploadLyricsToDrive(track: TrackEntity, rawLyrics: String) = withContext(Dispatchers.IO) {
        val prefs = prefsRepository.preferencesFlow.first()
        if (!prefs.driveConnected || !prefs.syncLyricsToDrive) return@withContext
        val rootId = prefs.driveRootFolderId.ifBlank { "root" }
        apiClient.writeCloudLyrics(rootId, "${safeLyricsFileName(track.id)}.lrc", rawLyrics)
    }

    private suspend fun syncLibraryMetadataJson(
        rootId: String,
        remoteDoc: JSONObject?,
        pullOnlyFromDrive: Boolean,
    ): Int {
        val allTracks = trackDao.getAllSnapshot()
        val trackByDriveId = allTracks.filter { !it.driveFileId.isNullOrBlank() }.associateBy { it.driveFileId!! }
        val trackById = allTracks.associateBy { it.id }

        // 1. Apply remote Liked Songs, pinned albums/folders, and playlists
        val remoteLikedDriveIds = mutableSetOf<String>()
        val remoteLikedTrackIds = mutableSetOf<String>()
        val remotePinnedAlbums = mutableSetOf<String>()
        val remotePinnedFolders = mutableSetOf<String>()

        if (remoteDoc != null) {
            remoteDoc.optJSONArray("likedDriveIds")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { remoteLikedDriveIds.add(it) }
            }
            remoteDoc.optJSONArray("likedTrackIds")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { remoteLikedTrackIds.add(it) }
            }
            remoteDoc.optJSONArray("pinnedAlbums")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { remotePinnedAlbums.add(it) }
            }
            remoteDoc.optJSONArray("pinnedFolders")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { remotePinnedFolders.add(it) }
            }

            // Apply Liked Songs
            if (pullOnlyFromDrive) {
                allTracks.forEach { t ->
                    val shouldLike = (t.driveFileId != null && t.driveFileId in remoteLikedDriveIds) ||
                        t.id in remoteLikedTrackIds
                    if (t.isFavorite != shouldLike && t.sourceType == TrackEntity.SOURCE_GDRIVE) {
                        trackDao.setFavorite(t.id, shouldLike)
                    } else if (shouldLike && !t.isFavorite) {
                        trackDao.setFavorite(t.id, true)
                    }
                }
            } else {
                // Smart merge: union of liked songs
                remoteLikedDriveIds.mapNotNull { trackByDriveId[it] }.forEach { t ->
                    if (!t.isFavorite) trackDao.setFavorite(t.id, true)
                }
                remoteLikedTrackIds.mapNotNull { trackById[it] }.forEach { t ->
                    if (!t.isFavorite) trackDao.setFavorite(t.id, true)
                }
            }

            // Apply Pins
            val currentPrefs = prefsRepository.preferencesFlow.first()
            val mergedPinnedAlbums = if (pullOnlyFromDrive) remotePinnedAlbums else (currentPrefs.pinnedAlbums + remotePinnedAlbums)
            val mergedPinnedFolders = if (pullOnlyFromDrive) remotePinnedFolders else (currentPrefs.pinnedFolders + remotePinnedFolders)
            prefsRepository.setPinnedSets(mergedPinnedAlbums, mergedPinnedFolders)
            if (remoteDoc.has("likedSongsPinned") && pullOnlyFromDrive) {
                prefsRepository.setLikedSongsPinned(remoteDoc.optBoolean("likedSongsPinned", true))
            }

            // Apply Playlists
            val existingPlaylists = playlistDao.observeAllPlaylists().first().associateBy { it.id }
            val remotePlaylists = remoteDoc.optJSONArray("playlists") ?: JSONArray()
            for (i in 0 until remotePlaylists.length()) {
                val pObj = remotePlaylists.optJSONObject(i) ?: continue
                val pId = pObj.optString("id", "").ifBlank { continue }
                val pName = pObj.optString("name", "").ifBlank { continue }
                val pDesc = pObj.optString("description", "")
                val pPinned = pObj.optBoolean("isPinned", false)
                val pCreated = pObj.optLong("createdAt", System.currentTimeMillis())
                val pUpdated = pObj.optLong("updatedAt", pCreated)
                val pExternalSlug = if (pObj.isNull("externalSlug")) null else {
                    pObj.optString("externalSlug", "").takeIf { it.isNotBlank() }
                }

                val existingPl = existingPlaylists[pId]
                    ?: pExternalSlug?.let { playlistDao.getPlaylistByExternalSlug(it) }
                // External _app/playlists/*.json manifests remain authoritative for slug-keyed playlists
                if (existingPl?.externalSlug != null) continue
                if (existingPl == null || pullOnlyFromDrive) {
                    playlistDao.upsertPlaylist(
                        PlaylistEntity(
                            id = pId,
                            name = pName,
                            description = pDesc,
                            customCoverPath = existingPl?.customCoverPath,
                            isPinned = pPinned,
                            createdAt = pCreated,
                            externalSlug = pExternalSlug,
                            updatedAt = pUpdated,
                        ),
                    )
                } else if (pPinned && !existingPl.isPinned) {
                    playlistDao.setPlaylistPinned(pId, true)
                }

                val remoteTrackRefs = mutableListOf<String>()
                pObj.optJSONArray("trackDriveIds")?.let { arr ->
                    for (j in 0 until arr.length()) {
                        val key = arr.optString(j)
                        val resolvedId = trackByDriveId[key]?.id ?: trackById[key]?.id
                        if (resolvedId != null) remoteTrackRefs.add(resolvedId)
                    }
                }
                if (remoteTrackRefs.isNotEmpty()) {
                    if (pullOnlyFromDrive || existingPl == null) {
                        playlistDao.replacePlaylistOrder(pId, remoteTrackRefs.distinct())
                    } else {
                        val localRefs = playlistDao.getRefsForPlaylist(pId).map { it.trackId }
                        val merged = (localRefs + remoteTrackRefs).distinct()
                        playlistDao.replacePlaylistOrder(pId, merged)
                    }
                }
            }
        }

        // 2. Build merged snapshot and push to `_app/library.json` (unless pull-only)
        val updatedTracks = trackDao.getAllSnapshot()
        val updatedPlaylists = playlistDao.observeAllPlaylists().first()
        val updatedPrefs = prefsRepository.preferencesFlow.first()

        if (!pullOnlyFromDrive) {
            val out = JSONObject()
            out.put("app", "Mona")
            out.put("version", 1)
            out.put("updatedAt", System.currentTimeMillis())

            val likedDriveArr = JSONArray()
            val likedTrackArr = JSONArray()
            updatedTracks.filter { it.isFavorite }.forEach { t ->
                t.driveFileId?.let { likedDriveArr.put(it) }
                likedTrackArr.put(t.id)
            }
            out.put("likedDriveIds", likedDriveArr)
            out.put("likedTrackIds", likedTrackArr)

            out.put("pinnedAlbums", JSONArray(updatedPrefs.pinnedAlbums.toList()))
            out.put("pinnedFolders", JSONArray(updatedPrefs.pinnedFolders.toList()))
            out.put("likedSongsPinned", updatedPrefs.likedSongsPinned)

            val trackByIdNow = updatedTracks.associateBy { it.id }
            val plArray = JSONArray()
            for (pl in updatedPlaylists) {
                val refs = playlistDao.getRefsForPlaylist(pl.id)
                val refArr = JSONArray()
                refs.forEach { ref ->
                    val t = trackByIdNow[ref.trackId]
                    refArr.put(t?.driveFileId ?: ref.trackId)
                }
                plArray.put(
                    JSONObject().apply {
                        put("id", pl.id)
                        put("name", pl.name)
                        put("description", pl.description)
                        put("isPinned", pl.isPinned)
                        put("createdAt", pl.createdAt)
                        put("updatedAt", pl.updatedAt)
                        if (!pl.externalSlug.isNullOrBlank()) put("externalSlug", pl.externalSlug)
                        put("trackDriveIds", refArr)
                    },
                )
            }
            out.put("playlists", plArray)

            val cacheArray = JSONArray()
            updatedTracks.filter { it.sourceType == TrackEntity.SOURCE_GDRIVE && !it.driveFileId.isNullOrBlank() }.forEach { t ->
                cacheArray.put(
                    JSONObject().apply {
                        put("driveFileId", t.driveFileId)
                        put("md5Checksum", t.driveMd5.orEmpty())
                        put("modifiedTime", t.driveModifiedTime.orEmpty())
                        put("title", t.title)
                        put("artist", t.artist)
                        put("album", t.album)
                        put("durationMs", t.durationMs)
                        if (t.trackNumber != null) put("trackNumber", t.trackNumber)
                        if (t.year != null) put("year", t.year)
                        if (!t.monaId.isNullOrBlank()) put("monaId", t.monaId)
                        if (!t.driveRelativePath.isNullOrBlank()) put("relativePath", t.driveRelativePath)
                    },
                )
            }
            out.put("trackIndex", cacheArray)

            apiClient.writeAppLibraryJson(rootId, out.toString(2))
        }

        return updatedPlaylists.size
    }

    private fun parseRemoteTagCache(doc: JSONObject?): Map<String, JSONObject> {
        if (doc == null) return emptyMap()
        val arr = doc.optJSONArray("trackIndex") ?: return emptyMap()
        val map = mutableMapOf<String, JSONObject>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val driveId = obj.optString("driveFileId", "")
            if (driveId.isNotBlank()) {
                map[driveId] = obj
            }
        }
        return map
    }

    /**
     * Adaptive HTTP Range metadata & artwork reader:
     * - Starts with 512 KB (`Range: bytes=0-524287`)
     * - MP4/M4A: follows exact `moov` range up to 4 MB when `moov` exceeds 512 KB,
     *   or reads trailing 512 KB (`Range: bytes=-524288`) when `mdat` precedes `moov`
     * - Ogg Opus/Vorbis: reads trailing 64 KB (`Range: bytes=-65536`) for final granule duration
     * - WebM/MKA: relies on filename fallback + ExoPlayer auto-duration backfill on first play
     */
    private suspend fun fetchCloudAudioTags(file: DriveAudioFile, format: String): ParsedAudioTags {
        if (format == "WEBM" || format == "MKA") return ParsedAudioTags()

        val initialEnd = (Mp4AtomMetadataParser.INITIAL_RANGE_BYTES - 1L).let { defaultEnd ->
            if (file.sizeBytes > 0L) minOf(defaultEnd, file.sizeBytes - 1L) else defaultEnd
        }
        val prefixBytes = apiClient.downloadRangeBytes(file.id, 0L, initialEnd) ?: return ParsedAudioTags()

        return when (format) {
            "M4A", "AAC" -> {
                when (val plan = Mp4AtomMetadataParser.inspectAndParsePrefix(prefixBytes, file.sizeBytes)) {
                    is Mp4RangePlan.Parsed -> plan.tags
                    is Mp4RangePlan.FetchExactRange -> {
                        val moovBytes = apiClient.downloadRangeBytes(file.id, plan.startByte, plan.endByte)
                        if (moovBytes != null) {
                            Mp4AtomMetadataParser.parseExactRangeBytes(moovBytes)
                        } else {
                            Mp4AtomMetadataParser.parseBuffer(prefixBytes)
                        }
                    }
                    is Mp4RangePlan.FetchTail -> {
                        val tailBytes = apiClient.downloadSuffixRangeBytes(file.id, plan.tailBytes)
                        if (tailBytes != null) {
                            Mp4AtomMetadataParser.parseFromTailBytes(tailBytes)
                        } else {
                            ParsedAudioTags()
                        }
                    }
                    Mp4RangePlan.NotMp4 -> {
                        if (format == "AAC") AudioMetadataParser.parseId3v2Bytes(prefixBytes) else ParsedAudioTags()
                    }
                }
            }
            "OPUS", "OGG" -> {
                val oggResult = OggWavMetadataParser.parseOggPrefix(prefixBytes)
                if (oggResult.needsTailDuration) {
                    val tailBytes = apiClient.downloadSuffixRangeBytes(
                        fileId = file.id,
                        lastBytes = OggWavMetadataParser.OGG_TAIL_RANGE_BYTES,
                    )
                    val tailDuration = tailBytes?.let {
                        OggWavMetadataParser.computeOggDurationFromTail(
                            tailBytes = it,
                            codec = oggResult.codec,
                            sampleRate = oggResult.sampleRate,
                            preSkip = oggResult.preSkip,
                        )
                    } ?: 0L
                    if (tailDuration > 0L) oggResult.tags.copy(durationMs = tailDuration) else oggResult.tags
                } else {
                    oggResult.tags
                }
            }
            else -> AudioMetadataParser.parseHeaderBytes(prefixBytes, format)
        }
    }

    private suspend fun fetchFolderCoverPath(
        coverFileId: String?,
        trackId: String,
        cache: MutableMap<String, ByteArray?>,
        mutex: Mutex,
    ): String? {
        if (coverFileId.isNullOrBlank()) return null
        val cachedHit = mutex.withLock {
            if (cache.containsKey(coverFileId)) true to cache[coverFileId] else false to null
        }
        val bytes = if (cachedHit.first) {
            cachedHit.second
        } else {
            val downloaded = apiClient.downloadSmallFileBytes(coverFileId, maxBytes = 4L * 1024L * 1024L)
            mutex.withLock { cache[coverFileId] = downloaded }
            downloaded
        }
        return bytes?.let { AudioMetadataParser.saveCoverBytes(context, trackId, it) }
    }

    private fun buildCloudTrackEntity(
        trackId: String,
        existing: TrackEntity?,
        file: DriveAudioFile,
        format: String,
        title: String,
        artist: String,
        album: String,
        albumArtist: String,
        durationMs: Long,
        bitrateKbps: Int,
        trackNumber: Int?,
        year: Int?,
        coverPath: String?,
        embeddedLyrics: String?,
        monaId: String? = null,
    ): TrackEntity {
        val localPath = existing?.localCachePath?.takeIf { File(it).exists() }
        val isDownloaded = localPath != null
        val computedBitrate = when {
            bitrateKbps > 0 -> bitrateKbps
            (existing?.bitrateKbps ?: 0) > 0 -> existing!!.bitrateKbps
            durationMs > 0L && file.sizeBytes > 0L -> ((file.sizeBytes * 8L) / durationMs).toInt()
            else -> 0
        }
        return TrackEntity(
            id = trackId,
            title = title.trim(),
            artist = artist.trim(),
            album = album.trim(),
            albumArtist = albumArtist.trim(),
            trackNumber = trackNumber,
            year = year,
            durationMs = durationMs,
            format = format,
            bitrateKbps = computedBitrate,
            sourceUri = "https://www.googleapis.com/drive/v3/files/${file.id}?alt=media",
            localCachePath = localPath,
            coverPath = coverPath,
            folderName = file.folderName,
            fileName = file.name,
            fileSizeBytes = file.sizeBytes,
            embeddedLyrics = embeddedLyrics,
            isFavorite = existing?.isFavorite ?: false,
            isOffline = isDownloaded,
            sourceType = TrackEntity.SOURCE_GDRIVE,
            driveFileId = file.id,
            driveMd5 = file.md5Checksum,
            driveModifiedTime = file.modifiedTime,
            driveParentFolderId = file.parentFolderId,
            driveLrcFileId = file.siblingLrcFileId,
            downloadState = if (isDownloaded) TrackEntity.DOWNLOAD_DONE else TrackEntity.DOWNLOAD_NONE,
            addedAt = existing?.addedAt ?: System.currentTimeMillis(),
            lastPlayedAt = existing?.lastPlayedAt ?: 0L,
            monaId = monaId?.takeIf { it.isNotBlank() } ?: existing?.monaId,
            driveRelativePath = file.relativePath,
        )
    }

    /**
     * Scans `Music/_app/playlists/` JSON manifests and upserts playlists keyed by `externalSlug` without duplicating,
     * resolving each track strictly by: (1) `monaId`, (2) normalized `driveRelativePath`, (3) `(artist, title, album)`.
     */
    private suspend fun importAppPlaylistsFromDrive(rootId: String): ImportedPlaylistsStats {
        val jsonFiles = runCatching { apiClient.listAppPlaylistJsonFiles(rootId) }.getOrDefault(emptyList())
        if (jsonFiles.isEmpty()) return ImportedPlaylistsStats()

        val allTracks = trackDao.getAllSnapshot()
        val byMonaId = HashMap<String, TrackEntity>()
        val byRelativePath = HashMap<String, TrackEntity>()
        val byMetaTuple = HashMap<String, TrackEntity>()

        for (t in allTracks) {
            t.monaId?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let {
                byMonaId.putIfAbsent(it, t)
            }
            t.driveRelativePath?.let { rel ->
                val norm = normalizeRelativePath(rel)
                if (norm.isNotEmpty()) byRelativePath.putIfAbsent(norm, t)
            }
            val metaKey = normalizeMetaKey(t.artist, t.title, t.album)
            if (metaKey.isNotEmpty()) byMetaTuple.putIfAbsent(metaKey, t)
        }

        var importedCount = 0
        var matchedTotal = 0
        var declaredTotal = 0

        for (file in jsonFiles) {
            val raw = apiClient.downloadSmallFileBytes(file.id, maxBytes = 4L * 1024L * 1024L)
                ?.toString(Charsets.UTF_8)
                ?: continue
            val doc = runCatching { JSONObject(raw) }.getOrNull() ?: continue
            val schemaVersion = doc.optInt("schemaVersion", 0)
            if (schemaVersion < 1) continue

            val slug = doc.optString("id", "").trim()
                .ifBlank { file.name.substringBeforeLast('.').trim() }
            if (slug.isBlank()) continue
            val name = doc.optString("name", "").trim().ifBlank { slug }
            val description = if (doc.isNull("description")) "" else doc.optString("description", "").trim()
            val coverRelPath = if (doc.isNull("coverRelativePath")) null else {
                doc.optString("coverRelativePath", "").trim().takeIf { it.isNotBlank() }
            }

            val itemsArr = doc.optJSONArray("items") ?: JSONArray()
            val parsedItems = mutableListOf<Pair<Int, JSONObject>>()
            for (i in 0 until itemsArr.length().coerceAtMost(5000)) {
                val obj = itemsArr.optJSONObject(i) ?: continue
                val pos = obj.optInt("position", i + 1)
                parsedItems.add(pos to obj)
            }
            parsedItems.sortBy { it.first }

            val matchedIds = LinkedHashSet<String>()
            var unmatchedInPlaylist = 0
            for ((_, item) in parsedItems) {
                val itemMonaId = if (item.isNull("monaId")) null else {
                    item.optString("monaId", "").trim().takeIf { it.isNotBlank() }
                }
                val itemRelPath = if (item.isNull("relativePath")) null else {
                    item.optString("relativePath", "").trim().takeIf { it.isNotBlank() }
                }
                val itemArtist = if (item.isNull("artist")) "" else item.optString("artist", "")
                val itemTitle = if (item.isNull("title")) "" else item.optString("title", "")
                val itemAlbum = if (item.isNull("album")) "" else item.optString("album", "")

                val matched: TrackEntity? =
                    itemMonaId?.let { byMonaId[it.lowercase(java.util.Locale.ROOT)] }
                        ?: itemRelPath?.let { byRelativePath[normalizeRelativePath(it)] }
                        ?: byMetaTuple[normalizeMetaKey(itemArtist, itemTitle, itemAlbum)]

                if (matched != null) {
                    matchedIds.add(matched.id)
                } else {
                    unmatchedInPlaylist++
                }
            }

            if (unmatchedInPlaylist > 0) {
                android.util.Log.i(
                    "MonaDriveSync",
                    "Playlist '$name' ($slug): matched ${matchedIds.size}/${parsedItems.size} tracks ($unmatchedInPlaylist skipped)",
                )
            }

            val playlistId = playlistDao.getPlaylistByExternalSlug(slug)?.id
                ?: "ext_${AudioMetadataParser.computeStableTrackId("playlist:$slug")}"

            val resolvedCoverPath = if (!coverRelPath.isNullOrBlank()) {
                val coverFileId = apiClient.findFileByRelativePath(rootId, coverRelPath)
                val coverBytes = coverFileId?.let { apiClient.downloadSmallFileBytes(it, maxBytes = 4L * 1024L * 1024L) }
                coverBytes?.let { AudioMetadataParser.saveCoverBytes(context, "pl_${safeLyricsFileName(slug)}", it) }
            } else {
                null
            }

            val existing = playlistDao.getPlaylistByExternalSlug(slug)
            if (existing == null) {
                playlistDao.upsertPlaylist(
                    PlaylistEntity(
                        id = playlistId,
                        name = name,
                        description = description,
                        customCoverPath = resolvedCoverPath,
                        isPinned = false,
                        createdAt = System.currentTimeMillis(),
                        externalSlug = slug,
                    ),
                )
            } else {
                playlistDao.updatePlaylistMeta(
                    playlistId = existing.id,
                    name = name,
                    description = description,
                    customCoverPath = resolvedCoverPath ?: if (coverRelPath.isNullOrBlank()) null else existing.customCoverPath,
                )
            }

            playlistDao.replacePlaylistOrder(playlistId, matchedIds.toList())
            importedCount++
            matchedTotal += matchedIds.size
            declaredTotal += parsedItems.size
        }

        return ImportedPlaylistsStats(
            playlistsCount = importedCount,
            matchedTracks = matchedTotal,
            totalTracks = declaredTotal,
        )
    }

    private fun safeLyricsFileName(trackId: String): String =
        trackId.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.ifBlank { "track" }

    companion object {
        fun normalizeRelativePath(raw: String): String =
            raw.replace('\\', '/')
                .trim()
                .trimStart('/')
                .replace(Regex("/+"), "/")
                .lowercase(java.util.Locale.ROOT)

        fun normalizeMetaKey(artist: String, title: String, album: String): String {
            val a = artist.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)
            val t = title.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)
            val al = album.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)
            if (t.isEmpty()) return ""
            return "$a|$t|$al"
        }
    }
}
