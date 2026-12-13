package com.stash.core.model

import android.util.Log
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Local timings. Enable with the SonoraEngine log tag at DEBUG. */
object MusicEngineTrace {
    const val TAG = "SonoraEngine"

    enum class Source { SESSION, SPOTIFY, YTM, YOUTUBE, LOCAL, PLAYER, DISCOVERY }
    enum class Stage { INPUT, FEEDBACK, WAIT, NETWORK, PARSE, RANK, VISIBLE, LOCAL, BINDING, LOOKUP, ACCESS, QUEUE, BUFFER, PROGRESS, OUTPUT }
    enum class Outcome { SUCCEEDED, FAILED, CANCELLED, SUPERSEDED }

    class Attempt(private val source: Source) {
        private val startedNs = System.nanoTime()
        private val id = if (enabled()) UUID.randomUUID().toString().replace("-", "") else null
        private val finished = AtomicBoolean()

        fun mark(stage: Stage, source: Source = this.source, count: Int? = null) {
            val marker = id ?: return
            if (finished.get()) return
            val size = count?.let { " count=${it.coerceAtLeast(0)}" }.orEmpty()
            Log.d(TAG, "attempt=$marker source=${source.name} stage=${stage.name} elapsedMs=${elapsedMs()}$size")
        }

        fun finish(outcome: Outcome) {
            val marker = id ?: return
            if (finished.compareAndSet(false, true)) {
                Log.d(TAG, "attempt=$marker source=${source.name} outcome=${outcome.name} elapsedMs=${elapsedMs()}")
            }
        }

        private fun elapsedMs() = (System.nanoTime() - startedNs) / 1_000_000L
    }

    // Android's SDK stub throws in plain JVM tests.
    private fun enabled() = runCatching { Log.isLoggable(TAG, Log.DEBUG) }.getOrDefault(false)
}
