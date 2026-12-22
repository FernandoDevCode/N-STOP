package com.stash.core.media

import com.stash.core.model.*

/** Library rows stay in their original order. Resolve only the requested occurrence. */
internal data class LikedQueue(
    val tracks: List<Track>, val index: Int, val source: PlaybackSource,
    val original: List<Track>? = null,
) {
    val current get() = tracks[index]
    fun step(delta: Int, wrap: Boolean = false): LikedQueue? {
        val target = index + delta
        return when {
            target in tracks.indices -> copy(index = target)
            wrap -> copy(index = if (delta > 0) 0 else tracks.lastIndex)
            else -> null
        }
    }
    fun shuffle(): LikedQueue {
        val base = original
        if (base != null) return copy(tracks = base, index = base.indexOfFirst { it === current }.coerceAtLeast(0), original = null)
        val rest = tracks.toMutableList().also { it.removeAt(index); it.shuffle() }
        return copy(tracks = listOf(current) + rest, index = 0, original = tracks)
    }
    fun move(from: Int, to: Int): LikedQueue {
        if (from !in tracks.indices || to !in tracks.indices) return this
        val rows = tracks.toMutableList()
        rows.add(to, rows.removeAt(from))
        val slot = when {
            index == from -> to
            from < index && index <= to -> index - 1
            to <= index && index < from -> index + 1
            else -> index
        }
        return copy(tracks = rows, index = slot, original = null)
    }
    fun project(state: PlayerState): PlayerState = state.copy(
        queue = tracks, currentIndex = index, source = source, currentTrack = current,
        isShuffleEnabled = original != null, shuffleTimelineSlots = null)
}

internal fun useVideoChip(track: Track, remembered: String?, kind: String?): Boolean {
    if (track.youtubeId.isNullOrBlank() || track.musicSearchSelection) return false
    if (remembered != null) return remembered == "video"
    return kind?.removePrefix("MUSIC_VIDEO_TYPE_") in setOf("OMV", "UGC", "OFFICIAL_SOURCE_MUSIC")
}
