package com.stash.core.data.db.dao

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.stash.core.data.db.StashDatabase
import com.stash.core.data.db.entity.TrackEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [TrackDao.updateYoutubeIdIfUnclaimed] never takes a video another track
 * owns (tracks.youtube_id is UNIQUE). The wrong-match swap's final write
 * (completeSwap, #531) is guarded the same way.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class TrackDaoYoutubeIdClaimTest {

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

    private suspend fun insert(id: Long, album: String, youtubeId: String?): Long = dao.insert(
        TrackEntity(
            id = id,
            title = "Lacrymosa",
            artist = "Evanescence",
            album = album,
            youtubeId = youtubeId,
            canonicalTitle = "lacrymosa",
            canonicalArtist = "evanescence",
        ),
    )

    @Test
    fun `verified shared audio preserves distinct Spotify identities and original claim`() = runTest {
        val video = "ABCDEFGHIJK"
        val first = TrackEntity(title = "Lacrymosa", artist = "Evanescence",
            album = "The Open Door", spotifyUri = "spotify:track:" + "A".repeat(22), youtubeId = video)
        val firstId = dao.persistVerifiedSpotifyTrack(first)!!
        val second = first.copy(album = "Compilation", spotifyUri = "spotify:track:" + "B".repeat(22))
        val secondId = dao.persistVerifiedSpotifyTrack(second)!!
        org.junit.Assert.assertNotEquals(firstId, secondId)
        assertEquals(video, dao.getById(firstId)!!.youtubeId)
        assertNull(dao.getById(secondId)!!.youtubeId)
        assertEquals(second.spotifyUri, dao.getById(secondId)!!.spotifyUri)
        assertEquals(secondId, dao.persistVerifiedSpotifyTrack(second)!!)
        assertEquals(firstId, dao.findByYoutubeId(video)!!.id)
        val blocked = second.copy(spotifyUri = "spotify:track:" + "C".repeat(22),
            youtubeId = "ABCDEFGHIJL")
        val blockedId = dao.persistVerifiedSpotifyTrack(blocked)!!
        assertNull(dao.persistVerifiedSpotifyTrack(blocked.copy(youtubeId = video)))
        assertEquals("ABCDEFGHIJL", dao.getById(blockedId)!!.youtubeId)
    }

    @Test
    fun `the claim skips a video another track owns`() = runTest {
        insert(id = 1L, album = "The Open Door", youtubeId = "open-door-video")
        val flagged = insert(id = 2L, album = "Synthesis", youtubeId = null)

        val applied = dao.updateYoutubeIdIfUnclaimed(flagged, "open-door-video")

        assertEquals(0, applied)
        assertNull(dao.getById(flagged)!!.youtubeId)
        assertEquals("open-door-video", dao.getById(1L)!!.youtubeId)
    }

    @Test
    fun `the claim takes a free video`() = runTest {
        val flagged = insert(id = 2L, album = "Synthesis", youtubeId = "wrong-video")

        val applied = dao.updateYoutubeIdIfUnclaimed(flagged, "synthesis-video")

        assertEquals(1, applied)
        assertEquals("synthesis-video", dao.getById(flagged)!!.youtubeId)
    }
}
