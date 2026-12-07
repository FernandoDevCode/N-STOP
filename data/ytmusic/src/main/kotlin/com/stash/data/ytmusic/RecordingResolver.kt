package com.stash.data.ytmusic

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    @ApplicationContext context: Context,
) {
    private val web = YouTubeWebSearchClient(http)
    private val mutex = Mutex()
    private data class Cached(val result: RecordingCandidate, val expires: Long)
    private val cache = LinkedHashMap<RecordingTarget, Cached>(32, .75f, true)
    private val links = context.getSharedPreferences("sonora_verified_recordings_v2", Context.MODE_PRIVATE)

    suspend fun resolve(target: RecordingTarget): RecordingCandidate? {
        if (target.title.isBlank() || target.artist.isBlank() || target.album.isNullOrBlank() ||
            (target.durationMs ?: 0) <= 0) return null
        val cacheKey = persistentKey(target)
        val cached = withContext(Dispatchers.IO) {
            mutex.withLock {
                cache[target]?.takeIf { it.expires > System.currentTimeMillis() }?.result
                    ?: cacheKey?.let { readLink(it, target) }
            }
        }
        if (cached != null) return cached
        val match = resolveUncached(target) ?: return null
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val expires = System.currentTimeMillis() + 24 * 60 * 60_000L
                cache[target] = Cached(match, expires)
                while (cache.size > 256) cache.remove(cache.keys.first())
                if (cacheKey != null) writeLink(cacheKey, match, expires)
            }
        }
        return match
    }

    private fun persistentKey(target: RecordingTarget): String? {
        val uri = target.spotifyUri?.takeIf { it.matches(Regex("spotify:track:[A-Za-z0-9]{22}")) } ?: return null
        val values = JSONArray(listOf(uri, target.title, target.artist, target.album, target.durationMs,
            target.explicit, target.year)).toString()
        return MessageDigest.getInstance("SHA-256").digest(values.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun readLink(key: String, target: RecordingTarget): RecordingCandidate? = runCatching {
        val data = JSONObject(links.getString(key, null) ?: return@runCatching null)
        if (data.optLong("expires") <= System.currentTimeMillis()) return@runCatching null
        val candidate = RecordingCandidate(data.getString("id"), data.getString("title"), data.getString("artist"),
            data.optString("album").takeUnless { data.isNull("album") }, data.optLong("duration").takeIf { it > 0 },
            data.opt("explicit") as? Boolean, RecordingEvidence.valueOf(data.getString("evidence")))
        candidate.takeIf { RecordingEquivalence.accepts(target, it) }
    }.getOrNull()

    private fun writeLink(key: String, candidate: RecordingCandidate, expires: Long) {
        val data = JSONObject().put("id", candidate.videoId).put("title", candidate.title)
            .put("artist", candidate.artist).put("album", candidate.album ?: JSONObject.NULL)
            .put("duration", candidate.durationMs ?: JSONObject.NULL)
            .put("explicit", candidate.explicit ?: JSONObject.NULL)
            .put("evidence", candidate.evidence.name).put("expires", expires)
        val edit = links.edit()
        val old = links.all.entries.filter { it.key != key }
            .map { it.key to runCatching { JSONObject(it.value as String).optLong("expires") }.getOrDefault(0) }
            .sortedByDescending { it.second }
        val now = System.currentTimeMillis()
        old.forEachIndexed { index, entry ->
            if (index >= 255 || entry.second <= now) edit.remove(entry.first)
        }
        edit.putString(key, data.toString()).apply()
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
            RecordingEquivalence.albumKey(it.title) == RecordingEquivalence.albumKey(album) &&
                RecordingEquivalence.key(it.artist) == RecordingEquivalence.key(target.artist) &&
                (target.year == null || it.year == null || target.year == it.year)
        }.distinctBy { it.id }
        // Do not guess between editions with the same visible name.
        if (albumMatches.size == 1) {
            val detail = music.getAlbum(albumMatches.single().id)
            if (RecordingEquivalence.albumKey(detail.title) == RecordingEquivalence.albumKey(album) &&
                RecordingEquivalence.key(detail.artist) == RecordingEquivalence.key(target.artist) &&
                (target.year == null || detail.year == null || target.year == detail.year)) {
                for (track in detail.tracks) {
                    val known = musicCandidates.firstOrNull { it.videoId == track.videoId }
                    musicCandidates += RecordingCandidate(track.videoId, track.title, track.artist, detail.title,
                        (track.durationSeconds * 1000).toLong(), known?.explicit, RecordingEvidence.ALBUM_TRACK)
                }
            }
        }
        val compatible = musicCandidates.filter { RecordingEquivalence.accepts(target, it) }
        Log.d("RecordingResolver", "stage=album_and_music albums=${albumMatches.size} candidates=${musicCandidates.size} compatible=${compatible.size}")
        if (compatible.isNotEmpty()) return RecordingEquivalence.select(target, compatible)
        // A failed album lookup is not evidence of catalog absence.
        if (albumResults is AlbumSearch.Failed) {
            Log.d("RecordingResolver", "stage=album_lookup_failed")
            return null
        }
        val query = listOf(target.artist, target.title).joinToString(" ")
        val plainSongs = music.searchCatalog(query).mapNotNull { it.candidate() }
        val plainCompatible = plainSongs.filter { RecordingEquivalence.accepts(target, it) }
        Log.d("RecordingResolver", "stage=plain_music candidates=${plainSongs.size} compatible=${plainCompatible.size}")
        if (plainCompatible.isNotEmpty()) return RecordingEquivalence.select(target, plainCompatible)
        val webResults = web.search(query + " official audio").videos
        val webCandidates = webResults.mapNotNull { RecordingEquivalence.webCandidate(target, it) }
        Log.d("RecordingResolver", "stage=web candidates=${webCandidates.size} compatible=${webCandidates.count { RecordingEquivalence.accepts(target, it) }}")
        return RecordingEquivalence.select(target, webCandidates)
    }
}
