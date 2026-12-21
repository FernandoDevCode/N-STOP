package com.sonora.music

import androidx.media3.common.Player
import com.metrolist.shared.model.isLive
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.PlayerSession
import com.stash.core.model.MusicSource
import com.stash.core.model.PlayerState
import com.stash.core.model.RepeatMode
import com.stash.core.model.Track
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Native queue keys are occurrence handles, never Sonora library row ids. */
data class VisibleQueue(val state: PlayerState, val keys: List<Long>)

internal fun MusicQueueState.visible(): VisibleQueue {
    val rows = entries.map { (key, song) ->
        Track(
            id = -1L - key,
            title = song.title,
            artist = song.artists.joinToString(", ") { it.name },
            album = song.album?.name.orEmpty(),
            source = if (song.isLocal) MusicSource.LOCAL else MusicSource.YOUTUBE,
            youtubeId = song.id.takeUnless { song.isLocal },
            durationMs = song.duration?.takeIf { it in 0L..Long.MAX_VALUE / 1000 }?.times(1000) ?: 0L,
            albumArtUrl = song.thumbnail,
            explicit = song.isExplicit,
            dateAdded = 0,
            musicSearchSelection = !song.isLocal,
            isStreamable = !song.isLocal && !song.isUnavailable,
        )
    }
    val active = rows.getOrNull(currentIndex)
    return VisibleQueue(
        PlayerState(
            currentTrack = active,
            queue = rows,
            currentIndex = currentIndex,
            durationMs = active?.durationMs ?: 0,
            isSeekable = entries.getOrNull(currentIndex)?.song?.isLive == false,
        ),
        entries.map { it.key },
    )
}

/** Only format native state for Compose. Position updates never rebuild the queue. */
fun PlayerSession.sonoraState(): Flow<VisibleQueue> {
    val transport = combine(isPlaying, wantsPlaybackState, isPlaybackLoading, shuffleModeEnabled, repeatMode) {
        playing, requested, loading, shuffle, repeat ->
        PlayerState(
            isPlaying = playing, playWhenReady = requested, isBuffering = loading, isShuffleEnabled = shuffle,
            repeatMode = when (repeat) {
                Player.REPEAT_MODE_ALL -> RepeatMode.ALL
                Player.REPEAT_MODE_ONE -> RepeatMode.ONE
                else -> RepeatMode.OFF
            },
        )
    }
    return combine(queueState.map { it.visible() }, transport, currentPosition, duration, currentPlaybackResource) {
        queue, controls, position, durationMs, resource ->
        val state = queue.state
        val active = resource?.takeIf { it.videoId == state.currentTrack?.youtubeId }
        val length = durationMs.takeIf { it > 0L } ?: state.durationMs
        queue.copy(state = controls.copy(
            currentTrack = state.currentTrack,
            queue = state.queue,
            currentIndex = state.currentIndex,
            positionMs = position.coerceAtLeast(0L),
            durationMs = length,
            isSeekable = state.isSeekable && length > 0L && active?.isLive != true,
            isStreaming = active != null && (active.url.startsWith("https://") || active.sabrBootstrap != null),
        ))
    }.distinctUntilChanged()
}
