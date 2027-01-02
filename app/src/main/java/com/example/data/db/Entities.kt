package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.File

@Entity(
    tableName = "tracks",
    indices = [Index(value = ["monaId"], name = "index_tracks_monaId")],
)
data class TrackEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String = "",
    val trackNumber: Int? = null,
    val trackTotal: Int? = null,
    val year: Int? = null,
    val durationMs: Long = 0L,
    val format: String = "MP3",
    val bitrateKbps: Int = 0,
    val sourceUri: String,
    val localCachePath: String? = null,
    val coverPath: String? = null,
    val folderName: String = "Device",
    val fileName: String = "",
    val fileSizeBytes: Long = 0L,
    val embeddedLyrics: String? = null,
    val isFavorite: Boolean = false,
    val isOffline: Boolean = true,
    val sourceType: String = SOURCE_LOCAL,
    val driveFileId: String? = null,
    val driveMd5: String? = null,
    val driveModifiedTime: String? = null,
    val driveParentFolderId: String? = null,
    val driveLrcFileId: String? = null,
    val downloadState: Int = DOWNLOAD_DONE,
    val addedAt: Long = System.currentTimeMillis(),
    val lastPlayedAt: Long = 0L,
    val monaId: String? = null,
    val driveRelativePath: String? = null,
) {
    val playableUri: String
        get() {
            val cached = localCachePath?.takeIf { it.isNotBlank() }
            if (cached != null && File(cached).exists()) {
                return "file://$cached"
            }
            if (sourceType == SOURCE_GDRIVE && !driveFileId.isNullOrBlank()) {
                return "https://www.googleapis.com/drive/v3/files/$driveFileId?alt=media"
            }
            return sourceUri
        }

    val isCloudOnly: Boolean
        get() = sourceType == SOURCE_GDRIVE && !isOffline

    val isDownloadedCloud: Boolean
        get() = sourceType == SOURCE_GDRIVE && isOffline && downloadState == DOWNLOAD_DONE

    companion object {
        const val SOURCE_LOCAL = "LOCAL"
        const val SOURCE_GDRIVE = "GDRIVE"
        const val SOURCE_SHARED = "SHARED"

        const val DOWNLOAD_NONE = 0
        const val DOWNLOAD_IN_PROGRESS = 1
        const val DOWNLOAD_DONE = 2
        const val DOWNLOAD_FAILED = 3
    }
}

@Entity(
    tableName = "playlists",
    indices = [Index(value = ["externalSlug"], name = "index_playlists_externalSlug", unique = true)],
)
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val customCoverPath: String? = null,
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val externalSlug: String? = null,
    val updatedAt: Long = createdAt,
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackId"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("trackId")],
)
data class PlaylistTrackCrossRef(
    val playlistId: String,
    val trackId: String,
    val position: Int,
)

@Entity(tableName = "lyrics_cache")
data class LyricsEntity(
    @PrimaryKey val trackId: String,
    val syncedLrc: String? = null,
    val plainLyrics: String? = null,
    val source: String = "EMBEDDED",
    val updatedAt: Long = System.currentTimeMillis(),
)
