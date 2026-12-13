package com.stash.core.media.streaming

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import com.stash.core.data.db.dao.TrackDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.stash.core.media.hasQueueSelection
import javax.inject.Inject
import javax.inject.Singleton

/** Fallback for service-owned timelines (Android Auto, casting). Uses the same placeholder
 * and access cache as foreground playback and retains at most one successor. */
@Singleton
class PrefetchOrchestrator @Inject constructor(
    private val streamResolver: StreamSourceRegistry,
    private val streamUrlCache: StreamUrlCache,
    private val trackDao: TrackDao,
) {
    private var next: Pair<Long, Uri?>? = null
    private var work: Job? = null

    fun onPlaybackProgress(
        scope: CoroutineScope,
        nextTrackId: Long?,
        positionMs: Long,
        durationMs: Long,
        placeholder: Uri? = null,
    ) {
        if (nextTrackId == null || durationMs <= 0L || positionMs.toDouble() / durationMs <= 0.60) {
            resetSession()
            return
        }
        val requested = nextTrackId to placeholder
        if (next == requested) return
        resetSession()
        next = requested
        work = scope.launch {
            try {
                if (placeholder != null) {
                    if (placeholder.scheme == STASH_RESOLVE_SCHEME && !placeholder.hasQueueSelection()) {
                        resolveQueueAccess(placeholder, trackDao, streamResolver, streamUrlCache, prefetch = true)
                    }
                } else if (nextTrackId > 0) {
                    val row = trackDao.getById(nextTrackId) ?: return@launch
                    if (row.isDownloaded || (!row.isStreamable && row.isStreamableCheckedAt != null)) return@launch
                    if (streamUrlCache.lookup(row) != null) return@launch
                    val resolved = streamResolver.resolve(row) ?: return@launch
                    streamUrlCache.remember(row, resolved)
                }
            } catch (cancel: CancellationException) {
                if (next == requested) next = null
                throw cancel
            } catch (_: Exception) {
                // A failed DAO read must not reserve the slot indefinitely.
                if (next == requested) next = null
            } finally {
                if (work === coroutineContext[Job]) work = null
            }
        }
    }

    fun resetSession() {
        work?.cancel()
        work = null
        next = null
    }
}
