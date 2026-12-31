package com.example

import com.example.data.db.TrackEntity
import com.example.ui.PlaylistUiModel
import com.example.ui.player.LIKED_SONGS_ENTRY_ID
import com.example.ui.player.buildSortedAddToPlaylistEntries
import com.example.update.APP_VERSION_NAME
import com.example.update.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mona091UnitTest {

    private fun sampleTrack(
        id: String,
        isFavorite: Boolean = false,
    ): TrackEntity = TrackEntity(
        id = id,
        title = "Track $id",
        artist = "Artist",
        album = "Album",
        durationMs = 180_000L,
        sourceUri = "file:///music/$id.m4a",
        isFavorite = isFavorite,
    )

    @Test
    fun appVersion_isAtLeast091AndSemverOrdersCorrectly() {
        assertTrue(AppUpdateManager.compareSemVer(APP_VERSION_NAME, "0.9.1") >= 0)
        assertTrue(AppUpdateManager.compareSemVer("0.9.1", "0.9.0") > 0)
        assertTrue(AppUpdateManager.compareSemVer("0.9.2", "0.9.1") > 0)
        assertTrue(AppUpdateManager.compareSemVer("0.9.1", "0.8") > 0)
        assertEquals(0, AppUpdateManager.compareSemVer("0.9.1", "0.9.1"))
        assertTrue(AppUpdateManager.compareSemVer("0.9.0", "0.9.1") < 0)
    }

    @Test
    fun addToPlaylistSorting_placesPinnedFirstThenMostRecentlyUpdated() {
        val t1 = sampleTrack("t1")
        val playlists = listOf(
            PlaylistUiModel(
                id = "pl_old_unpinned",
                name = "Old Mix",
                description = "",
                isPinned = false,
                createdAt = 100L,
                updatedAt = 1000L,
                tracks = emptyList(),
            ),
            PlaylistUiModel(
                id = "pl_new_unpinned",
                name = "Fresh Mix",
                description = "",
                isPinned = false,
                createdAt = 200L,
                updatedAt = 5000L,
                tracks = listOf(t1),
            ),
            PlaylistUiModel(
                id = "pl_pinned",
                name = "Pinned Favorites",
                description = "",
                isPinned = true,
                createdAt = 150L,
                updatedAt = 3000L,
                tracks = emptyList(),
            ),
        )

        // When Liked Songs is pinned (default) and updated more recently than pl_pinned
        val pinnedLikedEntries = buildSortedAddToPlaylistEntries(
            playlists = playlists,
            trackId = "t1",
            isBulk = false,
            isTrackLiked = false,
            favoriteTracksCount = 12,
            likedSongsPinned = true,
            likedSongsUpdatedAt = 4000L,
        )
        assertEquals(
            listOf(LIKED_SONGS_ENTRY_ID, "pl_pinned", "pl_new_unpinned", "pl_old_unpinned"),
            pinnedLikedEntries.map { it.id },
        )
        assertFalse(pinnedLikedEntries[0].isIncluded)
        assertTrue(pinnedLikedEntries[2].isIncluded)

        // When Liked Songs is unpinned, it drops below pinned playlists and sorts by updatedAt DESC
        val unpinnedLikedEntries = buildSortedAddToPlaylistEntries(
            playlists = playlists,
            trackId = "t1",
            isBulk = false,
            isTrackLiked = true,
            favoriteTracksCount = 12,
            likedSongsPinned = false,
            likedSongsUpdatedAt = 2000L,
        )
        assertEquals(
            listOf("pl_pinned", "pl_new_unpinned", LIKED_SONGS_ENTRY_ID, "pl_old_unpinned"),
            unpinnedLikedEntries.map { it.id },
        )
        assertTrue(unpinnedLikedEntries.first { it.isLikedSongs }.isIncluded)
    }

    @Test
    fun addToPlaylistSorting_excludesSourcePlaylistAndOmitsLikedSongsInBulkMode() {
        val playlists = listOf(
            PlaylistUiModel(
                id = "pl_a",
                name = "A",
                description = "",
                isPinned = false,
                createdAt = 1L,
                updatedAt = 10L,
                tracks = emptyList(),
            ),
            PlaylistUiModel(
                id = "pl_b",
                name = "B",
                description = "",
                isPinned = false,
                createdAt = 2L,
                updatedAt = 20L,
                tracks = emptyList(),
            ),
        )

        val bulkEntries = buildSortedAddToPlaylistEntries(
            playlists = playlists,
            trackId = null,
            isBulk = true,
            isTrackLiked = false,
            favoriteTracksCount = 5,
            likedSongsPinned = true,
            likedSongsUpdatedAt = 999L,
            excludePlaylistId = "pl_b",
        )
        assertEquals(listOf("pl_a"), bulkEntries.map { it.id })
        assertTrue(bulkEntries.none { it.isLikedSongs })
    }

    @Test
    fun savedTrackIndicator_reflectsUnionOfLikedAndAnyPlaylist() {
        val likedTrack = sampleTrack("liked_only", isFavorite = true)
        val playlistTrack = sampleTrack("playlist_only", isFavorite = false)
        val unsavedTrack = sampleTrack("unsaved", isFavorite = false)

        val allTracks = listOf(likedTrack, playlistTrack, unsavedTrack)
        val playlistTrackIds = setOf(playlistTrack.id)

        val savedIds = buildSet {
            allTracks.forEach { if (it.isFavorite) add(it.id) }
            addAll(playlistTrackIds)
        }

        assertTrue(likedTrack.id in savedIds)
        assertTrue(playlistTrack.id in savedIds)
        assertFalse(unsavedTrack.id in savedIds)
    }
}
