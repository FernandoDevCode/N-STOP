package com.stash.core.media.streaming

import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.data.recording.knownRecordingVideoId
import com.stash.core.data.recording.recordingTarget
import com.stash.core.model.YouTubeVideoId
import com.stash.data.download.prefs.StreamingQualityPreferences
import com.stash.data.ytmusic.RecordingTarget
import javax.inject.Inject
import javax.inject.Singleton

/**
 * How long a URL with [ttlMs] left may still be handed out: its lifetime minus a
 * margin of a tenth of it, at most [MAX_EXPIRY_MARGIN_MS].
 *
 * The URL is opened now but re-opened at every seek outside the buffer and every
 * dropped connection for the rest of the song. Served up to its exact expiry, one
 * that ran out seconds after the first open 403'd on the first reconnect, and a
 * placeholder item has no refresh layer: the error went to the cascade guard as an
 * audible retry. A URL this close to its end is re-resolved instead.
 */
internal fun usableLifetimeMs(ttlMs: Long): Long = ttlMs - minOf(MAX_EXPIRY_MARGIN_MS, ttlMs / 10)

/** Longest margin [usableLifetimeMs] keeps: about the length of a song. */
private const val MAX_EXPIRY_MARGIN_MS = 5 * 60_000L

/**
 * Bounded LRU shared by the player and Media3. A YouTube key contains the full
 * effective video, selection context and quality variant. Row IDs are retained
 * for invalidation and display only. The legacy provider namespace is separate.
 * The absolute signed expiry is converted to a monotonic deadline once on insert.
 */
@Singleton
class StreamUrlCache @Inject constructor(
    private val quality: StreamingQualityPreferences?,
) {
    /** JVM tests do not need a preference store. Keep this constructor out of Hilt. */
    constructor() : this(null)

    private sealed interface Key
    private data class Legacy(val id: Long) : Key
    private data class Access(
        val videoId: String,
        val target: RecordingTarget?,
        val manual: Boolean,
        val saveData: Boolean,
        val origin: String = YouTubeStreamResolver.ORIGIN,
    ) : Key

    /** Wall clock — used ONCE per entry, at insert, to derive its TTL. */
    internal var nowMsProvider: () -> Long = System::currentTimeMillis

    /**
     * Monotonic clock for the cache's own validity window. `System.nanoTime()`
     * is monotonic on both the JVM and Android (CLOCK_MONOTONIC) and, unlike
     * `SystemClock.elapsedRealtime()`, carries no Android-framework dependency
     * so this stays a plain-JVM-testable class.
     */
    internal var elapsedMsProvider: () -> Long = { System.nanoTime() / 1_000_000L }

    private class Entry(val url: StreamUrl, val expiryElapsedMs: Long, val rowId: Long)

    private val lock = Any()

    private val cache = object : LinkedHashMap<Key, Entry>(
        /* initialCapacity = */ 16,
        /* loadFactor = */ 0.75f,
        /* accessOrder = */ true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Entry>): Boolean =
            size > MAX_ENTRIES
    }

    private fun TrackEntity.access(videoId: String, saveData: Boolean): Access =
        Access(videoId, spotifyUri?.let { recordingTarget() }, matchPickedAt != null, saveData)

    /** A catalog entry needs evidence (or an explicit manual pick) before a URL can be reused. */
    internal suspend fun readAccess(track: TrackEntity): StreamUrl? {
        val videoId = track.knownRecordingVideoId() ?: return null
        return read(track.access(videoId, quality?.saveDataNow() ?: false))
    }

    internal fun writeAccess(track: TrackEntity, url: StreamUrl) {
        val videoId = (url.videoId ?: track.knownRecordingVideoId())?.takeIf(YouTubeVideoId::isValid) ?: return
        if (url.origin != YouTubeStreamResolver.ORIGIN) return
        if (track.spotifyUri == null && track.youtubeId != videoId) return
        write(track.access(videoId, url.saveData), track.id, url)
    }

    /** Display metadata only. Do not use this method to open a stream. */
    internal fun nowPlaying(trackId: Long, videoId: String): StreamUrl? = synchronized(lock) {
        val key = cache.entries.lastOrNull { (key, entry) ->
            key is Access && key.videoId == videoId && entry.rowId == trackId
        }?.key ?: return null
        read(key)
    }

    /** Older non-YouTube adapters use a separate namespace. */
    fun get(trackId: Long): StreamUrl? = read(Legacy(trackId))

    fun put(trackId: Long, url: StreamUrl) {
        if (url.origin != YouTubeStreamResolver.ORIGIN && trackId > 0) write(Legacy(trackId), trackId, url)
    }

    private fun read(key: Key): StreamUrl? = synchronized(lock) {
        val entry = cache[key] ?: return null
        if (elapsedMsProvider() < entry.expiryElapsedMs) entry.url else {
            cache.remove(key)
            null
        }
    }

    private fun write(key: Key, trackId: Long, url: StreamUrl) {
        val ttlMs = usableLifetimeMs(url.expiresAtMs - nowMsProvider())
        synchronized(lock) {
            if (ttlMs <= 0L) cache.remove(key)
            else cache[key] = Entry(url, elapsedMsProvider() + ttlMs, trackId)
        }
    }

    fun invalidate(trackId: Long) {
        synchronized(lock) { cache.entries.removeAll { it.value.rowId == trackId } }
    }

    internal fun reject(url: String) {
        synchronized(lock) { cache.entries.removeAll { it.value.url.url == url } }
    }

    fun clear() {
        synchronized(lock) { cache.clear() }
    }

    private companion object {
        /**
         * LRU ceiling. The functional working set (active queue + prefetch
         * window) is tens of entries; this is a memory bound, not a
         * behavioural one. Each entry is a small [StreamUrl] (~hundreds of
         * bytes), so 512 caps the cache well under ~200 KB.
         */
        private const val MAX_ENTRIES = 512
    }
}

internal suspend fun StreamUrlCache.lookup(track: TrackEntity): StreamUrl? =
    if (track.knownRecordingVideoId() != null) readAccess(track)
    else if (track.id > 0 && track.spotifyUri == null) get(track.id)?.takeUnless { it.origin == YouTubeStreamResolver.ORIGIN }
    else null

internal fun StreamUrlCache.remember(track: TrackEntity, url: StreamUrl) {
    if (url.origin == YouTubeStreamResolver.ORIGIN) writeAccess(track, url)
    else if (track.id > 0) put(track.id, url)
}
