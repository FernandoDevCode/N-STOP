package com.stash.core.media

import com.stash.core.data.db.entity.TrackEntity
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAccessTest {
    private val id = "ABCDEFGHIJK"
    private val song = QueueSelection(9L, id, "Live", "", null, null, musicSearchSelection = true)

    @Test
    fun routeSurvivesRestartWithoutInferringMusicFromLegacyVideoIds() {
        val saved = queueJson.encodeToString(song)
        val restored = queueJson.decodeFromString<QueueSelection>(saved)
        assertTrue(restored.musicSearchSelection)
        val row = TrackEntity(id = 9L, title = "Studio", artist = "Artist", youtubeId = id)
        assertEquals(id, restored.restore(9L, row)?.youtubeId)
        val legacy = """{"row":9,"video":"ABCDEFGHIJK","title":"Live","artist":"Artist","album":null,"duration":null}"""
        assertFalse(queueJson.decodeFromString<QueueSelection>(legacy).musicSearchSelection)
    }

    @Test
    fun musicCannotReplaceAnotherRowOrUseASpotifyBinding() {
        val other = TrackEntity(id = 9L, title = "Live", artist = "Artist", youtubeId = "ABCDEFGHIJL")
        assertNull(song.restore(9L, other))
        assertNull(song.copy(spotifyUri = "spotify:track:1234567890123456789012").restore(9L, other.copy(youtubeId = id)))
    }
}
