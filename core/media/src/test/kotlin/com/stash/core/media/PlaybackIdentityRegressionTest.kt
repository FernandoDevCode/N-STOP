package com.stash.core.media

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Player
import com.stash.core.model.MusicEngineTrace
import org.robolectric.shadows.ShadowLog
import kotlinx.coroutines.test.advanceUntilIdle
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.stash.core.data.db.dao.TrackDao
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.data.repository.MusicRepository
import com.stash.core.data.sync.TrackIdentityEvents
import com.stash.core.media.streaming.LazyResolvingDataSource
import com.stash.core.media.streaming.StreamSourceRegistry
import com.stash.core.media.streaming.StreamUrl
import com.stash.core.media.streaming.StreamUrlCache
import com.stash.core.model.MusicSource
import com.stash.core.model.Track
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode

/** Real queue, lazy source, DataStore and URL cache. Only network, DAO and controller are fixtures. */
@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class PlaybackIdentityRegressionTest {
    private val cache = StreamUrlCache()
    private val resolver = mockk<StreamSourceRegistry>()
    private val tracks = mockk<TrackDao>(relaxed = true)
    private val controller = mockk<MediaController>(relaxed = true)
    private val timeline = slot<List<MediaItem>>()
    private val resolved = mutableListOf<TrackEntity>()
    private lateinit var repository: PlayerRepositoryImpl

    @Before
    fun setUp() {
        val store = mockk<PlaybackStateStore>(relaxed = true)
        val music = mockk<MusicRepository> {
            every { trackDeletions } returns MutableSharedFlow()
        }
        val identityEvents = mockk<TrackIdentityEvents> {
            every { changes } returns MutableSharedFlow()
        }
        repository = PlayerRepositoryImpl(
            context = ApplicationProvider.getApplicationContext(),
            playbackStateStore = store,
            musicRepository = music,
            streamingPreference = mockk(relaxed = true),
            streamResolver = resolver,
            streamUrlCache = cache,
            connectivity = mockk(relaxed = true) { every { isConnected() } returns true },
            trackDao = tracks,
            playbackResumer = PlaybackResumer(store, tracks),
            radioGenerator = mockk(relaxed = true),
            trackIdentityEvents = identityEvents,
            playbackSessionBus = PlaybackSessionBus(),
        )
        every { controller.isConnected } returns true
        every { controller.nextMediaItemIndex } returns C.INDEX_UNSET
        every { controller.setMediaItems(capture(timeline), any<Int>(), any<Long>()) } returns Unit
        repository.controllerDeferred = controller
        coEvery { tracks.getById(any()) } returns null
        coEvery { resolver.resolve(any(), any(), any()) } coAnswers {
            val row = firstArg<TrackEntity>()
            resolved.add(row)
            // A missing video is an explicit miss, never a guessed replacement.
            row.youtubeId?.let { video ->
                StreamUrl("test://route/$video", System.currentTimeMillis() + 600_000L, origin = "youtube", videoId = video)
            }
        }
    }

    private fun recommendation(video: String) = Track(
        title = "Fixture $video",
        artist = "Fixture",
        album = "Fixture",
        durationMs = 120_000L,
        source = MusicSource.YOUTUBE,
        youtubeId = video,
    )

    private fun openPeriod(item: MediaItem): String {
        // Each period gets a new source and a new mock HTTP delegate, sharing only the cache
        // and backend dependencies. This excludes the per-period pin as the cause.
        val delegate = mockk<DataSource>(relaxed = true)
        val opened = slot<DataSpec>()
        every { delegate.open(capture(opened)) } returns 100_000L
        val source = LazyResolvingDataSource(
            resolver = resolver,
            urlCache = cache,
            trackDao = tracks,
            httpDelegate = { delegate },
            jioSaavnDelegate = { error("Unexpected delegate") },
        )
        val uri = requireNotNull(item.localConfiguration).uri
        try {
            source.open(DataSpec.Builder().setUri(uri).build())
            return requireNotNull(opened.captured.uri.lastPathSegment)
        } finally {
            source.close()
        }
    }

    @Test
    fun differentRecommendationsWithZeroNeverShareAccess() = runTest {
        val a = recommendation("AAAAAAAAAAA")
        val b = recommendation("BBBBBBBBBBB")
        repository.setQueue(listOf(a), 0)
        val first = timeline.captured.single()
        assertThat(first.mediaId.toLong()).isLessThan(0L)
        assertThat(first.localConfiguration?.uri?.getQueryParameter("yt")).isEqualTo(a.youtubeId)
        assertThat(openPeriod(first)).isEqualTo(a.youtubeId)

        repository.setQueue(listOf(b), 0)
        val second = timeline.captured.single()
        assertThat(second.mediaId).isNotEqualTo(first.mediaId)
        assertThat(second.localConfiguration?.uri?.getQueryParameter("yt")).isEqualTo(b.youtubeId)
        assertThat(openPeriod(second)).isEqualTo(b.youtubeId)
        assertThat(openPeriod(first)).isEqualTo(a.youtubeId)
        coVerify(exactly = 0) { tracks.getById(any()) }
        assertThat(openPeriod(second)).isEqualTo(b.youtubeId)
        assertThat(resolved.map { it.youtubeId }).containsExactly(a.youtubeId, b.youtubeId).inOrder()
    }

    @Test
    fun distinctKeysKeepRecommendationsSeparate() = runTest {
        val a = recommendation("AAAAAAAAAAA").copy(id = 101L)
        val b = recommendation("BBBBBBBBBBB").copy(id = 102L)
        repository.setQueue(listOf(a), 0)
        assertThat(openPeriod(timeline.captured.single())).isEqualTo(a.youtubeId)
        repository.setQueue(listOf(b), 0)
        assertThat(openPeriod(timeline.captured.single())).isEqualTo(b.youtubeId)
        assertThat(resolved.map { it.youtubeId }).containsExactly(a.youtubeId, b.youtubeId).inOrder()
    }

    @Test
    fun syntheticNextPreservesVideoInPrefetchAndWarmOpen() = runTest {
        val video = "BBBBBBBBBBB"
        val next = recommendation(video).copy(id = video.hashCode().toLong(), isStreamable = true)
        val current = recommendation("AAAAAAAAAAA").copy(id = 101L)
        repository.setQueue(listOf(current, next), 0)
        val nextItem = timeline.captured[1]
        assertThat(nextItem.localConfiguration?.uri?.getQueryParameter("yt")).isEqualTo(video)
        every { controller.nextMediaItemIndex } returns 1
        every { controller.mediaItemCount } returns 2
        every { controller.getMediaItemAt(1) } returns nextItem

        repository.prefetchNextTrack()
        assertThat(resolved.single().id.toString()).isEqualTo(nextItem.mediaId)
        assertThat(resolved.single().title).isEqualTo(next.title)
        assertThat(resolved.single().youtubeId).isEqualTo(video)
        assertThat(cache.get(next.id)).isNull()
        assertThat(openPeriod(nextItem)).isEqualTo(video)
        assertThat(resolved.size).isEqualTo(1)
        assertThat(resolved.last().youtubeId).isEqualTo(video)
    }

    @Test
    fun rawZeroAndPositiveHashCollisionsCannotOpenTheOtherPeriod() = runTest {
        val a = "AaAAAAAAAAA"
        val b = "BBAAAAAAAAA"
        assertThat(a.hashCode()).isEqualTo(b.hashCode())
        for (id in listOf(0L, a.hashCode().toLong())) {
            cache.clear()
            val periods = listOf(a, b, a).map { video ->
                MediaItem.Builder().setUri(com.stash.core.media.streaming.stashResolveUri(
                    id, video, "Demo", "Fixture")).build()
            }
            assertThat(periods.map(::openPeriod)).containsExactly(a, b, a).inOrder()
        }
        coVerify(exactly = 0) { tracks.getById(any()) }
        assertThat(resolved.size).isEqualTo(4)
    }

    @Test
    fun daoFailureReleasesThePrefetchSlotAndRetryUsesTheSameOccurrence() = runTest {
        val a = recommendation("AAAAAAAAAAA").copy(id = 101L)
        val b = recommendation("BBBBBBBBBBB").copy(id = 102L)
        repository.setQueue(listOf(a, b), 0)
        val next = timeline.captured[1]
        every { controller.nextMediaItemIndex } returns 1
        every { controller.mediaItemCount } returns 2
        every { controller.getMediaItemAt(1) } returns next
        coEvery { tracks.getById(102L) } throws IllegalStateException() andThen null
        repository.prefetchNextTrack()
        repository.prefetchNextTrack()
        assertThat(resolved.single().youtubeId).isEqualTo(b.youtubeId)
        assertThat(openPeriod(next)).isEqualTo(b.youtubeId)
        assertThat(resolved.size).isEqualTo(1)
    }

    @Test
    fun versionedQueueRoundTripRestoresBothTransientOccurrencesAndExactIndex() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = PlaybackStateStore(context)
        val a = QueueSelection(-101L, "AAAAAAAAAAA", "First", "Fixture", "Album", 110000L)
        val b = a.copy(row = -102L, video = "BBBBBBBBBBB", title = "Second")
        try {
            store.saveQueue(listOf(a.row, b.row, a.row), true, com.stash.core.model.RepeatMode.OFF,
                com.stash.core.model.PlaybackSource.Search, listOf(a, b, a))
            store.savePosition(a.row, 5400L, 2)
            val restored = requireNotNull(PlaybackResumer(PlaybackStateStore(context), tracks).buildResumePlan())
            assertThat(restored.tracks.map { it.youtubeId }).containsExactly(a.video, b.video, a.video).inOrder()
            assertThat(restored.startIndex).isEqualTo(2)
            assertThat(restored.positionMs).isEqualTo(5400L)
            assertThat(restored.isShuffled).isTrue()
        } finally {
            store.clear()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun playerTimingWaitsForActualPositionAndPublishesOneTerminalWithoutPayload() = runTest {
        val tag = MusicEngineTrace.TAG
        ShadowLog.setLoggable(tag, Log.DEBUG)
        try {
            val gate = PlaybackSelections()
            val bus = PlaybackSessionBus()
            val player = mockk<Player>()
            val input = MediaItem.Builder().setMediaId("private-id").setUri("https://invalid.test/private-url").build()
            lateinit var current: MediaItem
            gate.choose(superseded = Unit) { request ->
                current = bus.traceQueue(input, request, this)
            }
            every { player.currentMediaItem } returns current
            every { player.isPlaying } returns false
            every { player.playbackState } returns Player.STATE_BUFFERING
            bus.observeOutput(player, this)
            assertThat(ShadowLog.getLogsForTag(tag).map { it.msg }.any { "outcome=" in it }).isFalse()
            every { player.isPlaying } returns true
            every { player.playbackState } returns Player.STATE_READY
            every { player.currentPosition } returnsMany listOf(0L, 0L, 100L)
            bus.observeOutput(player, this)
            advanceUntilIdle()
            bus.onServiceStopping()
            val events = ShadowLog.getLogsForTag(tag).map { it.msg }
            assertThat(events.map { it.substringBefore(" source=") }.distinct()).hasSize(1)
            assertThat(events.count { "stage=BUFFER" in it }).isEqualTo(1)
            assertThat(events.count { "stage=PROGRESS" in it }).isEqualTo(1)
            assertThat(events.count { "outcome=" in it }).isEqualTo(1)
            assertThat(events.last()).contains("outcome=SUCCEEDED")
            assertThat(events.joinToString()).doesNotContain("private-")
        } finally {
            ShadowLog.reset()
        }
    }
}
