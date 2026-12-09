package com.stash.core.data.sync.workers

import com.stash.core.data.db.entity.DownloadQueueEntity
import com.stash.core.model.DownloadStatus
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.ceil

/**
 * At most three admitted track groups; during audio playback, let in-flight
 * work finish and admit only one group at a time. Rows for the same track stay
 * serial, preserving the worker's claim and already-downloaded checks.
 * This is an admission preference, not a guarantee of exclusive audio bandwidth.
 */
internal suspend fun drainDiscoveryRows(
    pending: List<DownloadQueueEntity>,
    audioActive: () -> Boolean,
    process: suspend (DownloadQueueEntity) -> Boolean,
    onProcessed: suspend (Int) -> Unit,
): Int {
    // Fresh rows before automatic retries. Keep every row (including duplicate
    // track rows) so no claim is discarded or falsely marked complete.
    val groups = pending.sortedWith(
        compareBy<DownloadQueueEntity> { it.status != DownloadStatus.PENDING }
            .thenBy { it.createdAt },
    ).groupBy { it.trackId }.values.toList()
    val lock = Mutex()
    var next = 0
    var active = 0
    var processed = 0
    var completed = 0
    coroutineScope {
        repeat(minOf(3, groups.size)) {
            launch {
                while (true) {
                    val group = lock.withLock {
                        if (next == groups.size) return@launch
                        if (audioActive() && active > 0) null
                        else groups[next++].also { active++ }
                    }
                    if (group == null) {
                        delay(500)
                        continue
                    }
                    try {
                        for (row in group) {
                            val success = process(row)
                            lock.withLock {
                                if (success) completed++
                                onProcessed(++processed)
                            }
                        }
                    } finally {
                        withContext(NonCancellable) { lock.withLock { active-- } }
                    }
                }
            }
        }
    }
    return completed
}

internal data class DiscoveryQueueEstimate(val rowsPerMinute: Double, val minutesRemaining: Long)

/** ETA is for processing this snapshot, not a promise every track will download. */
internal fun discoveryQueueEstimate(total: Int, processed: Int, elapsedSeconds: Double): DiscoveryQueueEstimate? {
    if (processed < 3 || processed >= total || elapsedSeconds < 10.0 || !elapsedSeconds.isFinite()) return null
    val rate = processed * 60.0 / elapsedSeconds
    return DiscoveryQueueEstimate(rate, ceil((total - processed) / rate).toLong().coerceAtLeast(1))
}
