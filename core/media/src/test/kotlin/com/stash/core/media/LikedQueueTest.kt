package com.stash.core.media

import com.stash.core.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import io.mockk.*

class LikedQueueTest {
    private val track = Track(id=1, title="A", artist="B", youtubeId="abcdefghijk")
    private val rows = listOf(track, track.copy(id=2, youtubeId=null), track.copy(id=3))
    private val queue = LikedQueue(rows, 0, PlaybackSource.Liked("ALL"))

    @Test fun originUsesSavedChipBeforeClassification() {
        assertTrue(useVideoChip(track, "video", "ATV"))
        assertFalse(useVideoChip(track, "music", "UGC"))
        assertFalse(useVideoChip(track, null, "ATV"))
        assertTrue(useVideoChip(track, null, "MUSIC_VIDEO_TYPE_OMV"))
        assertFalse(useVideoChip(rows[1], "video", null))
    }
    @Test fun selectingOneRowDoesNotReadOtherTracks() {
        val huge = object: AbstractList<Track>() {
            override val size = 50000
            override fun get(index: Int): Track {
                check(index == 301)
                return track
            }
        }
        assertSame(track, queue.copy(tracks = huge, index = 301).current)
    }
    @Test fun queueNavigationKeepsOccurrenceAndSource() {
        assertNull(queue.step(-1))
        assertEquals(2, queue.step(-1,true)?.index)
        val moved = queue.move(0,2)
        assertSame(track,moved.current)
        assertSame(track,moved.shuffle().shuffle().current)
        val state = moved.project(PlayerState())
        assertEquals(queue.source, state.source)
        assertEquals(2,state.currentIndex)
        assertSame(track,state.currentTrack)
        assertEquals(2L,queue.step(1)?.current?.id)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun secondTapCancelsFirstLookupAndNeverResolvesTheList() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            val catalog = mockk<NativeCatalog>()
            val entered = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            coEvery { catalog.videoRoute(any()) } returns false
            coEvery { catalog.library(any()) } coAnswers {
                val row = firstArg<List<Track>>().single()
                if (row.id == 1L) {
                    entered.complete(Unit)
                    try { awaitCancellation() } finally { cancelled.complete(Unit) }
                } else listOf(null)
            }
            val player = MusicPlayer(catalog, javax.inject.Provider { error("Unexpected video route") }, mockk())
            val first = launch { player.setQueue(rows, 0, queue.source) }
            withTimeout(5_000) { entered.await() }
            player.setQueue(rows, 2, queue.source)
            first.join()
            assertTrue(cancelled.isCompleted)
            coVerify(exactly = 1) { catalog.library(listOf(rows[2])) }
            coVerify(exactly = 2) { catalog.library(any()) }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
