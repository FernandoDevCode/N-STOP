package com.stash.feature.home

import com.stash.core.model.Track

/** Real saved tracks only; a saved song is not evidence of listening history. */
data class LibraryDiscoverySeeds(
    val artists: List<Track> = emptyList(),
    val songs: List<Track> = emptyList(),
    val hasMusic: Boolean = false,
)

internal fun libraryDiscoverySeeds(tracks: List<Track>): LibraryDiscoverySeeds {
    val eligible = tracks.filter { it.id > 0 && it.artist.isNotBlank() && it.title.isNotBlank() && !it.matchDismissed }
    val ranked = eligible.sortedWith(compareByDescending<Track> { it.isLikedInSonora || it.spotifySavedAt != null || it.ytMusicSavedAt != null }
        .thenByDescending { it.playCount }.thenByDescending { it.dateAdded }.thenBy { it.id })
    val artists = ranked.groupBy { it.artist.trim().lowercase() }.values
        .sortedWith(compareByDescending<List<Track>> { it.size }
            .thenByDescending { group -> group.sumOf { it.playCount.toLong() } }
            .thenBy { it.first().artist.lowercase() })
        .take(12).map { it.first() }
    // Diverse seed songs; never generate duplicate stations from repeated membership.
    val songs = ranked.distinctBy { it.artist.trim().lowercase() }.take(12)
    return LibraryDiscoverySeeds(artists, songs, tracks.isNotEmpty())
}
