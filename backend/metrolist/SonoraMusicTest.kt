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

    @Test fun removingAndUndoingAnotherOccurrenceNeverSelectsIt() {
        val native = com.metrolist.shared.playback.MusicQueue()
        val other = track.copy(id = "ATVtrackAB2")
        native.setQueue(listOf(track, other, track, track.copy(id = "ATVtrackAB3")))
        val initial = native.state.value.visible()
        assertNotEquals(initial.keys[0], initial.keys[2])
        assertNotEquals(initial.state.queue[0].id, initial.state.queue[2].id)
        native.move(2, 3)
        val removal = requireNotNull(native.removeAt(setOf(3)))
        assertEquals(initial.state.currentTrack, native.state.value.visible().state.currentTrack)
        native.restore(removal)
        val restored = native.state.value.visible()
        assertEquals(4, restored.state.queue.size)
        assertEquals(initial.keys[0], restored.keys[restored.state.currentIndex])
        // Metrolist assigns a fresh occurrence key on undo, invalidating stale actions.
        assertNotEquals(initial.keys[2], restored.keys[3])
        assertEquals(listOf("ATVtrackAB1", "ATVtrackAB2", "ATVtrackAB3", "ATVtrackAB1"),
            restored.state.queue.map { it.youtubeId })
    }

    @Test fun paginationKeepsTheOriginalRecordingAndStopsOnRepeatedCursor() {
        val first = MusicSearchRows.from("example", 4, MusicPage(listOf(track), "one"), MusicTab.SONGS)
        val row = first.state.orderedResults.single()
        val other = track.copy(id = "ATVtrackAB2")
        val page = first.append(MusicPage(listOf(track.copy(endpointParams = "different"), other), "two"))
        assertSame(row, page.state.orderedResults.first())
        assertSame(track, page.original(row))
        assertSame(other, page.original(page.state.orderedResults.last()))
        val last = page.append(MusicPage(emptyList(), "one"))
        assertEquals(2, last.state.orderedResults.size)
        val source = last.state.sourceStates.getValue(com.stash.feature.search.contract.CatalogSource.YOUTUBE_MUSIC)
        assertNull((source as com.stash.feature.search.contract.SourceSearchState.Data).nextPage)
    }

    @Test fun filteredPageCanContinueEvenIfThereAreNoVisibleMusicRows() {
        val first = MusicSearchRows.from("example", 5, MusicPage(emptyList(), "one"), MusicTab.SONGS)
        val next = first.append(MusicPage(listOf(track), null))
        assertSame(track, next.original(next.state.orderedResults.single()))
    }
}
