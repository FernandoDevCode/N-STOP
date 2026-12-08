package com.stash.core.data.db.dao

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.stash.core.data.db.StashDatabase
import com.stash.core.data.db.entity.PlaylistEntity
import com.stash.core.data.db.entity.PlaylistTrackCrossRef
import com.stash.core.data.db.entity.TrackBlocklistEntity
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.model.MusicSource
import com.stash.core.model.PlaylistType
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #380 — the Library Songs feed. `SELECT *` over a multi-thousand-row library
 * overflowed the ~2 MB CursorWindow and raced concurrent deletes (window
 * refills re-execute the statement and see a different table). The fix is a
 * narrow projection ([LibraryTrackRow], only the columns the domain mapper
 * consumes), the `is_downloaded` filter pushed into SQL (the repository used
 * to fetch stubs and drop them in memory), and `@Transaction` so every
 * emission reads one consistent snapshot. These tests pin the query's
 * contract; the CursorWindow behavior itself is device territory.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class TrackDaoLibraryProjectionTest {

    private lateinit var db: StashDatabase
    private lateinit var dao: TrackDao

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            StashDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
        dao = db.trackDao()
    }

    @After fun tearDown() { db.close() }

    private fun track(
        id: Long,
        title: String = "Song $id",
        downloaded: Boolean = true,
        dateAdded: Instant = Instant.ofEpochMilli(1_000_000 + id),
        canonicalArtist: String = "artist$id",
        canonicalTitle: String = "song$id",
    ) = TrackEntity(
        id = id,
        title = title,
        artist = "Artist $id",
        isDownloaded = downloaded,
        dateAdded = dateAdded,
        canonicalArtist = canonicalArtist,
        canonicalTitle = canonicalTitle,
    )

    @Test fun `search taste includes active local and imported likes including undownloaded tracks`() = runTest {
        dao.insert(track(1, downloaded = false).copy(stashLikedAt = 100L, album = "Local album"))
        dao.insert(track(2, downloaded = false).copy(album = "Imported album"))
        dao.insert(track(3, downloaded = true))
        dao.insert(track(4, downloaded = false))
        val playlists = db.playlistDao()
        val likes = playlists.insert(PlaylistEntity(name = "Liked", source = MusicSource.SPOTIFY,
            sourceId = "taste-likes", type = PlaylistType.LIKED_SONGS))
        playlists.insertCrossRef(PlaylistTrackCrossRef(playlistId = likes, trackId = 2, position = 0))
        playlists.insertCrossRef(PlaylistTrackCrossRef(playlistId = likes, trackId = 4, position = 1, removedAt = Instant.ofEpochMilli(200L)))
        assertEquals(setOf(
            LikedSearchMetadata("Song 1", "Artist 1", "Local album"),
            LikedSearchMetadata("Song 2", "Artist 2", "Imported album"),
        ), dao.getLikedSearchMetadata().toSet())
    }

    @Test fun `returns only downloaded tracks`() = runTest {
        dao.insert(track(1, downloaded = true))
        dao.insert(track(2, downloaded = false))
        dao.insert(track(3, downloaded = true))

        val rows = dao.getLibraryByDateAdded().first()

        assertEquals(listOf(3L, 1L), rows.map { it.id })
    }

    @Test fun `saved streaming track survives removing its download while an unsaved stub is excluded`() = runTest {
        dao.insert(track(1, downloaded = true))
        dao.insert(track(2, downloaded = false))
        dao.insert(track(3, downloaded = false))
        val playlistId = db.playlistDao().insert(com.stash.core.data.db.entity.PlaylistEntity(
            name = "Liked Songs", source = MusicSource.SPOTIFY, sourceId = "saved-test",
            type = com.stash.core.model.PlaylistType.LIKED_SONGS, syncEnabled = true,
        ))
        db.playlistDao().insertCrossRef(com.stash.core.data.db.entity.PlaylistTrackCrossRef(
            playlistId = playlistId, trackId = 2,
        ))
        val rows = dao.getLibraryByDateAdded().first()
        assertEquals(listOf(2L, 1L), rows.map { it.id })
        assertEquals(true, rows.first().savedInCollection)
        assertEquals(false, rows.first().isDownloaded)
        assertEquals(false, rows.last().savedInCollection)
    }

    @Test fun `removing a Spotify like preserves its local like and download`() = runTest {
        dao.insert(track(1).copy(stashLikedAt = 123L, filePath = "/music/saved.flac"))
        val playlistId = db.playlistDao().insert(com.stash.core.data.db.entity.PlaylistEntity(
            name = "Liked Songs", source = MusicSource.SPOTIFY, sourceId = "likes-test",
            type = com.stash.core.model.PlaylistType.LIKED_SONGS,
        ))
        db.playlistDao().insertCrossRef(com.stash.core.data.db.entity.PlaylistTrackCrossRef(
            playlistId = playlistId, trackId = 1,
        ))
        db.playlistDao().removeLikedTrackLocally(1, MusicSource.SPOTIFY, 456L)
        val row = dao.getById(1)!!
        assertEquals(123L, row.stashLikedAt)
        assertEquals("/music/saved.flac", row.filePath)
        assertEquals(true, row.isDownloaded)
        assertEquals(false, db.playlistDao().getCrossRefsForPlaylist(playlistId).any { it.removedAt == null })
    }

    @Test fun `effective heart follows imported membership not historical outbound saves`() = runTest {
        val trackId = dao.insert(track(1).copy(spotifySavedAt = 123L, filePath = "/music/file.flac"))
        val playlistId = db.playlistDao().insert(com.stash.core.data.db.entity.PlaylistEntity(
            name = "Liked Songs", source = MusicSource.SPOTIFY, sourceId = "imported-heart-test",
            type = com.stash.core.model.PlaylistType.LIKED_SONGS, syncEnabled = true,
        ))
        assertEquals(false, dao.observeLikeState(trackId).first()!!.isLikedInSonora)
        db.playlistDao().insertCrossRef(com.stash.core.data.db.entity.PlaylistTrackCrossRef(
            playlistId = playlistId, trackId = trackId,
        ))
        assertEquals(true, dao.observeLikeState(trackId).first()!!.isLikedInSonora)
        assertEquals(true, dao.observeByIdWithLikes(trackId).first()!!.importedLiked)
        db.playlistDao().removeLikedTrackLocally(trackId, null, 1000L)
        assertEquals(false, dao.observeLikeState(trackId).first()!!.isLikedInSonora)
        assertEquals("/music/file.flac", dao.getById(trackId)!!.filePath)
        db.playlistDao().restoreSuppressedImportedLikes(trackId)
        assertEquals(true, dao.observeLikeState(trackId).first()!!.isLikedInSonora)
        assertEquals(null, dao.getById(trackId)!!.stashLikedAt)
    }

    @Test fun `remote dates are membership specific and survive undo capture`() = runTest {
        val tid = dao.insert(track(1))
        val pid = db.playlistDao().insert(com.stash.core.data.db.entity.PlaylistEntity(
            name = "Likes", source = MusicSource.SPOTIFY, sourceId = "date-test",
            type = com.stash.core.model.PlaylistType.LIKED_SONGS))
        val other = db.playlistDao().insert(com.stash.core.data.db.entity.PlaylistEntity(
            name = "Other", source = MusicSource.SPOTIFY, sourceId = "other-date-test"))
        db.playlistDao().insertCrossRef(com.stash.core.data.db.entity.PlaylistTrackCrossRef(
            playlistId = pid, trackId = tid, remoteAddedAt = 1234L))
        db.playlistDao().insertCrossRef(com.stash.core.data.db.entity.PlaylistTrackCrossRef(
            playlistId = other, trackId = tid))
        assertEquals(1234L, dao.getByPlaylistWithMembershipDate(pid, true).first().single().remoteAddedAt)
        assertEquals(null, dao.getByPlaylistWithMembershipDate(other, true).first().single().remoteAddedAt)
        db.syncUndoDao().captureMemberships(99L)
        db.playlistDao().clearSyncedPlaylistTracks(pid)
        db.syncUndoDao().restoreMemberships(99L)
        assertEquals(1234L, db.playlistDao().getCrossRef(pid, tid)?.remoteAddedAt)
    }

    @Test fun `orders by date added descending`() = runTest {
        dao.insert(track(1, dateAdded = Instant.ofEpochMilli(100)))
        dao.insert(track(2, dateAdded = Instant.ofEpochMilli(300)))
        dao.insert(track(3, dateAdded = Instant.ofEpochMilli(200)))

        val rows = dao.getLibraryByDateAdded().first()

        assertEquals(listOf(2L, 3L, 1L), rows.map { it.id })
    }

    @Test fun `excludes blocklisted tracks`() = runTest {
        dao.insert(track(1, canonicalArtist = "drake", canonicalTitle = "banned song"))
        dao.insert(track(2))
        db.trackBlocklistDao().insert(
            TrackBlocklistEntity(
                canonicalKey = "drake|banned song",
                artist = "Drake",
                title = "Banned Song",
                blockedAt = 1_000L,
                blockedFrom = "CONTEXT_MENU",
            )
        )

        val rows = dao.getLibraryByDateAdded().first()

        assertEquals(listOf(2L), rows.map { it.id })
    }

    @Test fun `projection carries every field the domain mapper consumes`() = runTest {
        val full = TrackEntity(
            id = 7,
            title = "Sinnerman",
            artist = "Nina Simone",
            album = "Pastel Blues",
            albumArtist = "Nina Simone",
            durationMs = 630_000,
            filePath = "/storage/emulated/0/Music/Nina Simone/Pastel Blues/Sinnerman.flac",
            fileFormat = "flac",
            qualityKbps = 1411,
            fileSizeBytes = 35_600_000,
            source = MusicSource.SPOTIFY,
            spotifyUri = "spotify:track:sinnerman7",
            youtubeId = "yt-sinnerman7",
            albumArtUrl = "https://img.example/sinnerman.jpg",
            albumArtPath = "/data/art/sinnerman.jpg",
            dateAdded = Instant.ofEpochMilli(1_700_000_000_000),
            lastPlayed = Instant.ofEpochMilli(1_700_000_500_000),
            playCount = 42,
            isDownloaded = true,
            matchConfidence = 0.93f,
            matchDismissed = false,
            isrc = "USVR10300001",
            explicit = false,
            bitsPerSample = 24,
            sampleRateHz = 96_000,
            spotifySavedAt = 111L,
            ytMusicSavedAt = 222L,
            lastFmLovedAt = 333L,
            stashLikedAt = 444L,
            isStreamable = true,
            isStreamableCheckedAt = 555L,
            metadataEmbeddedAt = 666L,
            lyricsFetchedAt = 777L,
        )
        dao.insert(full)

        val row = dao.getLibraryByDateAdded().first().single()

        assertEquals(full.id, row.id)
        assertEquals(full.title, row.title)
        assertEquals(full.artist, row.artist)
        assertEquals(full.album, row.album)
        assertEquals(full.albumArtist, row.albumArtist)
        assertEquals(full.durationMs, row.durationMs)
        assertEquals(full.filePath, row.filePath)
        assertEquals(full.fileFormat, row.fileFormat)
        assertEquals(full.qualityKbps, row.qualityKbps)
        assertEquals(full.fileSizeBytes, row.fileSizeBytes)
        assertEquals(full.source, row.source)
        assertEquals(full.spotifyUri, row.spotifyUri)
        assertEquals(full.youtubeId, row.youtubeId)
        assertEquals(full.albumArtUrl, row.albumArtUrl)
        assertEquals(full.albumArtPath, row.albumArtPath)
        assertEquals(full.dateAdded, row.dateAdded)
        assertEquals(full.lastPlayed, row.lastPlayed)
        assertEquals(full.playCount, row.playCount)
        assertEquals(full.isDownloaded, row.isDownloaded)
        assertEquals(full.matchConfidence, row.matchConfidence)
        assertEquals(full.matchDismissed, row.matchDismissed)
        assertEquals(full.isrc, row.isrc)
        assertEquals(full.explicit, row.explicit)
        assertEquals(full.bitsPerSample, row.bitsPerSample)
        assertEquals(full.sampleRateHz, row.sampleRateHz)
        assertEquals(full.spotifySavedAt, row.spotifySavedAt)
        assertEquals(full.ytMusicSavedAt, row.ytMusicSavedAt)
        assertEquals(full.lastFmLovedAt, row.lastFmLovedAt)
        assertEquals(full.stashLikedAt, row.stashLikedAt)
        assertEquals(full.isStreamable, row.isStreamable)
        assertEquals(full.isStreamableCheckedAt, row.isStreamableCheckedAt)
        assertEquals(full.metadataEmbeddedAt, row.metadataEmbeddedAt)
        assertEquals(full.lyricsFetchedAt, row.lyricsFetchedAt)
    }
}
