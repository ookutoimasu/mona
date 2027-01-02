package com.example.data.drive

import com.example.data.importer.AudioMetadataParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class DriveFolderItem(
    val id: String,
    val name: String,
)

data class DriveAudioFile(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val md5Checksum: String?,
    val modifiedTime: String?,
    val parentFolderId: String,
    val folderName: String,
    val relativePath: String,
    val folderCoverFileId: String?,
    val siblingLrcFileId: String?,
)

data class DriveJsonFile(
    val id: String,
    val name: String,
    val modifiedTime: String? = null,
)

data class DriveCopiedFile(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val md5Checksum: String?,
    val modifiedTime: String?,
)

data class DriveFileMetadata(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val parents: List<String>,
    val shortcutTargetId: String?,
    val shortcutTargetMimeType: String?,
)

data class DriveRawEntry(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long = 0L,
    val md5Checksum: String? = null,
    val modifiedTime: String? = null,
    val shortcutTargetId: String? = null,
    val shortcutTargetMimeType: String? = null,
)

data class DriveScanResult(
    val audioFiles: List<DriveAudioFile>,
    val playlistManifestFiles: List<DriveJsonFile>,
    val folderNodes: List<DriveFolderNode> = emptyList(),
)

data class DriveChangesPageResult(
    val changes: List<DriveChangeItem>,
    val newStartPageToken: String,
)

data class DriveAppFileMeta(
    val id: String,
    val modifiedTime: String?,
)

class DriveChangeTokenExpiredException(
    message: String = "Google Drive changes page token expired",
) : IllegalStateException(message)

/**
 * Pure, testable parallel recursive Google Drive tree scanner supporting direct files, subfolders,
 * folder shortcuts, audio file shortcuts, nested shortcuts (depth <= 2), cycle protection,
 * deduplication by resolved target Drive file ID, `_playlist.mona.json` discovery, and
 * cached [DriveFolderNode] tree recording for incremental Changes API sync.
 */
object DriveShortcutTreeScanner {
    private const val MAX_FOLDER_DEPTH = 8
    private const val MAX_SHORTCUT_HOPS = 2
    private const val DEFAULT_MAX_CONCURRENCY = 10

    private val COVER_NAMES = setOf(
        "cover.jpg", "cover.jpeg", "cover.png",
        "folder.jpg", "folder.jpeg", "folder.png",
        "front.jpg", "front.jpeg", "front.png",
    )

    suspend fun scan(
        rootFolderId: String,
        rootFolderName: String,
        listChildren: suspend (folderId: String) -> List<DriveRawEntry>,
        fetchEntryById: suspend (fileId: String) -> DriveRawEntry?,
        onFolderScanning: (String) -> Unit = {},
        maxConcurrency: Int = DEFAULT_MAX_CONCURRENCY,
        initialRelPrefix: String = "",
        rootParentId: String? = null,
        rootIsExternalShortcut: Boolean = false,
    ): DriveScanResult {
        val discoveredAudio = mutableListOf<DriveAudioFile>()
        val discoveredManifests = mutableListOf<DriveJsonFile>()
        val discoveredFolders = LinkedHashMap<String, DriveFolderNode>()
        val visitedFolderIds = mutableSetOf<String>()
        val seenAudioIds = mutableSetOf<String>()
        val seenManifestIds = mutableSetOf<String>()
        val stateMutex = Mutex()
        val semaphore = Semaphore(permits = maxConcurrency.coerceIn(1, 16))

        suspend fun resolveShortcut(entry: DriveRawEntry): DriveRawEntry? {
            var current = entry
            val visitedShortcuts = mutableSetOf(entry.id)
            var hops = 0
            while (current.mimeType == GoogleDriveApiClient.SHORTCUT_MIME_TYPE && hops < MAX_SHORTCUT_HOPS) {
                val targetId = current.shortcutTargetId?.trim().orEmpty()
                if (targetId.isBlank() || !visitedShortcuts.add(targetId)) return null
                val targetMime = current.shortcutTargetMimeType?.trim().orEmpty()
                if (targetMime == GoogleDriveApiClient.FOLDER_MIME) {
                    return DriveRawEntry(
                        id = targetId,
                        name = current.name,
                        mimeType = GoogleDriveApiClient.FOLDER_MIME,
                    )
                }
                val fetched = runCatching {
                    semaphore.withPermit { fetchEntryById(targetId) }
                }.getOrNull() ?: return null
                current = fetched.copy(
                    name = fetched.name.ifBlank { current.name },
                )
                hops++
            }
            return if (current.mimeType == GoogleDriveApiClient.SHORTCUT_MIME_TYPE) null else current
        }

        suspend fun walk(
            folderId: String,
            folderName: String,
            parentId: String?,
            relPrefix: String,
            depth: Int,
            isExternalShortcut: Boolean,
        ): Unit = coroutineScope {
            if (depth > MAX_FOLDER_DEPTH) return@coroutineScope
            val shouldVisit = stateMutex.withLock {
                if (!visitedFolderIds.add(folderId)) {
                    false
                } else {
                    discoveredFolders[folderId] = DriveFolderNode(
                        id = folderId,
                        name = folderName,
                        parentId = parentId,
                        isExternalShortcut = isExternalShortcut,
                    )
                    true
                }
            }
            if (!shouldVisit) return@coroutineScope
            onFolderScanning(folderName)

            val children = try {
                semaphore.withPermit { listChildren(folderId) }
            } catch (err: Throwable) {
                if (depth == 0) throw err else emptyList()
            }

            data class SubFolderTask(val id: String, val name: String, val isShortcut: Boolean)
            val subFolders = mutableListOf<SubFolderTask>()
            var folderCoverId: String? = null
            val lrcByBase = mutableMapOf<String, String>()
            val audioCandidates = mutableListOf<DriveRawEntry>()
            val localManifests = mutableListOf<DriveJsonFile>()

            for (child in children) {
                if (child.id.isBlank() || child.name.isBlank()) continue

                val cameFromShortcut = child.mimeType == GoogleDriveApiClient.SHORTCUT_MIME_TYPE
                val resolved = if (cameFromShortcut) {
                    val target = resolveShortcut(child) ?: continue
                    if (target.mimeType == GoogleDriveApiClient.FOLDER_MIME) {
                        target.copy(name = child.name.ifBlank { target.name })
                    } else {
                        target
                    }
                } else {
                    child
                }

                if (resolved.id.isBlank() || resolved.name.isBlank()) continue

                if (resolved.mimeType == GoogleDriveApiClient.FOLDER_MIME) {
                    if (!resolved.name.startsWith(".") && resolved.name != GoogleDriveApiClient.APP_FOLDER_NAME) {
                        subFolders.add(
                            SubFolderTask(
                                id = resolved.id,
                                name = resolved.name,
                                isShortcut = cameFromShortcut,
                            ),
                        )
                    }
                    continue
                }

                val lower = resolved.name.lowercase()
                when {
                    lower == GoogleDriveApiClient.PLAYLIST_MANIFEST_FILE_NAME -> {
                        localManifests.add(
                            DriveJsonFile(
                                id = resolved.id,
                                name = resolved.name,
                                modifiedTime = resolved.modifiedTime,
                            ),
                        )
                    }
                    folderCoverId == null && lower in COVER_NAMES -> {
                        folderCoverId = resolved.id
                    }
                    lower.endsWith(".lrc") -> {
                        lrcByBase[resolved.name.substringBeforeLast('.').lowercase()] = resolved.id
                    }
                    AudioMetadataParser.isSupportedAudioFile(resolved.name, resolved.mimeType) -> {
                        audioCandidates.add(resolved)
                    }
                }
            }

            if (audioCandidates.isNotEmpty() || localManifests.isNotEmpty()) {
                stateMutex.withLock {
                    for (manifest in localManifests) {
                        if (seenManifestIds.add(manifest.id)) {
                            discoveredManifests.add(manifest)
                        }
                    }
                    for (audio in audioCandidates) {
                        if (!seenAudioIds.add(audio.id)) continue
                        val base = audio.name.substringBeforeLast('.').lowercase()
                        val relPath = if (relPrefix.isEmpty()) audio.name else "$relPrefix/${audio.name}"
                        discoveredAudio.add(
                            DriveAudioFile(
                                id = audio.id,
                                name = audio.name,
                                mimeType = audio.mimeType,
                                sizeBytes = audio.sizeBytes,
                                md5Checksum = audio.md5Checksum,
                                modifiedTime = audio.modifiedTime,
                                parentFolderId = folderId,
                                folderName = folderName,
                                relativePath = relPath,
                                folderCoverFileId = folderCoverId,
                                siblingLrcFileId = lrcByBase[base],
                            ),
                        )
                    }
                }
            }

            if (subFolders.isNotEmpty()) {
                subFolders.map { sub ->
                    val subRel = if (relPrefix.isEmpty()) sub.name else "$relPrefix/${sub.name}"
                    async {
                        walk(
                            folderId = sub.id,
                            folderName = sub.name,
                            parentId = folderId,
                            relPrefix = subRel,
                            depth = depth + 1,
                            isExternalShortcut = sub.isShortcut,
                        )
                    }
                }.awaitAll()
            }
        }

        walk(
            folderId = rootFolderId.ifBlank { "root" },
            folderName = rootFolderName.ifBlank { "Music" },
            parentId = rootParentId,
            relPrefix = initialRelPrefix,
            depth = 0,
            isExternalShortcut = rootIsExternalShortcut,
        )
        return DriveScanResult(
            audioFiles = discoveredAudio,
            playlistManifestFiles = discoveredManifests,
            folderNodes = discoveredFolders.values.toList(),
        )
    }
}

sealed interface DrivePermissionResult {
    data object Granted : DrivePermissionResult
    data object ScopeUpgradeRequired : DrivePermissionResult
    data class Failed(val message: String) : DrivePermissionResult
}

class DriveScopeUpgradeException(
    message: String = "Google Drive permissions need an update. Sign out and sign in once to enable sharing.",
) : IllegalStateException(message)

/**
 * Lightweight Google Drive API v3 REST client using OkHttp.
 * Supports folder picking, recursive Music/ scanning (hiding _app/), HTTP Range header fetching,
 * and _app/library.json + _app/lyrics/ cloud cache read/write.
 */
class GoogleDriveApiClient(
    private val authManager: GoogleDriveAuthManager,
) {
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .build()

    private val coverNames = setOf(
        "cover.jpg", "cover.jpeg", "cover.png",
        "folder.jpg", "folder.jpeg", "folder.png",
        "front.jpg", "front.jpeg", "front.png",
    )

    private suspend fun requireToken(): String =
        authManager.getValidAccessToken()
            ?: throw IllegalStateException("Google Drive session expired. Please sign in again.")

    /**
     * Lists non-hidden child folders inside [parentId] (default "root") for the in-app Drive folder picker.
     */
    suspend fun listFolders(parentId: String = "root"): List<DriveFolderItem> = withContext(Dispatchers.IO) {
        val token = requireToken()
        val query = "'${escapeDriveQuery(parentId)}' in parents and mimeType = '$FOLDER_MIME' and trashed = false"
        val folders = mutableListOf<DriveFolderItem>()
        var pageToken: String? = null

        do {
            val urlBuilder = DRIVE_FILES_URL.toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("fields", "nextPageToken,files(id,name)")
                .addQueryParameter("orderBy", "name_natural")
                .addQueryParameter("pageSize", "100")
            if (!pageToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("pageToken", pageToken)
            }
            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Google Drive error (${resp.code})")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                val files = json.optJSONArray("files") ?: JSONArray()
                for (i in 0 until files.length()) {
                    val obj = files.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "")
                    val name = obj.optString("name", "")
                    if (id.isNotBlank() && name.isNotBlank() && !name.startsWith(".") && name != APP_FOLDER_NAME) {
                        folders.add(DriveFolderItem(id = id, name = name))
                    }
                }
                pageToken = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
            }
        } while (pageToken != null)

        folders
    }

    /**
     * Locates a top-level `Music` folder in Google Drive root if present; otherwise falls back to root.
     */
    suspend fun resolveDefaultMusicFolder(): DriveFolderItem = withContext(Dispatchers.IO) {
        val topFolders = runCatching { listFolders("root") }.getOrDefault(emptyList())
        topFolders.firstOrNull { it.name.equals("Music", ignoreCase = true) }
            ?: DriveFolderItem(id = "root", name = "My Drive")
    }

    /**
     * Recursively indexes audio files and `_playlist.mona.json` manifests under [rootFolderId],
     * following Google Drive folder/file shortcuts (including shared targets), ignoring `_app/` and hidden folders.
     */
    suspend fun scanAudioRecursiveWithManifests(
        rootFolderId: String,
        rootFolderName: String,
        onFolderScanning: (String) -> Unit = {},
        initialRelPrefix: String = "",
        rootParentId: String? = null,
        rootIsExternalShortcut: Boolean = false,
    ): DriveScanResult = withContext(Dispatchers.IO) {
        val token = requireToken()
        DriveShortcutTreeScanner.scan(
            rootFolderId = rootFolderId,
            rootFolderName = rootFolderName,
            listChildren = { folderId ->
                listChildrenRaw(token, folderId).mapNotNull(::parseRawEntryJson)
            },
            fetchEntryById = { fileId ->
                fetchRawEntryById(token, fileId)
            },
            onFolderScanning = onFolderScanning,
            initialRelPrefix = initialRelPrefix,
            rootParentId = rootParentId,
            rootIsExternalShortcut = rootIsExternalShortcut,
        )
    }

    /**
     * Fetches the current Google Drive Changes API v3 `startPageToken`.
     * Call BEFORE a full scan so changes happening during the scan are captured next sync.
     */
    suspend fun getChangesStartPageToken(): String = withContext(Dispatchers.IO) {
        val token = requireToken()
        val url = "$DRIVE_CHANGES_URL/startPageToken".toHttpUrl().newBuilder()
            .addQueryParameter("supportsAllDrives", "true")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        okHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Google Drive changes token error (${resp.code})")
            }
            val json = JSONObject(resp.body?.string().orEmpty())
            json.optString("startPageToken", "").trim().takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Empty Google Drive changes startPageToken")
        }
    }

    /**
     * Lists all incremental changes since [startPageToken] using Google Drive Changes API v3.
     * Throws [DriveChangeTokenExpiredException] if the token is expired or invalid (HTTP 410/400).
     */
    suspend fun listChanges(startPageToken: String): DriveChangesPageResult = withContext(Dispatchers.IO) {
        val token = requireToken()
        val changes = mutableListOf<DriveChangeItem>()
        var pageToken: String? = startPageToken.trim()
        var newStartToken: String = startPageToken.trim()

        while (!pageToken.isNullOrBlank()) {
            val url = DRIVE_CHANGES_URL.toHttpUrl().newBuilder()
                .addQueryParameter("pageToken", pageToken)
                .addQueryParameter("pageSize", "1000")
                .addQueryParameter("includeRemoved", "true")
                .addQueryParameter("supportsAllDrives", "true")
                .addQueryParameter("includeItemsFromAllDrives", "true")
                .addQueryParameter(
                    "fields",
                    "nextPageToken,newStartPageToken,changes(fileId,removed,file(id,name,mimeType,trashed,parents,size,md5Checksum,modifiedTime,shortcutDetails(targetId,targetMimeType)))",
                )
                .build()
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            okHttp.newCall(req).execute().use { resp ->
                if (resp.code == 410 || resp.code == 400) {
                    throw DriveChangeTokenExpiredException("Changes token invalid (${resp.code})")
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Google Drive changes error (${resp.code})")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                val arr = json.optJSONArray("changes") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val fileId = obj.optString("fileId", "").trim()
                    if (fileId.isBlank()) continue
                    val removed = obj.optBoolean("removed", false)
                    val fileObj = obj.optJSONObject("file")
                    if (removed || fileObj == null) {
                        changes.add(DriveChangeItem(fileId = fileId, removed = true))
                    } else {
                        val parents = mutableListOf<String>()
                        fileObj.optJSONArray("parents")?.let { pArr ->
                            for (j in 0 until pArr.length()) {
                                pArr.optString(j, "").trim().takeIf { it.isNotBlank() }?.let(parents::add)
                            }
                        }
                        val shortcutObj = fileObj.optJSONObject("shortcutDetails")
                        changes.add(
                            DriveChangeItem(
                                fileId = fileObj.optString("id", fileId).trim().ifBlank { fileId },
                                removed = false,
                                name = fileObj.optString("name", "").trim(),
                                mimeType = fileObj.optString("mimeType", "").trim(),
                                trashed = fileObj.optBoolean("trashed", false),
                                parents = parents,
                                sizeBytes = fileObj.optString("size", "0").toLongOrNull() ?: 0L,
                                md5Checksum = fileObj.optString("md5Checksum", "").takeIf { it.isNotBlank() },
                                modifiedTime = fileObj.optString("modifiedTime", "").takeIf { it.isNotBlank() },
                                shortcutTargetId = shortcutObj?.optString("targetId", "")?.trim()?.takeIf { it.isNotBlank() },
                                shortcutTargetMimeType = shortcutObj?.optString("targetMimeType", "")?.trim()?.takeIf { it.isNotBlank() },
                            ),
                        )
                    }
                }
                val next = json.optString("nextPageToken", "").trim().takeIf { it.isNotBlank() }
                val latest = json.optString("newStartPageToken", "").trim().takeIf { it.isNotBlank() }
                if (latest != null) newStartToken = latest
                pageToken = next
            }
        }

        DriveChangesPageResult(changes = changes, newStartPageToken = newStartToken)
    }

    /**
     * Lightweight listing of direct children in a single folder (used for incremental folder refresh).
     */
    suspend fun listFolderChildrenRawEntries(folderId: String): List<DriveRawEntry> = withContext(Dispatchers.IO) {
        val token = requireToken()
        listChildrenRaw(token, folderId).mapNotNull(::parseRawEntryJson)
    }

    /**
     * Resolves a single raw file entry by ID (used when resolving changed shortcuts during delta sync).
     */
    suspend fun fetchRawEntryByIdPublic(fileId: String): DriveRawEntry? = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext null
        fetchRawEntryById(token, fileId)
    }

    /**
     * Reads `id` and `modifiedTime` for `_app/library.json` without downloading its body.
     */
    suspend fun getAppLibraryMeta(rootFolderId: String): DriveAppFileMeta? = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val parent = rootFolderId.ifBlank { "root" }
        val appFolderId = findFileInParent(token, parent, APP_FOLDER_NAME, FOLDER_MIME) ?: return@withContext null
        findFileMetaInParent(token, appFolderId, LIBRARY_JSON_NAME, null)
    }

    /**
     * Reads `id` and `modifiedTime` for `_app/artists/index.json` without downloading its body.
     */
    suspend fun getAppArtistsIndexMeta(rootFolderId: String): DriveAppFileMeta? = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val parent = rootFolderId.ifBlank { "root" }
        val appFolderId = findFileInParent(token, parent, APP_FOLDER_NAME, FOLDER_MIME) ?: return@withContext null
        val artistsFolderId = findFileInParent(token, appFolderId, "artists", FOLDER_MIME) ?: return@withContext null
        findFileMetaInParent(token, artistsFolderId, "index.json", null)
    }

    /**
     * Recursively indexes audio files under [rootFolderId], ignoring `_app/` and hidden folders,
     * while pairing each track with its folder's cover image and sibling `.lrc` file if present.
     */
    suspend fun scanAudioRecursive(
        rootFolderId: String,
        rootFolderName: String,
        onFolderScanning: (String) -> Unit = {},
    ): List<DriveAudioFile> = scanAudioRecursiveWithManifests(
        rootFolderId = rootFolderId,
        rootFolderName = rootFolderName,
        onFolderScanning = onFolderScanning,
    ).audioFiles

    /**
     * Fetches only a byte slice (default 0..524287 = 512 KB) for fast MP4/M4A, ID3v2, FLAC, Ogg & WAV parsing.
     */
    suspend fun downloadRangeBytes(
        fileId: String,
        startByte: Long = 0L,
        endByte: Long = 524_287L,
    ): ByteArray? = withContext(Dispatchers.IO) {
        if (startByte < 0L || endByte < startByte) return@withContext null
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val url = "$DRIVE_FILES_URL/${encodePathSegment(fileId)}?alt=media"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Range", "bytes=$startByte-$endByte")
            .get()
            .build()

        runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) return@use null
                resp.body?.bytes()
            }
        }.getOrNull()
    }

    /**
     * Fetches the trailing [lastBytes] of a file via HTTP suffix Range (`Range: bytes=-<lastBytes>`),
     * used for MP4/M4A files where `moov` follows `mdat` and for Ogg Opus/Vorbis final granule duration.
     */
    suspend fun downloadSuffixRangeBytes(
        fileId: String,
        lastBytes: Long = 524_288L,
    ): ByteArray? = withContext(Dispatchers.IO) {
        if (lastBytes <= 0L) return@withContext null
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val url = "$DRIVE_FILES_URL/${encodePathSegment(fileId)}?alt=media"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Range", "bytes=-$lastBytes")
            .get()
            .build()

        runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) return@use null
                resp.body?.bytes()
            }
        }.getOrNull()
    }

    /**
     * Downloads a small file (cover art, .lrc, or _app/library.json) up to [maxBytes].
     */
    suspend fun downloadSmallFileBytes(
        fileId: String,
        maxBytes: Long = 8L * 1024L * 1024L,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val url = "$DRIVE_FILES_URL/${encodePathSegment(fileId)}?alt=media"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val stream = resp.body?.byteStream() ?: return@use null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (total < maxBytes) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            }
        }.getOrNull()
    }

    suspend fun downloadTextFile(fileId: String): String? =
        downloadSmallFileBytes(fileId, maxBytes = 2L * 1024L * 1024L)?.toString(Charsets.UTF_8)

    // --- _app/library.json & _app/lyrics/ Cloud Metadata ---

    suspend fun findOrCreateSubfolder(parentId: String, folderName: String): String? = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val existing = findFileInParent(token, parentId, folderName, FOLDER_MIME)
        if (existing != null) return@withContext existing

        val meta = JSONObject().apply {
            put("name", folderName)
            put("mimeType", FOLDER_MIME)
            put("parents", JSONArray().put(parentId))
        }
        val req = Request.Builder()
            .url(DRIVE_FILES_URL)
            .header("Authorization", "Bearer $token")
            .post(meta.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                JSONObject(resp.body?.string().orEmpty()).optString("id", "").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    suspend fun readAppLibraryJson(rootFolderId: String): String? = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val parent = rootFolderId.ifBlank { "root" }
        val appFolderId = findFileInParent(token, parent, APP_FOLDER_NAME, FOLDER_MIME) ?: return@withContext null
        val libFileId = findFileInParent(token, appFolderId, LIBRARY_JSON_NAME, null) ?: return@withContext null
        downloadTextFile(libFileId)
    }

    suspend fun writeAppLibraryJson(rootFolderId: String, jsonContent: String): Boolean = withContext(Dispatchers.IO) {
        val parent = rootFolderId.ifBlank { "root" }
        val appFolderId = findOrCreateSubfolder(parent, APP_FOLDER_NAME) ?: return@withContext false
        upsertTextFile(
            parentFolderId = appFolderId,
            fileName = LIBRARY_JSON_NAME,
            mimeType = "application/json",
            content = jsonContent,
        ) != null
    }

    suspend fun readCloudLyrics(rootFolderId: String, fileName: String): String? = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val parent = rootFolderId.ifBlank { "root" }
        val appFolderId = findFileInParent(token, parent, APP_FOLDER_NAME, FOLDER_MIME) ?: return@withContext null
        val lyricsFolderId = findFileInParent(token, appFolderId, LYRICS_FOLDER_NAME, FOLDER_MIME) ?: return@withContext null
        val fileId = findFileInParent(token, lyricsFolderId, fileName, null) ?: return@withContext null
        downloadTextFile(fileId)
    }

    suspend fun writeCloudLyrics(rootFolderId: String, fileName: String, content: String): Boolean =
        withContext(Dispatchers.IO) {
            val parent = rootFolderId.ifBlank { "root" }
            val appFolderId = findOrCreateSubfolder(parent, APP_FOLDER_NAME) ?: return@withContext false
            val lyricsFolderId = findOrCreateSubfolder(appFolderId, LYRICS_FOLDER_NAME) ?: return@withContext false
            upsertTextFile(
                parentFolderId = lyricsFolderId,
                fileName = fileName,
                mimeType = "text/plain",
                content = content,
            ) != null
        }

    /**
     * Lists all `*.json` playlist manifests in `Music/_app/playlists/` with full pagination.
     */
    suspend fun listAppPlaylistJsonFiles(rootFolderId: String): List<DriveJsonFile> = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext emptyList()
        val parent = rootFolderId.ifBlank { "root" }
        val appFolderId = findFileInParent(token, parent, APP_FOLDER_NAME, FOLDER_MIME) ?: return@withContext emptyList()
        val playlistsFolderId = findFileInParent(token, appFolderId, PLAYLISTS_FOLDER_NAME, FOLDER_MIME)
            ?: return@withContext emptyList()

        val query = "'${escapeDriveQuery(playlistsFolderId)}' in parents and trashed = false"
        val results = mutableListOf<DriveJsonFile>()
        var pageToken: String? = null

        do {
            val urlBuilder = DRIVE_FILES_URL.toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("fields", "nextPageToken,files(id,name,mimeType,modifiedTime)")
                .addQueryParameter("pageSize", "200")
            if (!pageToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("pageToken", pageToken)
            }
            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            runCatching {
                okHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        pageToken = null
                        return@use
                    }
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val arr = json.optJSONArray("files") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "")
                        val name = obj.optString("name", "")
                        val mime = obj.optString("mimeType", "")
                        if (id.isNotBlank() && mime != FOLDER_MIME && name.lowercase().endsWith(".json")) {
                            results.add(
                                DriveJsonFile(
                                    id = id,
                                    name = name,
                                    modifiedTime = obj.optString("modifiedTime", "").takeIf { it.isNotBlank() },
                                ),
                            )
                        }
                    }
                    pageToken = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
                }
            }.onFailure { pageToken = null }
        } while (pageToken != null)

        results
    }

    /**
     * Resolves a file ID inside [rootFolderId] by relative slash-separated path (e.g. `_app/covers/joy.jpg`).
     */
    suspend fun findFileByRelativePath(rootFolderId: String, relativePath: String): String? = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val segments = relativePath.replace('\\', '/')
            .trim('/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (segments.isEmpty() || segments.any { it == "." || it == ".." }) return@withContext null

        var currentParent = rootFolderId.ifBlank { "root" }
        for (i in 0 until segments.lastIndex) {
            currentParent = findFileInParent(token, currentParent, segments[i], FOLDER_MIME) ?: return@withContext null
        }
        findFileInParent(token, currentParent, segments.last(), null)
    }

    /**
     * Resolves a relative folder path inside [rootFolderId] (e.g. `_app/artists`) and lists all
     * non-folder children in a single paginated Drive query (`pageSize=1000`), returning `fileName -> fileId`.
     */
    suspend fun listFilesInRelativeFolder(
        rootFolderId: String,
        relativeFolderPath: String,
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext emptyMap()
        val segments = relativeFolderPath.replace('\\', '/')
            .trim('/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (segments.isEmpty() || segments.any { it == "." || it == ".." }) return@withContext emptyMap()

        var currentFolderId = rootFolderId.ifBlank { "root" }
        for (segment in segments) {
            currentFolderId = findFileInParent(token, currentFolderId, segment, FOLDER_MIME)
                ?: return@withContext emptyMap()
        }

        val children = runCatching { listChildrenRaw(token, currentFolderId) }.getOrDefault(emptyList())
        val map = LinkedHashMap<String, String>(children.size)
        for (obj in children) {
            val id = obj.optString("id", "").trim()
            val name = obj.optString("name", "").trim()
            val mime = obj.optString("mimeType", "").trim()
            if (id.isNotBlank() && name.isNotBlank() && mime != FOLDER_MIME) {
                map.putIfAbsent(name, id)
            }
        }
        map
    }

    /**
     * Grants public link-read access (`type = "anyone"`, `role = "reader"`) on [fileId].
     */
    suspend fun grantAnyoneReaderPermission(fileId: String): DrivePermissionResult = withContext(Dispatchers.IO) {
        if (!isValidDriveFileId(fileId)) {
            return@withContext DrivePermissionResult.Failed("Invalid Drive file ID")
        }
        val token = authManager.getValidAccessToken()
            ?: return@withContext DrivePermissionResult.Failed("Google Drive session expired")

        val body = JSONObject().apply {
            put("type", "anyone")
            put("role", "reader")
        }.toString()

        val req = Request.Builder()
            .url("$DRIVE_FILES_URL/${encodePathSegment(fileId)}/permissions")
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (resp.isSuccessful || resp.code == 409) {
                    return@use DrivePermissionResult.Granted
                }
                val errBody = resp.body?.string().orEmpty()
                if (resp.code == 403) {
                    val lower = errBody.lowercase()
                    if (lower.contains("insufficient") || lower.contains("scope") || lower.contains("access_not_configured")) {
                        return@use DrivePermissionResult.ScopeUpgradeRequired
                    }
                    if (lower.contains("already") || lower.contains("inherited")) {
                        return@use DrivePermissionResult.Granted
                    }
                }
                DrivePermissionResult.Failed("Permission error (${resp.code})")
            }
        }.getOrElse { e ->
            DrivePermissionResult.Failed(e.message ?: "Permission request failed")
        }
    }

    /**
     * Fetches lightweight metadata for a single Google Drive file or folder, including `parents` and `shortcutDetails`.
     */
    suspend fun getFileMetadata(fileId: String): DriveFileMetadata? = withContext(Dispatchers.IO) {
        if (!isValidDriveFileId(fileId)) return@withContext null
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val url = "$DRIVE_FILES_URL/${encodePathSegment(fileId)}".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id,name,mimeType,size,parents,shortcutDetails(targetId,targetMimeType)")
            .addQueryParameter("supportsAllDrives", "true")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                parseFileMetadataJson(JSONObject(raw))
            }
        }.getOrNull()
    }

    /**
     * Lists direct non-trashed children inside a Google Drive folder, including audio shortcuts.
     */
    suspend fun listFolderItems(folderId: String): List<DriveFileMetadata> = withContext(Dispatchers.IO) {
        if (!isValidDriveFileId(folderId)) return@withContext emptyList()
        val token = authManager.getValidAccessToken()
            ?: throw IllegalStateException("Google Drive session expired. Please sign in again.")
        val query = "'${escapeDriveQuery(folderId)}' in parents and trashed = false"
        val items = mutableListOf<DriveFileMetadata>()
        var pageToken: String? = null

        do {
            val urlBuilder = DRIVE_FILES_URL.toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter(
                    "fields",
                    "nextPageToken,files(id,name,mimeType,size,parents,shortcutDetails(targetId,targetMimeType))",
                )
                .addQueryParameter("supportsAllDrives", "true")
                .addQueryParameter("includeItemsFromAllDrives", "true")
                .addQueryParameter("pageSize", "1000")
            if (!pageToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("pageToken", pageToken)
            }
            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            okHttp.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code == 403 || resp.code == 404) {
                    throw IllegalStateException("Could not open this Google Drive folder (${resp.code}). Verify the link is public.")
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Google Drive error (${resp.code})")
                }
                val json = JSONObject(raw)
                val files = json.optJSONArray("files")
                if (files != null) {
                    for (i in 0 until files.length()) {
                        val obj = files.optJSONObject(i) ?: continue
                        parseFileMetadataJson(obj)?.let(items::add)
                    }
                }
                pageToken = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
            }
        } while (pageToken != null)

        items
    }

    private fun parseFileMetadataJson(json: JSONObject): DriveFileMetadata? {
        val id = json.optString("id", "").trim().takeIf { it.isNotBlank() } ?: return null
        val name = json.optString("name", "").trim()
        val mimeType = json.optString("mimeType", "").trim()
        val sizeBytes = json.optString("size", "0").toLongOrNull() ?: 0L
        val parents = mutableListOf<String>()
        val parentsArr = json.optJSONArray("parents")
        if (parentsArr != null) {
            for (i in 0 until parentsArr.length()) {
                parentsArr.optString(i, "").trim().takeIf { it.isNotBlank() }?.let(parents::add)
            }
        }
        val shortcutObj = json.optJSONObject("shortcutDetails")
        val targetId = shortcutObj?.optString("targetId", "")?.trim()?.takeIf { it.isNotBlank() }
        val targetMime = shortcutObj?.optString("targetMimeType", "")?.trim()?.takeIf { it.isNotBlank() }
        return DriveFileMetadata(
            id = id,
            name = name,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            parents = parents,
            shortcutTargetId = targetId,
            shortcutTargetMimeType = targetMime,
        )
    }

    /**
     * Finds or creates `Music/_app/shares/<folderName>/` and returns its Google Drive folder ID.
     */
    suspend fun ensureSharesSubfolder(
        rootFolderId: String,
        folderName: String,
    ): String? = withContext(Dispatchers.IO) {
        val parent = rootFolderId.ifBlank { "root" }
        val appFolderId = findOrCreateSubfolder(parent, APP_FOLDER_NAME) ?: return@withContext null
        val sharesFolderId = findOrCreateSubfolder(appFolderId, SHARES_FOLDER_NAME) ?: return@withContext null
        findOrCreateSubfolder(sharesFolderId, folderName)
    }

    /**
     * Upserts a UTF-8 JSON file inside [parentFolderId] and returns its Google Drive file ID.
     */
    suspend fun upsertJsonInFolder(
        parentFolderId: String,
        fileName: String,
        jsonContent: String,
    ): String? = upsertTextFile(
        parentFolderId = parentFolderId,
        fileName = fileName,
        mimeType = "application/json",
        content = jsonContent,
    )

    /**
     * Creates a Google Drive shortcut (`application/vnd.google-apps.shortcut`) pointing to [targetFileId]
     * inside [targetParentId] without duplicating file storage.
     */
    suspend fun createShortcutToFolder(
        targetFileId: String,
        targetParentId: String,
        shortcutName: String,
    ): String? = withContext(Dispatchers.IO) {
        if (!isValidDriveFileId(targetFileId) || !isValidDriveFileId(targetParentId)) return@withContext null
        val token = authManager.getValidAccessToken()
            ?: throw IllegalStateException("Google Drive session expired. Please sign in again.")

        val body = JSONObject().apply {
            put("name", shortcutName)
            put("mimeType", SHORTCUT_MIME_TYPE)
            put("parents", JSONArray().put(targetParentId))
            put(
                "shortcutDetails",
                JSONObject().apply {
                    put("targetId", targetFileId)
                },
            )
        }.toString()

        val url = DRIVE_FILES_URL.toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id")
            .build()

        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        okHttp.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 403) {
                val lower = raw.lowercase()
                if (lower.contains("insufficient") || lower.contains("scope")) {
                    throw DriveScopeUpgradeException()
                }
            }
            if (!resp.isSuccessful) return@use null
            runCatching { JSONObject(raw).optString("id", "").takeIf { it.isNotBlank() } }.getOrNull()
        }
    }

    /**
     * Creates or updates a share manifest inside `Music/_app/shares/` and returns its Drive file ID.
     */
    suspend fun createAppShareManifest(
        rootFolderId: String,
        fileName: String,
        jsonContent: String,
    ): String? = withContext(Dispatchers.IO) {
        val parent = rootFolderId.ifBlank { "root" }
        val appFolderId = findOrCreateSubfolder(parent, APP_FOLDER_NAME) ?: return@withContext null
        val sharesFolderId = findOrCreateSubfolder(appFolderId, SHARES_FOLDER_NAME) ?: return@withContext null
        upsertTextFile(
            parentFolderId = sharesFolderId,
            fileName = fileName,
            mimeType = "application/json",
            content = jsonContent,
        )
    }

    /**
     * Server-side copies a shared Google Drive file into [targetParentId] without re-uploading bytes.
     */
    suspend fun copyFileToFolder(
        sourceFileId: String,
        targetParentId: String,
        fileName: String,
    ): DriveCopiedFile? = withContext(Dispatchers.IO) {
        if (!isValidDriveFileId(sourceFileId)) return@withContext null
        val token = authManager.getValidAccessToken()
            ?: throw IllegalStateException("Google Drive session expired. Please sign in again.")

        val body = JSONObject().apply {
            put("name", fileName)
            put("parents", JSONArray().put(targetParentId))
        }.toString()

        val url = "$DRIVE_FILES_URL/${encodePathSegment(sourceFileId)}/copy".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id,name,mimeType,size,md5Checksum,modifiedTime")
            .build()

        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        okHttp.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 403) {
                val lower = raw.lowercase()
                if (lower.contains("insufficient") || lower.contains("scope")) {
                    throw DriveScopeUpgradeException()
                }
            }
            if (!resp.isSuccessful) return@use null
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return@use null
            val id = json.optString("id", "").takeIf { it.isNotBlank() } ?: return@use null
            DriveCopiedFile(
                id = id,
                name = json.optString("name", fileName).ifBlank { fileName },
                mimeType = json.optString("mimeType", ""),
                sizeBytes = json.optString("size", "0").toLongOrNull() ?: 0L,
                md5Checksum = json.optString("md5Checksum", "").takeIf { it.isNotBlank() },
                modifiedTime = json.optString("modifiedTime", "").takeIf { it.isNotBlank() },
            )
        }
    }

    /**
     * Downloads a publicly shared Google Drive file via `https://drive.google.com/uc?export=download&id=<fileId>`
     * capped strictly to [maxBytes].
     */
    suspend fun downloadPublicDriveFileBytes(
        fileId: String,
        maxBytes: Long = 4L * 1024L * 1024L,
    ): ByteArray? = withContext(Dispatchers.IO) {
        if (!isValidDriveFileId(fileId)) return@withContext null
        val url = "https://drive.google.com/uc?export=download&id=${encodePathSegment(fileId)}"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "MonaMusic/0.8")
            .get()
            .build()

        runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val stream = resp.body?.byteStream() ?: return@use null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (total < maxBytes) {
                    val toRead = minOf(buf.size.toLong(), maxBytes - total).toInt()
                    val n = stream.read(buf, 0, toRead)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            }
        }.getOrNull()
    }

    private suspend fun upsertTextFile(
        parentFolderId: String,
        fileName: String,
        mimeType: String,
        content: String,
    ): String? = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken() ?: return@withContext null
        val existingId = findFileInParent(token, parentFolderId, fileName, null)
        val contentBytes = content.toByteArray(Charsets.UTF_8)

        if (existingId != null) {
            val req = Request.Builder()
                .url("$DRIVE_UPLOAD_URL/${encodePathSegment(existingId)}?uploadType=media")
                .header("Authorization", "Bearer $token")
                .patch(contentBytes.toRequestBody(mimeType.toMediaType()))
                .build()
            return@withContext runCatching {
                okHttp.newCall(req).execute().use { if (it.isSuccessful) existingId else null }
            }.getOrNull()
        }

        // Multipart create (metadata + content)
        val boundary = "mono_drive_boundary_${System.currentTimeMillis()}"
        val metadata = JSONObject().apply {
            put("name", fileName)
            put("mimeType", mimeType)
            put("parents", JSONArray().put(parentFolderId))
        }.toString()

        val bodyBuilder = StringBuilder()
            .append("--").append(boundary).append("\r\n")
            .append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            .append(metadata).append("\r\n")
            .append("--").append(boundary).append("\r\n")
            .append("Content-Type: ").append(mimeType).append("; charset=UTF-8\r\n\r\n")
            .append(content).append("\r\n")
            .append("--").append(boundary).append("--")
            .toString()

        val req = Request.Builder()
            .url("$DRIVE_UPLOAD_URL?uploadType=multipart&fields=id")
            .header("Authorization", "Bearer $token")
            .post(bodyBuilder.toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
            .build()

        runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                runCatching { JSONObject(raw).optString("id", "").takeIf { it.isNotBlank() } }.getOrNull()
                    ?: findFileInParent(token, parentFolderId, fileName, null)
            }
        }.getOrNull()
    }

    private fun fetchRawEntryById(token: String, fileId: String): DriveRawEntry? {
        if (!isValidDriveFileId(fileId)) return null
        val url = "$DRIVE_FILES_URL/${encodePathSegment(fileId)}".toHttpUrl().newBuilder()
            .addQueryParameter(
                "fields",
                "id,name,mimeType,size,md5Checksum,modifiedTime,shortcutDetails(targetId,targetMimeType)",
            )
            .addQueryParameter("supportsAllDrives", "true")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                parseRawEntryJson(JSONObject(raw))
            }
        }.getOrNull()
    }

    private fun parseRawEntryJson(json: JSONObject): DriveRawEntry? {
        val id = json.optString("id", "").trim().takeIf { it.isNotBlank() } ?: return null
        val name = json.optString("name", "").trim()
        val mime = json.optString("mimeType", "").trim()
        val shortcutObj = json.optJSONObject("shortcutDetails")
        val targetId = shortcutObj?.optString("targetId", "")?.trim()?.takeIf { it.isNotBlank() }
        val targetMime = shortcutObj?.optString("targetMimeType", "")?.trim()?.takeIf { it.isNotBlank() }
        return DriveRawEntry(
            id = id,
            name = name,
            mimeType = mime,
            sizeBytes = json.optString("size", "0").toLongOrNull() ?: 0L,
            md5Checksum = json.optString("md5Checksum", "").takeIf { it.isNotBlank() },
            modifiedTime = json.optString("modifiedTime", "").takeIf { it.isNotBlank() },
            shortcutTargetId = targetId,
            shortcutTargetMimeType = targetMime,
        )
    }

    private fun listChildrenRaw(token: String, folderId: String): List<JSONObject> {
        val query = "'${escapeDriveQuery(folderId)}' in parents and trashed = false"
        val items = mutableListOf<JSONObject>()
        var pageToken: String? = null

        do {
            val urlBuilder = DRIVE_FILES_URL.toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter(
                    "fields",
                    "nextPageToken,files(id,name,mimeType,size,md5Checksum,modifiedTime,shortcutDetails(targetId,targetMimeType))",
                )
                .addQueryParameter("supportsAllDrives", "true")
                .addQueryParameter("includeItemsFromAllDrives", "true")
                .addQueryParameter("pageSize", "1000")
            if (!pageToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("pageToken", pageToken)
            }
            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            okHttp.newCall(req).execute().use { resp ->
                if (resp.code == 403 || resp.code == 404) {
                    // Gracefully skip broken or inaccessible shortcut targets
                    return emptyList()
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Google Drive scan error (${resp.code})")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                val arr = json.optJSONArray("files") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { items.add(it) }
                }
                pageToken = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
            }
        } while (pageToken != null)

        return items
    }

    private fun findFileInParent(
        token: String,
        parentId: String,
        name: String,
        mimeType: String?,
    ): String? {
        val q = buildString {
            append("'").append(escapeDriveQuery(parentId)).append("' in parents and ")
            append("name = '").append(escapeDriveQuery(name)).append("' and ")
            if (mimeType != null) {
                append("mimeType = '").append(escapeDriveQuery(mimeType)).append("' and ")
            }
            append("trashed = false")
        }
        val url = DRIVE_FILES_URL.toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .addQueryParameter("fields", "files(id)")
            .addQueryParameter("supportsAllDrives", "true")
            .addQueryParameter("includeItemsFromAllDrives", "true")
            .addQueryParameter("pageSize", "1")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files") ?: return@use null
                arr.optJSONObject(0)?.optString("id", "")?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun findFileMetaInParent(
        token: String,
        parentId: String,
        name: String,
        mimeType: String?,
    ): DriveAppFileMeta? {
        val q = buildString {
            append("'").append(escapeDriveQuery(parentId)).append("' in parents and ")
            append("name = '").append(escapeDriveQuery(name)).append("' and ")
            if (mimeType != null) {
                append("mimeType = '").append(escapeDriveQuery(mimeType)).append("' and ")
            }
            append("trashed = false")
        }
        val url = DRIVE_FILES_URL.toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .addQueryParameter("fields", "files(id,modifiedTime)")
            .addQueryParameter("supportsAllDrives", "true")
            .addQueryParameter("includeItemsFromAllDrives", "true")
            .addQueryParameter("pageSize", "1")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return runCatching {
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files") ?: return@use null
                val obj = arr.optJSONObject(0) ?: return@use null
                val id = obj.optString("id", "").takeIf { it.isNotBlank() } ?: return@use null
                val mod = obj.optString("modifiedTime", "").takeIf { it.isNotBlank() }
                DriveAppFileMeta(id = id, modifiedTime = mod)
            }
        }.getOrNull()
    }

    private fun escapeDriveQuery(value: String): String =
        value.replace("\\", "\\\\").replace("'", "\\'")

    private fun encodePathSegment(id: String): String =
        id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }

    companion object {
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
        const val SHORTCUT_MIME_TYPE = "application/vnd.google-apps.shortcut"
        const val APP_FOLDER_NAME = "_app"
        const val LIBRARY_JSON_NAME = "library.json"
        const val LYRICS_FOLDER_NAME = "lyrics"
        const val PLAYLISTS_FOLDER_NAME = "playlists"
        const val SHARES_FOLDER_NAME = "shares"
        const val PLAYLIST_MANIFEST_FILE_NAME = "_playlist.mona.json"
        private const val DRIVE_FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_CHANGES_URL = "https://www.googleapis.com/drive/v3/changes"
        private const val DRIVE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
        private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
        private val DRIVE_FILE_ID_REGEX = Regex("^[A-Za-z0-9_-]{10,128}$")

        fun isValidDriveFileId(id: String): Boolean = DRIVE_FILE_ID_REGEX.matches(id.trim())
    }
}
