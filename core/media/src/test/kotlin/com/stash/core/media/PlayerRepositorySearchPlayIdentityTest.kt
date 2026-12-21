package com.stash.core.media

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.stash.core.data.db.dao.TrackDao
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.data.prefs.StreamingPreference
import com.stash.core.data.repository.MusicRepository
import com.stash.core.data.sync.TrackIdentityEvents
import com.stash.core.media.service.StashPlaybackService.Companion.EXTRA_TRACK_ID
import com.stash.core.media.service.StashPlaybackService.Companion.EXTRA_TRACK_YOUTUBE_ID
import com.stash.core.media.streaming.ConnectivityMonitor
import com.stash.core.media.streaming.StreamSourceRegistry
import com.stash.core.media.streaming.StreamUrl
import com.stash.core.media.streaming.StreamUrlCache
import com.stash.core.media.streaming.StreamingMediaSourceFactory
import com.stash.core.media.streaming.spotifySearchTarget
import com.stash.core.model.TrackItem
import com.stash.data.ytmusic.RecordingTarget
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog

/**
 * A track played from the Search tab used to be queued under a hash of its
 * video id — an identity that lived only in memory. The persisted queue then
 * held an id no library row answers to, so no resume path (the Resume
 * shortcut, the idle-resume play, the cold-start ghost of #462) could rebuild
 * a Search-started queue, and none of the per-row bookkeeping (art upgrades,
 * quality stamps, "now playing" markers) could find it either.
 *
 * Queue additions already solve this with [MusicRepository.ensureTrackPersisted]
 * (dedup by video id / Spotify URI / canonical identity, else insert). A Search
 * play must take the same road.
 */
@RunWith(RobolectricTestRunner::class)
class PlayerRepositorySearchPlayIdentityTest {

    private val playbackStateStore: PlaybackStateStore = mockk(relaxed = true)
    private val musicRepository: MusicRepository = mockk {
        every { trackDeletions } returns MutableSharedFlow()
    }
    private val streamingPreference: StreamingPreference = mockk(relaxed = true)
    private val streamResolver: StreamSourceRegistry = mockk()
    private val streamUrlCache: StreamUrlCache = mockk(relaxUnitFun = true)
    private val connectivity: ConnectivityMonitor = mockk(relaxed = true)
    private val trackDao: TrackDao = mockk(relaxed = true)
    private val recordingResolver: com.stash.data.ytmusic.RecordingResolver = mockk()
    private val controller: MediaController = mockk(relaxed = true)
    private val playbackResumer: PlaybackResumer = mockk(relaxed = true)
    private val trackIdentityEvents: TrackIdentityEvents = mockk {
        every { changes } returns MutableSharedFlow()
    }

    private lateinit var repo: PlayerRepositoryImpl

    @Before
    fun setUp() {
        repo = PlayerRepositoryImpl(
            context = ApplicationProvider.getApplicationContext(),
            playbackStateStore = playbackStateStore,
            musicRepository = musicRepository,
            streamingPreference = streamingPreference,
            streamResolver = streamResolver,
            streamUrlCache = streamUrlCache,
            connectivity = connectivity,
            trackDao = trackDao,
            playbackResumer = playbackResumer,
            radioGenerator = mockk(relaxed = true),
            trackIdentityEvents = trackIdentityEvents,
            playbackSessionBus = PlaybackSessionBus(),
            recordingResolver = recordingResolver,
        )
        every { controller.isConnected } returns true
        every { controller.mediaItemCount } returns 0
        every { streamUrlCache.get(any()) } returns null
        coEvery { streamUrlCache.readAccess(any()) } returns null
        repo.controllerDeferred = controller
        shadowOf(Looper.getMainLooper()).idle()
        repo.controllerDeferred = controller // the bus's initial "not alive" released the seam
    }

    @Test
    fun `a search-tab play is queued under its persisted library id`() = runTest {
        coEvery { musicRepository.ensureTrackPersisted(any()) } returns 531L
        coEvery { streamingPreference.current() } returns true
        every { streamingPreference.streamOnCellular } returns flowOf(true)
        every { connectivity.isConnected() } returns true
        every { connectivity.isCellular() } returns false
        coEvery { streamResolver.resolve(any(), any(), any()) } returns StreamUrl(
            url = "https://cdn.example/reckoner?etsp=42",
            expiresAtMs = 42_000L,
        )
        val queued = slot<MediaItem>()
        every { controller.setMediaItem(capture(queued)) } just Runs
        val item = TrackItem(
            videoId = "_uofQD-N6UI", title = "Reckoner", artist = "Radiohead",
            durationSeconds = 290.0, thumbnailUrl = null, album = "In Rainbows",
        )

        val result = repo.playFromStream(item)

        assertThat(result).isInstanceOf(StreamRoutingResult.Item::class.java)
        assertThat(queued.captured.mediaId).isEqualTo("531")
        assertThat(queued.captured.mediaMetadata.extras?.getLong(EXTRA_TRACK_ID)).isEqualTo(531L)
        coVerify(exactly = 1) {
            musicRepository.ensureTrackPersisted(match { it.youtubeId == "_uofQD-N6UI" && it.title == "Reckoner" && it.id == 0L })
        }
    }

    @Test
    fun `each selected version reaches the controller with the exact id and bypasses shared URLs`() = runTest {
        val versions = listOf(
            "ABCDEFGHIJK" to "Track",
            "ABCDEFGHIJL" to "Track (Live)",
            "ABCDEFGHIJM" to "Track (Remix)",
            "ABCDEFGHIJN" to "Track (Cover)",
        )
        val queued = mutableListOf<MediaItem>()
        every { controller.setMediaItem(capture(queued)) } just Runs
        for ((index, version) in versions.withIndex()) {
            val (videoId, title) = version
            val id = index + 100L
            allowExact(item(videoId, title), id)
            every { streamUrlCache.get(id) } returns stream("WRONG-video")
            coEvery { streamResolver.resolveYouTubeRefresh(match { it.youtubeId == videoId }) } returns stream(videoId)

            assertThat(repo.playExactSearchResult(item(videoId, title))).isInstanceOf(StreamRoutingResult.Item::class.java)

            val media = queued.last()
            assertThat(media.mediaId).isEqualTo(id.toString())
            assertThat(media.localConfiguration?.uri.toString()).isEqualTo(stream(videoId).url)
            assertThat(media.mediaMetadata.extras?.getString(EXTRA_TRACK_YOUTUBE_ID)).isEqualTo(videoId)
            assertThat(media.mediaMetadata.extras?.getString(StreamingMediaSourceFactory.EXTRA_EXACT_YOUTUBE_ID))
                .isEqualTo(videoId)
            assertThat(media.spotifySearchTarget()).isNull()
            verify(exactly = 0) { streamUrlCache.invalidate(id) }
        }
        assertThat(queued.map { it.mediaMetadata.title }).containsExactlyElementsIn(versions.map { it.second }).inOrder()
        verify(exactly = 0) { streamUrlCache.get(any()) }
        coVerify(exactly = 0) { streamResolver.resolve(any(), any(), any()) }
        coVerify(exactly = 0) { musicRepository.ensureTrackPersisted(any()) }
    }

    @Test
    fun `wrong room identity stops playback before resolving`() = runTest {
        val selected = item("ABCDEFGHIJK")
        allowExact(selected, 100)
        coEvery { trackDao.getById(100) } returns TrackEntity(
            id = 100, title = selected.title, artist = selected.artist, youtubeId = "ABCDEFGHIJL",
        )

        assertThat(repo.playExactSearchResult(selected)).isEqualTo(StreamRoutingResult.NotAvailable)
        assertThat(repo.playExactSearchResult(selected.copy(videoId = "bad-id"))).isEqualTo(StreamRoutingResult.NotAvailable)
        coVerify(exactly = 0) { streamResolver.resolveYouTubeRefresh(any()) }
        verify(exactly = 0) { controller.setMediaItem(any<MediaItem>()) }
    }

    @Test
    fun directSelectionsKeepTheirVideoAfterAnIndividualAccessFailure() = runTest {
        val queued = mutableListOf<MediaItem>()
        every { controller.setMediaItem(capture(queued)) } just Runs
        val expected = mutableListOf<String>()
        repeat(31) { index ->
            val video = "native" + index.toString().padStart(5, '0')
            val selection = item(video, "Edition $index")
            allowExact(selection, 100L + index)
            coEvery { streamResolver.resolveYouTubeRefresh(match { it.youtubeId == video }) } returns
                if (index == 12) null else stream(video).copy(videoId = video)
            val result = repo.playExactSearchResult(selection)
            if (index == 12) {
                assertThat(result).isEqualTo(StreamRoutingResult.NotAvailable)
            } else {
                assertThat(result).isInstanceOf(StreamRoutingResult.Item::class.java)
                expected += video
            }
        }
        assertThat(queued.map { it.queueSelection()?.video }).containsExactlyElementsIn(expected).inOrder()
        coVerify(exactly = 0) { recordingResolver.resolveForDownload(any()) }
        coVerify(exactly = 0) { musicRepository.ensureVerifiedSpotifyTrack(any()) }
    }

    @Test
    fun `an unavailable or blocked exact stream never switches recordings`() = runTest {
        val selected = item("ABCDEFGHIJK")
        allowExact(selected, 100)
        coEvery { streamResolver.resolveYouTubeRefresh(any()) } returns null
        assertThat(repo.playExactSearchResult(selected)).isEqualTo(StreamRoutingResult.NotAvailable)
        every { connectivity.isCellular() } returns true
        every { streamingPreference.streamOnCellular } returns flowOf(false)
        assertThat(repo.playExactSearchResult(selected)).isEqualTo(StreamRoutingResult.CellularRefused)
        every { connectivity.isConnected() } returns false
        assertThat(repo.playExactSearchResult(selected)).isEqualTo(StreamRoutingResult.NoConnectivity)
        coVerify(exactly = 1) { streamResolver.resolveYouTubeRefresh(any()) }
        coVerify(exactly = 0) { streamResolver.resolve(any(), any(), any()) }
        verify(exactly = 0) { controller.setMediaItem(any<MediaItem>()) }
    }

    @Test
    fun `rapid duplicate is ignored and a late response cannot replace the latest choice`() = runTest {
        val original = item("ABCDEFGHIJK")
        val latest = item("ABCDEFGHIJL", "Track (Live)")
        allowExact(original, 100)
        allowExact(latest, 101)
        val resolving = CompletableDeferred<Unit>()
        val firstStream = CompletableDeferred<StreamUrl>()
        coEvery { streamResolver.resolveYouTubeRefresh(match { it.youtubeId == original.videoId }) } coAnswers {
            resolving.complete(Unit)
            firstStream.await()
        }
        coEvery { streamResolver.resolveYouTubeRefresh(match { it.youtubeId == latest.videoId }) } returns stream(latest.videoId)
        val queued = slot<MediaItem>()
        every { controller.setMediaItem(capture(queued)) } just Runs

        val pending = async { repo.playExactSearchResult(original) }
        resolving.await()
        assertThat(repo.playExactSearchResult(original)).isEqualTo(StreamRoutingResult.Deduped)
        assertThat(repo.playExactSearchResult(latest)).isInstanceOf(StreamRoutingResult.Item::class.java)
        firstStream.complete(stream(original.videoId))
        assertThat(pending.await()).isEqualTo(StreamRoutingResult.Deduped)

        verify(exactly = 1) { controller.setMediaItem(any<MediaItem>()) }
        coVerify(exactly = 1) { musicRepository.ensureExactTrackPersisted(match { it.youtubeId == original.videoId }) }
        assertThat(queued.captured.mediaMetadata.extras?.getString(EXTRA_TRACK_YOUTUBE_ID)).isEqualTo(latest.videoId)
    }

    @Test
    fun `Spotify binding rejection is diagnosed without touching playback`() = runTest {
        val selected = item("ABCDEFGHIJK").copy(spotifyId = "A".repeat(22))
        every { connectivity.isConnected() } returns true
        every { connectivity.isCellular() } returns false
        coEvery { musicRepository.ensureVerifiedSpotifyTrack(any()) } returns null

        assertThat(repo.playExactSearchResult(selected)).isEqualTo(StreamRoutingResult.NotAvailable)
        assertThat(ShadowLog.getLogsForTag("SpotifyPlaybackDiag").map { it.msg })
            .contains("stage=search_routing outcome=verified_binding_rejected")
        coVerify(exactly = 0) { streamResolver.resolveYouTubeRefresh(any()) }
        verify(exactly = 0) { controller.setMediaItem(any<MediaItem>()) }
    }

    @Test
    fun `Spotify search revalidates current catalog metadata instead of stale library metadata`() = runTest {
        val selected = item("ABCDEFGHIJK", "Current title").copy(
            spotifyId = "A".repeat(22), album = "Current album", explicit = false,
            durationSeconds = 120.123, spotifyReleaseYear = "2026",
        )
        val uri = "spotify:track:${selected.spotifyId}"
        val stored = TrackEntity(id = 300L, title = "Stale title", artist = selected.artist,
            album = "Stale album", durationMs = 120_000L, spotifyUri = uri, youtubeId = selected.videoId)
        every { connectivity.isConnected() } returns true
        every { connectivity.isCellular() } returns false
        coEvery { musicRepository.ensureVerifiedSpotifyTrack(any()) } returns stored.id
        coEvery { trackDao.getById(stored.id) } returns stored
        val target = RecordingTarget(selected.title, selected.artist, selected.album,
            120_123L, false, "2026", uri)
        coEvery { streamResolver.resolveVerifiedSpotifySearch(stored, target) } returns stream(selected.videoId)

        val queued = slot<MediaItem>()
        every { controller.setMediaItem(capture(queued)) } just Runs
        assertThat(repo.playExactSearchResult(selected)).isInstanceOf(StreamRoutingResult.Item::class.java)
        coVerify(exactly = 1) { streamResolver.resolveVerifiedSpotifySearch(stored, target) }
        coVerify(exactly = 0) { streamResolver.resolveYouTubeRefresh(any()) }
        assertThat(queued.captured.mediaMetadata.extras?.getString(EXTRA_TRACK_YOUTUBE_ID)).isEqualTo(selected.videoId)
        assertThat(queued.captured.mediaMetadata.title.toString()).isEqualTo(selected.title)
        assertThat(queued.captured.spotifySearchTarget()).isEqualTo(target)
        coVerify(exactly = 1) { musicRepository.ensureVerifiedSpotifyTrack(match { it.durationMs == 120_123L }) }
    }

    @Test
    fun `verified shared recording streams under its own unbound Spotify row`() = runTest {
        val selected = item("ABCDEFGHIJK").copy(spotifyId = "B".repeat(22))
        val uri = "spotify:track:${selected.spotifyId}"
        val stored = TrackEntity(id = 303L, title = selected.title, artist = selected.artist,
            spotifyUri = uri, youtubeId = null)
        every { connectivity.isConnected() } returns true
        every { connectivity.isCellular() } returns false
        coEvery { musicRepository.ensureVerifiedSpotifyTrack(any()) } returns stored.id
        coEvery { trackDao.getById(stored.id) } returns stored
        coEvery { streamResolver.resolveVerifiedSpotifySearch(stored.copy(youtubeId = selected.videoId), any()) } returns stream(selected.videoId)
        val queued = slot<MediaItem>()
        every { controller.setMediaItem(capture(queued)) } just Runs
        assertThat(repo.playExactSearchResult(selected)).isInstanceOf(StreamRoutingResult.Item::class.java)
        assertThat(queued.captured.mediaMetadata.extras?.getString(EXTRA_TRACK_YOUTUBE_ID)).isEqualTo(selected.videoId)
        assertThat(queued.captured.spotifySearchTarget()?.spotifyUri).isEqualTo(uri)
        coVerify(exactly = 1) { streamResolver.resolveVerifiedSpotifySearch(stored.copy(youtubeId = selected.videoId), any()) }
    }

    @Test
    fun `Spotify identity and protection are checked again after resolving the stream`() = runTest {
        val selected = item("ABCDEFGHIJK").copy(spotifyId = "A".repeat(22))
        val uri = "spotify:track:${selected.spotifyId}"
        val persisted = TrackEntity(id = 301L, title = selected.title, artist = selected.artist,
            spotifyUri = uri, youtubeId = selected.videoId)
        every { connectivity.isConnected() } returns true
        every { connectivity.isCellular() } returns false
        coEvery { musicRepository.ensureVerifiedSpotifyTrack(any()) } returns persisted.id
        coEvery { streamResolver.resolveVerifiedSpotifySearch(any(), any()) } returns stream(selected.videoId)
        for (changed in listOf(persisted.copy(spotifyUri = "spotify:track:" + "B".repeat(22)),
                persisted.copy(matchFlagged = true), persisted.copy(matchDismissed = true))) {
            coEvery { trackDao.getById(persisted.id) } returnsMany listOf(persisted, changed)
            assertThat(repo.playExactSearchResult(selected)).isEqualTo(StreamRoutingResult.NotAvailable)
        }
        verify(exactly = 0) { controller.setMediaItem(any<MediaItem>()) }
    }

    @Test
    fun `different Spotify identities with the same video are not deduped as the same tap`() = runTest {
        val original = item("ABCDEFGHIJK").copy(spotifyId = "A".repeat(22))
        val latest = original.copy(spotifyId = "B".repeat(22))
        val stored = TrackEntity(id = 302L, title = original.title, artist = original.artist,
            spotifyUri = "spotify:track:${original.spotifyId}", youtubeId = original.videoId)
        every { connectivity.isConnected() } returns true
        every { connectivity.isCellular() } returns false
        coEvery { musicRepository.ensureVerifiedSpotifyTrack(match { it.spotifyUri == stored.spotifyUri }) } returns stored.id
        coEvery { musicRepository.ensureVerifiedSpotifyTrack(match { it.spotifyUri == "spotify:track:${latest.spotifyId}" }) } returns null
        coEvery { trackDao.getById(stored.id) } returns stored
        val resolving = CompletableDeferred<Unit>()
        val firstStream = CompletableDeferred<StreamUrl>()
        coEvery { streamResolver.resolveVerifiedSpotifySearch(stored, any()) } coAnswers {
            resolving.complete(Unit)
            firstStream.await()
        }
        val pending = async { repo.playExactSearchResult(original) }
        resolving.await()
        assertThat(repo.playExactSearchResult(original)).isEqualTo(StreamRoutingResult.Deduped)
        assertThat(repo.playExactSearchResult(latest)).isEqualTo(StreamRoutingResult.NotAvailable)
        firstStream.complete(stream(original.videoId))
        assertThat(pending.await()).isEqualTo(StreamRoutingResult.Deduped)
        verify(exactly = 0) { controller.setMediaItem(any<MediaItem>()) }
    }

    @Test
    fun pendingSearchIsCancelledByDifferentQueueEvenBeforeRoomReturns() = runTest {
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val selected = item("ABCDEFGHIJK")
        coEvery { musicRepository.ensureExactTrackPersisted(any()) } coAnswers {
            entered.complete(Unit)
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val pending = async { repo.playExactSearchResult(selected) }
        entered.await()
        repo.setQueue(listOf(com.stash.core.model.Track(id = 82, title = "Next", artist = "B", isStreamable = true)))
        assertThat(pending.await()).isEqualTo(StreamRoutingResult.Deduped)
        assertThat(cancelled.isCompleted).isTrue()
        coVerify(exactly = 0) { streamResolver.resolveYouTubeRefresh(any()) }
        verify(exactly = 0) { controller.setMediaItem(any<MediaItem>()) }
    }

    @Test
    fun directVideoDoesNotRematchSpotifyWhenItSharesALibraryRow() = runTest {
        val selected = item("ABCDEFGHIJK")
        allowExact(selected, 100)
        val queued = slot<MediaItem>()
        every { controller.setMediaItem(capture(queued)) } just Runs
        coEvery { trackDao.getById(100L) } returns TrackEntity(
            id = 100L, title = "Imported edition", artist = selected.artist, youtubeId = selected.videoId,
            spotifyUri = "spotify:track:" + "A".repeat(22))
        coEvery { streamResolver.resolveYouTubeRefresh(match { it.youtubeId == selected.videoId && it.spotifyUri == null }) } returns stream(selected.videoId)
        assertThat(repo.playExactSearchResult(selected)).isInstanceOf(StreamRoutingResult.Item::class.java)
        coVerify(exactly = 0) { streamResolver.resolveVerifiedSpotifySearch(any(), any()) }
        coVerify(exactly = 0) { recordingResolver.resolveForDownload(any()) }
        assertThat(queued.captured.spotifySearchTarget()).isNull()
        assertThat(queued.captured.mediaMetadata.title).isEqualTo(selected.title)
        assertThat(queued.captured.mediaMetadata.extras?.getString(EXTRA_TRACK_YOUTUBE_ID)).isEqualTo(selected.videoId)
    }

    @Test
    fun manualSharedVideoSurvivesSearchAndRestoreWithoutOwningTheLegacyIndex() = runTest {
        val selected = item("").copy(spotifyId = "A".repeat(22))
        val uri = "spotify:track:" + selected.spotifyId
        val row = TrackEntity(id = 100L, title = selected.title, artist = selected.artist, spotifyUri = uri,
            youtubeId = null, matchPickedAt = 100L,
            recordingBinding = """{"format":2,"video":"ABCDEFGHIJK","manual":true}""")
        coEvery { trackDao.findBySpotifyUri(uri) } returns row
        coEvery { trackDao.getById(100L) } returns row
        every { connectivity.isConnected() } returns true
        every { connectivity.isCellular() } returns false
        coEvery { streamResolver.accessApproved("ABCDEFGHIJK") } returns stream("ABCDEFGHIJK")
        val queued = slot<MediaItem>()
        every { controller.setMediaItem(capture(queued)) } just Runs
        assertThat(repo.playExactSearchResult(selected)).isInstanceOf(StreamRoutingResult.Item::class.java)
        val pick = requireNotNull(queued.captured.queueSelection())
        assertThat(pick.restore(row.id, row)?.youtubeId).isEqualTo("ABCDEFGHIJK")
        val changed = row.copy(recordingBinding = """{"format":2,"video":"ABCDEFGHIJL","manual":true}""")
        assertThat(pick.restore(row.id, changed)).isNull()
        coVerify(exactly = 0) { recordingResolver.resolveForDownload(any()) }
        coVerify(exactly = 0) { musicRepository.ensureVerifiedSpotifyTrack(any()) }
    }

    @Test
    fun offlineSpotifyDownloadDoesNotRequireNetworkOrRecordingLookup() = runTest {
        val selected = item("").copy(spotifyId = "A".repeat(22))
        val uri = "spotify:track:" + selected.spotifyId
        val row = TrackEntity(id = 404, title = selected.title, artist = selected.artist, spotifyUri = uri,
            isDownloaded = true, filePath = "/fixture/track.m4a", fileSizeBytes = 100_000L)
        repo.filePathExistsOnDisk = { true }
        coEvery { trackDao.findBySpotifyUri(uri) } returns row
        coEvery { trackDao.getById(row.id) } returns row
        every { connectivity.isConnected() } returns false
        val result = repo.playExactSearchResult(selected)
        assertThat((result as StreamRoutingResult.Item).mediaItem.localConfiguration?.uri?.scheme).isEqualTo("file")
        coVerify(exactly = 0) { recordingResolver.resolveForDownload(any()) }
        coVerify(exactly = 0) { streamResolver.accessApproved(any()) }
    }

    @Test
    fun unresolvedSpotifyUsesOneLookupAndRecordsOnlyTheConfirmedCandidate() = runTest {
        val video = "ABCDEFGHIJK"
        val selected = item("").copy(spotifyId = "A".repeat(22), isrc = "USRC17607839")
        val uri = "spotify:track:" + selected.spotifyId
        val row = TrackEntity(id = 77, title = selected.title, artist = selected.artist,
            spotifyUri = uri, youtubeId = video, isrc = selected.isrc)
        val candidate = com.stash.data.ytmusic.RecordingCandidate(video, selected.title, selected.artist,
            null, 120_000L, null, com.stash.data.ytmusic.RecordingEvidence.ALBUM_TRACK)
        coEvery { trackDao.findBySpotifyUri(uri) } returns null
        coEvery { recordingResolver.resolveForDownload(match { it.isrc == selected.isrc && it.spotifyUri == uri }) } returns
            com.stash.data.ytmusic.RecordingResolver.LookupResult(candidate, false)
        coEvery { musicRepository.ensureVerifiedSpotifyTrack(any()) } returns row.id
        coEvery { trackDao.getById(row.id) } returns row
        coEvery { trackDao.persistRecordingBinding(row, candidate) } returns true
        coEvery { streamResolver.accessApproved(video) } returns stream(video)
        every { connectivity.isConnected() } returns true
        every { connectivity.isCellular() } returns false
        val result = repo.playExactSearchResult(selected)
        assertThat((result as StreamRoutingResult.Item).mediaItem.queueSelection()?.isrc).isEqualTo(selected.isrc)
        coVerify(exactly = 1) { recordingResolver.resolveForDownload(any()) }
        coVerify(exactly = 1) { trackDao.persistRecordingBinding(row, candidate) }
        coVerify(exactly = 0) { streamResolver.resolveVerifiedSpotifySearch(any(), any()) }
    }

    @Test
    fun `music search keeps the native route on first open and after queue serialization`() = runTest {
        val id = "ABCDEFGHIJK"
        val selected = item(id).copy(musicSearchSelection = true)
        allowExact(selected, 321L)
        val queued = slot<MediaItem>()
        every { controller.setMediaItem(capture(queued)) } just Runs
        val audio = stream(id).copy(videoId = id)
        coEvery { streamResolver.musicAccess(id, prepare = true) } returns audio
        coEvery { streamResolver.musicAccess(id) } returns audio
        assertThat(repo.playExactSearchResult(selected)).isInstanceOf(StreamRoutingResult.Item::class.java)
        val pick = requireNotNull(queued.captured.queueSelection())
        assertThat(pick.musicSearchSelection).isTrue()
        val uri = requireNotNull(queued.captured.localConfiguration).uri
        assertThat(uri.queueSelection()).isEqualTo(pick)
        assertThat(uri.toString()).doesNotContain("cdn.example")
        assertThat(com.stash.core.media.streaming.resolveQueueAccess(
            uri, trackDao, streamResolver, streamUrlCache,
        )).isEqualTo(audio)
        coVerify(exactly = 1) { streamResolver.musicAccess(id, prepare = true) }
        coVerify(exactly = 1) { streamResolver.musicAccess(id) }
        coVerify(exactly = 0) { streamResolver.resolveYouTubeRefresh(any()) }
        coVerify(exactly = 0) { streamResolver.accessApproved(any()) }
    }

    private fun allowExact(item: TrackItem, id: Long) {
        every { connectivity.isConnected() } returns true
        every { connectivity.isCellular() } returns false
        coEvery {
            musicRepository.ensureExactTrackPersisted(match {
                it.youtubeId == item.videoId && it.title == item.title && it.spotifyId == null && it.isrc == null
            })
        } returns id
        coEvery { trackDao.getById(id) } returns TrackEntity(
            id = id, title = item.title, artist = item.artist, youtubeId = item.videoId,
        )
    }

    private fun item(videoId: String, title: String = "Track") = TrackItem(videoId, title, "Artist", 120.0, null)

    private fun stream(videoId: String) = StreamUrl(
        url = "https://cdn.example/$videoId",
        expiresAtMs = 42_000L,
        origin = "youtube",
    )
}
