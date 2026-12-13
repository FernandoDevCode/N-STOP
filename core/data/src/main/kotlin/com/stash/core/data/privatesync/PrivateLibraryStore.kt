package com.stash.core.data.privatesync

import androidx.room.withTransaction
import com.stash.core.common.TrackCanonical
import com.stash.core.data.db.StashDatabase
import com.stash.core.data.db.entity.PlaylistEntity
import com.stash.core.data.db.entity.PlaylistTrackCrossRef
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.data.db.entity.encodeEarlierPlaylistPositions
import com.stash.core.data.social.stash.StashLikedPlaylistRepository
import com.stash.core.model.MusicSource
import com.stash.core.model.PlaylistType
import com.stash.core.model.share.ShareConfig
import com.stash.core.model.share.spotifyTrackId
import kotlinx.serialization.Serializable
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Portable, allowlisted library snapshot. No database file, account credentials,
 * playback URLs, offline claims, local paths, or device keys can enter this format.
 * Snapshot IDs are references within this document, not cross-device Room IDs.
 */
@Serializable
internal data class PrivateLibrarySnapshot(
    val version: Int = 1,
    val tracks: List<PortableTrack>,
    val playlists: List<PortablePlaylist>,
    val omitted: Int = 0,
) {
    fun validate() {
        require(version == 1 && tracks.size <= 100_000 && playlists.size <= 10_000 && omitted >= 0)
        val ids = tracks.mapTo(HashSet()) { it.id }
        require(ids.size == tracks.size)
        tracks.forEach { t ->
            require(t.id > 0 && t.title.isNotBlank() && t.title.length <= 4096 &&
                t.artist.length <= 4096 && t.album.length <= 4096 && t.albumArtist.length <= 4096 &&
                t.durationMs >= 0 && t.addedAt >= 0 && (t.likedAt == null || t.likedAt >= 0))
            require(t.spotifyId == null || SPOTIFY_ID.matches(t.spotifyId))
            require(t.youtubeId == null || YOUTUBE_ID.matches(t.youtubeId))
            require(t.spotifyId != null || t.youtubeId != null)
            require(t.artUrl == null || ShareConfig.isAllowedCover(t.artUrl))
            require(t.source in MusicSource.entries.map { it.name })
        }
        require(playlists.map { it.sourceId }.distinct().size == playlists.size)
        var occurrences = 0L
        playlists.forEach { p ->
            require(p.sourceId.isNotBlank() && p.sourceId.length <= 512 && p.name.length <= 4096)
            require(p.source in MusicSource.entries.map { it.name } && p.type in ALLOWED_TYPES)
            require(p.addedAt >= 0 && (p.artUrl == null || ShareConfig.isAllowedCover(p.artUrl)))
            require(p.members.map { it.track }.distinct().size == p.members.size)
            val positions = HashSet<Int>()
            p.members.forEach { m ->
                require(m.track in ids && m.addedAt >= 0 && m.positions.isNotEmpty())
                require(m.positions == m.positions.distinct().sorted())
                m.positions.forEach { require(it in 0..1_000_000 && positions.add(it)) }
                occurrences += m.positions.size
                require(occurrences <= 300_000)
            }
        }
    }

    companion object {
        val SPOTIFY_ID = Regex("^[A-Za-z0-9]{22}$")
        val YOUTUBE_ID = Regex("^[A-Za-z0-9_-]{11}$")
        val ALLOWED_TYPES = setOf(PlaylistType.CUSTOM.name, PlaylistType.LIKED_SONGS.name)
    }
}

@Serializable
internal data class PortableTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val durationMs: Long,
    val source: String,
    val spotifyId: String?,
    val youtubeId: String?,
    val isrc: String?,
    val explicit: Boolean?,
    val artUrl: String?,
    val addedAt: Long,
    val likedAt: Long?,
)

@Serializable
internal data class PortablePlaylist(
    val sourceId: String,
    val name: String,
    val source: String,
    val type: String,
    val artUrl: String?,
    val addedAt: Long,
    val members: List<PortableMembership>,
)

@Serializable
internal data class PortableMembership(
    val track: Long,
    val positions: List<Int>,
    val addedAt: Long,
    val remoteAddedAt: Long?,
    val locallyAdded: Boolean,
)

data class PrivateLibraryCounts(
    val tracks: Int,
    val playlists: Int,
    val likes: Int,
    val skipped: Int,
)

@Singleton
class PrivateLibraryStore @Inject constructor(
    private val database: StashDatabase,
    private val liked: StashLikedPlaylistRepository,
) {
    internal suspend fun snapshot(): PrivateLibrarySnapshot = database.withTransaction {
        val playlistDao = database.playlistDao()
        val tracks = database.trackDao().getAllForIntegrityScan().sortedBy { it.id }
        val playlists = playlistDao.getAllForBackupMerge()
            .filter { it.isActive && it.type in setOf(PlaylistType.CUSTOM, PlaylistType.LIKED_SONGS, PlaylistType.STASH_LIKED) }
            .sortedBy { it.sourceId }
        val playlistIds = playlists.mapTo(HashSet()) { it.id }
        val members = playlistDao.getAllCrossRefsForBackupMerge()
            .filter { it.removedAt == null && it.playlistId in playlistIds }
            .groupBy { it.playlistId }
        val referenced = members.values.flatten().mapTo(HashSet()) { it.trackId }
        val localLikeTimes = playlists.filter { it.type == PlaylistType.STASH_LIKED }
            .flatMap { members[it.id].orEmpty() }.associate { it.trackId to it.addedAt.toEpochMilli() }
        val candidates = tracks.filter { it.id in referenced || it.stashLikedAt != null }
        val wireTracks = candidates.mapNotNull { t ->
            val sp = spotifyTrackId(t.spotifyUri)?.takeIf(PrivateLibrarySnapshot.SPOTIFY_ID::matches)
            val yt = t.youtubeId?.takeIf(PrivateLibrarySnapshot.YOUTUBE_ID::matches)
            if (sp == null && yt == null || t.title.isBlank()) return@mapNotNull null
            if (database.trackBlocklistDao().isBlocked(
                    "${t.canonicalArtist}|${t.canonicalTitle}", t.spotifyUri, t.youtubeId
                )) return@mapNotNull null
            PortableTrack(t.id, t.title, t.artist, t.album, t.albumArtist, t.durationMs,
                t.source.name, sp, yt, t.isrc, t.explicit,
                t.albumArtUrl?.takeIf(ShareConfig::isAllowedCover),
                t.dateAdded.toEpochMilli().coerceAtLeast(0), t.stashLikedAt ?: localLikeTimes[t.id])
        }
        val ids = wireTracks.mapTo(HashSet()) { it.id }
        val wirePlaylists = playlists.filter { it.type != PlaylistType.STASH_LIKED && it.sourceId.isNotBlank() }.map { p ->
            // Shared mixes become plain copies: never invoke the old share service.
            val shared = p.sourceId.startsWith("share:")
            PortablePlaylist(
                if (shared) "custom_sonora_" + p.sourceId.removePrefix("share:") else p.sourceId,
                p.name, if (shared) MusicSource.BOTH.name else p.source.name,
                p.type.name, p.artUrl?.takeIf(ShareConfig::isAllowedCover),
                p.dateAdded.toEpochMilli().coerceAtLeast(0),
                members[p.id].orEmpty().filter { it.trackId in ids }
                    .sortedBy { it.position }.map { m ->
                        PortableMembership(m.trackId, m.positions(), m.addedAt.toEpochMilli().coerceAtLeast(0),
                            m.remoteAddedAt, m.locallyAdded)
                    },
            )
        }
        PrivateLibrarySnapshot(tracks = wireTracks, playlists = wirePlaylists,
            omitted = candidates.size - wireTracks.size).also { it.validate() }
    }

    /**
     * Additive, transactional receive. Existing local data and audio are never
     * overwritten. Missing playlist occurrences append in source order; a
     * freshly received playlist has exactly the source order and multiplicity.
     * No removals, no external service calls, no download requests.
     */
    internal suspend fun merge(snapshot: PrivateLibrarySnapshot): PrivateLibraryCounts {
        snapshot.validate()
        return database.withTransaction {
            val tracks = database.trackDao()
            val playlists = database.playlistDao()
            val mapped = HashMap<Long, Long>()
            var skipped = snapshot.omitted
            var added = 0
            var playlistCount = 0
            for (t in snapshot.tracks) {
                val uri = t.spotifyId?.let { "spotify:track:$it" }
                val canonicalTitle = TrackCanonical.title(t.title)
                val canonicalArtist = TrackCanonical.artist(t.artist)
                if (database.trackBlocklistDao().isBlocked("$canonicalArtist|$canonicalTitle", uri, t.youtubeId)) {
                    skipped++
                    continue
                }
                val spotify = uri?.let { tracks.findBySpotifyUri(it) }
                val youtube = t.youtubeId?.let { tracks.findByYoutubeId(it) }
                // A conflicting provider identity is not a licence to conflate recordings.
                if (spotify != null && youtube != null && spotify.id != youtube.id ||
                    spotify == null && youtube?.spotifyUri != null &&
                    uri != null && spotifyTrackId(youtube.spotifyUri) != t.spotifyId) {
                    skipped++
                    continue
                }
                val existing = spotify ?: youtube
                val id = if (existing != null) {
                    if (spotify != null) {
                        com.stash.data.ytmusic.normalizedRecordingIsrc(t.isrc)?.let {
                            tracks.backfillIsrcIfMissing(existing.id, it)
                        }
                        t.explicit?.let { tracks.backfillExplicitIfUnknown(existing.id, it) }
                    }
                    existing.id
                } else {
                    added++
                    tracks.insert(TrackEntity(
                        title = t.title, artist = t.artist, album = t.album, albumArtist = t.albumArtist,
                        durationMs = t.durationMs, source = MusicSource.valueOf(t.source),
                        spotifyUri = uri, youtubeId = t.youtubeId, isrc = t.isrc, explicit = t.explicit,
                        albumArtUrl = t.artUrl, dateAdded = Instant.ofEpochMilli(t.addedAt),
                        canonicalTitle = canonicalTitle, canonicalArtist = canonicalArtist,
                    ))
                }
                mapped[t.id] = id
            }

            // Add local likes through their actual repository, without provider fan-out.
            val likesAdded = liked.addAllFrom(snapshot.tracks.mapNotNull { t ->
                val id = mapped[t.id] ?: return@mapNotNull null
                t.likedAt?.let { id to it }
            }, recount = false)

            for (p in snapshot.playlists) {
                val existing = playlists.findBySourceId(p.sourceId)
                // Do not reactivate hidden collections or overwrite another kind of collection.
                if (existing != null && (!existing.isActive || existing.type.name != p.type ||
                        existing.source.name != p.source)) {
                    skipped++
                    continue
                }
                val id = existing?.id ?: playlists.insert(PlaylistEntity(
                    name = p.name, source = MusicSource.valueOf(p.source),
                    sourceId = p.sourceId, type = PlaylistType.valueOf(p.type),
                    artUrl = p.artUrl, dateAdded = Instant.ofEpochMilli(p.addedAt),
                    syncEnabled = false, keepOffline = false, aggregateLikesOffline = false,
                )).also { playlistCount++ }

                val present = playlists.getCrossRefsForPlaylist(id).associateBy { it.trackId }
                val additions = ArrayList<Pair<Int, PortableMembership>>()
                // Compare occurrences, not just membership. Preserve the source order
                // across tracks when appending repeated songs to an existing collection.
                for (m in p.members) {
                    val trackId = mapped[m.track] ?: continue
                    val old = present[trackId]
                    // A locally removed membership is an explicit local decision.
                    if (old?.removedAt != null) continue
                    val count = old?.positions()?.size ?: 0
                    m.positions.drop(count).forEach { additions.add(it to m) }
                }
                var next = present.values.filter { it.removedAt == null }
                    .maxOfOrNull { it.position + 1 } ?: 0
                val newPositions = LinkedHashMap<Long, MutableList<Int>>()
                val metadata = HashMap<Long, PortableMembership>()
                for ((_, m) in additions.sortedBy { it.first }) {
                    val trackId = mapped.getValue(m.track)
                    newPositions.getOrPut(trackId) { present[trackId]?.positions()?.toMutableList() ?: ArrayList() }
                        .add(next++)
                    metadata[trackId] = m
                }
                for ((trackId, positions) in newPositions) {
                    val old = present[trackId]
                    val m = metadata.getValue(trackId)
                    playlists.insertCrossRef(
                        old?.copy(position = positions.last(), repeatPositions = encodeEarlierPlaylistPositions(positions))
                            ?: PlaylistTrackCrossRef(
                                playlistId = id, trackId = trackId, position = positions.last(),
                                repeatPositions = encodeEarlierPlaylistPositions(positions),
                                addedAt = Instant.ofEpochMilli(m.addedAt), remoteAddedAt = m.remoteAddedAt,
                                locallyAdded = m.locallyAdded,
                            )
                    )
                }
                playlists.updateTrackCount(id, playlists.getCrossRefsForPlaylist(id)
                    .filter { it.removedAt == null }.sumOf { it.positions().size })
                if (additions.isNotEmpty()) playlists.updateSnapshotId(id, null)
            }
            playlists.recountLikedCollections(null)
            PrivateLibraryCounts(added, playlistCount, likesAdded, skipped)
        }
    }
}
