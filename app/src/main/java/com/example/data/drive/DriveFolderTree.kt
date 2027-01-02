package com.example.data.drive

import com.example.data.db.TrackEntity
import com.example.data.importer.AudioMetadataParser
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class DriveFolderNode(
    val id: String,
    val name: String,
    val parentId: String?,
    val isExternalShortcut: Boolean = false,
)

data class DriveChangeItem(
    val fileId: String,
    val removed: Boolean,
    val name: String = "",
    val mimeType: String = "",
    val trashed: Boolean = false,
    val parents: List<String> = emptyList(),
    val sizeBytes: Long = 0L,
    val md5Checksum: String? = null,
    val modifiedTime: String? = null,
    val shortcutTargetId: String? = null,
    val shortcutTargetMimeType: String? = null,
)

data class DriveDeltaPlan(
    val newlyEnteredFolders: List<DriveFolderNode>,
    val foldersNeedingRefresh: Set<String>,
    val changedAudioFiles: List<DriveAudioFile>,
    val driveFileIdsToDelete: Set<String>,
    val shortcutsToResolve: List<DriveChangeItem>,
    val changedManifests: List<DriveJsonFile>,
    val appMetadataTouched: Boolean,
)

/**
 * Compact cached folder tree inside the user's Google Drive Music root folder,
 * persisted to `filesDir/drive_folder_tree.json` so Changes API delta sync can
 * instantly test whether any changed file or folder belongs inside `Music/`.
 */
class DriveFolderTree(
    val rootFolderId: String,
    val rootFolderName: String,
    initialNodes: Map<String, DriveFolderNode> = emptyMap(),
) {
    private val nodes: MutableMap<String, DriveFolderNode> = LinkedHashMap<String, DriveFolderNode>().apply {
        put(
            rootFolderId,
            DriveFolderNode(
                id = rootFolderId,
                name = rootFolderName.ifBlank { "Music" },
                parentId = null,
                isExternalShortcut = false,
            ),
        )
        initialNodes.values.forEach { node ->
            if (node.id.isNotBlank() && node.id != rootFolderId) {
                put(node.id, node)
            }
        }
    }

    fun contains(folderId: String?): Boolean =
        !folderId.isNullOrBlank() && nodes.containsKey(folderId)

    fun getNode(folderId: String?): DriveFolderNode? =
        folderId?.let { nodes[it] }

    fun allNodes(): List<DriveFolderNode> = nodes.values.toList()

    fun externalShortcutNodes(): List<DriveFolderNode> =
        nodes.values.filter { it.isExternalShortcut }

    fun upsertNode(node: DriveFolderNode) {
        if (node.id.isBlank()) return
        if (node.id == rootFolderId) {
            nodes[rootFolderId] = DriveFolderNode(
                id = rootFolderId,
                name = node.name.ifBlank { rootFolderName },
                parentId = null,
                isExternalShortcut = false,
            )
        } else {
            nodes[node.id] = node
        }
    }

    /**
     * Removes [folderId] and all descendant folders from the cached tree, returning all removed IDs.
     */
    fun removeSubtree(folderId: String): Set<String> {
        if (folderId.isBlank() || folderId == rootFolderId) return emptySet()
        val removed = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        if (nodes.containsKey(folderId)) {
            queue.add(folderId)
        }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!removed.add(current)) continue
            nodes.values
                .filter { it.parentId == current }
                .forEach { child -> queue.add(child.id) }
        }
        removed.forEach { nodes.remove(it) }
        return removed
    }

    /**
     * Cycle-safe ancestry check verifying whether [folderId] is [rootFolderId] or inside [rootFolderId].
     */
    fun isInsideRoot(folderId: String?): Boolean {
        if (folderId.isNullOrBlank()) return false
        var currentId: String? = folderId
        val visited = HashSet<String>()
        var hops = 0
        while (!currentId.isNullOrBlank() && hops < MAX_HOPS) {
            if (currentId == rootFolderId) return true
            if (!visited.add(currentId)) return false
            val node = nodes[currentId] ?: return false
            if (node.isExternalShortcut && (node.parentId == null || node.parentId == rootFolderId)) {
                return true
            }
            currentId = node.parentId
            hops++
        }
        return false
    }

    fun folderDisplayName(folderId: String?): String =
        folderId?.let { nodes[it]?.name }?.takeIf { it.isNotBlank() } ?: rootFolderName.ifBlank { "Music" }

    /**
     * Computes slash-separated path relative to [rootFolderId] (excluding root name itself).
     */
    fun relativePathForFolder(folderId: String?): String {
        if (folderId.isNullOrBlank() || folderId == rootFolderId) return ""
        val parts = ArrayList<String>()
        val visited = HashSet<String>()
        var currentId: String? = folderId
        var hops = 0
        while (!currentId.isNullOrBlank() && currentId != rootFolderId && hops < MAX_HOPS) {
            if (!visited.add(currentId)) break
            val node = nodes[currentId] ?: break
            if (node.name.isNotBlank()) parts.add(node.name)
            currentId = node.parentId
            hops++
        }
        parts.reverse()
        return parts.joinToString("/")
    }

    fun toJson(): String {
        val root = JSONObject()
        root.put("version", 1)
        root.put("rootFolderId", rootFolderId)
        root.put("rootFolderName", rootFolderName)
        val arr = JSONArray()
        nodes.values.forEach { n ->
            arr.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("name", n.name)
                    if (!n.parentId.isNullOrBlank()) put("parentId", n.parentId)
                    if (n.isExternalShortcut) put("isExternalShortcut", true)
                },
            )
        }
        root.put("nodes", arr)
        return root.toString()
    }

    fun saveToFile(file: File) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(toJson(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(toJson(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        private const val MAX_HOPS = 32
        const val TREE_FILE_NAME = "drive_folder_tree.json"

        fun fromJson(raw: String): DriveFolderTree? = runCatching {
            val doc = JSONObject(raw)
            val rootId = doc.optString("rootFolderId", "").trim()
            if (rootId.isBlank()) return@runCatching null
            val rootName = doc.optString("rootFolderName", "Music").ifBlank { "Music" }
            val arr = doc.optJSONArray("nodes") ?: JSONArray()
            val map = LinkedHashMap<String, DriveFolderNode>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                if (id.isBlank()) continue
                val name = obj.optString("name", "").trim()
                val parentId = obj.optString("parentId", "").trim().takeIf { it.isNotBlank() }
                val isShortcut = obj.optBoolean("isExternalShortcut", false)
                map[id] = DriveFolderNode(
                    id = id,
                    name = name,
                    parentId = parentId,
                    isExternalShortcut = isShortcut,
                )
            }
            DriveFolderTree(rootFolderId = rootId, rootFolderName = rootName, initialNodes = map)
        }.getOrNull()

        fun loadFromFile(file: File): DriveFolderTree? {
            if (!file.exists()) return null
            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
            return fromJson(raw)
        }
    }
}

/**
 * Determines whether a cloud track needs its 512 KB HTTP Range tags/artwork re-fetched.
 *
 * Fixes the coverless-track re-fetch bug: an existing track with no embedded artwork
 * (`coverPath == null`) and no folder cover (`folderCoverFileId == null`), valid duration,
 * valid artist, and matching `md5Checksum` is reused directly without downloading anything.
 */
fun shouldRefetchCloudTrackTags(
    existing: TrackEntity?,
    remoteMd5: String?,
    folderCoverFileId: String?,
    coverFileExists: (String) -> Boolean = { File(it).exists() },
    backfillTrackTotal: Boolean = false,
): Boolean {
    if (existing == null) return true
    if (existing.durationMs <= 0L) return true
    if (AudioMetadataParser.isNumericOnlyArtist(existing.artist)) return true
    if (remoteMd5.isNullOrBlank() || existing.driveMd5 != remoteMd5) return true
    if (backfillTrackTotal && existing.trackTotal == null) {
        return true
    }

    val savedCoverPath = existing.coverPath
    if (!savedCoverPath.isNullOrBlank()) {
        // Cover existed previously, but cache file was cleared from disk -> re-extract
        if (!coverFileExists(savedCoverPath)) return true
    } else if (!folderCoverFileId.isNullOrBlank()) {
        // Track had no cover before, but a folder cover is now available
        return true
    }

    return false
}

/**
 * Pure, testable delta planner for Google Drive Changes API v3 incremental sync.
 */
object DriveIncrementalDeltaPlanner {
    private val COVER_NAMES = setOf(
        "cover.jpg", "cover.jpeg", "cover.png",
        "folder.jpg", "folder.jpeg", "folder.png",
        "front.jpg", "front.jpeg", "front.png",
    )

    suspend fun plan(
        tree: DriveFolderTree,
        changes: List<DriveChangeItem>,
        existingDriveTrackIds: Set<String>,
        existingTrackParentByDriveId: Map<String, String> = emptyMap(),
        fetchFolderMetadata: suspend (folderId: String) -> DriveFileMetadata? = { null },
    ): DriveDeltaPlan {
        val newlyEnteredFolders = LinkedHashMap<String, DriveFolderNode>()
        val foldersNeedingRefresh = LinkedHashSet<String>()
        val changedAudioById = LinkedHashMap<String, DriveAudioFile>()
        val driveFileIdsToDelete = LinkedHashSet<String>()
        val shortcutsToResolve = mutableListOf<DriveChangeItem>()
        val changedManifests = LinkedHashMap<String, DriveJsonFile>()
        var appMetadataTouched = false

        val parentMetaCache = HashMap<String, DriveFileMetadata?>()
        suspend fun resolveMeta(id: String): DriveFileMetadata? {
            if (parentMetaCache.containsKey(id)) return parentMetaCache[id]
            val fetched = runCatching { fetchFolderMetadata(id) }.getOrNull()
            parentMetaCache[id] = fetched
            return fetched
        }

        /**
         * Resolves whether [folderId] sits inside `tree.rootFolderId` (and not inside `_app` or hidden folders).
         * If the folder's ancestry chain wasn't in `tree` yet, walks up via [resolveMeta] and inserts missing nodes.
         */
        suspend fun resolveAncestryInsideRoot(folderId: String?): Boolean {
            if (folderId.isNullOrBlank()) return false
            if (tree.isInsideRoot(folderId)) return true

            val chain = mutableListOf<DriveFileMetadata>()
            val visited = HashSet<String>()
            var currentId: String? = folderId
            var reachedRoot = false
            var hops = 0
            while (!currentId.isNullOrBlank() && hops < 10) {
                if (tree.isInsideRoot(currentId)) {
                    reachedRoot = true
                    break
                }
                if (!visited.add(currentId)) break
                val meta = resolveMeta(currentId) ?: break
                if (meta.name == GoogleDriveApiClient.APP_FOLDER_NAME) {
                    appMetadataTouched = true
                    return false
                }
                if (meta.name.startsWith(".")) return false
                chain.add(meta)
                currentId = meta.parents.firstOrNull()
                hops++
            }
            if (!reachedRoot) return false

            for (meta in chain.asReversed()) {
                val parent = meta.parents.firstOrNull { tree.isInsideRoot(it) } ?: meta.parents.firstOrNull()
                tree.upsertNode(
                    DriveFolderNode(
                        id = meta.id,
                        name = meta.name.ifBlank { tree.rootFolderName },
                        parentId = parent,
                        isExternalShortcut = false,
                    ),
                )
            }
            return tree.isInsideRoot(folderId)
        }

        fun markTracksInRemovedFoldersForDeletion(removedFolderIds: Set<String>) {
            if (removedFolderIds.isEmpty()) return
            existingTrackParentByDriveId.forEach { (driveFileId, parentId) ->
                if (parentId in removedFolderIds) {
                    driveFileIdsToDelete.add(driveFileId)
                }
            }
        }

        // Pass 1: Folder structure updates (created, renamed, moved in/out, trashed/removed)
        for (change in changes) {
            val isFolder = change.mimeType == GoogleDriveApiClient.FOLDER_MIME
            if (!isFolder && !(change.removed && tree.contains(change.fileId))) continue

            if (change.name == GoogleDriveApiClient.APP_FOLDER_NAME) {
                appMetadataTouched = true
                continue
            }

            if (change.removed || change.trashed) {
                val removedFolders = tree.removeSubtree(change.fileId)
                markTracksInRemovedFoldersForDeletion(removedFolders)
                continue
            }

            if (change.name.startsWith(".")) {
                val removedFolders = tree.removeSubtree(change.fileId)
                markTracksInRemovedFoldersForDeletion(removedFolders)
                continue
            }

            val wasInside = tree.isInsideRoot(change.fileId)
            val matchingParent = change.parents.firstOrNull { resolveAncestryInsideRoot(it) }
            if (matchingParent != null) {
                val node = DriveFolderNode(
                    id = change.fileId,
                    name = change.name.ifBlank { tree.folderDisplayName(change.fileId) },
                    parentId = matchingParent,
                    isExternalShortcut = tree.getNode(change.fileId)?.isExternalShortcut ?: false,
                )
                tree.upsertNode(node)
                if (!wasInside) {
                    newlyEnteredFolders[node.id] = node
                }
            } else if (wasInside && change.fileId != tree.rootFolderId) {
                // Folder was moved OUTSIDE Music/
                val removedFolders = tree.removeSubtree(change.fileId)
                markTracksInRemovedFoldersForDeletion(removedFolders)
            }
        }

        // Pass 2: Audio files, shortcuts, covers, lyrics, and manifests
        for (change in changes) {
            if (change.mimeType == GoogleDriveApiClient.FOLDER_MIME) continue

            if (change.removed || change.trashed) {
                if (change.fileId in existingDriveTrackIds) {
                    driveFileIdsToDelete.add(change.fileId)
                }
                continue
            }

            // Detect _app metadata changes (library.json, artists/index.json, playlists/*.json)
            if (change.name == GoogleDriveApiClient.LIBRARY_JSON_NAME ||
                change.name == "index.json" ||
                change.name.lowercase(Locale.ROOT).endsWith(".json")
            ) {
                val parentCheck = change.parents.firstOrNull()
                if (parentCheck != null && !tree.isInsideRoot(parentCheck)) {
                    // May sit under _app/; touch metadata flag conservatively
                    appMetadataTouched = true
                }
            }

            val matchingParent = change.parents.firstOrNull { resolveAncestryInsideRoot(it) }
            if (matchingParent == null) {
                // File moved out of Music/ or belongs to an unrelated folder
                if (change.fileId in existingDriveTrackIds) {
                    driveFileIdsToDelete.add(change.fileId)
                }
                continue
            }

            // File is inside Music/
            if (change.mimeType == GoogleDriveApiClient.SHORTCUT_MIME_TYPE) {
                val targetId = change.shortcutTargetId?.trim().orEmpty()
                val targetMime = change.shortcutTargetMimeType?.trim().orEmpty()
                if (targetId.isNotBlank() && targetMime == GoogleDriveApiClient.FOLDER_MIME) {
                    val shortcutNode = DriveFolderNode(
                        id = targetId,
                        name = change.name.ifBlank { "Shared" },
                        parentId = matchingParent,
                        isExternalShortcut = true,
                    )
                    tree.upsertNode(shortcutNode)
                    newlyEnteredFolders[targetId] = shortcutNode
                } else {
                    shortcutsToResolve.add(change)
                }
                continue
            }

            val lower = change.name.lowercase(Locale.ROOT)
            when {
                lower == GoogleDriveApiClient.PLAYLIST_MANIFEST_FILE_NAME -> {
                    changedManifests[change.fileId] = DriveJsonFile(
                        id = change.fileId,
                        name = change.name,
                        modifiedTime = change.modifiedTime,
                    )
                }
                lower in COVER_NAMES || lower.endsWith(".lrc") -> {
                    foldersNeedingRefresh.add(matchingParent)
                }
                AudioMetadataParser.isSupportedAudioFile(change.name, change.mimeType) -> {
                    val relFolder = tree.relativePathForFolder(matchingParent)
                    val relPath = if (relFolder.isEmpty()) change.name else "$relFolder/${change.name}"
                    changedAudioById[change.fileId] = DriveAudioFile(
                        id = change.fileId,
                        name = change.name,
                        mimeType = change.mimeType,
                        sizeBytes = change.sizeBytes,
                        md5Checksum = change.md5Checksum,
                        modifiedTime = change.modifiedTime,
                        parentFolderId = matchingParent,
                        folderName = tree.folderDisplayName(matchingParent),
                        relativePath = relPath,
                        folderCoverFileId = null,
                        siblingLrcFileId = null,
                    )
                    // Ensure newly deleted flag is cleared if file was restored/updated later in the same change stream
                    driveFileIdsToDelete.remove(change.fileId)
                }
            }
        }

        return DriveDeltaPlan(
            newlyEnteredFolders = newlyEnteredFolders.values.toList(),
            foldersNeedingRefresh = foldersNeedingRefresh,
            changedAudioFiles = changedAudioById.values.toList(),
            driveFileIdsToDelete = driveFileIdsToDelete,
            shortcutsToResolve = shortcutsToResolve,
            changedManifests = changedManifests.values.toList(),
            appMetadataTouched = appMetadataTouched,
        )
    }
}
