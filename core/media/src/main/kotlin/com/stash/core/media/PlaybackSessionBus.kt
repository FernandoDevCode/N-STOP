package com.stash.core.media

import android.os.Bundle
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.stash.core.model.MusicEngineTrace
import com.stash.core.model.MusicEngineTrace.Outcome
import com.stash.core.model.MusicEngineTrace.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Same-process handshake between [service.StashPlaybackService] and
 * [PlayerRepositoryImpl] for the service's idle self-stop.
 *
 * The service flips [sessionAlive] true in `onCreate` and false just before
 * it stops itself (and again in `onDestroy`, idempotently, for every other
 * death path). The repository reacts: on `false` it releases its
 * MediaController — the binding that would otherwise keep a stopped service
 * alive forever — and on `true` it reconnects, which is what keeps the
 * repository's state observation working for playback the APP didn't start
 * (media button, Bluetooth, Android Auto). The previous design had no
 * "reconnect" signal and was reverted: a released controller left the repo
 * deaf and silently dropped listening history.
 *
 * A [StateFlow] rather than events on purpose: a late subscriber (the repo
 * is constructed lazily) still sees the current answer, and duplicate
 * emissions collapse.
 */
@Singleton
class PlaybackSessionBus @Inject constructor() {

    private val _sessionAlive = MutableStateFlow(false)

    /** Whether the playback service is currently created and usable. */
    val sessionAlive: StateFlow<Boolean> = _sessionAlive.asStateFlow()

    fun onServiceCreated() {
        _sessionAlive.value = true
    }

    fun onServiceStopping() {
        pending?.let { finish(it, Outcome.CANCELLED) }
        _sessionAlive.value = false
    }

    // Main-thread handshake. A generation is process-local and is never persisted with the queue.
    private class Output(val generation: Long, val trace: MusicEngineTrace.Attempt) {
        var timeout: Job? = null
        var progress: Job? = null
        var buffering = false
    }
    private var pending: Output? = null

    internal fun traceQueue(
        item: MediaItem,
        request: PlaybackSelections.Request,
        scope: CoroutineScope,
    ): MediaItem {
        request.queued = true
        request.trace.mark(Stage.QUEUE)
        if (!runCatching { Log.isLoggable(MusicEngineTrace.TAG, Log.DEBUG) }.getOrDefault(false)) return item
        pending?.let { finish(it, Outcome.SUPERSEDED) }
        val output = Output(request.generation, request.trace)
        request.awaitingOutput = true
        pending = output
        output.timeout = scope.launch {
            delay(60_000L)
            finish(output, Outcome.FAILED)
        }
        val extras = Bundle(item.mediaMetadata.extras ?: Bundle()).apply {
            putLong(OUTPUT_GENERATION, request.generation)
        }
        return item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build()).build()
    }

    /** Media position advancing is a player signal. It does not establish audibility. */
    internal fun observeOutput(player: Player?, scope: CoroutineScope, failed: Boolean = false) {
        val output = pending ?: return
        if (player == null || !player.matches(output)) return
        if (failed) {
            finish(output, Outcome.FAILED)
            return
        }
        if (player.playbackState == Player.STATE_BUFFERING && !output.buffering) {
            output.buffering = true
            output.trace.mark(Stage.BUFFER)
        }
        if (!player.isPlaying || output.progress?.isActive == true) return
        output.progress = scope.launch {
            var previous = player.currentPosition
            while (pending === output && player.matches(output) && player.isPlaying) {
                delay(100L)
                if (pending !== output || !player.matches(output) || !player.isPlaying) return@launch
                val position = player.currentPosition
                if (position - previous in 1L..1_000L) {
                    output.trace.mark(Stage.PROGRESS)
                    finish(output, Outcome.SUCCEEDED)
                    return@launch
                }
                previous = position
            }
        }
    }

    private fun Player.matches(output: Output) =
        currentMediaItem?.mediaMetadata?.extras?.getLong(OUTPUT_GENERATION) == output.generation

    private fun finish(output: Output, outcome: Outcome) {
        if (pending !== output) return
        pending = null
        output.trace.finish(outcome)
        output.timeout?.cancel()
        output.progress?.cancel()
    }

    private companion object { const val OUTPUT_GENERATION = "sonora_output_generation" }
}
