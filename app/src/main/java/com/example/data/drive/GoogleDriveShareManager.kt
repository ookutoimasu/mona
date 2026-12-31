package com.example.data.drive

import com.example.data.db.PlaylistDao
import com.example.data.db.PlaylistEntity
import com.example.data.db.TrackDao
import com.example.data.db.TrackEntity
import com.example.data.importer.AudioMetadataParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

enum class SharedCollectionKind(val wireValue: String, val badgeLabel: String) {
    PLAYLIST("playlist", "Shared Playlist"),
    ALBUM("album", "Shared Album"),
    ;

    companion object {
        fun fromWire(raw: String): SharedCollectionKind =
            if (raw.equals("album", ignoreCase = true)) ALBUM else PLAYLIST
    }
}

data class SharedCollectionItem(
    val position: Int,
    val monaId: String?,
    val sourceFileId: String,
    val fileName: String,
    val relativePath: String?,
    val title: String,
    val artist: String,
    val album: String,
    val year: Int?,
    val durationMs: Long,
    val mimeType: String,
)

data class SharedCollectionManifest(
    val manifestFileId: String,
    val schemaVersion: Int,
    val kind: SharedCollectionKind,
    val name: String,
    val description: String,
    val createdAt: String,
    val items: List<SharedCollectionItem>,
)

data class PublishedShareResult(
    val manifestFileId: String,
    val deepLink: String,
    val webLink: String,
    val shareMessage: String,
    val sharedTrackCount: Int,
    val skippedLocalCount: Int,
)

data class SaveSharedCollectionResult(
    val copiedCount: Int,
    val reusedCount: Int,
    val failedCount: Int,
    val createdPlaylistId: String?,
    val collectionName: String,
    val kind: SharedCollectionKind,
)

/**
 * Handles Google Drive playlist & album sharing:
 * - Sender: grants `anyone/reader` on cloud tracks in batches, writes `Music/_app/shares/share-*.mona.json`,
 *   grants `anyone/reader` on the manifest, and produces `mona://share?manifest=...` + web links.
 * - Recipient: fetches manifest (authenticated Drive API or public download), builds ephemeral streamable
 *   tracks for "Listen now", or server-side copies tracks via `POST /files/{id}/copy` with deduplication.
 */
class GoogleDriveShareManager(
    private val apiClient: GoogleDriveApiClient,
    private val trackDao: TrackDao,
    private val playlistDao: PlaylistDao,
) {
    suspend fun publishCollectionShare(
        kind: SharedCollectionKind,
        name: String,
        description: String,
        tracks: List<TrackEntity>,
        rootFolderId: String,
        onProgress: (processed: Int, total: Int) -> Unit,
    ): PublishedShareResult = withContext(Dispatchers.IO) {
        val cloudTracks = tracks.filter { t ->
            t.sourceType == TrackEntity.SOURCE_GDRIVE &&
                !t.driveFileId.isNullOrBlank() &&
                GoogleDriveApiClient.isValidDriveFileId(t.driveFileId)
        }
        val skippedLocalCount = (tracks.size - cloudTracks.size).coerceAtLeast(0)
        if (cloudTracks.isEmpty()) {
            throw IllegalStateException("Only Google Drive tracks can be shared. Sync this collection to Google Drive first.")
        }

        val total = cloudTracks.size
        onProgress(0, total)

        val semaphore = Semaphore(permits = 4)
        val processed = AtomicInteger(0)
        var scopeUpgradeNeeded = false

        coroutineScope {
            cloudTracks.map { track ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        if (scopeUpgradeNeeded) return@withPermit
                        val result = apiClient.grantAnyoneReaderPermission(track.driveFileId!!)
                        if (result is DrivePermissionResult.ScopeUpgradeRequired) {
                            scopeUpgradeNeeded = true
                        }
                        val count = processed.incrementAndGet()
                        onProgress(count, total)
                    }
                }
            }.awaitAll()
        }

        if (scopeUpgradeNeeded) {
            throw DriveScopeUpgradeException()
        }

        val isoCreatedAt = formatIsoUtcNow()
        val itemsArray = JSONArray()
        cloudTracks.forEachIndexed { index, track ->
            itemsArray.put(
                JSONObject().apply {
                    put("position", index + 1)
                    if (!track.monaId.isNullOrBlank()) put("monaId", track.monaId) else put("monaId", JSONObject.NULL)
                    put("sourceFileId", track.driveFileId)
                    put("fileName", sanitizeFileName(track.fileName.ifBlank { "${track.title}.${extensionForFormat(track.format)}" }))
                    if (!track.driveRelativePath.isNullOrBlank()) {
                        put("relativePath", track.driveRelativePath)
                    } else {
                        put("relativePath", JSONObject.NULL)
                    }
                    put("title", track.title)
                    put("artist", track.artist)
                    put("album", track.album)
                    if (track.year != null) put("year", track.year) else put("year", JSONObject.NULL)
                    put("durationMs", track.durationMs)
                    put("mimeType", mimeTypeForFormat(track.format))
                },
            )
        }

        val manifestJson = JSONObject().apply {
            put("schemaVersion", 1)
            put("kind", kind.wireValue)
            put("name", name.ifBlank { "Shared Collection" })
            put("description", description.ifBlank { "Shared from Mona" })
            put("createdAt", isoCreatedAt)
            put("items", itemsArray)
        }.toString(2)

        val slug = slugify(name)
        val shortId = UUID.randomUUID().toString().replace("-", "").take(8)
        val fileName = "share-$slug-$shortId.mona.json"

        val manifestFileId = apiClient.createAppShareManifest(
            rootFolderId = rootFolderId,
            fileName = fileName,
            jsonContent = manifestJson,
        ) ?: throw IllegalStateException("Could not save share manifest to Google Drive.")

        when (val perm = apiClient.grantAnyoneReaderPermission(manifestFileId)) {
            DrivePermissionResult.Granted -> Unit
            DrivePermissionResult.ScopeUpgradeRequired -> throw DriveScopeUpgradeException()
            is DrivePermissionResult.Failed -> throw IllegalStateException("Could not make share link public (${perm.message}).")
        }

        val deepLink = "mona://share?manifest=$manifestFileId"
        val webLink = "https://ookutoimasu.github.io/mona/share?id=$manifestFileId"
        val kindLabel = if (kind == SharedCollectionKind.ALBUM) "album" else "playlist"
        val shareMessage = buildString {
            append("Listen to \"$name\" ($kindLabel · ${cloudTracks.size} tracks) in Mona:\n")
            append("$webLink\n")
            append("Open directly in app: $deepLink")
        }

        PublishedShareResult(
            manifestFileId = manifestFileId,
            deepLink = deepLink,
            webLink = webLink,
            shareMessage = shareMessage,
            sharedTrackCount = cloudTracks.size,
            skippedLocalCount = skippedLocalCount,
        )
    }

    suspend fun fetchSharedManifest(
        manifestFileId: String,
        preferAuthenticatedDrive: Boolean,
    ): SharedCollectionManifest = withContext(Dispatchers.IO) {
        val cleanId = manifestFileId.trim()
        if (!GoogleDriveApiClient.isValidDriveFileId(cleanId)) {
            throw IllegalArgumentException("Invalid Mona share link")
        }

        val bytes: ByteArray? = if (preferAuthenticatedDrive) {
            apiClient.downloadSmallFileBytes(cleanId, maxBytes = MAX_MANIFEST_BYTES)
                ?: apiClient.downloadPublicDriveFileBytes(cleanId, maxBytes = MAX_MANIFEST_BYTES)
        } else {
            apiClient.downloadPublicDriveFileBytes(cleanId, maxBytes = MAX_MANIFEST_BYTES)
        }

        val rawText = bytes?.toString(Charsets.UTF_8)?.trim()
            ?: throw IllegalStateException("Could not download shared collection. Verify the link is public.")

        if (!rawText.startsWith("{")) {
            throw IllegalStateException("Shared link is not accessible or is no longer public.")
        }

        val doc = runCatching { JSONObject(rawText) }.getOrNull()
            ?: throw IllegalStateException("Invalid share manifest format.")

        val schemaVersion = doc.optInt("schemaVersion", 0)
        if (schemaVersion < 1) {
            throw IllegalStateException("Unsupported share manifest version.")
        }

        val kind = SharedCollectionKind.fromWire(doc.optString("kind", "playlist"))
        val name = doc.optString("name", "").trim().ifBlank { "Shared Collection" }
        val description = if (doc.isNull("description")) "" else doc.optString("description", "").trim()
        val createdAt = doc.optString("createdAt", "")

        val itemsArr = doc.optJSONArray("items") ?: JSONArray()
        val items = mutableListOf<SharedCollectionItem>()
        val limit = itemsArr.length().coerceAtMost(5000)

        for (i in 0 until limit) {
            val obj = itemsArr.optJSONObject(i) ?: continue
            val sourceId = obj.optString("sourceFileId", "").trim()
            if (!GoogleDriveApiClient.isValidDriveFileId(sourceId)) continue

            val title = obj.optString("title", "").trim().ifBlank { "Unknown Track" }
            val artist = obj.optString("artist", "").trim().ifBlank { "Unknown Artist" }
            val album = obj.optString("album", "").trim().ifBlank { name }
            val mimeType = obj.optString("mimeType", "audio/mp4").trim().ifBlank { "audio/mp4" }
            val rawFileName = obj.optString("fileName", "").trim()
                .ifBlank { "$title.${extensionForMime(mimeType)}" }

            items.add(
                SharedCollectionItem(
                    position = obj.optInt("position", i + 1),
                    monaId = if (obj.isNull("monaId")) null else obj.optString("monaId", "").trim().takeIf { it.isNotBlank() },
                    sourceFileId = sourceId,
                    fileName = sanitizeFileName(rawFileName),
                    relativePath = if (obj.isNull("relativePath")) null else {
                        obj.optString("relativePath", "").trim().takeIf { it.isNotBlank() }
                    },
                    title = title,
                    artist = artist,
                    album = album,
                    year = if (obj.isNull("year")) null else obj.optInt("year", 0).takeIf { it > 0 },
                    durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                    mimeType = mimeType,
                ),
            )
        }

        if (items.isEmpty()) {
            throw IllegalStateException("This shared link does not contain any playable tracks.")
        }

        SharedCollectionManifest(
            manifestFileId = cleanId,
            schemaVersion = schemaVersion,
            kind = kind,
            name = name,
            description = description,
            createdAt = createdAt,
            items = items.sortedBy { it.position },
        )
    }

    /**
     * Builds ephemeral streamable [TrackEntity] objects for instant "Listen now" playback
     * without copying files to Google Drive or inserting into Room.
     */
    fun buildEphemeralStreamTracks(
        manifest: SharedCollectionManifest,
        useAuthenticatedDriveStream: Boolean,
    ): List<TrackEntity> {
        return manifest.items.mapIndexed { idx, item ->
            val format = AudioMetadataParser.formatFromFileName(item.fileName)
            val streamUrl = if (useAuthenticatedDriveStream) {
                "https://www.googleapis.com/drive/v3/files/${item.sourceFileId}?alt=media"
            } else {
                "https://drive.google.com/uc?export=download&id=${item.sourceFileId}"
            }
            TrackEntity(
                id = "shared_${manifest.manifestFileId}_${idx}_${item.sourceFileId}",
                title = item.title,
                artist = item.artist,
                album = item.album,
                albumArtist = item.artist,
                trackNumber = item.position,
                year = item.year,
                durationMs = item.durationMs,
                format = format,
                sourceUri = streamUrl,
                folderName = manifest.name,
                fileName = item.fileName,
                isOffline = false,
                sourceType = if (useAuthenticatedDriveStream) TrackEntity.SOURCE_GDRIVE else TrackEntity.SOURCE_SHARED,
                driveFileId = item.sourceFileId,
                downloadState = TrackEntity.DOWNLOAD_NONE,
                monaId = item.monaId,
                driveRelativePath = item.relativePath,
            )
        }
    }

    /**
     * Server-side copies tracks from [manifest] into the recipient's Google Drive under
     * `Music/<Artist>/<Year> - <Album>/<fileName>`, skipping tracks already present in Room.
     */
    suspend fun saveSharedCollectionToDrive(
        manifest: SharedCollectionManifest,
        rootFolderId: String,
        onProgress: (processed: Int, total: Int) -> Unit,
    ): SaveSharedCollectionResult = withContext(Dispatchers.IO) {
        val existingTracks = trackDao.getAllSnapshot()
        val byMonaId = HashMap<String, TrackEntity>()
        val byRelativePath = HashMap<String, TrackEntity>()
        val byMetaTuple = HashMap<String, TrackEntity>()

        for (t in existingTracks) {
            t.monaId?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let {
                byMonaId.putIfAbsent(it, t)
            }
            t.driveRelativePath?.let { rel ->
                val norm = GoogleDriveSyncRepository.normalizeRelativePath(rel)
                if (norm.isNotEmpty()) byRelativePath.putIfAbsent(norm, t)
            }
            val metaKey = GoogleDriveSyncRepository.normalizeMetaKey(t.artist, t.title, t.album)
            if (metaKey.isNotEmpty()) byMetaTuple.putIfAbsent(metaKey, t)
        }

        val folderCache = HashMap<String, String>()
        val orderedTrackIds = LinkedHashSet<String>()
        val newTracksToInsert = mutableListOf<TrackEntity>()
        var copiedCount = 0
        var reusedCount = 0
        var failedCount = 0

        val total = manifest.items.size
        onProgress(0, total)

        for ((index, item) in manifest.items.withIndex()) {
            val duplicate: TrackEntity? =
                item.monaId?.let { byMonaId[it.lowercase(Locale.ROOT)] }
                    ?: item.relativePath?.let { byRelativePath[GoogleDriveSyncRepository.normalizeRelativePath(it)] }
                    ?: byMetaTuple[GoogleDriveSyncRepository.normalizeMetaKey(item.artist, item.title, item.album)]

            if (duplicate != null) {
                orderedTrackIds.add(duplicate.id)
                reusedCount++
                onProgress(index + 1, total)
                continue
            }

            val artistFolder = sanitizePathSegment(item.artist, "Unknown Artist")
            val albumFolder = buildAlbumFolderSegment(item.year, item.album)
            val safeFileName = sanitizeFileName(item.fileName)

            val artistFolderKey = "$rootFolderId/$artistFolder"
            val artistFolderId = folderCache[artistFolderKey]
                ?: apiClient.findOrCreateSubfolder(rootFolderId, artistFolder)?.also { folderCache[artistFolderKey] = it }

            val albumFolderKey = "$artistFolderKey/$albumFolder"
            val albumFolderId = if (artistFolderId != null) {
                folderCache[albumFolderKey]
                    ?: apiClient.findOrCreateSubfolder(artistFolderId, albumFolder)?.also { folderCache[albumFolderKey] = it }
            } else {
                null
            }

            val copied = if (albumFolderId != null) {
                apiClient.copyFileToFolder(
                    sourceFileId = item.sourceFileId,
                    targetParentId = albumFolderId,
                    fileName = safeFileName,
                )
            } else {
                null
            }

            if (copied != null) {
                val trackId = AudioMetadataParser.computeStableTrackId("gdrive:${copied.id}")
                val relPath = "$artistFolder/$albumFolder/$safeFileName"
                val format = AudioMetadataParser.formatFromFileName(safeFileName)
                val entity = TrackEntity(
                    id = trackId,
                    title = item.title,
                    artist = item.artist,
                    album = item.album,
                    albumArtist = item.artist,
                    trackNumber = item.position,
                    year = item.year,
                    durationMs = item.durationMs,
                    format = format,
                    sourceUri = "https://www.googleapis.com/drive/v3/files/${copied.id}?alt=media",
                    folderName = albumFolder,
                    fileName = safeFileName,
                    fileSizeBytes = copied.sizeBytes,
                    isOffline = false,
                    sourceType = TrackEntity.SOURCE_GDRIVE,
                    driveFileId = copied.id,
                    driveMd5 = copied.md5Checksum,
                    driveModifiedTime = copied.modifiedTime,
                    driveParentFolderId = albumFolderId,
                    downloadState = TrackEntity.DOWNLOAD_NONE,
                    addedAt = System.currentTimeMillis(),
                    monaId = item.monaId,
                    driveRelativePath = relPath,
                )
                newTracksToInsert.add(entity)
                orderedTrackIds.add(entity.id)
                entity.monaId?.lowercase(Locale.ROOT)?.let { byMonaId.putIfAbsent(it, entity) }
                byRelativePath.putIfAbsent(GoogleDriveSyncRepository.normalizeRelativePath(relPath), entity)
                byMetaTuple.putIfAbsent(GoogleDriveSyncRepository.normalizeMetaKey(entity.artist, entity.title, entity.album), entity)
                copiedCount++
            } else {
                failedCount++
            }

            onProgress(index + 1, total)
        }

        if (newTracksToInsert.isNotEmpty()) {
            trackDao.upsertAll(newTracksToInsert)
        }

        var createdPlaylistId: String? = null
        if (manifest.kind == SharedCollectionKind.PLAYLIST && orderedTrackIds.isNotEmpty()) {
            val externalSlug = "shared_${manifest.manifestFileId}"
            val existingPl = playlistDao.getPlaylistByExternalSlug(externalSlug)
            val playlistId = existingPl?.id
                ?: "pl_${AudioMetadataParser.computeStableTrackId("shared:${manifest.manifestFileId}")}"
            if (existingPl == null) {
                playlistDao.upsertPlaylist(
                    PlaylistEntity(
                        id = playlistId,
                        name = manifest.name,
                        description = manifest.description,
                        externalSlug = externalSlug,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            } else {
                playlistDao.updatePlaylistMeta(
                    playlistId = existingPl.id,
                    name = manifest.name,
                    description = manifest.description,
                    customCoverPath = existingPl.customCoverPath,
                )
            }
            playlistDao.replacePlaylistOrder(playlistId, orderedTrackIds.toList())
            createdPlaylistId = playlistId
        }

        SaveSharedCollectionResult(
            copiedCount = copiedCount,
            reusedCount = reusedCount,
            failedCount = failedCount,
            createdPlaylistId = createdPlaylistId,
            collectionName = manifest.name,
            kind = manifest.kind,
        )
    }

    companion object {
        private const val MAX_MANIFEST_BYTES = 4L * 1024L * 1024L

        private val DEEP_LINK_REGEX = Regex("""mona://share\?[^\s]*?manifest=([A-Za-z0-9_-]{10,128})""", RegexOption.IGNORE_CASE)
        private val WEB_LINK_REGEX = Regex("""https?://ookutoimasu\.github\.io/mona/share\?[^\s]*?(?:id|manifest)=([A-Za-z0-9_-]{10,128})""", RegexOption.IGNORE_CASE)

        /**
         * Extracts and validates a Google Drive manifest file ID from a `mona://share?manifest=...` deep link,
         * an `https://ookutoimasu.github.io/mona/share?id=...` web link, share-sheet text containing either,
         * or a raw Drive file ID.
         */
        fun parseShareManifestId(rawInput: String): String? {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return null

            DEEP_LINK_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                if (GoogleDriveApiClient.isValidDriveFileId(id)) return id
            }
            WEB_LINK_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                if (GoogleDriveApiClient.isValidDriveFileId(id)) return id
            }
            if (GoogleDriveApiClient.isValidDriveFileId(trimmed)) {
                return trimmed
            }
            return null
        }

        fun sanitizePathSegment(raw: String, fallback: String): String {
            val cleaned = raw
                .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
                .replace("..", "_")
                .trim()
                .trim('.')
            return if (cleaned.trim('_', '.', ' ').isEmpty()) fallback else cleaned.take(96)
        }

        fun sanitizeFileName(raw: String): String {
            val cleaned = raw
                .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
                .replace("..", "_")
                .trim()
                .trimStart('.')
            return if (cleaned.trim('_', '.', ' ').isEmpty()) "track.m4a" else cleaned.take(140)
        }

        private fun buildAlbumFolderSegment(year: Int?, album: String): String {
            val safeAlbum = sanitizePathSegment(album, "Unknown Album")
            return if (year != null && year in 1900..2100) {
                sanitizePathSegment("$year - $safeAlbum", safeAlbum)
            } else {
                safeAlbum
            }
        }

        private fun slugify(name: String): String {
            val ascii = name.lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
            return ascii.take(28).ifBlank { "mona" }
        }

        private fun formatIsoUtcNow(): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            return fmt.format(Date())
        }

        private fun extensionForFormat(format: String): String = when (format.uppercase(Locale.ROOT)) {
            "FLAC" -> "flac"
            "M4A" -> "m4a"
            "AAC" -> "aac"
            "OPUS" -> "opus"
            "OGG" -> "ogg"
            "WAV" -> "wav"
            "WEBM" -> "webm"
            "MKA" -> "mka"
            else -> "mp3"
        }

        private fun extensionForMime(mimeType: String): String = when (mimeType.lowercase(Locale.ROOT)) {
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/mp4", "audio/x-m4a" -> "m4a"
            "audio/aac" -> "aac"
            "audio/opus" -> "opus"
            "audio/ogg", "application/ogg" -> "ogg"
            "audio/wav", "audio/x-wav" -> "wav"
            "audio/webm" -> "webm"
            "audio/x-matroska", "audio/matroska" -> "mka"
            else -> "mp3"
        }

        private fun mimeTypeForFormat(format: String): String = when (format.uppercase(Locale.ROOT)) {
            "FLAC" -> "audio/flac"
            "M4A" -> "audio/mp4"
            "AAC" -> "audio/aac"
            "OPUS" -> "audio/opus"
            "OGG" -> "audio/ogg"
            "WAV" -> "audio/wav"
            "WEBM" -> "audio/webm"
            "MKA" -> "audio/x-matroska"
            else -> "audio/mpeg"
        }
    }
}
