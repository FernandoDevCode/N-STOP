package com.stash.core.media

import com.stash.core.model.MusicEngineTrace
import com.stash.core.model.MusicEngineTrace.Outcome
import com.stash.core.model.MusicEngineTrace.Stage
import com.stash.core.model.RadioStartResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope

/** Coordinates explicit choices. Automatic continuation can observe this generation but cannot claim it. */
internal class PlaybackSelections {
    private class Active(val key: Any?, val job: Job, val request: Request)
    private val lock = Any()
    private var active: Active? = null
    @Volatile var generation = 0L
        private set

    fun activeRequest(generation: Long): Request? = synchronized(lock) {
        active?.request?.takeIf { it.generation == generation }
    }

    fun idleGeneration(): Long? = synchronized(lock) { generation.takeIf { active == null } }

    internal inner class Request(val generation: Long) {
        val trace = MusicEngineTrace.Attempt(MusicEngineTrace.Source.PLAYER)
        var queued = false
        var awaitingOutput = false
        fun current(): Boolean = generation == this@PlaybackSelections.generation
        fun commit(block: () -> Unit) = publish(generation, block)
    }

    fun publish(expected: Long, block: () -> Unit): Boolean = synchronized(lock) {
        if (expected != generation) return false
        block()
        true
    }

    suspend fun <T> choose(key: Any? = null, superseded: T, block: suspend (Request) -> T): T =
        supervisorScope {
            currentCoroutineContext().ensureActive()
            lateinit var request: Request
            val work = async(start = CoroutineStart.LAZY) { block(request) }
            val previous = synchronized(lock) {
                val before = active
                if (key != null && before != null && before.key == key && !before.job.isCompleted &&
                    !before.job.isCancelled) {
                    work.cancel()
                    return@supervisorScope superseded
                }
                request = Request(++generation)
                active = Active(key, work, request)
                before
            }
            request.trace.mark(Stage.INPUT)
            previous?.job?.cancel()
            var outcome = Outcome.FAILED
            try {
                val result = work.await()
                currentCoroutineContext().ensureActive()
                if (!request.current()) return@supervisorScope superseded
                outcome = when (result) {
                    is StreamRoutingResult.Item, RadioStartResult.Started, true -> Outcome.SUCCEEDED
                    Unit -> if (request.queued) Outcome.SUCCEEDED else Outcome.FAILED
                    else -> Outcome.FAILED
                }
                result
            } catch (cancel: CancellationException) {
                outcome = Outcome.CANCELLED
                currentCoroutineContext().ensureActive()
                if (request.current()) throw cancel
                superseded
            } finally {
                synchronized(lock) {
                    if (active?.job === work) active = null
                    if (!request.current()) outcome = Outcome.SUPERSEDED
                }
                if (!request.awaitingOutput || outcome != Outcome.SUCCEEDED) request.trace.finish(outcome)
            }
        }
}

/** A timeline label outside both Room's positive keys and historical 32-bit hashes. */
fun transientPlaybackId(): Long =
    java.util.concurrent.ThreadLocalRandom.current().nextLong(Long.MIN_VALUE, Int.MIN_VALUE.toLong())
