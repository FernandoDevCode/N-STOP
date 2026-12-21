package com.sonora.music

import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import org.junit.Assert.*
import org.junit.Test

class SonoraMusicTest {
    private val track = SongItem("ATVtrackAB1", "Example", null, emptyList(), null, musicVideoType = "MUSIC_VIDEO_TYPE_ATV")

    @Test fun onlyMusicTabsUseTheMusicCatalog() {
        assertEquals(listOf(null, SearchFilter.SONG, SearchFilter.ARTIST, SearchFilter.ALBUM),
            MusicTab.entries.map { it.filter })
    }

    @Test fun aMusicSearchNeverAbsorbsTheVideoTabOrPodcasts() {
        assertTrue(track.isMusicResult())
        assertFalse(track.copy(musicVideoType = "MUSIC_VIDEO_TYPE_OMV").isMusicResult())
        assertFalse(track.copy(podcastId = "show").isMusicResult())
        assertTrue(ArtistItem("channel", "Artist", null).isMusicResult())
        assertTrue(AlbumItem("album", "Album", null, emptyList()).isMusicResult())
    }

    @Test fun renderResultsWithoutLosingAlbumVersionOrRepeatedSongs() {
        val alternate = track.copy(id = "ATVtrackAB2")
        val rows = listOf(track, alternate, track).filter { it.isMusicResult() }
        assertEquals(listOf("ATVtrackAB1", "ATVtrackAB2", "ATVtrackAB1"), rows.map { it.id })
        assertSame(track, rows.last())
    }
}
