package com.stash.core.media

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.data.db.entity.acceptsVerifiedSpotifySelection
import com.stash.core.data.recording.knownRecordingVideoId
import com.stash.core.media.service.StashPlaybackService.Companion.EXTRA_TRACK_DURATION_MS
import com.stash.core.media.service.StashPlaybackService.Companion.EXTRA_TRACK_ID
import com.stash.core.media.service.StashPlaybackService.Companion.EXTRA_TRACK_YOUTUBE_ID
import com.stash.core.media.streaming.STASH_RESOLVE_SCHEME
import com.stash.core.media.streaming.StreamingMediaSourceFactory
import com.stash.core.media.streaming.putSpotifySearchTarget
import com.stash.core.media.streaming.spotifySearchTarget
import com.stash.core.model.MusicSource
import com.stash.core.model.YouTubeVideoId
import com.stash.data.ytmusic.RecordingTarget
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Stored by timeline index, including repeated occurrences. No playback URLs or artwork. */
@Serializable
data class QueueSelection(
    val row: Long,
    val video: String,
    val title: String,
    val artist: String,
    val album: String?,
    val duration: Long?,
    val spotifyUri: String? = null,
    val explicit: Boolean? = null,
    val year: String? = null,
    val isrc: String? = null,
    val version: Int = 1,
    val musicSearchSelection: Boolean = false,
) {
    internal fun target() = spotifyUri?.let {
        RecordingTarget(title, artist, album, duration, explicit, year, it, isrc)
    }

    internal fun restore(id: Long, current: TrackEntity?): TrackEntity? {
        if (id != row || version != 1 || !YouTubeVideoId.isValid(video) || title.isBlank() ||
            (!musicSearchSelection && artist.isBlank()) || (duration ?: 0L) < 0) return null
        if (musicSearchSelection && spotifyUri != null) return null
        if (row <= 0) {
            if (spotifyUri != null) return null
            return TrackEntity(id = row, title = title, artist = artist, album = album.orEmpty(),
                durationMs = duration ?: 0L, youtubeId = video, isrc = isrc, explicit = explicit,
                source = MusicSource.YOUTUBE, isStreamable = true)
        }
        if (current == null || current.id != row) return null
        val target = target()
        if (target == null) {
            if (current.youtubeId != video) return null
        } else {
            val uri = target.spotifyUri ?: return null
            if (!uri.matches(Regex("spotify:track:[A-Za-z0-9]{22}")) ||
                !current.acceptsVerifiedSpotifySelection(uri, video)) return null
            val known = current.knownRecordingVideoId(target)
            if (known != null && known != video) return null
        }
        return current.copy(title = title, artist = artist, album = album.orEmpty(), durationMs = duration ?: 0L,
            youtubeId = video, spotifyUri = spotifyUri, explicit = explicit, isrc = isrc,
            source = if (target == null) MusicSource.YOUTUBE else MusicSource.SPOTIFY)
    }
}

internal const val EXTRA_SPOTIFY_URI = "sonora_queue_spotify_uri"
internal const val EXTRA_ISRC = "sonora_queue_isrc"
internal const val EXTRA_EXPLICIT = "sonora_queue_explicit"
private const val MUSIC_SELECTION = "sonora_yt_music_selection"
private const val SELECTION = "pick"
internal val queueJson = Json { encodeDefaults = true }

internal fun MediaItem.queueSelection(): QueueSelection? {
    val extras = mediaMetadata.extras ?: return null
    val row = extras.getLong(EXTRA_TRACK_ID)
    val video = extras.getString(StreamingMediaSourceFactory.EXTRA_EXACT_YOUTUBE_ID)
        ?: extras.getString(EXTRA_TRACK_YOUTUBE_ID)?.takeIf { row <= 0 }
        ?: return null
    if (!YouTubeVideoId.isValid(video)) return null
    val target = spotifySearchTarget()
    return QueueSelection(
        row, video,
        target?.title ?: mediaMetadata.title?.toString().orEmpty(),
        target?.artist ?: mediaMetadata.artist?.toString().orEmpty(),
        if (target != null) target.album else mediaMetadata.albumTitle?.toString(),
        if (target != null) target.durationMs else extras.getLong(EXTRA_TRACK_DURATION_MS).takeIf { it > 0 },
        target?.spotifyUri, target?.explicit ?: extras.getBoolean(EXTRA_EXPLICIT).takeIf { extras.containsKey(EXTRA_EXPLICIT) },
        target?.year, target?.isrc ?: extras.getString(EXTRA_ISRC),
        musicSearchSelection = extras.getBoolean(MUSIC_SELECTION),
    )
}

internal fun Uri.hasQueueSelection() = getQueryParameter(SELECTION) != null
internal fun Uri.queueSelection(): QueueSelection? =
    getQueryParameter(SELECTION)?.let { runCatching { queueJson.decodeFromString<QueueSelection>(it) }.getOrNull() }

internal fun MediaItem.withSelection(selection: QueueSelection?): MediaItem {
    if (selection == null) return this
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply {
        putString(StreamingMediaSourceFactory.EXTRA_EXACT_YOUTUBE_ID, selection.video)
        putString(EXTRA_TRACK_YOUTUBE_ID, selection.video)
        if (selection.musicSearchSelection) putBoolean(MUSIC_SELECTION, true)
        selection.target()?.let { putSpotifySearchTarget(it) }
    }
    val builder = buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build())
    val uri = localConfiguration?.uri
    if (uri?.scheme == STASH_RESOLVE_SCHEME && !uri.hasQueueSelection()) {
        builder.setUri(uri.buildUpon().appendQueryParameter(SELECTION, queueJson.encodeToString(selection)).build())
    }
    return builder.build()
}
