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

    @Test fun displayedTrackIsTheNativeSongAndNotAReconstructedMatch() {
        val original = track.copy(duration = 184, endpointParams = "playlist-context")
        val alternate = original.copy(id = "ATVtrackAB2")
        val rows = MusicSearchRows.from("Example", 3, MusicPage(listOf(original, alternate, original), null))
        val results = rows.state.orderedResults
        assertEquals(2, results.size)
        assertEquals(184000L, results.first().durationMs)
        assertSame(original, rows.original(results.first()))
        assertSame(alternate, rows.original(results.last()))
        assertNull(rows.original(results.first().copy()))
        val video = results.first().copy(identity = results.first().identity.copy(
            source = com.stash.feature.search.contract.CatalogSource.YOUTUBE,
        ))
        assertNull(rows.original(video))
    }
}
