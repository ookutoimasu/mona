package com.example.data.importer

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.data.db.LyricsEntity
import com.example.data.db.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ImportProgress(
    val isImporting: Boolean = false,
    val processed: Int = 0,
    val total: Int = 0,
    val currentFile: String = "",
)

data class ImportResult(
    val tracks: List<TrackEntity>,
    val lyrics: List<LyricsEntity>,
    val skippedCount: Int,
)

/**
 * Zero-permission Storage Access Framework (SAF) importer for individual audio files and recursive folders.
 */
class LocalMusicImporter(private val context: Context) {

    private val coverFileNames = setOf(
        "cover.jpg", "cover.jpeg", "cover.png",
        "folder.jpg", "folder.jpeg", "folder.png",
        "front.jpg", "front.jpeg", "front.png",
    )

    suspend fun importFiles(
        uris: List<Uri>,
        onProgress: (ImportProgress) -> Unit,
    ): ImportResult = withContext(Dispatchers.IO) {
        val tracks = mutableListOf<TrackEntity>()
        val lyricsList = mutableListOf<LyricsEntity>()
        var skipped = 0

        uris.forEachIndexed { index, uri ->
            persistPermissionSafely(uri)
            val mime = context.contentResolver.getType(uri)
            val doc = DocumentFile.fromSingleUri(context, uri)
            val name = doc?.name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Track ${index + 1}"

            onProgress(
                ImportProgress(
                    isImporting = true,
                    processed = index + 1,
                    total = uris.size,
                    currentFile = name,
                ),
            )

            if (!AudioMetadataParser.isSupportedAudioFile(name, mime)) {
                skipped++
                return@forEachIndexed
            }

            val parsed = AudioMetadataParser.parseToTrack(
                context = context,
                uri = uri,
                displayNameOverride = name,
                folderName = "Local Files",
            )
            if (parsed != null) {
                tracks.add(parsed)
                parsed.embeddedLyrics?.let { text ->
                    lyricsList.add(buildLyricsEntity(parsed.id, text, "EMBEDDED"))
                }
            } else {
                skipped++
            }
        }

        ImportResult(tracks = tracks, lyrics = lyricsList, skippedCount = skipped)
    }

    suspend fun importFolder(
        treeUri: Uri,
        onProgress: (ImportProgress) -> Unit,
    ): ImportResult = withContext(Dispatchers.IO) {
        persistPermissionSafely(treeUri)
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext ImportResult(emptyList(), emptyList(), 0)

        data class ScannedAudio(
            val doc: DocumentFile,
            val folderName: String,
            val folderCoverUri: Uri?,
            val siblingLrcUri: Uri?,
        )

        val discovered = mutableListOf<ScannedAudio>()
        var skipped = 0

        fun walk(dir: DocumentFile, currentFolderName: String, depth: Int) {
            if (depth > 8) return
            val children = dir.listFiles()
            val coverDoc = children.firstOrNull { child ->
                child.isFile && child.name?.lowercase() in coverFileNames
            }
            val lrcByBase = children
                .filter { it.isFile && it.name?.lowercase()?.endsWith(".lrc") == true }
                .associateBy { it.name!!.substringBeforeLast('.').lowercase() }

            for (child in children) {
                when {
                    child.isDirectory -> {
                        val subName = child.name ?: currentFolderName
                        if (!subName.startsWith(".") && subName != "_app") {
                            walk(child, subName, depth + 1)
                        }
                    }
                    child.isFile -> {
                        val name = child.name ?: continue
                        val lower = name.lowercase()
                        if (lower in coverFileNames || lower.endsWith(".lrc")) continue
                        if (AudioMetadataParser.isSupportedAudioFile(name, child.type)) {
                            val base = name.substringBeforeLast('.').lowercase()
                            discovered.add(
                                ScannedAudio(
                                    doc = child,
                                    folderName = currentFolderName,
                                    folderCoverUri = coverDoc?.uri,
                                    siblingLrcUri = lrcByBase[base]?.uri,
                                ),
                            )
                        } else {
                            skipped++
                        }
                    }
                }
            }
        }

        val rootName = rootDoc.name ?: "Music"
        onProgress(ImportProgress(isImporting = true, processed = 0, total = 0, currentFile = rootName))
        walk(rootDoc, rootName, 0)

        val coverCacheByUri = mutableMapOf<Uri, ByteArray?>()
        val tracks = mutableListOf<TrackEntity>()
        val lyricsList = mutableListOf<LyricsEntity>()

        discovered.forEachIndexed { index, item ->
            val fileName = item.doc.name ?: "Track ${index + 1}"
            onProgress(
                ImportProgress(
                    isImporting = true,
                    processed = index + 1,
                    total = discovered.size,
                    currentFile = fileName,
                ),
            )

            val folderCoverBytes = item.folderCoverUri?.let { coverUri ->
                coverCacheByUri.getOrPut(coverUri) {
                    runCatching {
                        context.contentResolver.openInputStream(coverUri)?.use { it.readBytes() }
                    }.getOrNull()
                }
            }

            val siblingLrcText = item.siblingLrcUri?.let { lrcUri ->
                runCatching {
                    context.contentResolver.openInputStream(lrcUri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
            }

            val parsed = AudioMetadataParser.parseToTrack(
                context = context,
                uri = item.doc.uri,
                displayNameOverride = fileName,
                folderName = item.folderName,
                fallbackCoverBytes = folderCoverBytes,
                siblingLyrics = siblingLrcText,
            )

            if (parsed != null) {
                tracks.add(parsed)
                if (!siblingLrcText.isNullOrBlank()) {
                    lyricsList.add(buildLyricsEntity(parsed.id, siblingLrcText, "LRC_FILE"))
                } else if (!parsed.embeddedLyrics.isNullOrBlank()) {
                    lyricsList.add(buildLyricsEntity(parsed.id, parsed.embeddedLyrics, "EMBEDDED"))
                }
            } else {
                skipped++
            }
        }

        ImportResult(tracks = tracks, lyrics = lyricsList, skippedCount = skipped)
    }

    private fun buildLyricsEntity(trackId: String, rawText: String, source: String): LyricsEntity {
        val isSynced = Regex("""\[\d{2}:\d{2}(?:\.\d{2,3})?]""").containsMatchIn(rawText)
        return LyricsEntity(
            trackId = trackId,
            syncedLrc = if (isSynced) rawText else null,
            plainLyrics = if (!isSynced) rawText else null,
            source = source,
        )
    }

    private fun persistPermissionSafely(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }
}
