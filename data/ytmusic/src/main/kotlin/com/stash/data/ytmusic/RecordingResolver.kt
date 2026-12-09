package com.stash.data.ytmusic

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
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
    private val lookupGate = RecordingLookupGate()
    private data class Cached(val result: RecordingCandidate, val expires: Long)
    private val cache = LinkedHashMap<RecordingTarget, Cached>(32, .75f, true)
    private val links = context.getSharedPreferences("sonora_verified_recordings_v3", Context.MODE_PRIVATE)

    /** Missing is not evidence of unavailability if any lookup stage failed. */
    data class LookupResult(val candidate: RecordingCandidate?, val incomplete: Boolean)

    suspend fun resolve(target: RecordingTarget): RecordingCandidate? = resolveForDownload(target).candidate

    suspend fun resolveForDownload(target: RecordingTarget): LookupResult = withContext(Dispatchers.Default) {
        // Album response parsing and matching must not run on the UI caller.
        // Serialize only equal targets; cancellation releases the gate and
        // failed lookups remain retryable rather than becoming negative cache entries.
        lookupGate.withTarget(target) {
            var incomplete = false
            val candidate = resolveCachedOrLookup(target) { incomplete = true }
            LookupResult(candidate, candidate == null && incomplete)
        }
    }

    private suspend fun resolveCachedOrLookup(target: RecordingTarget, onIncomplete: () -> Unit): RecordingCandidate? {
        if (target.title.isBlank() || target.artist.isBlank() ||
            (target.durationMs ?: 0) <= 0) {
            Log.d("SpotifyPlaybackDiag", "stage=recording_lookup outcome=missing_target_metadata")
            return null
        }
        val cacheKey = recordingCacheKey(target)
        val cached = withContext(Dispatchers.IO) {
            mutex.withLock {
                cache[target]?.takeIf { it.expires > System.currentTimeMillis() }
                    ?: cacheKey?.let { readLink(it, target) }?.also {
                        // Promote a verified disk hit, preserving the original expiry.
                        cache[target] = it
                        while (cache.size > 256) cache.remove(cache.keys.first())
                    }
            }
        }
        if (cached != null) {
            Log.d("SpotifyPlaybackDiag", "stage=recording_lookup outcome=cache_hit")
            return cached.result
        }
        val match = resolveUncached(target, onIncomplete) ?: run {
            Log.d("SpotifyPlaybackDiag", "stage=recording_lookup outcome=no_approved_candidate")
            return null
        }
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

    private fun readLink(key: String, target: RecordingTarget): Cached? = runCatching {
        val data = JSONObject(links.getString(key, null) ?: return@runCatching null)
        if (data.optLong("expires") <= System.currentTimeMillis()) return@runCatching null
        val candidate = RecordingCandidate(data.getString("id"), data.getString("title"), data.getString("artist"),
            data.optString("album").takeUnless { data.isNull("album") }, data.optLong("duration").takeIf { it > 0 },
            data.opt("explicit") as? Boolean, RecordingEvidence.valueOf(data.getString("evidence")),
            data.optString("year").takeUnless { data.isNull("year") || it.isBlank() })
        candidate.takeIf { RecordingEquivalence.accepts(target, it) }?.let { Cached(it, data.getLong("expires")) }
    }.getOrNull()

    private fun writeLink(key: String, candidate: RecordingCandidate, expires: Long) {
        val data = JSONObject().put("id", candidate.videoId).put("title", candidate.title)
            .put("artist", candidate.artist).put("album", candidate.album ?: JSONObject.NULL)
            .put("duration", candidate.durationMs ?: JSONObject.NULL)
            .put("explicit", candidate.explicit ?: JSONObject.NULL)
            .put("evidence", candidate.evidence.name).put("year", candidate.year ?: JSONObject.NULL).put("expires", expires)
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
        if (kind != YTMusicCatalogItem.Kind.TRACK || !verifiedAudio) return null
        val artist = subtitle?.takeIf { it.isNotBlank() } ?: return null
        return RecordingCandidate(id, title, artist, releaseTitle, durationMs,
            isExplicit, RecordingEvidence.MUSIC_TRACK, releaseYear)
    }

    // Failures are not negative cache entries. Continue only through independent
    // bounded discovery steps; provider backoff remains in the existing clients.
    private suspend fun <T> attempt(stage: String, onIncomplete: () -> Unit, block: suspend () -> T): T? {
        return try {
            withTimeoutOrNull(7_000L) { block() }.also {
                if (it == null) {
                    onIncomplete()
                    Log.d("RecordingResolver", "stage=$stage outcome=timeout_or_missing_response")
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: IOException) {
            onIncomplete()
            Log.d("RecordingResolver", "stage=$stage outcome=unavailable")
            null
        } catch (error: IllegalStateException) {
            onIncomplete()
            Log.d("RecordingResolver", "stage=$stage outcome=unrecognized")
            null
        }
    }

    private suspend fun resolveUncached(target: RecordingTarget, onIncomplete: () -> Unit): RecordingCandidate? {
        val candidates = mutableListOf<RecordingCandidate>()
        val query = listOf(target.artist, target.title).joinToString(" ")
        val album = target.album?.takeIf { it.isNotBlank() }
        val first = attempt("music", onIncomplete) { music.searchCatalog(query) }
        candidates += first.orEmpty().mapNotNull { it.candidate() }

        fun winner(stage: String): RecordingCandidate? {
            val accepted = candidates.filter { RecordingEquivalence.accepts(target, it) }
            val selected = RecordingEquivalence.select(target, candidates)
            Log.d("RecordingResolver", "stage=$stage candidates=${candidates.size} compatible=${accepted.size} selected=${selected != null}")
            return selected
        }
        // Fast path for a unique same-release match. Other releases need an
        // additional search before choosing, so a compilation cannot displace
        // an available original release.
        winner("music")?.takeIf { RecordingEquivalence.assess(target, it).reason == "same_release" }?.let { return it }

        if (album != null) {
            val releaseSearch = attempt("album_search", onIncomplete) { music.searchAlbums(album, target.artist) }
            if (releaseSearch == AlbumSearch.Failed) onIncomplete()
            val matchingAlbums = (releaseSearch as? AlbumSearch.Answered)?.albums.orEmpty().filter {
                RecordingEquivalence.foldedAlbum(it.title) == RecordingEquivalence.foldedAlbum(album) &&
                    RecordingEquivalence.artistKey(it.artist) == RecordingEquivalence.artistKey(target.artist)
            }.distinctBy { it.id }.sortedByDescending { target.year != null && it.year == target.year }.take(2)
            for (release in matchingAlbums) {
                val detail = attempt("album_detail", onIncomplete) { music.getAlbum(release.id) } ?: continue
                if (RecordingEquivalence.foldedAlbum(detail.title) != RecordingEquivalence.foldedAlbum(album) ||
                    RecordingEquivalence.artistKey(detail.artist) != RecordingEquivalence.artistKey(target.artist)) continue
                for (track in detail.tracks) {
                    if (track.videoId !in detail.verifiedAudioTrackIds) continue
                    val known = candidates.firstOrNull { it.videoId == track.videoId }
                    candidates += RecordingCandidate(track.videoId, track.title, track.artist, detail.title,
                        (track.durationSeconds * 1000).toLong(), known?.explicit, RecordingEvidence.ALBUM_TRACK, detail.year)
                }
            }
            winner("album_detail")?.takeIf { RecordingEquivalence.assess(target, it).reason == "same_release" }?.let { return it }
            val expanded = attempt("music_with_album", onIncomplete) { music.searchCatalog("$query $album") }
            candidates += expanded.orEmpty().mapNotNull { it.candidate() }
        }
        winner("music_combined")?.let { return it }

        // Do not discard music candidates on an ambiguous result. The combined
        // evidence can disambiguate; the WEB result never outranks a stronger
        // compatible album recording just because it appeared first.
        val webResults = attempt("web", onIncomplete) { web.search("$query official audio").videos }
        candidates += webResults.orEmpty().mapNotNull { RecordingEquivalence.webCandidate(target, it) }
        return winner("combined")
    }
}

/** The lookup identity includes all evidence inputs, including an optional edition year. */
internal fun recordingCacheKey(target: RecordingTarget): String? {
    val uri = target.spotifyUri?.takeIf { it.matches(Regex("spotify:track:[A-Za-z0-9]{22}")) } ?: return null
    // Length-prefix fields to distinguish null, empty and embedded delimiters.
    // v5 requires positive Art Track provenance; earlier cached display labels are insufficient.
    val values = listOf(uri, target.title, target.artist, target.album,
        target.durationMs?.toString(), target.explicit?.toString(), target.year)
        .joinToString(separator = "") { field -> field?.let { "${it.length}:$it" } ?: "-1:" }
    return MessageDigest.getInstance("SHA-256").digest(("v5:$values").toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/** No detached jobs: join equal requests, let unrelated targets proceed, clean up on cancellation. */
internal class RecordingLookupGate {
    private class Slot(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val pending = mutableMapOf<RecordingTarget, Slot>()

    suspend fun <T> withTarget(target: RecordingTarget, block: suspend () -> T): T {
        val slot = synchronized(pending) {
            pending.getOrPut(target) { Slot() }.also { it.users++ }
        }
        try {
            return slot.mutex.withLock { block() }
        } finally {
            synchronized(pending) {
                slot.users--
                if (slot.users == 0) pending.remove(target)
            }
        }
    }
}
