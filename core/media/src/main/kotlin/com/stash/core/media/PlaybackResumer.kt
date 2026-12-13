package com.stash.core.media

import com.stash.core.data.db.dao.TrackDao
import com.stash.core.data.db.entity.TrackEntity
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Builds the playback queue to hand back to Media3's
 * [androidx.media3.session.MediaLibraryService.MediaLibrarySession.Callback.onPlaybackResumption]
 * contract when a controller (Bluetooth / Android Auto) asks to resume
 * playback after the process was killed.
 *
 * The decision logic lives here, free of Android `MediaItem` types, so it
 * can be unit-tested on the JVM — the host service is responsible only for
 * turning a [ResumePlan] into `MediaItem`s. This mirrors the
 * [com.stash.core.media.streaming.PrefetchOrchestrator] extraction pattern.
 *
 * Returning `null` means "no restorable queue was persisted" and the caller
 * should fall back to its single-track behaviour (last-played / most
 * recently added).
 */
@Singleton
class PlaybackResumer @Inject constructor(
    private val playbackStateStore: PlaybackStateStore,
    private val trackDao: TrackDao,
) {

    /**
     * The fully-resolved queue to resume into.
     *
     * @property tracks      Ordered queue tracks, ready to be mapped to `MediaItem`s.
     * @property startIndex  Index within [tracks] of the track to start on.
     * @property positionMs  Position within the start track to resume from (>= 0).
     * @property isShuffled  Whether shuffle mode was active when last saved.
     */
    data class ResumePlan(
        val tracks: List<TrackEntity>,
        val startIndex: Int,
        val positionMs: Long,
        val isShuffled: Boolean,
        val repeatMode: com.stash.core.model.RepeatMode,
        val source: com.stash.core.model.PlaybackSource,
        val selections: List<QueueSelection?> = emptyList(),
    )

    suspend fun buildResumePlan(): ResumePlan? {
        val saved = playbackStateStore.getLastPlaybackState() ?: return null
        if (saved.queueTrackIds.isEmpty()) return null

        // `IN` doesn't preserve order, so re-sort into the saved queue order.
        // Tracks that no longer exist in the DB are silently dropped.
        val ids = saved.queueTrackIds.filter { it > 0 }
        val byId = if (ids.isEmpty()) emptyMap() else trackDao.getByIds(ids).associateBy { it.id }
        val kept = saved.queueTrackIds.mapIndexedNotNull { slot, id ->
            val pick = saved.selections.getOrNull(slot)
            val track = if (pick != null) pick.restore(id, byId[id]) else byId[id]
            track?.let { slot to it }
        }
        if (kept.isEmpty()) return null
        val ordered = kept.map { it.second }
        val original = kept.indexOfFirst { it.first == saved.queueIndex && it.second.id == saved.trackId }
        // Only legacy queues can have a shuffle-display index unrelated to timeline order.
        val same = if (original < 0 && saved.selections.isEmpty()) ordered.indexOfFirst { it.id == saved.trackId }
            else original
        val startIndex = if (same >= 0) same else kept.indexOfFirst { it.first >= saved.queueIndex }
            .takeIf { it >= 0 } ?: kept.lastIndex

        return ResumePlan(
            tracks = ordered,
            startIndex = startIndex,
            // The saved position belongs to the saved track. When that track is
            // gone the start is whatever now sits at its index (under shuffle a
            // walk index, so possibly anything): starting THAT song 3:40 in, or
            // auto-advancing past it when it is shorter, was the old result.
            positionMs = if (same >= 0) saved.positionMs.coerceAtLeast(0) else 0L,
            selections = if (saved.selections.isEmpty()) emptyList() else kept.map { saved.selections.getOrNull(it.first) },
            isShuffled = saved.isShuffled,
            repeatMode = saved.repeatMode,
            source = saved.source,
        )
    }
}
