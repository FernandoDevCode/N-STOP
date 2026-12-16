package com.stash.core.media.streaming

import com.stash.data.download.preview.StreamAccessException
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.C
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.stash.core.data.db.dao.TrackDao
import com.stash.core.data.recording.knownRecordingVideoId
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.data.db.entity.acceptsVerifiedSpotifySelection
import com.stash.data.ytmusic.RecordingTarget
import com.stash.core.model.YouTubeVideoId
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean

/** An explicit restriction or backoff always takes priority over an expiry hint. */
private val REFRESH_TRIGGERS = setOf(403, 410)

@OptIn(UnstableApi::class)
internal fun HttpDataSource.InvalidResponseCodeException.eligibleForRenewal(): Boolean {
    if (responseCode !in REFRESH_TRIGGERS) return false
    if (headerFields.keys.any { it.equals("WWW-Authenticate", true) || it.equals("Retry-After", true) }) return false
    val body = responseBody.take(4096).toByteArray().toString(Charsets.UTF_8)
    return !RESTRICTION.containsMatchIn(body)
}

private val RESTRICTION = Regex(
    "LOGIN_REQUIRED|AGE_CHECK_REQUIRED|AGE_VERIFICATION_REQUIRED|sign in|restricted|not available in your country|private video|members.only",
    RegexOption.IGNORE_CASE,
)

internal fun StreamUrl.continues(expectedVideo: String, rejected: String): Boolean =
    videoId == expectedVideo && origin == YouTubeStreamResolver.ORIGIN && url != rejected &&
        sameYouTubeFile(rejected, url)


/**
 * One retry per MediaSource, pinned to the selected video and file format.
 * Reopens retain the original position, length and headers through DataSpec.buildUpon.
 */
@OptIn(UnstableApi::class)
class RefreshingDataSource(
    private val inner: HttpDataSource,
    private val resolver: StreamSourceRegistry,
    private val cache: StreamUrlCache,
    private val trackId: Long,
    private val trackDao: TrackDao,
    /**
     * The last URL a refresh produced for this item, shared by every source the
     * same [RefreshingDataSourceFactory] creates. See [open].
     */
    private val lastRefreshed: AtomicReference<String?> = AtomicReference(null),
    private val exactYouTubeId: String? = null,
    private val spotifySearchTarget: RecordingTarget? = null,
    private val attempted: AtomicBoolean = AtomicBoolean(),
    private val totalLength: AtomicLong = AtomicLong(C.LENGTH_UNSET.toLong()),
) : DataSource by inner {

    // Do not let CacheDataSource persist redirected signed URLs as cache metadata.
    private var original: Uri? = null
    override fun getUri(): Uri? = original
    override fun close() {
        original = null
        inner.close()
    }

    private fun openChecked(spec: DataSpec): Long {
        val length = inner.open(spec)
        val unknown = C.LENGTH_UNSET.toLong()
        if (spec.length == unknown && length != unknown) {
            val total = spec.position + length
            totalLength.compareAndSet(unknown, total)
            if (totalLength.get() != total) {
                close()
                throw IOException("stream length changed")
            }
        }
        return length
    }

    override fun open(spec: DataSpec): Long {
        original = spec.uri
        val first = lastRefreshed.get()?.let(Uri::parse) ?: spec.uri
        val dead = try {
            return openChecked(spec.withUri(first))
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (!e.eligibleForRenewal()) throw e
            e
        }
        val videoId = exactYouTubeId?.takeIf(YouTubeVideoId::isValid) ?: throw dead
        cache.reject(first.toString())
        // Shared by all reopens of this MediaSource. A failed replacement is terminal.
        if (!attempted.compareAndSet(false, true)) throw dead
        inner.close()
        val fresh = try {
            runBlocking {
                withTimeoutOrNull(LazyResolvingDataSource.RESOLVE_DEADLINE_MS) {
                    if (!stillSelected(videoId)) return@withTimeoutOrNull null
                    val result = resolver.renew(videoId, first.toString()) ?: return@withTimeoutOrNull null
                    result.takeIf { stillSelected(videoId) }
                }
            }
        } catch (failure: StreamAccessException) {
            throw IOException("stream renewal failed", failure)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw java.io.InterruptedIOException("stream access interrupted")
        } catch (_: Exception) {
            null
        } ?: throw dead
        if (!fresh.continues(videoId, first.toString())) throw dead
        val length = openChecked(spec.withUri(Uri.parse(fresh.url)))
        lastRefreshed.set(fresh.url)
        return length
    }

    private suspend fun stillSelected(videoId: String): Boolean {
        if (trackId <= 0) return spotifySearchTarget == null
        val row = trackDao.getById(trackId) ?: return false
        val target = spotifySearchTarget
        if (target == null) return row.youtubeId == videoId
        val uri = target.spotifyUri ?: return false
        if (!row.acceptsVerifiedSpotifySelection(uri, videoId)) return false
        return row.knownRecordingVideoId(target)?.let { it == videoId } ?: (row.matchPickedAt == null)
    }

    private fun DataSpec.withUri(uri: Uri): DataSpec =
        if (uri == this.uri) this else buildUpon().setUri(uri).build()

}

/**
 * Per-track factory for [RefreshingDataSource]. Constructed inside
 * `StreamingMediaSourceFactory.create(trackId)` (Task 7) which captures
 * the trackId in this factory closure so every [DataSource] that
 * Media3 spawns for the same track shares the same refresh policy.
 *
 * Holds only the captured trackId and the item's last refreshed URL — the
 * cache / resolver / DAO references come from the Hilt-injected singleton above.
 */
@OptIn(UnstableApi::class)
class RefreshingDataSourceFactory(
    private val innerFactory: HttpDataSource.Factory,
    private val resolver: StreamSourceRegistry,
    private val cache: StreamUrlCache,
    private val trackDao: TrackDao,
    private val trackId: Long,
    private val exactYouTubeId: String? = null,
    private val spotifySearchTarget: RecordingTarget? = null,
) : DataSource.Factory {

    /** One per item: every source for it starts from the last refreshed URL. */
    private val lastRefreshed = AtomicReference<String?>(null)
    private val attempted = AtomicBoolean()
    private val totalLength = AtomicLong(C.LENGTH_UNSET.toLong())

    override fun createDataSource(): DataSource = RefreshingDataSource(
        inner = innerFactory.createDataSource(),
        resolver = resolver,
        cache = cache,
        trackId = trackId,
        trackDao = trackDao,
        lastRefreshed = lastRefreshed,
        attempted = attempted,
        totalLength = totalLength,
        exactYouTubeId = exactYouTubeId,
        spotifySearchTarget = spotifySearchTarget,
    )
}
