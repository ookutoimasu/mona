package com.example.data.drive

import android.content.Context
import com.example.data.db.TrackDao
import com.example.data.db.TrackEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class TrackDownloadProgress(
    val trackId: String,
    val progress: Float = 0f,
    val isActive: Boolean = true,
)

/**
 * Background Spotify-style offline download manager for Google Drive tracks.
 * Streams audio into `filesDir/offline_audio/<safeTrackId>.<ext>` via atomic `.part` rename
 * with strict canonical path confinement and per-track / collection cancellation.
 */
class OfflineDownloadManager(
    private val context: Context,
    private val authManager: GoogleDriveAuthManager,
    private val trackDao: TrackDao,
    private val onStorageChanged: () -> Unit = {},
    private val onMessage: (String) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(permits = 2)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val _downloads = MutableStateFlow<Map<String, TrackDownloadProgress>>(emptyMap())
    val downloads: StateFlow<Map<String, TrackDownloadProgress>> = _downloads.asStateFlow()

    private val offlineDir: File
        get() = File(context.filesDir, OFFLINE_DIR_NAME).apply { mkdirs() }

    fun enqueueTracks(tracks: List<TrackEntity>) {
        val candidates = tracks.filter {
            it.sourceType == TrackEntity.SOURCE_GDRIVE &&
                !it.driveFileId.isNullOrBlank() &&
                !it.isDownloadedCloud &&
                !activeJobs.containsKey(it.id)
        }
        if (candidates.isEmpty()) return

        candidates.forEach { track ->
            _downloads.update { it + (track.id to TrackDownloadProgress(track.id, 0f, true)) }
            val job = scope.launch {
                runDownload(track)
            }
            activeJobs[track.id] = job
            job.invokeOnCompletion {
                activeJobs.remove(track.id)
                _downloads.update { it - track.id }
            }
        }
    }

    fun cancelTracks(trackIds: Collection<String>) {
        if (trackIds.isEmpty()) return
        trackIds.forEach { id ->
            activeJobs.remove(id)?.cancel()
            _downloads.update { it - id }
        }
        scope.launch {
            trackIds.forEach { id ->
                val existing = trackDao.getById(id)
                if (existing != null && existing.sourceType == TrackEntity.SOURCE_GDRIVE && !existing.isDownloadedCloud) {
                    trackDao.updateDownloadStatus(
                        trackId = id,
                        localCachePath = null,
                        isOffline = false,
                        downloadState = TrackEntity.DOWNLOAD_NONE,
                    )
                }
            }
        }
    }

    suspend fun removeDownload(track: TrackEntity) = withContext(Dispatchers.IO) {
        if (track.sourceType != TrackEntity.SOURCE_GDRIVE) return@withContext
        activeJobs.remove(track.id)?.cancel()
        _downloads.update { it - track.id }
        deleteSafeOfflineFile(track.localCachePath)
        trackDao.updateDownloadStatus(
            trackId = track.id,
            localCachePath = null,
            isOffline = false,
            downloadState = TrackEntity.DOWNLOAD_NONE,
        )
        onStorageChanged()
    }

    suspend fun removeDownloads(tracks: List<TrackEntity>): Int = withContext(Dispatchers.IO) {
        val cloudTracks = tracks.filter { it.sourceType == TrackEntity.SOURCE_GDRIVE }
        if (cloudTracks.isEmpty()) return@withContext 0
        var removed = 0
        cloudTracks.forEach { track ->
            activeJobs.remove(track.id)?.cancel()
            _downloads.update { it - track.id }
            if (track.localCachePath != null || track.isOffline) {
                deleteSafeOfflineFile(track.localCachePath)
                trackDao.updateDownloadStatus(
                    trackId = track.id,
                    localCachePath = null,
                    isOffline = false,
                    downloadState = TrackEntity.DOWNLOAD_NONE,
                )
                removed++
            }
        }
        onStorageChanged()
        removed
    }

    suspend fun removeAllDownloads() = withContext(Dispatchers.IO) {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        _downloads.value = emptyMap()
        offlineDir.listFiles()?.forEach { runCatching { it.delete() } }
        val legacyDir = File(context.filesDir, "audio_cache")
        if (legacyDir.exists()) {
            legacyDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
        trackDao.clearAllDriveDownloads()
        onStorageChanged()
    }

    fun release() {
        scope.cancel()
    }

    private suspend fun runDownload(track: TrackEntity) {
        val driveFileId = track.driveFileId ?: return
        var tempFile: File? = null
        try {
            trackDao.updateDownloadStatus(
                trackId = track.id,
                localCachePath = null,
                isOffline = false,
                downloadState = TrackEntity.DOWNLOAD_IN_PROGRESS,
            )

            semaphore.withPermit {
                val token = authManager.getValidAccessToken()
                if (token.isNullOrBlank()) {
                    throw IllegalStateException("Google Drive session expired")
                }

                val targetFile = resolveConfinedTargetFile(track.id, track.fileName, track.format)
                val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
                tempFile = partFile

                val request = Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files/$driveFileId?alt=media")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()

                okHttp.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Download failed (${response.code})")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty audio response")
                    val contentLength = body.contentLength().takeIf { it > 0L } ?: track.fileSizeBytes
                    var bytesCopied = 0L
                    var lastEmitMs = 0L
                    val buffer = ByteArray(32 * 1024)

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            while (true) {
                                if (!scope.isActive) throw CancellationException("Cancelled")
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                bytesCopied += read

                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 90L) {
                                    lastEmitMs = now
                                    val fraction = if (contentLength > 0L) {
                                        (bytesCopied.toFloat() / contentLength.toFloat()).coerceIn(0.02f, 0.99f)
                                    } else {
                                        0.35f
                                    }
                                    _downloads.update { current ->
                                        current + (track.id to TrackDownloadProgress(track.id, fraction, true))
                                    }
                                }
                            }
                            output.flush()
                        }
                    }
                }

                if (targetFile.exists()) targetFile.delete()
                val moved = partFile.renameTo(targetFile)
                if (!moved) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }

                trackDao.updateDownloadStatus(
                    trackId = track.id,
                    localCachePath = targetFile.absolutePath,
                    isOffline = true,
                    downloadState = TrackEntity.DOWNLOAD_DONE,
                )
                onStorageChanged()
            }
        } catch (ce: CancellationException) {
            tempFile?.let { runCatching { it.delete() } }
            trackDao.updateDownloadStatus(
                trackId = track.id,
                localCachePath = null,
                isOffline = false,
                downloadState = TrackEntity.DOWNLOAD_NONE,
            )
            throw ce
        } catch (e: Throwable) {
            tempFile?.let { runCatching { it.delete() } }
            trackDao.updateDownloadStatus(
                trackId = track.id,
                localCachePath = null,
                isOffline = false,
                downloadState = TrackEntity.DOWNLOAD_FAILED,
            )
            onMessage("Failed to download \"${track.title}\"")
        }
    }

    private fun resolveConfinedTargetFile(trackId: String, fileName: String, format: String): File {
        val baseDir = offlineDir.canonicalFile
        val safeId = trackId.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.ifBlank { "track" }
        val rawExt = fileName.substringAfterLast('.', "").lowercase()
            .ifBlank { format.lowercase() }
            .filter { it.isLetterOrDigit() }
            .take(6)
            .ifBlank { "audio" }
        val candidate = File(baseDir, "$safeId.$rawExt").canonicalFile
        require(candidate.path.startsWith(baseDir.path + File.separator)) {
            "Unsafe download path"
        }
        return candidate
    }

    private fun deleteSafeOfflineFile(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val baseDir = offlineDir.canonicalFile
            val file = File(path).canonicalFile
            if (file.path.startsWith(baseDir.path + File.separator) && file.exists()) {
                file.delete()
            }
        }
    }

    companion object {
        const val OFFLINE_DIR_NAME = "offline_audio"
    }
}
