package com.stash.core.media.streaming

import com.stash.data.download.preview.StreamAccessException
import com.stash.data.download.preview.StreamAccessReason
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.stash.core.media.hasQueueSelection
import com.stash.core.media.queueSelection
import com.stash.core.data.recording.knownRecordingVideoId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.media3.datasource.TransferListener
import com.stash.core.data.db.dao.TrackDao
import com.stash.core.data.db.entity.TrackEntity
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException

/**
 * URI scheme for stream tracks queued BEFORE their URL is resolved:
 * `stash-resolve://track/<trackId>`. Every logical-queue track gets a
 * MediaItem immediately (full timeline — native next/prev/repeat/shuffle),
 * and the URL is resolved just-in-time here, in [DataSource.open] on
 * ExoPlayer's loader thread.
 *
 * NOT the reverted 2026-05-22 `stash-lazy://` design: that resolved in the
 * SESSION callback at add-time and let unresolved placeholders reach
 * ExoPlayer as unplayable URIs. This scheme is only ever opened by
 * [LazyResolvingDataSource], which blocks until it has a real URL or
 * throws — the documented `ResolvingDataSource` contract, and the same
 * loader-thread blocking [RefreshingDataSource] has shipped for 403
 * recovery since the streaming overhaul.
 */
const val STASH_RESOLVE_SCHEME = "stash-resolve"

/**
 * Builds the placeholder URI for [trackId]. The optional query params carry
 * the [StreamSourceRegistry] resolver inputs so a track that has NO Room row
 * (search-surface synthetic id — see TrackActionsDelegate.toDomainTrack) can
 * still resolve at open() time: the DAO lookup misses and
 * [LazyResolvingDataSource] falls back to an entity built from these params
 * (the DataSource-layer equivalent of the old eager path's toEntity()
 * fallback).
 */
fun stashResolveUri(
    trackId: Long,
    youtubeId: String? = null,
    title: String? = null,
    artist: String? = null,
    album: String? = null,
    durationMs: Long = 0L,
    isrc: String? = null,
    spotifyUri: String? = null,
    explicit: Boolean? = null,
): Uri = Uri.Builder()
    .scheme(STASH_RESOLVE_SCHEME)
    .authority("track")
    .appendPath(trackId.toString())
    .apply {
        youtubeId?.let { appendQueryParameter("yt", it) }
        title?.takeIf { it.isNotBlank() }?.let { appendQueryParameter("t", it) }
        artist?.takeIf { it.isNotBlank() }?.let { appendQueryParameter("a", it) }
        album?.takeIf { it.isNotBlank() }?.let { appendQueryParameter("al", it) }
        if (durationMs > 0) appendQueryParameter("d", durationMs.toString())
        isrc?.let { appendQueryParameter("isrc", it) }
        spotifyUri?.let { appendQueryParameter("sp", it) }
        explicit?.let { appendQueryParameter("explicit", it.toString()) }
    }
    .build()

/**
 * Query param marking a placeholder whose `yt` / `isrc` / `d` must win over the
 * track's own Room row — see [withRowOverride].
 */
private const val ROW_OVERRIDE_PARAM = "pin"

/**
 * Marks [this] placeholder so [LazyResolvingDataSource] resolves it from the ids
 * and length in its query params even when the track has a Room row, and keeps
 * the result out of [StreamUrlCache].
 *
 * Listen Together plays the HOST's recording on a listener whose exact-matched
 * row is a different edit: the item carries the host's ids, but the row exists,
 * so the resolve used to read the row's own `youtubeId` / ISRC / length (and any
 * URL already cached for the row) — the listener heard their own edit, the
 * version-mismatch badge lit and drift correction kept seeking. Uncached both
 * ways: the cache is keyed by track id alone, and the host's edit must not be
 * served later when this row plays on its own.
 */
fun Uri.withRowOverride(): Uri = buildUpon().appendQueryParameter(ROW_OVERRIDE_PARAM, "1").build()

/**
 * DataSource that turns a `stash-resolve://track/<id>` placeholder into a
 * playable stream at open time: [StreamUrlCache] first (the next-up
 * prefetch usually has it warm), then a full [StreamSourceRegistry.resolve]
 * under [resolveDeadlineMs]. The read is delegated by origin:
 * JioSaavn → [jioSaavnDelegate] (authed OkHttp, no redirects), everything
 * else → [httpDelegate].
 *
 * Failure = [IOException] from [open], which ExoPlayer surfaces as a source
 * error → `onPlayerError` → the cascade guard decides recover vs halt. The
 * deadline exists so a hung resolver can NEVER wedge playback (the
 * "spinner forever, can't pause" bug).
 *
 * Single [runBlocking] for DAO + resolve, mirroring [RefreshingDataSource]'s
 * re-entrancy note (two independent runBlocking calls on the loader thread
 * can deadlock Room's pool / the aggregator rate-limiter).
 */
@OptIn(UnstableApi::class)
class LazyResolvingDataSource(
    private val resolver: StreamSourceRegistry,
    private val urlCache: StreamUrlCache,
    private val trackDao: TrackDao,
    private val httpDelegate: () -> DataSource,
    private val jioSaavnDelegate: () -> DataSource,
    private val resolveDeadlineMs: Long = RESOLVE_DEADLINE_MS,
    private val networkAvailable: () -> Boolean = { true },
) : DataSource {

    private var active: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()

    /**
     * The stream this instance first served, kept for every later open.
     *
     * Media3 builds ONE DataSource per media period and re-opens it at byte N for
     * every seek outside the buffer and every dropped connection, with the
     * extractor it chose from the first bytes. Consulting [urlCache] (or
     * re-resolving) on each open let the item switch files under it: a network
     * change flips the quality tier and [StreamQualityPolicy] clears the cache, a
     * long pause lets the URL lapse and the re-resolve lands on another rung, and
     * the CD file (or YouTube Opus) is opened at byte N into a 24/96 FLAC
     * extractor — a stall or a decoder error. The pin is reused while its URL is
     * still good; a re-resolve is accepted only when it is the same file
     * ([isSameFileAs]) of the same total length. Anything else throws, and the
     * player's error path re-prepares the item from byte 0 in a new period, where
     * a new file is sniffed from scratch.
     */
    private var sabrSpec: DataSpec? = null
    private var sabrDelivered = 0L
    private var pinned: StreamUrl? = null
    private var periodUri: Uri? = null
    private var renewed = false
    private var pinnedAtElapsedMs = 0L
    private var pinnedLifetimeMs = 0L
    private var pinnedTotalLength = C.LENGTH_UNSET.toLong()

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        active?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        if (uri.scheme != STASH_RESOLVE_SCHEME) {
            return delegateTo(httpDelegate(), dataSpec)
        }
        if (!networkAvailable()) throw OfflineStreamException()
        val trackId = uri.lastPathSegment?.toLongOrNull()
            ?: throw IOException("missing playback identity")
        if (periodUri != null && periodUri != uri) throw IOException("period identity changed")
        periodUri = uri
        val pin = pinned
        var fresh = when {
            pin != null && pinStillValid() -> pin
            pin?.videoId != null -> renew(pin, uri) ?: throw IOException("access expired")
            else -> resolveBlocking(trackId, uri) ?: throw IOException("stream unavailable")
        }
        if (pin != null && !fresh.isSameFileAs(pin)) throw IOException("stream file changed")
        fun openStream(stream: StreamUrl): Long {
            stream.sabr?.let { transport ->
                return delegateTo(SabrDataSource(transport.contentLength, transport::bytes), dataSpec)
            }
            val delegate = if (stream.origin == JioSaavnStreamResolver.ORIGIN) jioSaavnDelegate() else httpDelegate()
            return delegateTo(delegate, dataSpec.buildUpon().setUri(Uri.parse(stream.url)).build())
        }
        val length = try {
            openStream(fresh)
        } catch (dead: HttpDataSource.InvalidResponseCodeException) {
            if (!dead.eligibleForRenewal() || fresh.videoId == null) throw dead
            close()
            fresh = renew(fresh, uri) ?: throw dead
            try {
                openStream(fresh)
            } catch (failure: IOException) {
                urlCache.reject(fresh.url)
                throw failure
            }
        }
        if (dataSpec.length == C.LENGTH_UNSET.toLong() && length != C.LENGTH_UNSET.toLong()) {
            // The bytes from the server's position to its end, so position + length is
            // the file's size: the one identity check that catches a same-format file
            // of another master (a re-resolve that matched another release).
            val total = dataSpec.position + length
            if (pinnedTotalLength != C.LENGTH_UNSET.toLong() && total != pinnedTotalLength) {
                close()
                throw IOException("stream length changed")
            }
            pinnedTotalLength = total
        }
        if (fresh !== pin) pinStream(fresh)
        sabrSpec = dataSpec.takeIf { fresh.sabr != null }
        sabrDelivered = 0L
        return length
    }

    private fun pinStream(stream: StreamUrl) {
        pinned = stream
        pinnedAtElapsedMs = elapsedMs()
        // Same wall-clock-once, monotonic-after scheme as StreamUrlCache.
        pinnedLifetimeMs = usableLifetimeMs(stream.expiresAtMs - System.currentTimeMillis())
    }

    private fun pinStillValid(): Boolean = elapsedMs() - pinnedAtElapsedMs < pinnedLifetimeMs

    private fun elapsedMs(): Long = System.nanoTime() / 1_000_000L

    private fun delegateTo(delegate: DataSource, spec: DataSpec): Long {
        listeners.forEach(delegate::addTransferListener)
        active = delegate
        return delegate.open(spec)
    }

    private fun resolveBlocking(trackId: Long, uri: Uri): StreamUrl? = blocking {
        // Older non-YouTube adapters are never populated by a YouTube access.
        if (trackId > 0 && uri.query == null) {
            urlCache.get(trackId)?.takeUnless { it.origin == YouTubeStreamResolver.ORIGIN }?.let { return@blocking it }
        }
        resolveQueueAccess(uri, trackDao, resolver, urlCache)
    }

    private fun renew(stream: StreamUrl, uri: Uri): StreamUrl? {
        val video = stream.videoId ?: return null
        if (renewed || !networkAvailable()) return null
        renewed = true
        urlCache.reject(stream.url)
        return blocking {
            val selected = uri.queueTarget(trackDao) ?: return@blocking null
            if (!selected.accepts(video)) return@blocking null
            val result = if (selected.music) resolver.musicAccess(video, rejected = stream.url, variant = stream.saveData)
                else resolver.renew(video, stream.url, stream.saveData) ?: return@blocking null
            if (!result.continues(video, stream.url) || !stream.isSameFileAs(result)) return@blocking null
            val current = uri.queueTarget(trackDao) ?: return@blocking null
            if (!current.accepts(video)) return@blocking null
            if (!current.privateAccess) urlCache.remember(current.row, result)
            result
        }
    }

    private fun blocking(block: suspend () -> StreamUrl?): StreamUrl? = try {
        runBlocking { withTimeout(resolveDeadlineMs) { block() } }
    } catch (_: TimeoutCancellationException) {
        throw IOException("stream access deadline", StreamAccessException(StreamAccessReason.TIMEOUT))
    } catch (failure: StreamAccessException) {
        throw IOException("stream access failed", failure)
    } catch (interrupted: InterruptedException) {
        Thread.currentThread().interrupt()
        throw java.io.InterruptedIOException("stream access interrupted")
    } catch (_: Exception) {
        throw IOException("stream access unavailable")
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val delegate = active ?: throw IOException("read before open")
        val spec = sabrSpec ?: return delegate.read(buffer, offset, length)
        val count = try {
            delegate.read(buffer, offset, length)
        } catch (failure: IOException) {
            // SABR starts I/O lazily. Reuse open's single renewal and file checks,
            // resuming only bytes delivered to Media3, never prefetched bytes.
            if (renewed || Thread.currentThread().isInterrupted || !networkAvailable()) throw failure
            val resume = spec.subrange(sabrDelivered)
            close()
            pinnedLifetimeMs = 0L
            open(resume)
            requireNotNull(active).read(buffer, offset, length)
        }
        if (count > 0) sabrDelivered += count
        return count
    }

    override fun getUri(): Uri? = active?.uri

    override fun close() {
        active?.close()
        active = null
        sabrSpec = null
    }

    companion object {
        /**
         * Hard ceiling on a just-in-time resolve. yt-dlp worst case is
         * ~15-35 s on the single serialized slot; 45 s covers it with margin
         * while guaranteeing playback can never hang indefinitely.
         */
        const val RESOLVE_DEADLINE_MS = 45_000L
    }
}

private data class QueueTarget(val row: TrackEntity, val pinnedVideo: String?, val privateAccess: Boolean, val music: Boolean = false) {
    fun accepts(video: String): Boolean = (pinnedVideo ?: row.knownRecordingVideoId()) == video
}

/** One interpretation of the placeholder for cold access, prefetch, seek and renewal. */
private suspend fun Uri.queueTarget(dao: TrackDao): QueueTarget? {
    val id = lastPathSegment?.toLongOrNull() ?: return null
    val video = getQueryParameter("yt")
    val title = getQueryParameter("t").orEmpty()
    val artist = getQueryParameter("a").orEmpty()
    val explicit = getQueryParameter("explicit")?.toBooleanStrictOrNull()
    val spotify = getQueryParameter("sp")
    val override = getQueryParameter(ROW_OVERRIDE_PARAM) == "1"
    val synthetic = id <= 0 || (spotify == null && video != null && id == video.hashCode().toLong())
    val row = if (synthetic) null else dao.getById(id)
    if (hasQueueSelection()) {
        val pick = queueSelection() ?: return null
        val selected = pick.restore(id, row) ?: return null
        return QueueTarget(selected, pick.video, true, pick.musicSearchSelection)
    }
    if (row != null && !override) {
        if (spotify != null && row.spotifyUri != spotify) return null
        return QueueTarget(row, null, false)
    }
    if (row == null && spotify != null) return null
    if (video == null && (title.isBlank() || artist.isBlank())) return null
    val selected = TrackEntity(
        id = id, title = title.ifBlank { row?.title.orEmpty() }, artist = artist.ifBlank { row?.artist.orEmpty() },
        album = getQueryParameter("al") ?: row?.album.orEmpty(),
        durationMs = getQueryParameter("d")?.toLongOrNull() ?: row?.durationMs ?: 0L,
        isrc = getQueryParameter("isrc") ?: row?.isrc, explicit = explicit, youtubeId = video,
        isStreamable = true,
    )
    return QueueTarget(selected, null, override)
}

internal suspend fun resolveQueueAccess(
    uri: Uri,
    dao: TrackDao,
    resolver: StreamSourceRegistry,
    cache: StreamUrlCache,
    minimumLifetimeMs: Long = 0L,
    prefetch: Boolean = false,
): StreamUrl? {
    val selection = uri.queueTarget(dao) ?: return null
    val row = selection.row
    if (prefetch && !selection.music && !row.isStreamable && row.isStreamableCheckedAt != null && !row.isDownloaded) return null
    val expected = selection.pinnedVideo ?: row.knownRecordingVideoId()
    val cached = if (!selection.privateAccess) cache.lookup(row) else null
    val result = cached?.takeIf {
        minimumLifetimeMs == 0L || it.expiresAtMs > System.currentTimeMillis() + minimumLifetimeMs
    } ?: (
        if (selection.music) resolver.musicAccess(requireNotNull(selection.pinnedVideo), prepare = prefetch)
        else if (selection.pinnedVideo != null) resolver.accessApproved(selection.pinnedVideo)
        else resolver.resolve(row, allowYouTube = true, allowYtDlp = true)
    ) ?: return null
    currentCoroutineContext().ensureActive()
    val actual = result.videoId
    if (actual != null && expected != null && actual != expected) return null
    if (actual != null && row.id > 0 && (row.spotifyUri != null || selection.privateAccess || expected != null)) {
        val current = uri.queueTarget(dao) ?: return null
        if (!current.accepts(actual)) return null
    }
    if (!selection.privateAccess && result !== cached) cache.remember(row, result)
    return result
}
