package com.stash.core.media.streaming

import android.os.Bundle
import androidx.media3.common.MediaItem
import com.stash.data.ytmusic.RecordingTarget

private const val SPOTIFY_SEARCH_TARGET = "sonora_spotify_search_target"

/** Carry only the approved catalog evidence inside the active item, not URLs or credentials. */
internal fun Bundle.putSpotifySearchTarget(target: RecordingTarget) {
    putBundle(SPOTIFY_SEARCH_TARGET, Bundle().apply {
        putString("title", target.title)
        putString("artist", target.artist)
        putString("album", target.album)
        target.durationMs?.let { putLong("duration", it) }
        target.explicit?.let { putBoolean("explicit", it) }
        putString("year", target.year)
        putString("uri", target.spotifyUri)
        putString("isrc", target.isrc)
    })
}

/** Preserve null/unknown metadata and exact millisecond precision on renewal. */
internal fun MediaItem.spotifySearchTarget(): RecordingTarget? =
    mediaMetadata.extras?.getBundle(SPOTIFY_SEARCH_TARGET)?.let { data ->
        RecordingTarget(
            title = data.getString("title").orEmpty(),
            artist = data.getString("artist").orEmpty(),
            album = data.getString("album"),
            durationMs = data.getLong("duration").takeIf { data.containsKey("duration") },
            explicit = data.getBoolean("explicit").takeIf { data.containsKey("explicit") },
            year = data.getString("year"),
            spotifyUri = data.getString("uri"),
            isrc = data.getString("isrc"),
        )
    }
