package com.example.data.drive

import com.example.data.importer.AudioMetadataParser
import kotlinx.coroutines.Dispatchers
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
     * Recursively indexes audio files under [rootFolderId], ignoring `_app/` and hidden folders,
     * while pairing each track with its folder's cover image and sibling `.lrc` file if present.
     */
    suspend fun scanAudioRecursive(
        rootFolderId: String,
        rootFolderName: String,
        onFolderScanning: (String) -> Unit = {},
    ): List<DriveAudioFile> = withContext(Dispatchers.IO) {
        val token = requireToken()
        val discovered = mutableListOf<DriveAudioFile>()
        val visited = mutableSetOf<String>()

        fun walk(folderId: String, folderName: String, relPrefix: String, depth: Int) {
            if (depth > 8 || !visited.add(folderId)) return
            onFolderScanning(folderName)

            val children = listChildrenRaw(token, folderId)
            val subFolders = mutableListOf<Pair<String, String>>()
            var folderCoverId: String? = null
            val lrcByBase = mutableMapOf<String, String>()
            val audioCandidates = mutableListOf<JSONObject>()

            for (child in children) {
                val id = child.optString("id", "")
                val name = child.optString("name", "")
                val mime = child.optString("mimeType", "")
                if (id.isBlank() || name.isBlank()) continue

                if (mime == FOLDER_MIME) {
                    if (!name.startsWith(".") && name != APP_FOLDER_NAME) {
                        subFolders.add(id to name)
                    }
                    continue
                }

                val lower = name.lowercase()
                if (folderCoverId == null && lower in coverNames) {
                    folderCoverId = id
                } else if (lower.endsWith(".lrc")) {
                    lrcByBase[name.substringBeforeLast('.').lowercase()] = id
                } else if (AudioMetadataParser.isSupportedAudioFile(name, mime)) {
                    audioCandidates.add(child)
                }
            }

            for (audioObj in audioCandidates) {
                val id = audioObj.optString("id", "")
                val name = audioObj.optString("name", "")
                val base = name.substringBeforeLast('.').lowercase()
                val relPath = if (relPrefix.isEmpty()) name else "$relPrefix/$name"
                discovered.add(
                    DriveAudioFile(
                        id = id,
                        name = name,
                        mimeType = audioObj.optString("mimeType", ""),
                        sizeBytes = audioObj.optString("size", "0").toLongOrNull() ?: 0L,
                        md5Checksum = audioObj.optString("md5Checksum", "").takeIf { it.isNotBlank() },
                        modifiedTime = audioObj.optString("modifiedTime", "").takeIf { it.isNotBlank() },
                        parentFolderId = folderId,
                        folderName = folderName,
                        relativePath = relPath,
                        folderCoverFileId = folderCoverId,
                        siblingLrcFileId = lrcByBase[base],
                    ),
                )
            }

            for ((subId, subName) in subFolders) {
                val subRel = if (relPrefix.isEmpty()) subName else "$relPrefix/$subName"
                walk(subId, subName, subRel, depth + 1)
            }
        }

        walk(rootFolderId.ifBlank { "root" }, rootFolderName.ifBlank { "Music" }, "", 0)
        discovered
    }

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

    private fun listChildrenRaw(token: String, folderId: String): List<JSONObject> {
        val query = "'${escapeDriveQuery(folderId)}' in parents and trashed = false"
        val items = mutableListOf<JSONObject>()
        var pageToken: String? = null

        do {
            val urlBuilder = DRIVE_FILES_URL.toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("fields", "nextPageToken,files(id,name,mimeType,size,md5Checksum,modifiedTime)")
                .addQueryParameter("pageSize", "200")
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

    private fun escapeDriveQuery(value: String): String =
        value.replace("\\", "\\\\").replace("'", "\\'")

    private fun encodePathSegment(id: String): String =
        id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }

    companion object {
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
        const val APP_FOLDER_NAME = "_app"
        const val LIBRARY_JSON_NAME = "library.json"
        const val LYRICS_FOLDER_NAME = "lyrics"
        const val PLAYLISTS_FOLDER_NAME = "playlists"
        const val SHARES_FOLDER_NAME = "shares"
        private const val DRIVE_FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
        private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
        private val DRIVE_FILE_ID_REGEX = Regex("^[A-Za-z0-9_-]{10,128}$")

        fun isValidDriveFileId(id: String): Boolean = DRIVE_FILE_ID_REGEX.matches(id.trim())
    }
}
