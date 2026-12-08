package com.stash.data.ytmusic

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordingLookupTest {
    private val target = RecordingTarget("Track", "Artist", "Album", 200_000L, false,
        "2026", "spotify:track:" + "A".repeat(22))

    @Test
    fun `persistent key separates every catalog and edition input`() {
        val key = recordingCacheKey(target)
        assertThat(key).isNotNull()
        assertThat(recordingCacheKey(target.copy())).isEqualTo(key)
        for (changed in listOf(target.copy(year = "1990"), target.copy(year = null),
                target.copy(explicit = null), target.copy(album = null), target.copy(durationMs = 199_999L),
                target.copy(spotifyUri = "spotify:track:" + "B".repeat(22)))) {
            assertThat(recordingCacheKey(changed)).isNotEqualTo(key)
        }
        assertThat(recordingCacheKey(target.copy(spotifyUri = null))).isNull()
    }

    @Test
    fun `equal lookups wait without blocking a different catalog identity`() = runTest {
        val gate = RecordingLookupGate()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            gate.withTarget(target) { started.complete(Unit); release.await(); "first" }
        }
        started.await()
        val same = async { gate.withTarget(target) { "same" } }
        val different = async { gate.withTarget(target.copy(year = "1990")) { "different" } }
        runCurrent()
        assertThat(same.isCompleted).isFalse()
        assertThat(different.await()).isEqualTo("different")
        release.complete(Unit)
        assertThat(first.await()).isEqualTo("first")
        assertThat(same.await()).isEqualTo("same")
    }

    @Test
    fun `cancelled lookup or waiter does not poison a later attempt`() = runTest {
        val gate = RecordingLookupGate()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            gate.withTarget(target) { started.complete(Unit); release.await() }
        }
        started.await()
        val cancelledWaiter = async { gate.withTarget(target) { error("cancelled waiter ran") } }
        runCurrent()
        cancelledWaiter.cancelAndJoin()
        val retry = async { gate.withTarget(target) { "retry" } }
        runCurrent()
        assertThat(retry.isCompleted).isFalse()
        first.cancelAndJoin()
        assertThat(retry.await()).isEqualTo("retry")
        assertThat(gate.withTarget(target) { "fresh" }).isEqualTo("fresh")
    }
}
