package com.sonora.music

import androidx.test.platform.app.InstrumentationRegistry
import com.metrolist.android.App
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.state.GlobalYouTube
import com.stash.feature.search.contract.SearchResultAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test

/** Clean emulator only. Do not feed this test credentials, saved data or media URLs. */
class GuestPlaybackTest {
    @Test fun instrumental() = checkRecording("Kevin MacLeod Monkeys Spinning Monkeys")
    @Test fun brazilian() = checkRecording("Gilberto Gil Aquele Abraço")
    @Test fun pop() = checkRecording("Rick Astley Never Gonna Give You Up")

    private fun checkRecording(query: String) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        runBlocking {
            val music = withTimeout(60_000) { SonoraMusic.open(app) }
            withContext(Dispatchers.Main) { music.player.awaitConnected() }
            check(GlobalYouTube.innerTube.cookie.isNullOrBlank())
            withContext(Dispatchers.Main) { music.player.stop() }
            withTimeout(10_000) { music.player.isPlaying.first { !it } }
            val snapshot = withTimeout(40_000) { music.results(query, 1, MusicTab.SONGS) }
            val row = snapshot.state.orderedResults.first { it.supports(SearchResultAction.PLAY) }
            val native = snapshot.original(row) as SongItem
            println("guest results=" + snapshot.state.orderedResults.size)
            repeat(2) { attempt ->
                if (attempt > 0) {
                    withContext(Dispatchers.Main) { music.player.stop() }
                    withTimeout(10_000) { music.player.isPlaying.first { !it } }
                }
                withContext(Dispatchers.Main) {
                    assertTrue(music.playSelection(snapshot, row))
                }
                val active = withTimeoutOrNull(75_000) {
                    music.player.sonoraState().first {
                        it.state.isPlaying && it.state.currentTrack?.youtubeId == native.id && it.state.positionMs > 0
                    }
                }
                assertNotNull("No guest playback for selected recording, attempt " + (attempt + 1), active)
                val start = music.player.currentPosition.value
                delay(5500)
                assertEquals(native.id, music.player.currentSong.value?.id)
                assertTrue("Position did not advance", music.player.currentPosition.value > start + 3000)
                assertTrue(GlobalYouTube.innerTube.cookie.isNullOrBlank())
                println("guest progress verified on attempt " + (attempt + 1))
            }
        }
    }
}
