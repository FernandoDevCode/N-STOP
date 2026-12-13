package com.stash.data.download

import com.stash.core.data.db.dao.TrackDao
import com.stash.core.data.mapper.toEntity
import com.stash.core.model.DownloadFailureType
import com.stash.core.model.QualityTier
import com.stash.core.model.Track
import com.stash.data.download.files.AlbumArtCache
import com.stash.data.download.files.FileOrganizer
import com.stash.data.download.files.MetadataEmbedder
import com.stash.data.download.lossless.LosslessSourcePreferences
import com.stash.data.download.lossless.LosslessSourceRegistry
import com.stash.data.download.lossless.LosslessUrlDownloader
import com.stash.data.download.lyrics.LyricsFetchTrigger
import com.stash.data.download.prefs.QualityPreferencesManager
import com.stash.data.download.shared.TrackFinalizer
import com.stash.data.ytmusic.RecordingLookupIssue
import com.stash.data.ytmusic.RecordingResolver
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadManagerMatchVerifyTest {
    private val resolver = mockk<com.stash.data.ytmusic.RecordingResolver>()
    private val downloadExecutor: DownloadExecutor = mockk(relaxed = true) {
        coEvery { download(any(), any(), any(), any(), any()) } returns DownloadResult.Error("test-stop")
    }

    private val trackDao: TrackDao = mockk(relaxed = true) {
        coEvery { getById(any()) } returns null
    }

    private val qualityPrefs: QualityPreferencesManager = mockk(relaxed = true) {
        every { qualityTier } returns flowOf(QualityTier.MAX)
    }
    private val losslessPrefs: LosslessSourcePreferences = mockk(relaxed = true) {
        coEvery { enabledNow() } returns false
    }

    private fun newSubject(): DownloadManager = DownloadManager(
        recordingResolver = resolver,
        pendingFiles = mockk { io.mockk.every { recover(any(), any()) } returns null },
        downloadExecutor = downloadExecutor,
        fileOrganizer = mockk<FileOrganizer>(relaxed = true),
        qualityPrefs = qualityPrefs,
        trackDao = trackDao,
        losslessRegistry = mockk<LosslessSourceRegistry>(relaxed = true),
        losslessUrlDownloader = mockk<LosslessUrlDownloader>(relaxed = true),
        losslessPrefs = losslessPrefs,
        trackFinalizer = mockk<TrackFinalizer>(relaxed = true),
        loudnessMeasurer = mockk<com.stash.core.data.audio.LoudnessMeasurer>(relaxed = true),
        metadataEmbedder = mockk<MetadataEmbedder>(relaxed = true),
        albumArtCache = mockk<AlbumArtCache>(relaxed = true),
        lyricsFetchTrigger = mockk<LyricsFetchTrigger>(relaxed = true),
        audioDurationExtractor = mockk<com.stash.core.data.audio.AudioDurationExtractor>(relaxed = true),
        losslessHealthGate = mockk<com.stash.data.download.lossless.LosslessSourceHealthGate>(relaxed = true),
        // Every fetched file counts as audio here; DownloadManagerJunkBodyTest checks the gate.
        localFileOps = mockk<com.stash.core.data.files.LocalFileOps> { every { acceptDownloadOrDelete(any()) } returns true },
    )

    private val song = Track(
        id = 7L, title = "Patient Zero", artist = "Taylor Swift", album = "The Life of a Showgirl",
        durationMs = 226_000L, spotifyUri = "spotify:track:1234567890123456789012",
    )

    @Test
    fun `unidentified legacy rows cannot authorize a substitute even for an exact title or album`() = runTest {
        for (title in listOf(song.title, "100%", "I", "Song (Live)", "Song - Remastered")) {
            val result = newSubject().downloadTrack(song.copy(spotifyUri = null, title = title))
            assertEquals(DownloadFailureType.INSUFFICIENT_EVIDENCE, (result as TrackDownloadResult.Failed).failureType)
        }
        coVerify(exactly = 0) { resolver.resolveForDownload(any()) }
        coVerify(exactly = 0) { downloadExecutor.download(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a queued or legacy video is never a fallback for an unresolved catalog recording`() = runTest {
        val original = song.copy(youtubeId = "mw3kSNIxjqo")
        coEvery { trackDao.getById(7L) } returns original.toEntity()
        for (issue in RecordingLookupIssue.entries) {
            coEvery { resolver.resolveForDownload(any()) } returns RecordingResolver.LookupResult(
                null, issue == RecordingLookupIssue.INCOMPLETE, issue,
            )
            val result = newSubject().downloadTrack(original, "https://www.youtube.com/watch?v=V-uIp-WuD60")
            when (issue) {
                RecordingLookupIssue.NO_MATCH -> assertTrue(result is TrackDownloadResult.Unmatched)
                RecordingLookupIssue.AMBIGUOUS -> assertEquals(DownloadFailureType.AMBIGUOUS, (result as TrackDownloadResult.Failed).failureType)
                RecordingLookupIssue.INCOMPLETE -> assertEquals(DownloadFailureType.LOOKUP_INCOMPLETE, (result as TrackDownloadResult.Failed).failureType)
                RecordingLookupIssue.INSUFFICIENT_EVIDENCE -> assertEquals(DownloadFailureType.INSUFFICIENT_EVIDENCE, (result as TrackDownloadResult.Failed).failureType)
            }
        }
        coVerify(exactly = 0) { downloadExecutor.download(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a new manual pick invalidates the previous catalog request before transfer`() = runTest {
        coEvery { trackDao.getById(7L) } returns song.copy(youtubeId = "V-uIp-WuD60", matchPickedAt = 1L).toEntity()
        val result = newSubject().downloadTrack(song)
        assertEquals(DownloadFailureType.TARGET_CHANGED, (result as TrackDownloadResult.Failed).failureType)
        coVerify(exactly = 0) { resolver.resolveForDownload(any()) }
        coVerify(exactly = 0) { downloadExecutor.download(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `cancelled lookup cannot become a negative answer or trigger any paid transfer`() = runTest {
        coEvery { trackDao.getById(7L) } returns song.toEntity()
        coEvery { resolver.resolveForDownload(any()) } throws kotlinx.coroutines.CancellationException()
        val error = runCatching { newSubject().downloadTrack(song) }.exceptionOrNull()
        assertTrue(error is kotlinx.coroutines.CancellationException)
        coVerify(exactly = 0) { downloadExecutor.download(any(), any(), any(), any(), any()) }
    }
}
