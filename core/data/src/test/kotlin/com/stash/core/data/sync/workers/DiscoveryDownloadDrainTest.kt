package com.stash.core.data.sync.workers

import com.stash.core.data.db.entity.DownloadQueueEntity
import com.stash.core.model.DownloadStatus
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscoveryDownloadDrainTest {
    private fun row(id: Long, trackId: Long = id, status: DownloadStatus = DownloadStatus.PENDING) =
        DownloadQueueEntity(id = id, trackId = trackId, status = status, createdAt = Instant.ofEpochSecond(id))

    @Test fun `three slots progress past a slow row without concurrent duplicate tracks`() = runTest {
        val active = mutableSetOf<Long>()
        var peak = 0
        val finished = mutableListOf<Long>()
        val progress = mutableListOf<Int>()
        val count = drainDiscoveryRows(
            listOf(row(1), row(2), row(3), row(4), row(5, trackId = 1)),
            audioActive = { false },
            process = {
                check(active.add(it.trackId))
                peak = maxOf(peak, active.size)
                delay(if (it.id == 1L) 10_000 else 100)
                active.remove(it.trackId)
                finished.add(it.id)
                it.id != 2L
            },
            onProcessed = { progress.add(it) },
        )
        assertEquals(3, peak)
        assertEquals(4, count)
        assertEquals(listOf(1, 2, 3, 4, 5), progress)
        check(finished.indexOf(4L) < finished.indexOf(1L))
        check(finished.indexOf(5L) > finished.indexOf(1L))
    }

    @Test fun `audio playback keeps one slot and fresh work goes before failed retries`() = runTest {
        val started = mutableListOf<Long>()
        var active = 0
        var peak = 0
        val count = drainDiscoveryRows(
            listOf(row(1, status = DownloadStatus.FAILED), row(2), row(3), row(4)),
            audioActive = { true },
            process = {
                active++
                peak = maxOf(peak, active)
                started.add(it.id)
                delay(100)
                active--
                true
            },
            onProcessed = {},
        )
        assertEquals(1, peak)
        assertEquals(4, count)
        assertEquals(listOf(2L, 3L, 4L, 1L), started)
    }

    @Test fun `estimate waits for real observations and uses remaining work`() {
        assertNull(discoveryQueueEstimate(100, 2, 20.0))
        assertNull(discoveryQueueEstimate(100, 3, 5.0))
        assertNull(discoveryQueueEstimate(100, 100, 60.0))
        assertEquals(DiscoveryQueueEstimate(12.0, 5L), discoveryQueueEstimate(72, 12, 60.0))
    }
}
