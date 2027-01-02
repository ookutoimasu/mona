package com.example.data.artists

import android.content.Context
import com.example.data.drive.GoogleDriveApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class ArtistIndexEntry(
    val key: String,
    val name: String,
    val file: String,
    val source: String = "",
    val sourceUrl: String = "",
)

/**
 * Manages real artist portrait photos from two sources:
 * 1. Google Drive cache (`Music/_app/artists/index.json` + image files) synced into `filesDir/artists/`.
 * 2. Lazy on-demand fallback to the Deezer Public Artist API (`api.deezer.com/search/artist`)
 *    when viewing Artists, Search, Artist Detail, or Album Detail (when not in Offline mode).
 */
class ArtistPhotoRepository(
    private val context: Context,
) {
    private val artistsDir: File = File(context.filesDir, ARTISTS_DIR_NAME).apply { mkdirs() }
    private val localIndexFile: File = File(artistsDir, INDEX_FILE_NAME)
    private val indexMutex = Mutex()
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()
    private val attemptedSessionKeys = ConcurrentHashMap.newKeySet<String>()

    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val _artistPhotos = MutableStateFlow<Map<String, String>>(emptyMap())
    val artistPhotos: StateFlow<Map<String, String>> = _artistPhotos.asStateFlow()

    init {
        reloadLocalIndexSync()
    }

    private fun reloadLocalIndexSync() {
        val resolved = linkedMapOf<String, String>()
        if (localIndexFile.exists()) {
            val raw = runCatching { localIndexFile.readText(Charsets.UTF_8) }.getOrNull()
            if (!raw.isNullOrBlank()) {
                val entries = parseArtistIndexJson(raw)
                entries.forEach { entry ->
                    val safeName = sanitizeFileName(entry.file)
                    if (safeName != null) {
                        val imgFile = File(artistsDir, safeName)
                        if (imgFile.exists() && imgFile.length() > 0L) {
                            resolved[entry.key] = imgFile.absolutePath
                        }
                    }
                }
            }
        }
        _artistPhotos.value = resolved
    }

    /**
     * Syncs artist portraits from Google Drive `Music/_app/artists/` into `filesDir/artists/`.
     * Fetches the folder listing ONCE, skips already-cached portraits with zero HTTP calls,
     * and downloads missing portraits in parallel (up to 8 concurrent requests) with live progress.
     */
    suspend fun syncFromDrive(
        apiClient: GoogleDriveApiClient,
        rootFolderId: String,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): Int = syncFromDriveWithProvider(
        listFiles = { apiClient.listFilesInRelativeFolder(rootFolderId, "_app/artists") },
        downloadText = { fileId -> apiClient.downloadTextFile(fileId) },
        downloadBytes = { fileId, maxBytes -> apiClient.downloadSmallFileBytes(fileId, maxBytes = maxBytes) },
        onProgress = onProgress,
    )

    internal suspend fun syncFromDriveWithProvider(
        listFiles: suspend () -> Map<String, String>,
        downloadText: suspend (fileId: String) -> String?,
        downloadBytes: suspend (fileId: String, maxBytes: Long) -> ByteArray?,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): Int = withContext(Dispatchers.IO) {
        val fileIdByName = listFiles()
        if (fileIdByName.isEmpty()) return@withContext 0

        val indexFileId = fileIdByName[INDEX_FILE_NAME] ?: return@withContext 0
        val rawJson = downloadText(indexFileId) ?: return@withContext 0
        val remoteEntries = parseArtistIndexJson(rawJson)
        if (remoteEntries.isEmpty()) return@withContext 0

        val updatedEntries = linkedMapOf<String, ArtistIndexEntry>()
        val entriesMutex = Mutex()

        // Preserve any existing local entries first
        if (localIndexFile.exists()) {
            runCatching { localIndexFile.readText(Charsets.UTF_8) }.getOrNull()?.let { existingRaw ->
                parseArtistIndexJson(existingRaw).forEach { updatedEntries[it.key] = it }
            }
        }

        data class MissingPortrait(
            val entry: ArtistIndexEntry,
            val safeName: String,
            val remoteFileId: String,
            val localFile: File,
        )

        val missingEntries = mutableListOf<MissingPortrait>()
        for (entry in remoteEntries) {
            val safeName = sanitizeFileName(entry.file) ?: continue
            val localFile = File(artistsDir, safeName)
            if (localFile.exists() && localFile.length() > 0L) {
                updatedEntries[entry.key] = entry.copy(file = safeName)
            } else {
                val remoteFileId = fileIdByName[safeName] ?: continue
                missingEntries.add(
                    MissingPortrait(
                        entry = entry,
                        safeName = safeName,
                        remoteFileId = remoteFileId,
                        localFile = localFile,
                    ),
                )
            }
        }

        val downloadedCounter = AtomicInteger(0)
        if (missingEntries.isNotEmpty()) {
            val total = missingEntries.size
            val processedCounter = AtomicInteger(0)
            val semaphore = Semaphore(permits = 8)
            onProgress(0, total)

            coroutineScope {
                missingEntries.map { item ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val bytes = runCatching {
                                downloadBytes(item.remoteFileId, 4L * 1024L * 1024L)
                            }.getOrNull()
                            if (bytes != null && bytes.size > 512) {
                                writeAtomic(item.localFile, bytes)
                                downloadedCounter.incrementAndGet()
                                entriesMutex.withLock {
                                    updatedEntries[item.entry.key] = item.entry.copy(file = item.safeName)
                                }
                            }
                            val done = processedCounter.incrementAndGet()
                            onProgress(done, total)
                        }
                    }
                }.awaitAll()
            }
        }

        persistIndexAndRefreshState(updatedEntries)
        downloadedCounter.get()
    }

    /**
     * Lazily fetches a portrait from the Deezer Public Artist API if missing from local/Drive cache.
     * Respects [offlineOnly] and deduplicates concurrent or repeated lookups per session.
     */
    suspend fun ensureArtistPhoto(
        artistName: String,
        offlineOnly: Boolean,
    ) = withContext(Dispatchers.IO) {
        if (offlineOnly) return@withContext
        val trimmed = artistName.trim()
        val key = normalizeArtistKey(trimmed)
        if (key.isBlank() || key == "unknown artist" || key == "various artists") return@withContext

        val existingPath = _artistPhotos.value[key]
        if (!existingPath.isNullOrBlank() && File(existingPath).exists()) return@withContext
        if (!attemptedSessionKeys.add(key)) return@withContext
        if (!inFlightKeys.add(key)) return@withContext

        try {
            val url = DEEZER_SEARCH_ARTIST_URL.toHttpUrl().newBuilder()
                .addQueryParameter("q", trimmed)
                .addQueryParameter("limit", "3")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "MonaMusicPlayer/0.9.2")
                .get()
                .build()

            val responseJson = runCatching {
                okHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.string()
                }
            }.getOrNull() ?: return@withContext

            val photoUrl = selectBestDeezerArtistPhoto(trimmed, responseJson) ?: return@withContext
            val imgReq = Request.Builder()
                .url(photoUrl)
                .header("User-Agent", "MonaMusicPlayer/0.9.2")
                .get()
                .build()

            val bytes = runCatching {
                okHttp.newCall(imgReq).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.bytes()
                }
            }.getOrNull() ?: return@withContext

            if (bytes.size <= 512) return@withContext

            val fileName = "${slugifyArtistName(trimmed)}.jpg"
            val targetFile = File(artistsDir, fileName)
            writeAtomic(targetFile, bytes)

            indexMutex.withLock {
                val entries = linkedMapOf<String, ArtistIndexEntry>()
                if (localIndexFile.exists()) {
                    runCatching { localIndexFile.readText(Charsets.UTF_8) }.getOrNull()?.let { existingRaw ->
                        parseArtistIndexJson(existingRaw).forEach { entries[it.key] = it }
                    }
                }
                entries[key] = ArtistIndexEntry(
                    key = key,
                    name = trimmed,
                    file = fileName,
                    source = "deezer",
                    sourceUrl = photoUrl,
                )
                persistIndexUnlocked(entries)
            }
        } finally {
            inFlightKeys.remove(key)
        }
    }

    fun computeCacheSizeBytes(): Long {
        return artistsDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        indexMutex.withLock {
            artistsDir.listFiles()?.forEach { runCatching { it.delete() } }
            attemptedSessionKeys.clear()
            _artistPhotos.value = emptyMap()
        }
    }

    private suspend fun persistIndexAndRefreshState(entries: Map<String, ArtistIndexEntry>) {
        indexMutex.withLock {
            persistIndexUnlocked(entries)
        }
    }

    private fun persistIndexUnlocked(entries: Map<String, ArtistIndexEntry>) {
        val root = JSONObject().apply {
            put("schemaVersion", 1)
            put("updatedAt", System.currentTimeMillis())
            val artistsObj = JSONObject()
            entries.values.forEach { entry ->
                artistsObj.put(
                    entry.key,
                    JSONObject().apply {
                        put("name", entry.name)
                        put("file", entry.file)
                        if (entry.source.isNotBlank()) put("source", entry.source)
                        if (entry.sourceUrl.isNotBlank()) put("sourceUrl", entry.sourceUrl)
                    },
                )
            }
            put("artists", artistsObj)
        }
        writeAtomic(localIndexFile, root.toString(2).toByteArray(Charsets.UTF_8))

        val resolved = linkedMapOf<String, String>()
        entries.values.forEach { entry ->
            val f = File(artistsDir, entry.file)
            if (f.exists() && f.length() > 0L) {
                resolved[entry.key] = f.absolutePath
            }
        }
        _artistPhotos.value = resolved
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            runCatching { tmp.delete() }
        }
    }

    companion object {
        private const val ARTISTS_DIR_NAME = "artists"
        private const val INDEX_FILE_NAME = "index.json"
        private const val DEEZER_SEARCH_ARTIST_URL = "https://api.deezer.com/search/artist"
        private const val DEEZER_EMPTY_MD5 = "d41d8cd98f00b204e9800998ecf8427e"

        fun normalizeArtistKey(name: String): String =
            name.trim().lowercase().replace(Regex("\\s+"), " ")

        fun slugifyArtistName(name: String): String {
            val base = name.trim().lowercase()
                .replace(Regex("[^a-z0-9\\u0400-\\u04ff]+"), "_")
                .trim('_')
                .take(48)
            val hash = Integer.toHexString(name.trim().lowercase().hashCode())
            return if (base.isNotBlank()) "${base}_$hash" else "artist_$hash"
        }

        fun sanitizeFileName(raw: String): String? {
            val trimmed = raw.trim().substringAfterLast('/').substringAfterLast('\\')
            if (trimmed.isBlank() || trimmed == "." || trimmed == ".." || trimmed.contains("..")) return null
            return trimmed
        }

        /**
         * Parses `Music/_app/artists/index.json` into a list of valid [ArtistIndexEntry] items.
         */
        fun parseArtistIndexJson(rawJson: String): List<ArtistIndexEntry> {
            val doc = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
            val artistsObj = doc.optJSONObject("artists") ?: return emptyList()
            val result = mutableListOf<ArtistIndexEntry>()
            val keys = artistsObj.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val obj = artistsObj.optJSONObject(rawKey) ?: continue
                val file = sanitizeFileName(obj.optString("file", "")) ?: continue
                val name = obj.optString("name", "").ifBlank { rawKey }
                val key = normalizeArtistKey(rawKey.ifBlank { name })
                if (key.isBlank()) continue
                result.add(
                    ArtistIndexEntry(
                        key = key,
                        name = name,
                        file = file,
                        source = obj.optString("source", ""),
                        sourceUrl = obj.optString("sourceUrl", ""),
                    ),
                )
            }
            return result
        }

        /**
         * Rejects Deezer's blank silhouette placeholder URLs (empty hash segment or MD5 of empty string).
         */
        fun isDeezerPlaceholderUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return true
            val lower = url.trim().lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return true
            return lower.contains("/images/artist//") || lower.contains(DEEZER_EMPTY_MD5)
        }

        /**
         * Picks the best portrait URL (`picture_big` preferred) for [targetArtistName] from Deezer search JSON,
         * validating artist name match and rejecting empty placeholder URLs.
         */
        fun selectBestDeezerArtistPhoto(targetArtistName: String, responseJson: String): String? {
            val doc = runCatching { JSONObject(responseJson) }.getOrNull() ?: return null
            val data = doc.optJSONArray("data") ?: return null
            val targetNorm = normalizeForMatch(targetArtistName)
            if (targetNorm.isBlank()) return null

            var exactMatchUrl: String? = null
            var relaxedMatchUrl: String? = null

            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val candidateName = item.optString("name", "")
                val candidateNorm = normalizeForMatch(candidateName)
                if (candidateNorm.isBlank()) continue

                val url = listOf(
                    item.optString("picture_big", ""),
                    item.optString("picture_xl", ""),
                    item.optString("picture_medium", ""),
                ).firstOrNull { !isDeezerPlaceholderUrl(it) } ?: continue

                if (candidateNorm == targetNorm) {
                    exactMatchUrl = url
                    break
                }
                if (relaxedMatchUrl == null &&
                    (candidateNorm.contains(targetNorm) || targetNorm.contains(candidateNorm))
                ) {
                    relaxedMatchUrl = url
                }
            }

            return exactMatchUrl ?: relaxedMatchUrl
        }

        private fun normalizeForMatch(value: String): String =
            value.trim().lowercase()
                .replace(Regex("[^a-z0-9\\u0400-\\u04ff]+"), "")
    }
}
