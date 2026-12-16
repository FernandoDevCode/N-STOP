package com.stash.feature.sync

import com.stash.core.data.db.dao.UnmatchedTrackView
import com.stash.core.data.repository.MusicRepository
import com.stash.core.data.sync.TrackIdentityEvents
import com.stash.core.media.preview.PreviewErrorEvent
import com.stash.core.media.preview.PreviewPlayer
import com.stash.core.media.preview.PreviewState
import com.stash.data.download.files.SwapCoordinator
import com.stash.data.download.files.SwapOutcome
import com.stash.data.download.matching.AlbumMatchExecutor
import com.stash.data.download.matching.HybridSearchExecutor
import com.stash.data.download.preview.PreviewUrlExtractor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import androidx.lifecycle.viewModelScope
import com.stash.core.model.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Approving a resync candidate names a temp file and a yt-dlp URL after the
 * candidate's video id and writes the id to the track. A candidate whose id
 * doesn't have the YouTube video-id shape is refused before any of that.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FailedMatchesApproveVideoIdTest {
    /**
     * Runs the ViewModel's work, then the approved downloads. Those run in backgroundScope, and
     * advanceUntilIdle() stops once only background work is left: with the ViewModel's own work
     * cancelled (the screen closed) they never ran at all.
     */
    private fun TestScope.settle() {
        advanceUntilIdle()
        runCurrent()
    }


    private val musicRepository: MusicRepository = mockk(relaxed = true)
    private val previewPlayer: PreviewPlayer = mockk(relaxed = true)
    private val previewUrlExtractor: PreviewUrlExtractor = mockk(relaxed = true)
    private val searchExecutor: HybridSearchExecutor = mockk(relaxed = true)
    private val approval = mockk<com.stash.core.data.sync.ManualDownloadApproval>()
    private val enqueuer = mockk<com.stash.core.data.sync.SingleTrackDownloadEnqueuer>(relaxed = true)
    private val trackDao = mockk<com.stash.core.data.db.dao.TrackDao>(relaxed = true)
    private val downloadQueueDao = mockk<com.stash.core.data.db.dao.DownloadQueueDao>(relaxed = true)
    private val swapCoordinator: SwapCoordinator = mockk(relaxed = true)
    private val blocklistGuard = mockk<com.stash.core.data.blocklist.BlocklistGuard>(relaxed = true)
    private val trackIdentityEvents = mockk<TrackIdentityEvents>(relaxed = true)
    private val albumMatchExecutor = mockk<AlbumMatchExecutor>(relaxed = true)

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { previewPlayer.playerErrors } returns MutableSharedFlow<PreviewErrorEvent>()
        every { previewPlayer.previewState } returns MutableStateFlow(PreviewState.Idle)
        every { swapCoordinator.outcomes } returns MutableSharedFlow<SwapOutcome>()
        every { swapCoordinator.running } returns MutableStateFlow(emptySet())
        coEvery { approval.queue(any(), any(), any()) } returns true
        every { downloadQueueDao.observeQueueStatus(any()) } returns flowOf(DownloadStatus.COMPLETED)
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun makeVm(): FailedMatchesViewModel {
        val unmatched = UnmatchedTrackView(
            id = 1L, trackId = 1L, title = "Title", artist = "Artist",
            albumArtUrl = null, createdAt = 0L, rejectedVideoId = null,
            searchQuery = "Artist - Title",
        )
        every { musicRepository.getUnmatchedTracks() } returns flowOf(listOf(unmatched))
        every { musicRepository.getFlaggedTracks() } returns flowOf(emptyList())
        return FailedMatchesViewModel(
            musicRepository, previewPlayer, previewUrlExtractor, searchExecutor,
            approval, enqueuer, trackDao,
            downloadQueueDao, swapCoordinator, blocklistGuard,
            trackIdentityEvents, albumMatchExecutor,
        )
    }

    private fun candidate(videoId: String) = ResyncCandidate(
        videoId = videoId,
        title = "Title",
        artist = "Artist",
        thumbnailUrl = null,
        durationSeconds = 200.0,
    )

    @Test fun `a candidate whose id isn't a YouTube video id is refused before anything is written`() = runTest {
        val vm = makeVm()
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.userMessages.collect { messages.add(it) } }

        val malformed = listOf("../x", "a%(title)s", "x\\y", "dQw4w9WgXc", "")
        malformed.forEach { id ->
            vm.approveMatch(trackId = 1L, queueEntryId = 1L, candidate = candidate(id))
        }
        settle()

        coVerify(exactly = 0) { approval.queue(any(), any(), any()) }
        coVerify(exactly = 0) { trackDao.updateYoutubeId(any(), any()) }
        coVerify(exactly = 0) { downloadQueueDao.updateStatus(any(), any(), any(), any(), any(), any()) }
        assertTrue("the user is told, got $messages", messages.size == malformed.size)
    }

    @Test fun `approval survives closing the screen and waits for the worker before counting success`() = runTest {
        val status = MutableStateFlow(DownloadStatus.PENDING)
        every { downloadQueueDao.observeQueueStatus(1L) } returns status
        val vm = makeVm()
        vm.approvedDownloadScope = backgroundScope
        vm.approveMatch(1L, 1L, candidate("dQw4w9WgXcQ"))
        vm.viewModelScope.cancel()
        runCurrent()
        coVerify(exactly = 1) { approval.queue(1L, 1L, "dQw4w9WgXcQ") }
        coVerify(exactly = 1) { enqueuer.enqueue(1L) }
        coVerify(exactly = 1) { trackIdentityEvents.emitIdentityChanged(1L) }
        assertTrue(vm.approvedDownloads.value.active)
        assertEquals(0, vm.approvedDownloads.value.done)
        status.value = DownloadStatus.IN_PROGRESS
        runCurrent()
        assertEquals(0, vm.approvedDownloads.value.done)
        status.value = DownloadStatus.COMPLETED
        runCurrent()
        assertEquals(1, vm.approvedDownloads.value.done)
        coVerify(exactly = 0) { downloadQueueDao.updateStatus(any(), any(), any(), any(), any(), any()) }
    }

    @Test fun `a technical failure never returns to NO_MATCH or triggers a second transfer`() = runTest {
        every { downloadQueueDao.observeQueueStatus(1L) } returns flowOf(DownloadStatus.FAILED)
        val vm = makeVm()
        vm.approvedDownloadScope = backgroundScope
        vm.approveMatch(1L, 1L, candidate("dQw4w9WgXcQ"))
        runCurrent()
        assertEquals(0, vm.approvedDownloads.value.done)
        assertEquals(1, vm.approvedDownloads.value.failed)
        coVerify(exactly = 1) { enqueuer.enqueue(1L) }
        coVerify(exactly = 0) { downloadQueueDao.updateStatus(any(), any(), any(), any(), any(), any()) }
    }

    @Test fun `a stale or blocked request cannot enqueue work`() = runTest {
        coEvery { approval.queue(any(), any(), any()) } returns false
        val vm = makeVm()
        vm.approvedDownloadScope = backgroundScope
        vm.approveMatch(1L, 1L, candidate("dQw4w9WgXcQ"))
        runCurrent()
        coVerify(exactly = 0) { enqueuer.enqueue(any()) }
        coVerify(exactly = 0) { trackIdentityEvents.emitIdentityChanged(any()) }
    }
}
