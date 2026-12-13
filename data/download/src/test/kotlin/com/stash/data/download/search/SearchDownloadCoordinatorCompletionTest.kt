package com.stash.data.download.search

import android.content.Context
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.SimpleCache
import com.stash.core.data.audio.AudioMetadata
import com.stash.core.data.audio.LoudnessMeasurer
import com.stash.core.data.blocklist.BlocklistGuard
import com.stash.core.data.db.dao.DownloadQueueDao
import com.stash.core.data.db.dao.TrackDao
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.data.files.LocalFileOps
import com.stash.core.data.repository.MusicRepository
import com.stash.core.data.prefs.QualityPreference
import com.stash.core.model.MusicSource
import com.stash.core.model.QualityTier
import com.stash.core.model.TrackItem
import com.stash.data.download.DownloadExecutor
import com.stash.data.download.DownloadResult
import com.stash.data.download.files.FileOrganizer.CommittedTrack
import com.stash.data.download.lossless.LosslessSourcePreferences
import com.stash.data.download.lossless.LosslessSourceRegistry
import com.stash.data.download.lossless.AudioFormat
import com.stash.data.download.lossless.SourceResult
import com.stash.data.download.lyrics.LyricsFetchTrigger
import com.stash.data.download.shared.TrackFinalizer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Regression coverage for truthful terminal download status. */
class SearchDownloadCoordinatorCompletionTest {

    private val registry: LosslessSourceRegistry = mockk(relaxed = true)
    private val previewCache: SimpleCache = mockk(relaxed = true)
    private val httpDataSourceFactory: HttpDataSource.Factory = mockk(relaxed = true)
    private val cacheKeyFactory: CacheKeyFactory = mockk(relaxed = true)
    private val downloadExecutor: DownloadExecutor = mockk()
    private val trackFinalizer: TrackFinalizer = mockk()
    private val trackDao: TrackDao = mockk(relaxed = true)
    private val musicRepository: MusicRepository = mockk(relaxed = true)
    private val blocklistGuard: BlocklistGuard = mockk(relaxed = true)
    private val context: Context = mockk(relaxed = true)
    init { every { context.noBackupFilesDir } answers { context.cacheDir } }
    private val losslessPrefs: LosslessSourcePreferences = mockk(relaxed = true)
    private val audioDurationExtractor: com.stash.core.data.audio.AudioDurationExtractor = mockk()
    private val downloadQueueDao: DownloadQueueDao = mockk(relaxed = true)
    private val localFileOps: LocalFileOps = mockk()
    private val loudnessMeasurer: LoudnessMeasurer = mockk(relaxed = true)
    private val lyricsFetchTrigger: LyricsFetchTrigger = mockk(relaxed = true)
    private val qualityPrefs: QualityPreference = mockk { every { qualityTier } returns flowOf(QualityTier.MAX) }

    private val tmpCacheDir = File(
        System.getProperty("java.io.tmpdir"),
        "stash-search-completion-test-${System.nanoTime()}",
    ).also { it.mkdirs() }

    private fun newSubject() = SearchDownloadCoordinator(
        registry = registry,
        previewCache = previewCache,
        httpDataSourceFactory = httpDataSourceFactory,
        cacheKeyFactory = cacheKeyFactory,
        downloadExecutor = downloadExecutor,
        trackFinalizer = trackFinalizer,
        trackDao = trackDao,
        musicRepository = musicRepository,
        blocklistGuard = blocklistGuard,
        context = context,
        losslessPrefs = losslessPrefs,
        audioDurationExtractor = audioDurationExtractor,
        downloadQueueDao = downloadQueueDao,
        localFileOps = localFileOps,
        loudnessMeasurer = loudnessMeasurer,
        lyricsFetchTrigger = lyricsFetchTrigger,
        qualityPrefs = qualityPrefs,
    )

    @Before
    fun setUp() {
        every { context.cacheDir } returns tmpCacheDir
        every { localFileOps.acceptDownloadOrDelete(any()) } returns true
        every { localFileOps.sizeBytes(any()) } returns 20_000L
    }

    private fun track() = TrackItem(
        videoId = "vid42abcdef",
        title = "Sample",
        artist = "Sample Artist",
        durationSeconds = 200.0,
        thumbnailUrl = null,
    )

    private fun existingTrack() = TrackEntity(
        id = 7L,
        title = "Sample",
        artist = "Sample Artist",
        youtubeId = "vid42abcdef",
        canonicalTitle = "sample",
        canonicalArtist = "sample artist",
        durationMs = 200_000L,
        source = MusicSource.YOUTUBE,
        albumArtUrl = null,
    )

    private fun arrangeFinalizedYtDlpDownload() {
        coEvery { losslessPrefs.enabledNow() } returns false
        val tempFile = File.createTempFile("search_yt", ".opus").apply { deleteOnExit() }
        coEvery {
            downloadExecutor.download(any(), any(), any(), any(), any())
        } returns DownloadResult.Success(tempFile)
        coEvery {
            trackFinalizer.finalizeFile(any(), any(), any(), any(), any())
        } returns TrackFinalizer.FinalizeResult.Success(
            committed = CommittedTrack(
                filePath = "/library/Sample Artist/Sample.opus",
                sizeBytes = 20_000L,
            ),
            meta = AudioMetadata(
                durationMs = 200_000L,
                bitrateKbps = 128,
                format = "opus",
                sampleRateHz = 48_000,
                bitsPerSample = 16,
            ),
        )
        coEvery { trackDao.findByYoutubeId("vid42abcdef") } returns existingTrack()
        coEvery {
            trackDao.markExactDownload(any(), any(), any(), any(), any(), any())
        } returns 1
    }

    private fun assertFailedNeverCompleted(statuses: List<SearchDownloadStatus>) {
        assertTrue("terminal status must be Failed, got $statuses", statuses.last() is SearchDownloadStatus.Failed)
        assertFalse("Completed must never be emitted after persistence failure, got $statuses", statuses.any {
            it is SearchDownloadStatus.Completed
        })
    }

    @Test
    fun `the exact YouTube ID is the only active audio route`() = runTest {
        arrangeFinalizedYtDlpDownload()
        val statuses = newSubject().download(track()).toList()
        assertTrue(statuses.last() is SearchDownloadStatus.Completed)
        assertTrue(SearchDownloadStatus.Downloading(SearchDownloadStatus.Source.YOUTUBE) in statuses)
        coVerify(exactly = 1) {
            downloadExecutor.download("https://www.youtube.com/watch?v=vid42abcdef", any(), any(), any(), any())
        }
        coVerify(exactly = 0) { registry.resolve(any()) }
    }

    @Test
    fun `a changed final document length cannot be published`() = runTest {
        arrangeFinalizedYtDlpDownload()
        every { localFileOps.sizeBytes(any()) } returns 22_000L
        assertFailedNeverCompleted(newSubject().download(track()).toList())
        coVerify(exactly = 0) { trackDao.markExactDownload(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `cancelling one collector keeps the shared producer deduplicated`() = runTest {
        arrangeFinalizedYtDlpDownload()
        val resolverStarted = CompletableDeferred<Unit>()
        val releaseResolver = CompletableDeferred<Unit>()
        coEvery { losslessPrefs.enabledNow() } coAnswers {
            resolverStarted.complete(Unit)
            releaseResolver.await()
            false
        }
        val subject = newSubject()

        val firstCollector = launch { subject.download(track()).collect() }
        resolverStarted.await()
        firstCollector.cancelAndJoin()

        val secondCollector = async { subject.download(track()).toList() }
        // Let the second collector reach the in-flight map BEFORE the producer is
        // released: the release lets performDownload finish on the coordinator's
        // own IO scope, and its completion removes the entry. If the second
        // collector is still only queued at that point, it finds nothing, starts
        // a fresh producer, and the resolver is called twice — a slow runner lost
        // that race on CI (runs 34042699358, 34040230128, 34002425891).
        runCurrent()
        releaseResolver.complete(Unit)
        val statuses = secondCollector.await()

        assertTrue(statuses.last() is SearchDownloadStatus.Completed)
        coVerify(exactly = 1) { downloadExecutor.download(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `invalid committed file fails instead of completing`() = runTest {
        arrangeFinalizedYtDlpDownload()
        every { localFileOps.sizeBytes(any()) } returns 0L

        val statuses = newSubject().download(track()).toList()

        assertFailedNeverCompleted(statuses)
        coVerify(exactly = 0) { trackDao.markExactDownload(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { musicRepository.linkTrackToDownloadsMix(any()) }
    }

    /** Checked before the commit, so a junk body never takes a library file's place. */
    @Test
    fun `a junk download is refused before it is committed`() = runTest {
        arrangeFinalizedYtDlpDownload()
        every { localFileOps.acceptDownloadOrDelete(match { it.contains("search_yt") }) } returns false

        val statuses = newSubject().download(track()).toList()

        assertFailedNeverCompleted(statuses)
        coVerify(exactly = 0) { trackFinalizer.finalizeFile(any(), any(), any(), any(), any()) }
    }

    /** The upsert's check alone ran after the whole file was fetched and committed. */
    @Test
    fun `a blocked song is refused before anything is fetched`() = runTest {
        arrangeFinalizedYtDlpDownload()
        coEvery { blocklistGuard.isBlocked(any(), any(), any(), any()) } returns true

        val statuses = newSubject().download(track()).toList()

        assertFailedNeverCompleted(statuses)
        coVerify(exactly = 0) { downloadExecutor.download(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { trackFinalizer.finalizeFile(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `markAsDownloaded failure fails instead of completing`() = runTest {
        arrangeFinalizedYtDlpDownload()
        coEvery {
            trackDao.markExactDownload(any(), any(), any(), any(), any(), any())
        } throws IllegalStateException("database unavailable")

        val statuses = newSubject().download(track()).toList()

        assertFailedNeverCompleted(statuses)
        coVerify(exactly = 1) { musicRepository.linkTrackToDownloadsMix(7L) }
    }
    @Test
    fun `zero-row markAsDownloaded fails instead of completing`() = runTest {
        arrangeFinalizedYtDlpDownload()
        coEvery {
            trackDao.markExactDownload(any(), any(), any(), any(), any(), any())
        } returns 0

        val statuses = newSubject().download(track()).toList()

        assertFailedNeverCompleted(statuses)
    }


    @Test
    fun `downloads-mix link failure fails instead of completing`() = runTest {
        arrangeFinalizedYtDlpDownload()
        coEvery { musicRepository.linkTrackToDownloadsMix(7L) } throws
            IllegalStateException("downloads mix unavailable")

        val statuses = newSubject().download(track()).toList()

        assertFailedNeverCompleted(statuses)
        coVerify(exactly = 0) { trackDao.markExactDownload(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `persistence cancellation is propagated`() = runTest {
        arrangeFinalizedYtDlpDownload()
        coEvery {
            trackDao.markExactDownload(any(), any(), any(), any(), any(), any())
        } throws CancellationException("cancelled")

        var cancellationPropagated = false
        try {
            newSubject().download(track()).toList()
        } catch (_: CancellationException) {
            cancellationPropagated = true
        }
        assertTrue(cancellationPropagated)
    }
    @Test
    fun `yt-dlp cancellation is propagated`() = runTest {
        coEvery { losslessPrefs.enabledNow() } returns false
        coEvery {
            downloadExecutor.download(any(), any(), any(), any(), any())
        } throws CancellationException("cancelled")

        var cancellationPropagated = false
        try {
            newSubject().download(track()).toList()
        } catch (_: CancellationException) {
            cancellationPropagated = true
        }
        assertTrue(cancellationPropagated)
    }


    @Test
    fun `explicit retry after rename recovers only that video without another transfer`() = runTest {
        arrangeFinalizedYtDlpDownload()
        val saved = File(tmpCacheDir, "saved.opus")
        val metadata = AudioMetadata(durationMs = 200_000L, bitrateKbps = 128, format = "opus")
        coEvery { trackFinalizer.finalizeFile(any(), any(), any(), any(), any()) } answers {
            val source = firstArg<File>().apply { writeBytes(ByteArray(20_000) { 7 }) }
            arg<(String) -> Unit>(4).invoke(saved.absolutePath)
            source.copyTo(saved)
            TrackFinalizer.FinalizeResult.Success(CommittedTrack(saved.absolutePath, saved.length()), metadata)
        }
        coEvery { trackDao.markExactDownload(any(), any(), any(), any(), any(), any()) } returnsMany listOf(0, 1)
        every { audioDurationExtractor.extract(saved.absolutePath) } returns metadata
        assertFailedNeverCompleted(newSubject().download(track()).toList())
        val receipts = File(tmpCacheDir, "pending-audio")
        assertTrue(receipts.listFiles()?.size == 1)

        // A new coordinator has no reference to the first producer's in-memory state.
        assertTrue(newSubject().download(track()).toList().last() is SearchDownloadStatus.Completed)
        assertTrue(receipts.listFiles()?.isEmpty() == true)
        coVerify(exactly = 1) { downloadExecutor.download(any(), any(), any(), any(), any()) }
        coVerify(exactly = 1) { trackFinalizer.finalizeFile(any(), any(), any(), any(), any()) }
        coVerify(exactly = 2) {
            trackDao.markExactDownload(7L, "vid42abcdef", saved.absolutePath, 20_000L, any(), any())
        }
    }
}
