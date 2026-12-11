package com.stash.core.data.privatesync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.stash.core.data.db.StashDatabase
import com.stash.core.data.db.entity.PlaylistEntity
import com.stash.core.data.db.entity.PlaylistTrackCrossRef
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.data.repository.MusicRepository
import com.stash.core.data.social.stash.StashLikedPlaylistRepository
import com.stash.core.model.MusicSource
import com.stash.core.model.PlaylistType
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class PrivateLibraryStoreTest {
    private lateinit var phone: StashDatabase
    private lateinit var emulator: StashDatabase

    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        phone = Room.inMemoryDatabaseBuilder(context, StashDatabase::class.java).allowMainThreadQueries().build()
        emulator = Room.inMemoryDatabaseBuilder(context, StashDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun cleanup() { phone.close(); emulator.close() }

    private fun store(db: StashDatabase) = PrivateLibraryStore(db,
        StashLikedPlaylistRepository(db.playlistDao(), db.trackDao(), mockk<MusicRepository>()))

    @Test fun transferPreservesOrderRepeatsAndLocalFilesAndIsIdempotent() = runTest {
        val firstUri = "spotify:track:" + "a".repeat(22)
        val a = phone.trackDao().insert(TrackEntity(
            title = "Studio", artist = "Artist", spotifyUri = firstUri, stashLikedAt = 100,
            filePath = "/phone/private/audio.opus", isDownloaded = true, offlineRequested = true,
        ))
        val b = phone.trackDao().insert(TrackEntity(
            title = "Studio (Live)", artist = "Artist", youtubeId = "b".repeat(11), source = MusicSource.YOUTUBE,
        ))
        val p = phone.playlistDao().insert(PlaylistEntity(
            name = "Playlist", source = MusicSource.BOTH, sourceId = "custom_transfer_test",
            keepOffline = true, syncEnabled = true,
        ))
        phone.playlistDao().insertCrossRef(PlaylistTrackCrossRef(p, a, position = 2, repeatPositions = "0", locallyAdded = true))
        phone.playlistDao().insertCrossRef(PlaylistTrackCrossRef(p, b, position = 1, locallyAdded = true))

        val existing = emulator.trackDao().insert(TrackEntity(
            title = "Studio", artist = "Artist", spotifyUri = firstUri,
            filePath = "/emulator/local.opus", isDownloaded = true,
        ))
        val untouched = emulator.playlistDao().insert(PlaylistEntity(
            name = "Local", source = MusicSource.BOTH, sourceId = "custom_keep_me",
        ))

        val snapshot = store(phone).snapshot()
        val plain = PrivateSyncCrypto.encode(snapshot).decodeToString()
        assertFalse(plain.contains("/phone/private"))
        assertFalse(plain.contains("offlineRequested"))
        assertFalse(plain.contains("keepOffline"))
        val target = store(emulator)
        val result = target.merge(snapshot)
        assertEquals(1, result.tracks)
        assertEquals(1, result.playlists)
        assertEquals(1, result.likes)
        val received = emulator.playlistDao().findBySourceId("custom_transfer_test")!!
        val rows = emulator.playlistDao().getCrossRefsForPlaylist(received.id)
        assertEquals(listOf(0, 2), rows.first { it.trackId == existing }.positions())
        assertEquals(3, received.trackCount)
        assertFalse(received.keepOffline)
        assertFalse(received.syncEnabled)
        assertEquals("/emulator/local.opus", emulator.trackDao().getById(existing)!!.filePath)
        assertNotNull(emulator.playlistDao().getById(untouched))
        val live = emulator.trackDao().findByYoutubeId("b".repeat(11))!!
        assertFalse(live.isDownloaded)
        assertFalse(live.offlineRequested)
        assertNull(live.filePath)

        val second = target.merge(snapshot)
        assertEquals(0, second.tracks)
        assertEquals(0, second.playlists)
        assertEquals(0, second.likes)
        assertEquals(3, emulator.playlistDao().getById(received.id)!!.trackCount)
    }

    @Test fun importedLikesKeepTheirOriginAndExistingRemovalIsNotReactivated() = runTest {
        val uri = "spotify:track:" + "c".repeat(22)
        val track = phone.trackDao().insert(TrackEntity(title = "Imported", artist = "Artist", spotifyUri = uri))
        val p = phone.playlistDao().insert(PlaylistEntity(
            name = "Imported likes", source = MusicSource.SPOTIFY, sourceId = "spotify_likes_test",
            type = PlaylistType.LIKED_SONGS,
        ))
        phone.playlistDao().insertCrossRef(PlaylistTrackCrossRef(p, track, position = 0, locallyAdded = false))
        val snapshot = store(phone).snapshot()
        val target = store(emulator)
        target.merge(snapshot)
        val copied = emulator.trackDao().findBySpotifyUri(uri)!!
        val received = emulator.playlistDao().findBySourceId("spotify_likes_test")!!
        assertEquals(PlaylistType.LIKED_SONGS, received.type)
        assertEquals(MusicSource.SPOTIFY, received.source)
        assertNull(copied.stashLikedAt)
        val row = emulator.playlistDao().getCrossRef(received.id, copied.id)!!
        assertFalse(row.locallyAdded)
        emulator.playlistDao().insertCrossRef(row.copy(removedAt = Instant.ofEpochMilli(1234)))
        target.merge(snapshot)
        assertNotNull(emulator.playlistDao().getCrossRef(received.id, copied.id)!!.removedAt)
    }
}
