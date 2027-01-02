package com.example.ui

import com.example.data.db.TrackEntity
import com.example.data.metadata.parseTrackArtists
import java.util.Locale
import kotlin.math.abs

/**
 * Pure, unit-testable album grouping, homonym splitting, completeness classification,
 * and composite `(albumName, artistName)` lookup engine.
 */
object AlbumGrouper {

    fun buildAlbumKey(albumName: String, artistName: String): String =
        "${albumName.trim().lowercase(Locale.ROOT)}::${artistName.trim().lowercase(Locale.ROOT)}"

    /**
     * Groups tracks into [AlbumGroup]s while keeping same-name albums by different artists separate
     * (e.g. `XXXTentacion — 17 (2017)` vs `tarab — 17 (2026)`), without splitting genuine
     * collaborative tracks or compilations that belong to the same release.
     */
    fun buildAlbumGroups(
        tracks: List<TrackEntity>,
        pinnedAlbums: Set<String>,
    ): List<AlbumGroup> {
        if (tracks.isEmpty()) return emptyList()

        // 1. Group by normalized album title (case-insensitive)
        val byNormalizedTitle = LinkedHashMap<String, MutableList<TrackEntity>>()
        for (track in tracks) {
            val rawName = track.album.trim().ifBlank { "Unknown Album" }
            val normTitle = rawName.lowercase(Locale.ROOT)
            byNormalizedTitle.getOrPut(normTitle) { mutableListOf() }.add(track)
        }

        val groups = mutableListOf<AlbumGroup>()
        for ((_, titleTracks) in byNormalizedTitle) {
            // Preserve the most frequent non-blank display casing for this album title
            val displayAlbumName = titleTracks
                .map { it.album.trim().ifBlank { "Unknown Album" } }
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key ?: "Unknown Album"

            // 2. Partition by primary owner key within this album title
            val ownerBuckets = LinkedHashMap<String, MutableList<TrackEntity>>()
            for (track in titleTracks) {
                val ownerKey = resolveTrackOwnerKey(track)
                ownerBuckets.getOrPut(ownerKey) { mutableListOf() }.add(track)
            }

            // 3. Smart merge sub-groups belonging to the same collaborative release:
            //    merge iff release years match within <= 1 year (when both present) AND parsed artists intersect.
            val mergedBuckets = mergeCompatibleOwnerBuckets(ownerBuckets)

            for (bucketTracks in mergedBuckets) {
                val sorted = bucketTracks.sortedWith(
                    compareBy<TrackEntity> { it.trackNumber ?: Int.MAX_VALUE }
                        .thenBy { it.title.lowercase(Locale.ROOT) },
                )
                val primaryArtist = resolvePrimaryAlbumArtist(sorted)
                val albumKey = buildAlbumKey(displayAlbumName, primaryArtist)
                val year = resolveAlbumYear(sorted)
                val isComplete = isAlbumComplete(displayAlbumName, sorted)
                val isPinned = albumKey in pinnedAlbums || displayAlbumName in pinnedAlbums

                groups.add(
                    AlbumGroup(
                        name = displayAlbumName,
                        artist = primaryArtist,
                        year = year,
                        tracks = sorted,
                        coverPath = sorted.firstOrNull { !it.coverPath.isNullOrBlank() }?.coverPath,
                        totalDurationMs = sorted.sumOf { it.durationMs },
                        latestAddedAt = sorted.maxOfOrNull { it.addedAt } ?: 0L,
                        latestPlayedAt = sorted.maxOfOrNull { it.lastPlayedAt } ?: 0L,
                        isPinned = isPinned,
                        albumKey = albumKey,
                        isComplete = isComplete,
                    ),
                )
            }
        }

        return groups.sortedWith(
            compareBy<AlbumGroup> { it.name.lowercase(Locale.ROOT) }
                .thenBy { it.artist.lowercase(Locale.ROOT) },
        )
    }

    /**
     * Strict 100% completeness check used to filter partial rips, single-track albums,
     * and untagged playlist dumps when `Show incomplete albums` is OFF.
     * An album is complete ONLY when it has a valid name, a valid `trackTotal` in `2..99`,
     * and `tracks.size >= expectedTotal`.
     */
    fun isAlbumComplete(albumName: String, tracks: List<TrackEntity>): Boolean {
        if (tracks.isEmpty() || !isValidAlbumName(albumName)) return false

        val validTotals = tracks.mapNotNull { it.trackTotal?.takeIf { total -> total in 2..99 } }
        if (validTotals.isEmpty()) return false

        val expectedTotal = validTotals
            .groupingBy { it }
            .eachCount()
            .maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })!!
            .key
        return tracks.size >= expectedTotal
    }

    /**
     * Resolves an album by composite `(albumName, artistName)` first (with parsed-artist overlap),
     * falling back to `albumName`-only matching if no artist was supplied.
     */
    fun findAlbum(
        albums: List<AlbumGroup>,
        albumName: String,
        artistName: String?,
    ): AlbumGroup? {
        val byName = albums.filter { it.name.equals(albumName, ignoreCase = true) }
        if (byName.size <= 1) return byName.firstOrNull()

        val cleanArtist = artistName?.trim().orEmpty()
        if (cleanArtist.isNotEmpty()) {
            byName.firstOrNull { it.artist.equals(cleanArtist, ignoreCase = true) }?.let { return it }

            val targetArtists = parseTrackArtists(cleanArtist)
                .map { it.lowercase(Locale.ROOT) }
                .filter { it.isNotBlank() }
                .toSet()
            if (targetArtists.isNotEmpty()) {
                byName.firstOrNull { album ->
                    val albumArtists = parseTrackArtists(album.artist)
                        .map { it.lowercase(Locale.ROOT) }
                    albumArtists.any { it in targetArtists } ||
                        album.tracks.any { track ->
                            parseTrackArtists(track.artist).any { it.lowercase(Locale.ROOT) in targetArtists }
                        }
                }?.let { return it }
            }
        }

        return byName.firstOrNull()
    }

    private fun resolveTrackOwnerKey(track: TrackEntity): String {
        val rawAlbumArtist = track.albumArtist.trim()
        if (rawAlbumArtist.isNotBlank() && !rawAlbumArtist.equals("Unknown Artist", ignoreCase = true)) {
            if (rawAlbumArtist.equals("Various Artists", ignoreCase = true)) {
                return "various artists"
            }
            val first = parseTrackArtists(rawAlbumArtist).firstOrNull() ?: rawAlbumArtist
            return first.trim().lowercase(Locale.ROOT)
        }
        val rawArtist = track.artist.trim()
        if (rawArtist.isNotBlank() && !rawArtist.equals("Unknown Artist", ignoreCase = true)) {
            if (rawArtist.equals("Various Artists", ignoreCase = true)) {
                return "various artists"
            }
            val first = parseTrackArtists(rawArtist).firstOrNull() ?: rawArtist
            return first.trim().lowercase(Locale.ROOT)
        }
        return "unknown artist"
    }

    private fun mergeCompatibleOwnerBuckets(
        ownerBuckets: LinkedHashMap<String, MutableList<TrackEntity>>,
    ): List<List<TrackEntity>> {
        if (ownerBuckets.size <= 1) return ownerBuckets.values.toList()

        data class MergeCluster(
            val ownerKeys: MutableSet<String>,
            val tracks: MutableList<TrackEntity>,
            val artists: MutableSet<String>,
            var year: Int?,
        )

        fun extractArtistSet(list: List<TrackEntity>): MutableSet<String> {
            val out = LinkedHashSet<String>()
            for (t in list) {
                for (a in parseTrackArtists(t.artist)) {
                    val norm = a.trim().lowercase(Locale.ROOT)
                    if (norm.isNotBlank() && norm != "unknown artist") out.add(norm)
                }
                if (t.albumArtist.isNotBlank()) {
                    for (a in parseTrackArtists(t.albumArtist)) {
                        val norm = a.trim().lowercase(Locale.ROOT)
                        if (norm.isNotBlank() && norm != "unknown artist") out.add(norm)
                    }
                }
            }
            return out
        }

        val clusters = ownerBuckets.entries.map { (ownerKey, list) ->
            MergeCluster(
                ownerKeys = linkedSetOf(ownerKey),
                tracks = list.toMutableList(),
                artists = extractArtistSet(list),
                year = resolveAlbumYear(list),
            )
        }.toMutableList()

        var mergedAny = true
        while (mergedAny && clusters.size > 1) {
            mergedAny = false
            outer@ for (i in 0 until clusters.size) {
                for (j in i + 1 until clusters.size) {
                    val a = clusters[i]
                    val b = clusters[j]
                    val yearsCompatible = a.year == null || b.year == null || abs(a.year!! - b.year!!) <= 1
                    val artistsIntersect = a.artists.any { it in b.artists }
                    if (yearsCompatible && artistsIntersect) {
                        a.ownerKeys.addAll(b.ownerKeys)
                        a.tracks.addAll(b.tracks)
                        a.artists.addAll(b.artists)
                        if (a.year == null) a.year = b.year
                        clusters.removeAt(j)
                        mergedAny = true
                        break@outer
                    }
                }
            }
        }

        return clusters.map { it.tracks }
    }

    private fun resolvePrimaryAlbumArtist(tracks: List<TrackEntity>): String {
        val explicitAlbumArtists = tracks
            .map { it.albumArtist.trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
        if (explicitAlbumArtists.isNotEmpty()) {
            return explicitAlbumArtists
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key ?: "Unknown Artist"
        }
        return tracks
            .map { it.artist.trim().ifBlank { "Unknown Artist" } }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key ?: "Unknown Artist"
    }

    private fun resolveAlbumYear(tracks: List<TrackEntity>): Int? {
        val years = tracks.mapNotNull { it.year?.takeIf { y -> y in 1900..2100 } }
        if (years.isEmpty()) return null
        return years
            .groupingBy { it }
            .eachCount()
            .maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            ?.key
    }
}
