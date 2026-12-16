package com.stash.feature.search

import android.util.Log
import androidx.compose.foundation.lazy.LazyListState
import com.stash.data.download.preview.PreviewUrlCache
import com.stash.data.download.preview.PreviewUrlExtractor
import com.stash.data.ytmusic.model.TrackSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Legacy preview helper. Search, artist and album views do not prefetch audio. */
class PreviewPrefetcher(
    private val extractor: PreviewUrlExtractor,
    private val previewUrlCache: MutableMap<String, String>,
    private val scope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    @Inject
    constructor(extractor: PreviewUrlExtractor, cache: PreviewUrlCache) :
        this(extractor, cache.asMutableMap)

    private val jobs = mutableListOf<Job>()

    /**
     * Launches one coroutine per unique `videoId` not already present in
     * [previewUrlCache]. Failures are logged and swallowed so one bad id can
     * never bring down the prefetch pipeline (nor the enclosing [scope],
     * thanks to `SupervisorJob`). [CancellationException] is re-thrown so
     * structured-concurrency cancellation still propagates correctly.
     */
    fun prefetch(videoIds: List<String>) {
        videoIds
            .filter { it !in previewUrlCache }
            .forEach { id ->
                val job = scope.launch {
                    try {
                        // Speculative work takes the cheap InnerTube lane only. The yt-dlp
                        // lane is a single slot: with it allowed here, five prefetched
                        // results made the tapped track wait 27 s (Pixel 6, 2026-09-06).
                        // A miss here is recovered by the tap itself, which may use yt-dlp.
                        previewUrlCache[id] = extractor.extractStreamUrl(id, allowYtDlp = false)
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        Log.w(TAG, "preview_failure kind=${t.javaClass.simpleName}")
                    }
                }
                jobs.add(job)
            }
    }

    /**
     * Prefetches the first track of each visible row with a ±3 look-ahead
     * around the viewport so the user can tap slightly off-screen items and
     * still hit a warm cache.
     */
    fun prefetchVisible(listState: LazyListState, items: List<TrackSummary>) {
        val visible = listState.layoutInfo.visibleItemsInfo
        if (visible.isEmpty() || items.isEmpty()) return
        val first = (visible.first().index - 3).coerceAtLeast(0)
        val last = (visible.last().index + 3).coerceAtMost(items.lastIndex)
        if (first > last) return
        prefetch(items.subList(first, last + 1).map { it.videoId })
    }

    /** Cancels every tracked prefetch job and clears the tracking list. */
    fun cancelAll() {
        jobs.forEach { it.cancel() }
        jobs.clear()
    }

    companion object {
        private const val TAG = "PreviewPrefetcher"
    }
}
