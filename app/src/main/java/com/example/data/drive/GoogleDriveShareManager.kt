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
import java.util.concurrent.atomic.AtomicInteger

enum class SharedCollectionKind(val wireValue: String, val badgeLabel: String) {
    PLAYLIST("playlist", "Shared Playlist"),
    ALBUM("album", "Shared Album"),
    TRACK("track", "Shared Track"),
    ;

    companion object {
        fun fromWire(raw: String): SharedCollectionKind = when {
            raw.equals("album", ignoreCase = true) -> ALBUM
            raw.equals("track", ignoreCase = true) -> TRACK
            else -> PLAYLIST
        }
    }
}

sealed interface ParsedShareLink {
    val driveId: String

    data class DriveFile(val fileId: String) : ParsedShareLink {
        override val driveId: String get() = fileId
    }

    data class DriveFolder(val folderId: String) : ParsedShareLink {
        override val driveId: String get() = folderId
    }

    data class LegacyManifest(val manifestFileId: String) : ParsedShareLink {
        override val driveId: String get() = manifestFileId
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
 * Handles direct Google Drive sharing & importing for tracks, albums, and playlists:
 * - Single Drive track: grants `anyone/reader` and produces a direct `drive.google.com/file/d/<id>/view?usp=sharing` link.
 * - Album: if all cloud tracks live in one Drive folder, shares that folder directly (zero copies);
 *   otherwise creates/reuses `Music/_app/shares/<AlbumName>/` with copies (<= 20) or shortcuts (> 20) + `_playlist.mona.json`.
 * - Playlist / Liked Songs: creates/reuses `Music/_app/shares/<Name>/` with copies (<= 20) or shortcuts (> 20)
 *   + `_playlist.mona.json` and shares its direct `drive.google.com/drive/folders/<id>?usp=sharing` link.
 * - Recipient: opens Drive file links, Drive folder links (requiring Drive sign-in), or legacy `mona://share?manifest=...` links.
 */
class GoogleDriveShareManager(
    private val apiClient: GoogleDriveApiClient,
    private val trackDao: TrackDao,
    private val playlistDao: PlaylistDao,
) {
    /**
     * Grants `anyone/reader` on a single Google Drive track and returns a direct Google Drive file link
     * plus localized 4-step "Add to Mona" Drive shortcut instructions.
     */
    suspend fun publishSingleTrackShare(
        track: TrackEntity,
        instructionsBlock: String? = null,
    ): PublishedShareResult = withContext(Dispatchers.IO) {
        val fileId = track.driveFileId?.trim()
            ?.takeIf { track.sourceType == TrackEntity.SOURCE_GDRIVE && GoogleDriveApiClient.isValidDriveFileId(it) }
            ?: throw IllegalStateException("This track is not synced to Google Drive.")

        when (val perm = apiClient.grantAnyoneReaderPermission(fileId)) {
            DrivePermissionResult.Granted -> Unit
            DrivePermissionResult.ScopeUpgradeRequired -> throw DriveScopeUpgradeException()
            is DrivePermissionResult.Failed -> throw IllegalStateException("Could not share file (${perm.message}).")
        }

        val webLink = "https://drive.google.com/file/d/$fileId/view?usp=sharing"
        val header = buildString {
            if (track.artist.isNotBlank() && !track.artist.equals("Unknown Artist", ignoreCase = true)) {
                append(track.artist.trim())
                append(" — ")
            }
            append(track.title.ifBlank { track.fileName })
        }
        val shareMessage = formatShareMessage(header, webLink, instructionsBlock)

        PublishedShareResult(
            manifestFileId = fileId,
            deepLink = webLink,
            webLink = webLink,
            shareMessage = shareMessage,
            sharedTrackCount = 1,
            skippedLocalCount = 0,
        )
    }

    suspend fun publishCollectionShare(
        kind: SharedCollectionKind,
        name: String,
        description: String,
        tracks: List<TrackEntity>,
        rootFolderId: String,
        instructionsBlock: String? = null,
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

        val safeDisplayName = name.trim().ifBlank {
            if (kind == SharedCollectionKind.ALBUM) "Shared Album" else "Shared Playlist"
        }

        // Fast path for Albums: if all cloud tracks sit in ONE Drive folder, share that folder directly (zero copies!)
        if (kind == SharedCollectionKind.ALBUM) {
            val commonParentFolderId = resolveCommonAlbumParentFolder(cloudTracks)
            if (commonParentFolderId != null) {
                onProgress(0, 1)
                when (val perm = apiClient.grantAnyoneReaderPermission(commonParentFolderId)) {
                    DrivePermissionResult.Granted -> Unit
                    DrivePermissionResult.ScopeUpgradeRequired -> throw DriveScopeUpgradeException()
                    is DrivePermissionResult.Failed -> throw IllegalStateException("Could not make album folder public (${perm.message}).")
                }
                onProgress(1, 1)

                val webLink = "https://drive.google.com/drive/folders/$commonParentFolderId?usp=sharing"
                val albumArtist = description.trim().takeIf {
                    it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true)
                }
                val titleLine = if (albumArtist != null) {
                    "Album: $safeDisplayName — $albumArtist"
                } else {
                    "Album: $safeDisplayName (${cloudTracks.size} ${if (cloudTracks.size == 1) "track" else "tracks"})"
                }
                return@withContext PublishedShareResult(
                    manifestFileId = commonParentFolderId,
                    deepLink = webLink,
                    webLink = webLink,
                    shareMessage = formatShareMessage(titleLine, webLink, instructionsBlock),
                    sharedTrackCount = cloudTracks.size,
                    skippedLocalCount = skippedLocalCount,
                )
            }
        }

        // Playlist / Liked Songs / scattered Album: create or reuse Music/_app/shares/<Name>/
        val safeFolderName = sanitizePathSegment(safeDisplayName, "Shared Collection")
        val shareFolderId = apiClient.ensureSharesSubfolder(
            rootFolderId = rootFolderId,
            folderName = safeFolderName,
        ) ?: throw IllegalStateException("Could not create shared folder in Google Drive.")

        when (val perm = apiClient.grantAnyoneReaderPermission(shareFolderId)) {
            DrivePermissionResult.Granted -> Unit
            DrivePermissionResult.ScopeUpgradeRequired -> throw DriveScopeUpgradeException()
            is DrivePermissionResult.Failed -> throw IllegalStateException("Could not make share folder public (${perm.message}).")
        }

        val existingChildren = runCatching { apiClient.listFolderItems(shareFolderId) }.getOrDefault(emptyList())
        val existingNamesLower = existingChildren.map { it.name.lowercase(Locale.ROOT) }.toHashSet()
        val existingShortcutTargets = existingChildren.mapNotNull { it.shortcutTargetId }.toHashSet()

        val useCopies = cloudTracks.size <= DIRECT_COPY_TRACK_LIMIT
        val total = cloudTracks.size
        onProgress(0, total)

        val semaphore = Semaphore(permits = 4)
        val processed = AtomicInteger(0)
        var scopeUpgradeNeeded = false

        coroutineScope {
            cloudTracks.mapIndexed { idx, track ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        if (scopeUpgradeNeeded) return@withPermit
                        val sourceId = track.driveFileId!!
                        val permRes = apiClient.grantAnyoneReaderPermission(sourceId)
                        if (permRes is DrivePermissionResult.ScopeUpgradeRequired) {
                            scopeUpgradeNeeded = true
                            return@withPermit
                        }

                        val baseName = sanitizeFileName(
                            track.fileName.ifBlank { "${track.title}.${extensionForFormat(track.format)}" },
                        )
                        val numberedName = String.format(Locale.US, "%02d - %s", idx + 1, baseName)
                        val alreadyPresent = existingShortcutTargets.contains(sourceId) ||
                            existingNamesLower.contains(numberedName.lowercase(Locale.ROOT)) ||
                            existingNamesLower.contains(baseName.lowercase(Locale.ROOT))

                        if (!alreadyPresent) {
                            try {
                                if (useCopies) {
                                    apiClient.copyFileToFolder(
                                        sourceFileId = sourceId,
                                        targetParentId = shareFolderId,
                                        fileName = numberedName,
                                    )
                                } else {
                                    apiClient.createShortcutToFolder(
                                        targetFileId = sourceId,
                                        targetParentId = shareFolderId,
                                        shortcutName = numberedName,
                                    )
                                }
                            } catch (e: DriveScopeUpgradeException) {
                                scopeUpgradeNeeded = true
                                return@withPermit
                            }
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

        // Write _playlist.mona.json inside the shared folder so Mona preserves exact order & metadata
        val manifestJson = buildManifestJson(
            kind = kind,
            name = safeDisplayName,
            description = description,
            tracks = cloudTracks,
        )
        val manifestFileId = apiClient.upsertJsonInFolder(
            parentFolderId = shareFolderId,
            fileName = GoogleDriveApiClient.PLAYLIST_MANIFEST_FILE_NAME,
            jsonContent = manifestJson,
        )
        if (!manifestFileId.isNullOrBlank()) {
            when (apiClient.grantAnyoneReaderPermission(manifestFileId)) {
                DrivePermissionResult.ScopeUpgradeRequired -> throw DriveScopeUpgradeException()
                else -> Unit
            }
        }

        val webLink = "https://drive.google.com/drive/folders/$shareFolderId?usp=sharing"
        val prefix = if (kind == SharedCollectionKind.ALBUM) "Album" else "Playlist"
        val trackWord = if (cloudTracks.size == 1) "track" else "tracks"
        val headerLine = "$prefix: $safeDisplayName (${cloudTracks.size} $trackWord)"
        val shareMessage = formatShareMessage(headerLine, webLink, instructionsBlock)

        PublishedShareResult(
            manifestFileId = shareFolderId,
            deepLink = webLink,
            webLink = webLink,
            shareMessage = shareMessage,
            sharedTrackCount = cloudTracks.size,
            skippedLocalCount = skippedLocalCount,
        )
    }

    private suspend fun resolveCommonAlbumParentFolder(cloudTracks: List<TrackEntity>): String? {
        val parentIds = HashSet<String>()
        for (track in cloudTracks) {
            val knownParent = track.driveParentFolderId?.trim()
                ?.takeIf { GoogleDriveApiClient.isValidDriveFileId(it) }
            val resolvedParent = knownParent ?: track.driveFileId?.let { id ->
                apiClient.getFileMetadata(id)?.parents?.firstOrNull()
                    ?.takeIf { GoogleDriveApiClient.isValidDriveFileId(it) }
            }
            if (resolvedParent.isNullOrBlank()) return null
            parentIds.add(resolvedParent)
            if (parentIds.size > 1) return null
        }
        return parentIds.singleOrNull()
    }

    private fun buildManifestJson(
        kind: SharedCollectionKind,
        name: String,
        description: String,
        tracks: List<TrackEntity>,
    ): String {
        val itemsArray = JSONArray()
        tracks.forEachIndexed { index, track ->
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
        return JSONObject().apply {
            put("schemaVersion", 1)
            put("kind", kind.wireValue)
            put("name", name.ifBlank { "Shared Collection" })
            put("description", description.ifBlank { "Shared from Mona" })
            put("createdAt", formatIsoUtcNow())
            put("items", itemsArray)
        }.toString(2)
    }

    /**
     * Resolves any supported share link (Google Drive file, Google Drive folder, or legacy `mona://share`)
     * into a playable & saveable [SharedCollectionManifest].
     */
    suspend fun fetchSharedCollection(
        link: ParsedShareLink,
        isDriveConnected: Boolean,
    ): SharedCollectionManifest = withContext(Dispatchers.IO) {
        when (link) {
            is ParsedShareLink.LegacyManifest -> fetchSharedManifest(
                manifestFileId = link.manifestFileId,
                preferAuthenticatedDrive = isDriveConnected,
            )

            is ParsedShareLink.DriveFolder -> fetchSharedDriveFolder(
                folderId = link.folderId,
                isDriveConnected = isDriveConnected,
            )

            is ParsedShareLink.DriveFile -> fetchSharedDriveFile(
                fileId = link.fileId,
                isDriveConnected = isDriveConnected,
            )
        }
    }

    private suspend fun fetchSharedDriveFile(
        fileId: String,
        isDriveConnected: Boolean,
    ): SharedCollectionManifest {
        val cleanId = fileId.trim()
        if (!GoogleDriveApiClient.isValidDriveFileId(cleanId)) {
            throw IllegalArgumentException("Invalid Google Drive file link")
        }

        if (isDriveConnected) {
            val meta = apiClient.getFileMetadata(cleanId)
            if (meta != null) {
                if (meta.mimeType == GoogleDriveApiClient.FOLDER_MIME) {
                    return fetchSharedDriveFolder(cleanId, isDriveConnected = true)
                }
                if (meta.name.endsWith(".json", ignoreCase = true) ||
                    meta.mimeType.equals("application/json", ignoreCase = true)
                ) {
                    return fetchSharedManifest(cleanId, preferAuthenticatedDrive = true)
                }
                val resolvedId = meta.shortcutTargetId ?: meta.id
                val resolvedMime = (meta.shortcutTargetMimeType ?: meta.mimeType).ifBlank { "audio/mpeg" }
                val fileName = sanitizeFileName(meta.name.ifBlank { "Shared Track.${extensionForMime(resolvedMime)}" })
                val (parsedArtist, parsedTitle) = AudioMetadataParser.parseFileNameMetadata(fileName)
                val title = parsedTitle.ifBlank { fileName.substringBeforeLast('.') }
                val artist = parsedArtist?.takeIf { it.isNotBlank() } ?: "Unknown Artist"

                return SharedCollectionManifest(
                    manifestFileId = resolvedId,
                    schemaVersion = 1,
                    kind = SharedCollectionKind.TRACK,
                    name = title,
                    description = artist,
                    createdAt = formatIsoUtcNow(),
                    items = listOf(
                        SharedCollectionItem(
                            position = 1,
                            monaId = null,
                            sourceFileId = resolvedId,
                            fileName = fileName,
                            relativePath = null,
                            title = title,
                            artist = artist,
                            album = "Shared Track",
                            year = null,
                            durationMs = 0L,
                            mimeType = resolvedMime,
                        ),
                    ),
                )
            }
        }

        // Unauthenticated fallback for single direct file links: allow immediate public streaming
        return SharedCollectionManifest(
            manifestFileId = cleanId,
            schemaVersion = 1,
            kind = SharedCollectionKind.TRACK,
            name = "Shared Audio Track",
            description = "Google Drive",
            createdAt = formatIsoUtcNow(),
            items = listOf(
                SharedCollectionItem(
                    position = 1,
                    monaId = null,
                    sourceFileId = cleanId,
                    fileName = "shared_track.m4a",
                    relativePath = null,
                    title = "Shared Audio Track",
                    artist = "Google Drive",
                    album = "Shared Track",
                    year = null,
                    durationMs = 0L,
                    mimeType = "audio/mp4",
                ),
            ),
        )
    }

    private suspend fun fetchSharedDriveFolder(
        folderId: String,
        isDriveConnected: Boolean,
    ): SharedCollectionManifest {
        val cleanId = folderId.trim()
        if (!GoogleDriveApiClient.isValidDriveFileId(cleanId)) {
            throw IllegalArgumentException("Invalid Google Drive folder link")
        }
        if (!isDriveConnected) {
            throw IllegalStateException("Sign in to Google Drive in Settings to open shared folder links.")
        }

        val folderMeta = apiClient.getFileMetadata(cleanId)
        val folderName = folderMeta?.name?.trim()?.takeIf { it.isNotBlank() } ?: "Shared Folder"
        val children = apiClient.listFolderItems(cleanId)

        // If _playlist.mona.json exists inside the shared folder, use it for exact track order and metadata
        val playlistManifestFile = children.firstOrNull {
            it.name.equals(GoogleDriveApiClient.PLAYLIST_MANIFEST_FILE_NAME, ignoreCase = true)
        }
        if (playlistManifestFile != null) {
            val loaded = runCatching {
                fetchSharedManifest(playlistManifestFile.id, preferAuthenticatedDrive = true)
            }.getOrNull()
            if (loaded != null) return loaded
        }

        // Otherwise build tracks from audio files and audio shortcuts in the folder
        val audioEntries = children.mapNotNull { entry ->
            val isShortcut = entry.mimeType == GoogleDriveApiClient.SHORTCUT_MIME_TYPE
            val effectiveId = if (isShortcut) entry.shortcutTargetId else entry.id
            val effectiveMime = if (isShortcut) (entry.shortcutTargetMimeType ?: entry.mimeType) else entry.mimeType
            if (effectiveId.isNullOrBlank() || !GoogleDriveApiClient.isValidDriveFileId(effectiveId)) return@mapNotNull null
            if (effectiveMime == GoogleDriveApiClient.FOLDER_MIME) return@mapNotNull null
            if (!AudioMetadataParser.isSupportedAudioFile(entry.name, effectiveMime)) return@mapNotNull null
            Triple(effectiveId, entry.name, effectiveMime)
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.second })

        if (audioEntries.isEmpty()) {
            throw IllegalStateException("No playable audio files found in this Google Drive folder.")
        }

        val items = audioEntries.mapIndexed { idx, (effectiveId, rawName, effectiveMime) ->
            val safeName = sanitizeFileName(rawName)
            val (parsedArtist, parsedTitle) = AudioMetadataParser.parseFileNameMetadata(safeName)
            SharedCollectionItem(
                position = idx + 1,
                monaId = null,
                sourceFileId = effectiveId,
                fileName = safeName,
                relativePath = null,
                title = parsedTitle.ifBlank { safeName.substringBeforeLast('.') },
                artist = parsedArtist?.takeIf { it.isNotBlank() } ?: "Unknown Artist",
                album = folderName,
                year = null,
                durationMs = 0L,
                mimeType = effectiveMime.ifBlank { "audio/mpeg" },
            )
        }

        return SharedCollectionManifest(
            manifestFileId = cleanId,
            schemaVersion = 1,
            kind = SharedCollectionKind.ALBUM,
            name = folderName,
            description = "Shared Google Drive folder",
            createdAt = formatIsoUtcNow(),
            items = items,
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
        const val DIRECT_COPY_TRACK_LIMIT = 20

        fun formatShareMessage(
            header: String,
            webLink: String,
            instructionsBlock: String? = null,
        ): String {
            val cleanInstructions = instructionsBlock?.trim().orEmpty()
            return if (cleanInstructions.isNotEmpty()) {
                "$header\n$webLink\n\n$cleanInstructions"
            } else {
                "$header\n$webLink"
            }
        }

        private val DRIVE_FOLDER_REGEX = Regex(
            """https?://drive\.google\.com/drive(?:/u/\d+)?/folders/([A-Za-z0-9_-]{10,128})""",
            RegexOption.IGNORE_CASE,
        )
        private val DRIVE_FILE_REGEX = Regex(
            """https?://drive\.google\.com/file/d/([A-Za-z0-9_-]{10,128})""",
            RegexOption.IGNORE_CASE,
        )
        private val DRIVE_OPEN_ID_REGEX = Regex(
            """https?://drive\.google\.com/(?:open|uc)\?[^\s]*?id=([A-Za-z0-9_-]{10,128})""",
            RegexOption.IGNORE_CASE,
        )
        private val DEEP_LINK_REGEX = Regex(
            """mona://share\?[^\s]*?manifest=([A-Za-z0-9_-]{10,128})""",
            RegexOption.IGNORE_CASE,
        )
        private val WEB_LINK_REGEX = Regex(
            """https?://ookutoimasu\.github\.io/mona/share\?[^\s]*?(?:id|manifest)=([A-Za-z0-9_-]{10,128})""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Parses a shared link into a structured [ParsedShareLink]:
         * - `https://drive.google.com/drive/folders/<id>...` -> [ParsedShareLink.DriveFolder]
         * - `https://drive.google.com/file/d/<id>/...` or `drive.google.com/open?id=<id>` -> [ParsedShareLink.DriveFile]
         * - Legacy `mona://share?manifest=<id>` or `ookutoimasu.github.io/mona/share?id=<id>` -> [ParsedShareLink.LegacyManifest]
         * - Raw Drive ID -> [ParsedShareLink.LegacyManifest]
         */
        fun parseShareLink(rawInput: String): ParsedShareLink? {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return null

            DRIVE_FOLDER_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                if (GoogleDriveApiClient.isValidDriveFileId(id)) return ParsedShareLink.DriveFolder(id)
            }
            DRIVE_FILE_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                if (GoogleDriveApiClient.isValidDriveFileId(id)) return ParsedShareLink.DriveFile(id)
            }
            DRIVE_OPEN_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                if (GoogleDriveApiClient.isValidDriveFileId(id)) return ParsedShareLink.DriveFile(id)
            }
            DEEP_LINK_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                if (GoogleDriveApiClient.isValidDriveFileId(id)) return ParsedShareLink.LegacyManifest(id)
            }
            WEB_LINK_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                if (GoogleDriveApiClient.isValidDriveFileId(id)) return ParsedShareLink.LegacyManifest(id)
            }
            if (GoogleDriveApiClient.isValidDriveFileId(trimmed)) {
                return ParsedShareLink.LegacyManifest(trimmed)
            }
            return null
        }

        /**
         * Backward-compatible ID extractor supporting Drive links, `mona://share?manifest=...`,
         * legacy web links, or raw Drive IDs.
         */
        fun parseShareManifestId(rawInput: String): String? = parseShareLink(rawInput)?.driveId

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
