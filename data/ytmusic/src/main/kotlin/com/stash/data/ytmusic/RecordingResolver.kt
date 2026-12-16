package com.stash.data.ytmusic

import android.content.Context
import android.util.Log
import com.stash.core.model.MusicEngineTrace
import com.stash.data.ytmusic.model.AlbumDetail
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
enum class RecordingLookupIssue { INCOMPLETE, AMBIGUOUS, INSUFFICIENT_EVIDENCE, NO_MATCH }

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
    data class LookupResult(
        val candidate: RecordingCandidate?,
        val incomplete: Boolean,
        val issue: RecordingLookupIssue? = if (candidate != null) null else
            if (incomplete) RecordingLookupIssue.INCOMPLETE else RecordingLookupIssue.NO_MATCH,
    )

    suspend fun resolve(target: RecordingTarget): RecordingCandidate? = resolveForDownload(target).candidate

    suspend fun resolveForDownload(target: RecordingTarget): LookupResult = withContext(Dispatchers.Default) {
        // Album response parsing and matching must not run on the UI caller.
        // Serialize only equal targets; cancellation releases the gate and
        // failed lookups remain retryable rather than becoming negative cache entries.
        lookupGate.withTarget(target) {
            val trace = MusicEngineTrace.Attempt(MusicEngineTrace.Source.YTM)
            var issue = RecordingLookupIssue.NO_MATCH
            var terminal = MusicEngineTrace.Outcome.FAILED
            try {
                trace.mark(MusicEngineTrace.Stage.LOOKUP)
                val candidate = resolveCachedOrLookup(target) { issue = it }
                if (candidate != null) terminal = MusicEngineTrace.Outcome.SUCCEEDED
                LookupResult(candidate, candidate == null && issue == RecordingLookupIssue.INCOMPLETE,
                    issue.takeIf { candidate == null })
            } catch (cancel: CancellationException) {
                terminal = MusicEngineTrace.Outcome.CANCELLED
                throw cancel
            } finally {
                trace.finish(terminal)
            }
        }
    }

    private suspend fun resolveCachedOrLookup(
        target: RecordingTarget,
        onIssue: (RecordingLookupIssue) -> Unit,
    ): RecordingCandidate? {
        if (target.title.isBlank() || target.artist.isBlank() ||
            (target.durationMs ?: 0) <= 0) {
            Log.d("SpotifyPlaybackDiag", "stage=recording_lookup outcome=missing_target_metadata")
            onIssue(RecordingLookupIssue.INSUFFICIENT_EVIDENCE)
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
        val result = withTimeoutOrNull(18_000L) { resolveUncached(target) }
            ?: LookupResult(null, incomplete = true)
        val match = result.candidate ?: run {
            result.issue?.let(onIssue)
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
            data.optString("year").takeUnless { data.isNull("year") || it.isBlank() },
            data.optString("isrc").takeUnless { data.isNull("isrc") || it.isBlank() })
        candidate.takeIf { RecordingEquivalence.accepts(target, it) }?.let { Cached(it, data.getLong("expires")) }
    }.getOrNull()

    private fun writeLink(key: String, candidate: RecordingCandidate, expires: Long) {
        val data = JSONObject().put("id", candidate.videoId).put("title", candidate.title)
            .put("artist", candidate.artist).put("album", candidate.album ?: JSONObject.NULL)
            .put("duration", candidate.durationMs ?: JSONObject.NULL)
            .put("explicit", candidate.explicit ?: JSONObject.NULL)
            .put("evidence", candidate.evidence.name).put("year", candidate.year ?: JSONObject.NULL)
            .put("isrc", candidate.isrc ?: JSONObject.NULL).put("expires", expires)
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
            true.takeIf { isExplicit }, RecordingEvidence.MUSIC_TRACK, releaseYear, isrc, audioProvenance)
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
        } catch (error: IllegalArgumentException) {
            onIncomplete()
            Log.d("RecordingResolver", "stage=$stage outcome=unrecognized")
            null
        } catch (error: IllegalStateException) {
            onIncomplete()
            Log.d("RecordingResolver", "stage=$stage outcome=unrecognized")
            null
        }
    }

    private suspend fun resolveUncached(target: RecordingTarget): LookupResult {
        val candidates = mutableListOf<RecordingCandidate>()
        val conflicts = mutableSetOf<String>()
        var incomplete = false
        val markIncomplete = { incomplete = true }
        val query = listOf(target.artist, target.title).joinToString(" ")
        val album = target.album?.takeIf { it.isNotBlank() }

        fun addMusic(items: List<YTMusicCatalogItem>) {
            items.filter { it.audioProvenance == AudioProvenance.CONFLICTING_CONTENT }
                .mapTo(conflicts) { it.id }
            candidates += items.mapNotNull { it.candidate() }
        }

        var usable = emptyList<RecordingCandidate>()
        fun winner(stage: String): RecordingCandidate? {
            usable = combineRecordingEvidence(candidates, conflicts)
            val assessments = usable.map { RecordingEquivalence.assess(target, it) }
            val eligible = usable.filter { RecordingEquivalence.accepts(target, it) }.distinctBy { it.videoId }
            val selected = RecordingEquivalence.select(target, usable)
            Log.d("RecordingResolver", "stage=$stage candidates=${usable.distinctBy { it.videoId }.size} compatible=${eligible.size} selected=${selected != null}")
            assessments.groupingBy { it.reason }.eachCount().forEach { (reason, count) ->
                Log.d("RecordingResolver", "stage=$stage reason=$reason count=$count")
            }
            return selected
        }

        fun selected(result: RecordingCandidate) = LookupResult(result, incomplete = false)
        fun RecordingCandidate.early() =
            RecordingEquivalence.assess(target, this).reason in setOf("same_release", "same_isrc")

        val first = attempt("music", markIncomplete) { music.searchCatalog(query) }
        addMusic(first.orEmpty())
        winner("music")?.takeIf { it.early() }?.let { return selected(it) }

        if (album != null) {
            val releaseSearch = attempt("album_search", markIncomplete) { music.searchRecordingAlbums(album, target.artist) }
            if (releaseSearch == AlbumSearch.Failed) markIncomplete()
            val matchingAlbums = (releaseSearch as? AlbumSearch.Answered)?.albums.orEmpty().filter {
                matchesRecordingRelease(target, album, it.title, it.artist)
            }.distinctBy { it.id }.sortedByDescending { target.year != null && it.year == target.year }.take(2)
            for (release in matchingAlbums) {
                val detail = attempt("album_detail", markIncomplete) { music.getRecordingAlbum(release.id) } ?: continue
                if (!matchesRecordingRelease(target, album, detail.title, detail.artist)) continue
                if (detail.tracks.isEmpty()) markIncomplete()
                addAlbumCandidates(target, detail, candidates, conflicts)
            }
            winner("album_detail")?.takeIf { it.early() }?.let { return selected(it) }
            val expanded = attempt("music_with_album", markIncomplete) { music.searchCatalog("$query $album") }
            addMusic(expanded.orEmpty())
        }
        winner("music_combined")?.let { return selected(it) }

        val webResults = attempt("web", markIncomplete) { web.search("$query official audio").videos }
        candidates += webResults.orEmpty().mapNotNull { RecordingEquivalence.webCandidate(target, it) }
        winner("combined")?.let { return selected(it) }

        val stillPlausible = setOf("audio_unconfirmed", "missing_duration", "explicit_unknown", "isrc_conflict")
        val issue = when {
            incomplete -> RecordingLookupIssue.INCOMPLETE
            usable.filter { RecordingEquivalence.accepts(target, it) }.distinctBy { it.videoId }.size > 1 ->
                RecordingLookupIssue.AMBIGUOUS
            usable.any { RecordingEquivalence.assess(target, it).reason in stillPlausible } ->
                RecordingLookupIssue.INSUFFICIENT_EVIDENCE
            else -> RecordingLookupIssue.NO_MATCH
        }
        return LookupResult(null, incomplete, issue)
    }
}

private fun matchesRecordingRelease(target: RecordingTarget, title: String, album: String, artist: String): Boolean {
    if (RecordingEquivalence.foldedAlbum(album) != RecordingEquivalence.foldedAlbum(title)) return false
    val targetCredits = RecordingEquivalence.artistKey(target.artist)
    val albumCredits = RecordingEquivalence.artistKey(artist)
    return albumCredits.isNotEmpty() && (albumCredits == targetCredits || albumCredits == targetCredits.substringBefore(" / "))
}

private fun addAlbumCandidates(
    target: RecordingTarget,
    detail: AlbumDetail,
    candidates: MutableList<RecordingCandidate>,
    conflicts: MutableSet<String>,
) {
    detail.audioProvenanceById.filterValues { it == AudioProvenance.CONFLICTING_CONTENT }.keys.forEach {
        conflicts.add(it)
    }
    for (track in detail.tracks) {
        if (!RecordingEquivalence.sameTitle(target.title, track.title) ||
            RecordingEquivalence.artistKey(track.artist) != RecordingEquivalence.artistKey(target.artist)) continue
        val provenance = detail.audioProvenanceById[track.videoId] ?: AudioProvenance.UNSPECIFIED
        candidates += RecordingCandidate(
            track.videoId, track.title, track.artist, detail.title,
            (track.durationSeconds * 1000).toLong().takeIf { it > 0L },
            null, RecordingEvidence.ALBUM_TRACK, detail.year, audioProvenance = provenance,
        )
    }
}

/** The lookup identity includes all evidence inputs, including an optional edition year. */
internal fun recordingCacheKey(target: RecordingTarget): String? {
    val uri = target.spotifyUri?.takeIf { it.matches(Regex("spotify:track:[A-Za-z0-9]{22}")) } ?: return null
    // Length-prefix fields to distinguish null, empty and embedded delimiters.
    // Changing the rule versions invalidates older automatic decisions.
    val values = listOf(uri, target.title, target.artist, target.album,
        target.durationMs?.toString(), target.explicit?.toString(), target.year, normalizedRecordingIsrc(target.isrc))
        .joinToString(separator = "") { field -> field?.let { "${it.length}:$it" } ?: "-1:" }
    return MessageDigest.getInstance("SHA-256").digest(("v" + RecordingEquivalence.RULE_VERSION + ":" + values).toByteArray(Charsets.UTF_8))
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
