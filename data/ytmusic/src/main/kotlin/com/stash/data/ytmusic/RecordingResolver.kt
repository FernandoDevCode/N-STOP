package com.stash.data.ytmusic

import com.stash.data.ytmusic.model.AlbumSearch
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

/**
 * Shared metadata resolver. No audio extraction, mutations or search-rank influence.
 * Only successes are cached; a missing result or failed request stays retryable.
 */
@Singleton
class RecordingResolver @Inject constructor(
    private val music: YTMusicApiClient,
    http: OkHttpClient,
) {
    private val web = YouTubeWebSearchClient(http)
    private val mutex = Mutex()
    private data class Cached(val result: RecordingCandidate, val expires: Long)
    private val cache = LinkedHashMap<RecordingTarget, Cached>(32, .75f, true)

    suspend fun resolve(target: RecordingTarget): RecordingCandidate? {
        if (target.title.isBlank() || target.artist.isBlank() || target.album.isNullOrBlank() ||
            (target.durationMs ?: 0) <= 0) return null
        mutex.withLock { cache[target]?.takeIf { it.expires > System.currentTimeMillis() }?.result }
            ?.let { return it }
        val match = resolveUncached(target) ?: return null
        mutex.withLock {
            cache[target] = Cached(match, System.currentTimeMillis() + 24 * 60 * 60_000L)
            while (cache.size > 256) cache.remove(cache.keys.first())
        }
        return match
    }

    private fun YTMusicCatalogItem.candidate(): RecordingCandidate? {
        if (kind != YTMusicCatalogItem.Kind.TRACK) return null
        val artist = subtitle?.takeIf { it.isNotBlank() } ?: return null
        return RecordingCandidate(id, title, artist, releaseTitle, durationMs,
            isExplicit, RecordingEvidence.MUSIC_TRACK)
    }

    private suspend fun resolveUncached(target: RecordingTarget): RecordingCandidate? {
        val album = requireNotNull(target.album)
        val albumResults = music.searchAlbums(album, target.artist)
        val songs = music.searchCatalog(listOf(target.artist, target.title, album).joinToString(" "))
        val musicCandidates = songs.mapNotNull { it.candidate() }.toMutableList()
        val albumMatches = (albumResults as? AlbumSearch.Answered)?.albums.orEmpty().filter {
            RecordingEquivalence.key(it.title) == RecordingEquivalence.key(album) &&
                RecordingEquivalence.key(it.artist) == RecordingEquivalence.key(target.artist) &&
                (target.year == null || target.year == it.year)
        }.distinctBy { it.id }
        // Do not guess between editions with the same visible name.
        if (albumMatches.size == 1) {
            val detail = music.getAlbum(albumMatches.single().id)
            if (RecordingEquivalence.key(detail.title) == RecordingEquivalence.key(album) &&
                RecordingEquivalence.key(detail.artist) == RecordingEquivalence.key(target.artist) &&
                (target.year == null || target.year == detail.year)) {
                for (track in detail.tracks) {
                    val known = musicCandidates.firstOrNull { it.videoId == track.videoId }
                    musicCandidates += RecordingCandidate(track.videoId, track.title, track.artist, detail.title,
                        (track.durationSeconds * 1000).toLong(), known?.explicit, RecordingEvidence.ALBUM_TRACK)
                }
            }
        }
        val compatible = musicCandidates.filter { RecordingEquivalence.accepts(target, it) }
        if (compatible.isNotEmpty()) return RecordingEquivalence.select(target, compatible)
        // A failed album lookup is not evidence of catalog absence.
        if (albumResults is AlbumSearch.Failed) return null
        val query = listOf(target.artist, target.title).joinToString(" ")
        val plainSongs = music.searchCatalog(query).mapNotNull { it.candidate() }
        val plainCompatible = plainSongs.filter { RecordingEquivalence.accepts(target, it) }
        if (plainCompatible.isNotEmpty()) return RecordingEquivalence.select(target, plainCompatible)
        val webResults = web.search(query + " official audio").videos
        return RecordingEquivalence.select(target, webResults.mapNotNull { RecordingEquivalence.webCandidate(target, it) })
    }
}
