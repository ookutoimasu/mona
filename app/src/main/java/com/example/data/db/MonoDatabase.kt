package com.example.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY addedAt DESC")
    fun observeAllTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE isFavorite = 1 ORDER BY addedAt DESC")
    fun observeFavoriteTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT 20")
    fun observeRecentTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TrackEntity?

    @Query("SELECT * FROM tracks ORDER BY addedAt DESC")
    suspend fun getAllSnapshot(): List<TrackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tracks: List<TrackEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(track: TrackEntity)

    @Query("UPDATE tracks SET isFavorite = :favorite WHERE id = :trackId")
    suspend fun setFavorite(trackId: String, favorite: Boolean)

    @Query("UPDATE tracks SET lastPlayedAt = :timestamp WHERE id = :trackId")
    suspend fun updateLastPlayed(trackId: String, timestamp: Long)

    @Query("UPDATE tracks SET durationMs = :durationMs WHERE id = :trackId AND durationMs <= 0")
    suspend fun updateDurationIfMissing(trackId: String, durationMs: Long)

    @Query("UPDATE tracks SET coverPath = NULL")
    suspend fun clearAllCoverPaths()

    @Query("SELECT * FROM tracks WHERE driveFileId = :driveFileId LIMIT 1")
    suspend fun getByDriveFileId(driveFileId: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE monaId = :monaId LIMIT 1")
    suspend fun getByMonaId(monaId: String): TrackEntity?

    @Query("UPDATE tracks SET localCachePath = :localCachePath, isOffline = :isOffline, downloadState = :downloadState WHERE id = :trackId")
    suspend fun updateDownloadStatus(
        trackId: String,
        localCachePath: String?,
        isOffline: Boolean,
        downloadState: Int,
    )

    @Query("UPDATE tracks SET localCachePath = NULL, isOffline = 0, downloadState = 0 WHERE sourceType = 'GDRIVE'")
    suspend fun clearAllDriveDownloads()

    @Query("DELETE FROM tracks WHERE sourceType = 'GDRIVE'")
    suspend fun deleteAllDriveTracks()

    @Query("DELETE FROM tracks WHERE id = :trackId")
    suspend fun deleteById(trackId: String)

    @Query("DELETE FROM tracks")
    suspend fun deleteAll()

    @Query("UPDATE tracks SET artist = 'Unknown Artist' WHERE artist = 'Неизвестный исполнитель' OR TRIM(artist) = ''")
    suspend fun normalizeLegacyArtist()

    @Query("UPDATE tracks SET album = 'Unknown Album' WHERE album IN ('Неизвестный альбом', 'Без альбома') OR TRIM(album) = ''")
    suspend fun normalizeLegacyAlbum()

    @Query("UPDATE tracks SET albumArtist = 'Unknown Artist' WHERE albumArtist = 'Неизвестный исполнитель'")
    suspend fun normalizeLegacyAlbumArtist()

    @Query("UPDATE tracks SET folderName = 'Local Files' WHERE folderName = 'Локальные файлы'")
    suspend fun normalizeLegacyLocalFolder()

    @Query("UPDATE tracks SET folderName = 'Device' WHERE folderName = 'Устройство' OR TRIM(folderName) = ''")
    suspend fun normalizeLegacyDeviceFolder()
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun observeAllPlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_tracks ORDER BY playlistId ASC, position ASC")
    fun observeAllCrossRefs(): Flow<List<PlaylistTrackCrossRef>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getRefsForPlaylist(playlistId: String): List<PlaylistTrackCrossRef>

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun getMaxPosition(playlistId: String): Int

    @Query("SELECT * FROM playlists WHERE id = :playlistId LIMIT 1")
    suspend fun getPlaylistById(playlistId: String): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE externalSlug = :externalSlug LIMIT 1")
    suspend fun getPlaylistByExternalSlug(externalSlug: String): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylist(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET name = :name, description = :description, customCoverPath = :customCoverPath WHERE id = :playlistId")
    suspend fun updatePlaylistMeta(
        playlistId: String,
        name: String,
        description: String,
        customCoverPath: String?,
    )

    @Query("UPDATE playlists SET isPinned = :pinned WHERE id = :playlistId")
    suspend fun setPlaylistPinned(playlistId: String, pinned: Boolean)

    @Query("UPDATE playlists SET updatedAt = :updatedAt WHERE id = :playlistId")
    suspend fun touchPlaylistUpdatedAt(playlistId: String, updatedAt: Long)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCrossRef(ref: PlaylistTrackCrossRef)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCrossRefs(refs: List<PlaylistTrackCrossRef>)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeTrackFromPlaylist(playlistId: String, trackId: String)

    @Query("SELECT playlistId FROM playlist_tracks WHERE trackId = :trackId")
    suspend fun getPlaylistIdsForTrack(trackId: String): List<String>

    @Query("DELETE FROM playlist_tracks WHERE trackId = :trackId")
    suspend fun removeTrackFromAllPlaylists(trackId: String)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun clearPlaylistTracks(playlistId: String)

    @Query("DELETE FROM playlists")
    suspend fun deleteAllPlaylists()

    @Transaction
    suspend fun replacePlaylistOrder(playlistId: String, orderedTrackIds: List<String>) {
        clearPlaylistTracks(playlistId)
        val refs = orderedTrackIds.mapIndexed { idx, trackId ->
            PlaylistTrackCrossRef(playlistId = playlistId, trackId = trackId, position = idx)
        }
        if (refs.isNotEmpty()) {
            upsertCrossRefs(refs)
        }
        touchPlaylistUpdatedAt(playlistId, System.currentTimeMillis())
    }
}

@Dao
interface LyricsDao {
    @Query("SELECT * FROM lyrics_cache WHERE trackId = :trackId LIMIT 1")
    fun observeLyrics(trackId: String): Flow<LyricsEntity?>

    @Query("SELECT * FROM lyrics_cache WHERE trackId = :trackId LIMIT 1")
    suspend fun getByTrackId(trackId: String): LyricsEntity?

    @Query("SELECT * FROM lyrics_cache")
    suspend fun getAllSnapshot(): List<LyricsEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(lyrics: LyricsEntity)

    @Query("DELETE FROM lyrics_cache WHERE trackId = :trackId")
    suspend fun deleteByTrackId(trackId: String)

    @Query("DELETE FROM lyrics_cache")
    suspend fun deleteAll()
}

@Database(
    entities = [
        TrackEntity::class,
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        LyricsEntity::class,
    ],
    version = 8,
    exportSchema = false,
)
abstract class MonoDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun lyricsDao(): LyricsDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN description TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN customCoverPath TEXT")
                db.execSQL("UPDATE tracks SET artist = 'Unknown Artist' WHERE artist = 'Неизвестный исполнитель' OR TRIM(artist) = ''")
                db.execSQL("UPDATE tracks SET album = 'Unknown Album' WHERE album IN ('Неизвестный альбом', 'Без альбома') OR TRIM(album) = ''")
                db.execSQL("UPDATE tracks SET albumArtist = 'Unknown Artist' WHERE albumArtist = 'Неизвестный исполнитель'")
                db.execSQL("UPDATE tracks SET folderName = 'Local Files' WHERE folderName = 'Локальные файлы'")
                db.execSQL("UPDATE tracks SET folderName = 'Device' WHERE folderName = 'Устройство' OR TRIM(folderName) = ''")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN driveMd5 TEXT")
                db.execSQL("ALTER TABLE tracks ADD COLUMN driveModifiedTime TEXT")
                db.execSQL("ALTER TABLE tracks ADD COLUMN driveParentFolderId TEXT")
                db.execSQL("ALTER TABLE tracks ADD COLUMN driveLrcFileId TEXT")
                db.execSQL("ALTER TABLE tracks ADD COLUMN downloadState INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE tracks SET downloadState = 2 WHERE sourceType = 'LOCAL' OR isOffline = 1")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN monaId TEXT")
                db.execSQL("ALTER TABLE tracks ADD COLUMN driveRelativePath TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracks_monaId ON tracks(monaId)")
                db.execSQL("ALTER TABLE playlists ADD COLUMN externalSlug TEXT")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_playlists_externalSlug ON playlists(externalSlug)")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE playlists SET updatedAt = createdAt WHERE updatedAt = 0")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN trackTotal INTEGER")
            }
        }

        @Volatile
        private var instance: MonoDatabase? = null

        fun getInstance(context: Context): MonoDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    MonoDatabase::class.java,
                    "mono_music.db",
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                    )
                    .build()
                    .also { instance = it }
            }
        }
    }
}
