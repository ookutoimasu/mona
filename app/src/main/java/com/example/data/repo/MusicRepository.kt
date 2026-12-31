package com.example.data.repo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.data.db.LyricsDao
import com.example.data.db.LyricsEntity
import com.example.data.db.PlaylistDao
import com.example.data.db.PlaylistEntity
import com.example.data.db.PlaylistTrackCrossRef
import com.example.data.db.TrackDao
import com.example.data.db.TrackEntity
import com.example.data.importer.AudioMetadataParser
import com.example.data.importer.ImportProgress
import com.example.data.importer.ImportResult
import com.example.data.importer.LocalMusicImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class StorageStats(
    val offlineDownloadsBytes: Long = 0L,
    val coversAndLyricsCacheBytes: Long = 0L,
    val databaseBytes: Long = 0L,
) {
    val totalBytes: Long
        get() = offlineDownloadsBytes + coversAndLyricsCacheBytes + databaseBytes
}

class MusicRepository(
    private val context: Context,
    private val trackDao: TrackDao,
    private val playlistDao: PlaylistDao,
    private val lyricsDao: LyricsDao,
    private val importer: LocalMusicImporter,
) {
    val allTracks: Flow<List<TrackEntity>> = trackDao.observeAllTracks()
    val favoriteTracks: Flow<List<TrackEntity>> = trackDao.observeFavoriteTracks()
    val recentTracks: Flow<List<TrackEntity>> = trackDao.observeRecentTracks()
    val allPlaylists: Flow<List<PlaylistEntity>> = playlistDao.observeAllPlaylists()
    val allPlaylistRefs: Flow<List<PlaylistTrackCrossRef>> = playlistDao.observeAllCrossRefs()

    fun observeLyrics(trackId: String): Flow<LyricsEntity?> = lyricsDao.observeLyrics(trackId)

    suspend fun getTrackById(trackId: String): TrackEntity? = trackDao.getById(trackId)

    suspend fun getAllSnapshot(): List<TrackEntity> = trackDao.getAllSnapshot()

    suspend fun normalizeLegacyMetadata() = withContext(Dispatchers.IO) {
        trackDao.normalizeLegacyArtist()
        trackDao.normalizeLegacyAlbum()
        trackDao.normalizeLegacyAlbumArtist()
        trackDao.normalizeLegacyLocalFolder()
        trackDao.normalizeLegacyDeviceFolder()
    }

    suspend fun toggleFavorite(track: TrackEntity) {
        trackDao.setFavorite(track.id, !track.isFavorite)
    }

    suspend fun setTracksFavorite(tracks: List<TrackEntity>, favorite: Boolean) {
        tracks.forEach { trackDao.setFavorite(it.id, favorite) }
    }

    suspend fun markTrackPlayed(trackId: String) {
        trackDao.updateLastPlayed(trackId, System.currentTimeMillis())
    }

    suspend fun updateTrackDurationIfMissing(trackId: String, durationMs: Long) {
        if (durationMs > 0L) {
            trackDao.updateDurationIfMissing(trackId, durationMs)
        }
    }

    suspend fun deleteTrack(track: TrackEntity) {
        trackDao.deleteById(track.id)
        lyricsDao.deleteByTrackId(track.id)
        track.coverPath?.let { path ->
            runCatching { File(path).delete() }
        }
        track.localCachePath?.let { path ->
            runCatching { File(path).delete() }
        }
    }

    // --- Playlist CRUD ---

    suspend fun createPlaylist(name: String, description: String = "", initialTrackId: String? = null): PlaylistEntity {
        val now = System.currentTimeMillis()
        val playlist = PlaylistEntity(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            description = description.trim(),
            createdAt = now,
            updatedAt = now,
        )
        playlistDao.upsertPlaylist(playlist)
        if (initialTrackId != null) {
            playlistDao.upsertCrossRef(
                PlaylistTrackCrossRef(playlistId = playlist.id, trackId = initialTrackId, position = 0),
            )
        }
        return playlist
    }

    suspend fun updatePlaylistDetails(
        playlistId: String,
        name: String,
        description: String,
        customCoverPath: String?,
    ) {
        playlistDao.updatePlaylistMeta(
            playlistId = playlistId,
            name = name.trim(),
            description = description.trim(),
            customCoverPath = customCoverPath,
        )
        playlistDao.touchPlaylistUpdatedAt(playlistId, System.currentTimeMillis())
    }

    suspend fun savePlaylistCustomCover(playlistId: String, sourceUri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            }
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (maxDim > 0 && maxDim / (sampleSize * 2) >= 900) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bitmap = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOpts)
            } ?: return@runCatching null

            val dir = File(context.filesDir, "playlist_covers").apply { mkdirs() }
            // Delete any previous versioned cover for this playlist so Coil invalidates cleanly
            dir.listFiles()?.filter { it.name.startsWith("${playlistId}_") || it.name == "$playlistId.jpg" }
                ?.forEach { it.delete() }

            val outFile = File(dir, "${playlistId}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            bitmap.recycle()
            outFile.absolutePath
        }.getOrNull()
    }

    suspend fun deletePlaylist(playlistId: String) {
        val existing = playlistDao.getPlaylistById(playlistId)
        existing?.customCoverPath?.let { path ->
            runCatching { File(path).delete() }
        }
        playlistDao.deletePlaylist(playlistId)
    }

    suspend fun setPlaylistPinned(playlistId: String, pinned: Boolean) {
        playlistDao.setPlaylistPinned(playlistId, pinned)
    }

    suspend fun setTrackInPlaylist(playlistId: String, trackId: String, include: Boolean) {
        if (include) {
            val nextPos = playlistDao.getMaxPosition(playlistId) + 1
            playlistDao.upsertCrossRef(
                PlaylistTrackCrossRef(playlistId = playlistId, trackId = trackId, position = nextPos),
            )
        } else {
            playlistDao.removeTrackFromPlaylist(playlistId, trackId)
        }
        playlistDao.touchPlaylistUpdatedAt(playlistId, System.currentTimeMillis())
    }

    suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<String>): Int {
        if (trackIds.isEmpty()) return 0
        val existingIds = playlistDao.getRefsForPlaylist(playlistId).map { it.trackId }.toSet()
        val toAdd = trackIds.distinct().filter { it !in existingIds }
        if (toAdd.isEmpty()) return 0
        val startPos = playlistDao.getMaxPosition(playlistId) + 1
        val refs = toAdd.mapIndexed { idx, trackId ->
            PlaylistTrackCrossRef(playlistId = playlistId, trackId = trackId, position = startPos + idx)
        }
        playlistDao.upsertCrossRefs(refs)
        playlistDao.touchPlaylistUpdatedAt(playlistId, System.currentTimeMillis())
        return toAdd.size
    }

    suspend fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        playlistDao.removeTrackFromPlaylist(playlistId, trackId)
        playlistDao.touchPlaylistUpdatedAt(playlistId, System.currentTimeMillis())
    }

    suspend fun clearTrackFromAllPlaylistsAndLiked(trackId: String) {
        val now = System.currentTimeMillis()
        val affectedPlaylistIds = playlistDao.getPlaylistIdsForTrack(trackId)
        playlistDao.removeTrackFromAllPlaylists(trackId)
        affectedPlaylistIds.forEach { playlistDao.touchPlaylistUpdatedAt(it, now) }
        trackDao.setFavorite(trackId, false)
    }

    suspend fun reorderPlaylistTracks(playlistId: String, orderedTrackIds: List<String>) {
        playlistDao.replacePlaylistOrder(playlistId, orderedTrackIds)
    }

    // --- Import & Re-scan ---

    suspend fun importAudioFiles(
        uris: List<Uri>,
        onProgress: (ImportProgress) -> Unit,
    ): ImportResult {
        val result = importer.importFiles(uris, onProgress)
        if (result.tracks.isNotEmpty()) {
            trackDao.upsertAll(result.tracks)
        }
        result.lyrics.forEach { lyricsDao.upsert(it) }
        return result
    }

    suspend fun importAudioFolder(
        treeUri: Uri,
        onProgress: (ImportProgress) -> Unit,
    ): ImportResult {
        val result = importer.importFolder(treeUri, onProgress)
        if (result.tracks.isNotEmpty()) {
            trackDao.upsertAll(result.tracks)
        }
        result.lyrics.forEach { lyricsDao.upsert(it) }
        return result
    }

    suspend fun rescanLocalLibrary(onProgress: (ImportProgress) -> Unit): Int = withContext(Dispatchers.IO) {
        val existing = trackDao.getAllSnapshot().filter { it.sourceType == TrackEntity.SOURCE_LOCAL }
        var updatedCount = 0
        existing.forEachIndexed { index, old ->
            onProgress(
                ImportProgress(
                    isImporting = true,
                    processed = index + 1,
                    total = existing.size,
                    currentFile = old.fileName.ifBlank { old.title },
                ),
            )
            val uri = runCatching { Uri.parse(old.sourceUri) }.getOrNull() ?: return@forEachIndexed
            val reparsed = AudioMetadataParser.parseToTrack(
                context = context,
                uri = uri,
                displayNameOverride = old.fileName.takeIf { it.isNotBlank() },
                folderName = old.folderName,
            )
            if (reparsed != null) {
                trackDao.upsert(
                    reparsed.copy(
                        id = old.id,
                        isFavorite = old.isFavorite,
                        addedAt = old.addedAt,
                        lastPlayedAt = old.lastPlayedAt,
                    ),
                )
                updatedCount++
            }
        }
        updatedCount
    }

    // --- Storage Management ---

    suspend fun calculateStorageStats(): StorageStats = withContext(Dispatchers.IO) {
        val coversDir = File(context.filesDir, "covers")
        val playlistCoversDir = File(context.filesDir, "playlist_covers")
        val offlineDir = File(context.filesDir, "offline_audio")
        val legacyAudioCacheDir = File(context.filesDir, "audio_cache")
        val dbFile = context.getDatabasePath("mono_music.db")
        val dbWal = File("${dbFile.absolutePath}-wal")
        val dbShm = File("${dbFile.absolutePath}-shm")

        val lyricsBytes = runCatching {
            lyricsDao.getAllSnapshot().sumOf { item ->
                (item.syncedLrc?.toByteArray(Charsets.UTF_8)?.size ?: 0) +
                    (item.plainLyrics?.toByteArray(Charsets.UTF_8)?.size ?: 0)
            }.toLong()
        }.getOrDefault(0L)

        val coverAndLyricsBytes = directorySize(coversDir) + directorySize(playlistCoversDir) + lyricsBytes
        val offlineBytes = directorySize(offlineDir) + directorySize(legacyAudioCacheDir)
        val dbBytes = (if (dbFile.exists()) dbFile.length() else 0L) +
            (if (dbWal.exists()) dbWal.length() else 0L) +
            (if (dbShm.exists()) dbShm.length() else 0L)

        StorageStats(
            offlineDownloadsBytes = offlineBytes,
            coversAndLyricsCacheBytes = coverAndLyricsBytes,
            databaseBytes = dbBytes,
        )
    }

    suspend fun clearCoverCache() = withContext(Dispatchers.IO) {
        val coversDir = File(context.filesDir, "covers")
        if (coversDir.exists()) {
            coversDir.listFiles()?.forEach { it.delete() }
        }
        trackDao.clearAllCoverPaths()
    }

    suspend fun clearCoversAndLyricsCache() = withContext(Dispatchers.IO) {
        val coversDir = File(context.filesDir, "covers")
        if (coversDir.exists()) {
            coversDir.listFiles()?.forEach { it.delete() }
        }
        trackDao.clearAllCoverPaths()
        lyricsDao.deleteAll()
    }

    suspend fun clearLyricsCache() = withContext(Dispatchers.IO) {
        lyricsDao.deleteAll()
    }

    suspend fun resetLibrary() = withContext(Dispatchers.IO) {
        listOf("covers", "playlist_covers", "audio_cache", "offline_audio").forEach { dirName ->
            val dir = File(context.filesDir, dirName)
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.delete() }
            }
        }
        playlistDao.deleteAllPlaylists()
        lyricsDao.deleteAll()
        trackDao.deleteAll()
    }

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
