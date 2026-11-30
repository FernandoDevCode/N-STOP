package com.stash.feature.library

import com.stash.core.auth.TokenManager
import com.stash.core.auth.model.AuthState
import com.stash.core.data.db.dao.ArtistImageDao
import com.stash.core.data.prefs.StreamingPreference
import com.stash.core.data.repository.MusicRepository
import com.stash.core.media.PlayerRepository
import com.stash.core.model.PlayerState
import com.stash.core.model.Track
import com.stash.data.download.files.LocalImportCoordinator
import com.stash.data.download.files.LocalImportState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Pins the batch-action contract added in Task 11 of the multi-select redesign
 * for the Library (Tracks tab). Each batch method wraps the existing
 * single-track path — Queue uses the batch [PlayerRepository.addToQueue]
 * overload (single call), Play Next loops [PlayerRepository.addNext], and
 * download/remove/save/delete loop the per-id [MusicRepository] calls with a
 * single roll-up Snackbar and per-item failure isolation.
 *
 * Mirrors the harness in [PlaylistDetailViewModelTest] /
 * [LikedSongsDetailViewModelTest]: StandardTestDispatcher +
 * Dispatchers.setMain/resetMain, runTest{}, mockito-kotlin, runCurrent().
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test
    fun playingIdentityIgnoresProgressAndTransportUpdates() = runTest {
        val first = track(1L)
        val second = track(2L)
        val ids = flowOf(
            PlayerState(),
            PlayerState(currentTrack = first),
            PlayerState(currentTrack = first, positionMs = 250, isPlaying = true),
            PlayerState(currentTrack = first.copy(title = "Updated"), positionMs = 500),
            PlayerState(currentTrack = first, positionMs = 750, isBuffering = true),
            PlayerState(currentTrack = second),
            PlayerState(currentTrack = second, positionMs = 250, isPlaying = true),
            PlayerState(),
        ).libraryPlayingTrackIds().toList()
        assertEquals(listOf(null, 1L, 2L, null), ids)
    }

    @Test
    fun collectionNavigationClearsBothSearchContextsButCategoryFiltersKeepQuery() = runTest {
        val vm = buildVm()
        assertEquals(LibraryTab.OVERVIEW, LibraryUiState().activeTab)
        vm.setSearchQuery("mix")
        vm.selectTab(LibraryTab.PLAYLISTS)
        assertEquals("mix", vm.searchQuery.value)
        vm.selectTab(LibraryTab.LIKED)
        assertEquals("", vm.searchQuery.value)
        vm.setSearchQuery("song")
        vm.returnToCollections()
        assertEquals("", vm.searchQuery.value)
        vm.setSearchQuery("album")
        vm.openDownloads()
        assertEquals("", vm.searchQuery.value)
    }

    @Test
    fun playSelectedNext_loops_addNext_per_track() = runTest {
        val playerRepo = playerRepoMock()
        val vm = buildVm(playerRepository = playerRepo)
        val tracks = listOf(track(1L), track(2L), track(3L))

        vm.playSelectedNext(tracks)
        runCurrent()

        tracks.forEach { t -> verify(playerRepo).addNext(t) }
    }

    @Test
    fun addSelectedToQueue_uses_batch_overload() = runTest {
        val playerRepo = playerRepoMock()
        val vm = buildVm(playerRepository = playerRepo)
        val tracks = listOf(track(1L), track(2L))

        vm.addSelectedToQueue(tracks)
        runCurrent()

        // batch overload, single call
        verify(playerRepo).addToQueue(tracks)
    }

    @Test
    fun downloadSelected_queues_each_id_and_emits_rollup() = runTest {
        val musicRepo = musicRepoMock()
        val vm = buildVm(musicRepository = musicRepo)
        val ids = listOf(1L, 2L, 3L)

        val messages = collectMessages(vm)
        vm.downloadSelected(ids)
        runCurrent()

        ids.forEach { id -> verify(musicRepo).queueDownload(id) }
        assertEquals(listOf("Queued 3 songs for download."), messages)
    }

    @Test
    fun removeDownloadsForSelected_removes_each_id_and_emits_rollup() = runTest {
        val musicRepo = musicRepoMock()
        val vm = buildVm(musicRepository = musicRepo)
        val ids = listOf(1L, 2L)

        val messages = collectMessages(vm)
        vm.removeDownloadsForSelected(ids)
        runCurrent()

        ids.forEach { id -> verify(musicRepo).removeDownload(id) }
        assertEquals(listOf("Removed downloads for 2 songs."), messages)
    }

    @Test
    fun saveSelectedToPlaylist_adds_each_id_to_target() = runTest {
        val musicRepo = musicRepoMock()
        val vm = buildVm(musicRepository = musicRepo)
        val ids = listOf(1L, 2L)
        val targetPlaylistId = 99L

        vm.saveSelectedToPlaylist(ids, targetPlaylistId)
        runCurrent()

        verify(musicRepo).addTracksToPlaylist(ids, targetPlaylistId)
    }

    @Test
    fun createPlaylistAndAddTracks_creates_once_then_adds_each_to_new_id() = runTest {
        val musicRepo = musicRepoMock()
        val newPlaylistId = 99L
        whenever(musicRepo.createPlaylistWithTracks(eq("My Mix"), any())).thenReturn(newPlaylistId)
        val vm = buildVm(musicRepository = musicRepo)
        val ids = listOf(1L, 2L, 3L)

        vm.createPlaylistAndAddTracks("My Mix", ids)
        runCurrent()

        verify(musicRepo).createPlaylistWithTracks("My Mix", ids)
    }

    @Test
    fun deleteSelected_deletes_each_track_and_emits_rollup() = runTest {
        val musicRepo = musicRepoMock()
        val vm = buildVm(musicRepository = musicRepo)
        val tracks = listOf(track(1L), track(2L), track(3L))

        val messages = collectMessages(vm)
        vm.openDownloads()
        vm.deleteSelected(tracks, alsoBlacklist = false)
        runCurrent()

        tracks.forEach { t -> verify(musicRepo).deleteTrack(t) }
        assertEquals(listOf("Deleted 3 songs."), messages)
    }

    @Test
    fun deleteSelected_with_blacklist_blacklists_each_id() = runTest {
        val musicRepo = musicRepoMock()
        val vm = buildVm(musicRepository = musicRepo)
        val tracks = listOf(track(1L), track(2L))

        val messages = collectMessages(vm)
        vm.openDownloads()
        vm.deleteSelected(tracks, alsoBlacklist = true)
        runCurrent()

        tracks.forEach { t -> verify(musicRepo).blacklistTrack(t.id) }
        assertEquals(listOf("Deleted 2 songs."), messages)
    }

    @Test
    fun downloadSelected_isolates_per_item_failure() = runTest {
        val musicRepo = musicRepoMock()
        // Second item throws; first and third must still be attempted.
        whenever(musicRepo.queueDownload(eq(2L)))
            .thenThrow(RuntimeException("boom"))
        val vm = buildVm(musicRepository = musicRepo)
        val ids = listOf(1L, 2L, 3L)

        val messages = collectMessages(vm)
        vm.downloadSelected(ids)
        runCurrent()

        // All three repo calls happened despite the middle one throwing.
        verify(musicRepo).queueDownload(1L)
        verify(musicRepo).queueDownload(2L)
        verify(musicRepo).queueDownload(3L)
        // Roll-up reflects only the two that succeeded.
        assertEquals(listOf("Queued 2 songs for download."), messages)
    }

    @Test
    fun downloadSelected_counts_only_true_queue_results() = runTest {
        val musicRepo = musicRepoMock()
        whenever(musicRepo.queueDownload(eq(2L))).thenReturn(false)
        val vm = buildVm(musicRepository = musicRepo)

        val messages = collectMessages(vm)
        vm.downloadSelected(listOf(1L, 2L, 3L))
        runCurrent()

        assertEquals(listOf("Queued 2 songs for download."), messages)
    }

    @Test
    fun playAlbum_queues_every_downloaded_track_with_matching_artist_credits() = runTest {
        val album = "HEROES & VILLAINS"
        val onAlbum = listOf(
            Track(1L, "Superhero", "Metro Boomin, Future", album = album, isDownloaded = true, filePath = "/a"),
            Track(2L, "Trance", "Metro Boomin, Travis Scott", album = album, isDownloaded = true, filePath = "/b"),
            // Same album but not downloaded — must NOT be queued.
            Track(3L, "Creepin'", "Metro Boomin, The Weeknd, 21 Savage", album = album, filePath = null),
            // Same album but credited without the primary act — dropped by matchesArtistCredits.
            Track(4L, "Private Dancer", "Don Toliver", album = album, isDownloaded = true, filePath = "/e"),
        )
        // Different album by a different artist — must NOT leak in.
        val offAlbum = Track(5L, "Highest in the Room", "Travis Scott", album = "JACKBOYS", isDownloaded = true, filePath = "/d")
        val musicRepo = mock<MusicRepository> {
            on { getAllTracks() } doReturn flowOf(onAlbum + offAlbum)
        }

        val playerRepo = playerRepoMock()
        val vm = buildVm(musicRepository = musicRepo, playerRepository = playerRepo, playbackPolicy = testPlaybackPolicy(online = false))

        vm.playAlbum(album, "Metro Boomin")
        runCurrent()

        // Credited rows all include the primary act, so every downloaded one is queued.
        verify(playerRepo).setQueue(
            listOf(onAlbum[0], onAlbum[1]),
            0,
            source = com.stash.core.model.PlaybackSource.Album(album, "Metro Boomin"),
        )
    }

    @Test
    fun addAlbumToQueue_appends_every_downloaded_track_with_matching_artist_credits() = runTest {
        val album = "HEROES & VILLAINS"
        val onAlbum = listOf(
            Track(1L, "Superhero", "Metro Boomin, Future", album = album, isDownloaded = true, filePath = "/a"),
            Track(2L, "Trance", "Metro Boomin, Travis Scott", album = album, isDownloaded = true, filePath = "/b"),
            Track(3L, "Creepin'", "Metro Boomin, The Weeknd, 21 Savage", album = album, filePath = null),
            Track(4L, "Private Dancer", "Don Toliver", album = album, isDownloaded = true, filePath = "/e"),
        )
        val offAlbum = Track(5L, "Highest in the Room", "Travis Scott", album = "JACKBOYS", isDownloaded = true, filePath = "/d")
        val musicRepo = mock<MusicRepository> {
            on { getAllTracks() } doReturn flowOf(onAlbum + offAlbum)
        }

        val playerRepo = playerRepoMock()
        val vm = buildVm(musicRepository = musicRepo, playerRepository = playerRepo, playbackPolicy = testPlaybackPolicy(online = false))

        vm.addAlbumToQueue(album, "Metro Boomin")
        runCurrent()

        verify(playerRepo).addToQueue(onAlbum[0])
        verify(playerRepo).addToQueue(onAlbum[1])
        verify(playerRepo, org.mockito.kotlin.never()).addToQueue(onAlbum[2])
        verify(playerRepo, org.mockito.kotlin.never()).addToQueue(onAlbum[3])
        verify(playerRepo, org.mockito.kotlin.never()).addToQueue(offAlbum)
    }

    @Test
    fun playAlbum_online_includes_saved_tracks_without_audio() = runTest {
        val local = Track(1L, "Local", "Artist", album = "Album", isDownloaded = true, filePath = "/music/a")
        val remote = Track(2L, "Saved", "Artist", album = "Album", savedInCollection = true)
        val unavailable = Track(3L, "Unavailable", "Artist", album = "Album", isStreamableCheckedAt = 1L)
        val musicRepo = mock<MusicRepository> {
            on { getAllTracks() } doReturn flowOf(listOf(local, remote, unavailable))
        }
        val playerRepo = playerRepoMock()
        val vm = buildVm(musicRepository = musicRepo, playerRepository = playerRepo,
            playbackPolicy = testPlaybackPolicy())
        vm.playAlbum("Album", "Artist")
        runCurrent()
        verify(playerRepo).setQueue(listOf(local, remote), 0,
            source = com.stash.core.model.PlaybackSource.Album("Album", "Artist"))
    }

    @Test
    fun deleteArtist_deletes_only_the_downloaded_songs_on_the_card() = runTest {
        val own = Track(1L, "God's Plan", "Drake", isDownloaded = true, filePath = "/a")
        val ownCollab = Track(2L, "Jimmy Cooks", "Drake, 21 Savage", isDownloaded = true, filePath = "/b")
        // Under Future's card, not Drake's.
        val feature = Track(3L, "Life Is Good", "Future, Drake", isDownloaded = true, filePath = "/c")
        // A synced, streamable row: not on any Library card.
        val streamOnly = Track(4L, "Hotline Bling", "Drake", isDownloaded = false)
        // A compilation whose album artist is Drake: credit search matches it, the card doesn't.
        val compilation = Track(5L, "Signs", "Someone Else", albumArtist = "Drake", isDownloaded = true, filePath = "/d")
        val musicRepo = musicRepoMock()
        whenever(musicRepo.getTracksByArtist("Drake"))
            .thenReturn(flowOf(listOf(own, ownCollab, feature, streamOnly, compilation)))
        val vm = buildVm(musicRepository = musicRepo)
        val messages = collectMessages(vm)

        vm.deleteArtist("Drake")
        runCurrent()

        verify(musicRepo).deleteTrack(own)
        verify(musicRepo).deleteTrack(ownCollab)
        verify(musicRepo, org.mockito.kotlin.never()).deleteTrack(feature)
        verify(musicRepo, org.mockito.kotlin.never()).deleteTrack(streamOnly)
        verify(musicRepo, org.mockito.kotlin.never()).deleteTrack(compilation)
        assertEquals(listOf("Deleted 2 songs."), messages)
    }

    @Test
    fun deletePlaylist_reports_what_the_cascade_deleted_and_kept() = runTest {
        // The dialog said "all its tracks will be removed", and the cascade's summary (songs kept
        // because they're in Liked or another playlist) was never shown.
        val musicRepo = musicRepoMock().stub {
            onBlocking { deletePlaylistWithCascade(any(), any()) } doReturn
                MusicRepository.CascadeRemovalSummary(deleted = 9, keptProtected = 2, keptElsewhere = 1, blacklisted = 0)
        }
        val vm = buildVm(musicRepository = musicRepo)
        val messages = collectMessages(vm)

        vm.deletePlaylist(com.stash.core.model.Playlist(id = 5L, name = "Road trip", source = com.stash.core.model.MusicSource.SPOTIFY))
        runCurrent()

        assertEquals(listOf("Deleted 9 songs. Kept 3 songs that are in Liked Songs or other playlists."), messages)
    }

    @Test
    fun cascade_summary_message_covers_each_outcome() {
        fun summary(deleted: Int, kept: Int) =
            MusicRepository.CascadeRemovalSummary(deleted = deleted, keptProtected = kept, keptElsewhere = 0, blacklisted = 0)
        assertEquals("Deleted 1 song.", cascadeSummaryMessage(summary(1, 0)))
        assertEquals(
            "Playlist deleted. Its 4 songs stay: they're in Liked Songs or other playlists.",
            cascadeSummaryMessage(summary(0, 4)),
        )
        assertEquals("Playlist deleted.", cascadeSummaryMessage(summary(0, 0)))
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun track(id: Long) = Track(id = id, title = "Track $id", artist = "Artist")

    /** Collects [LibraryViewModel.userMessages] into a list for the test. */
    private fun kotlinx.coroutines.test.TestScope.collectMessages(
        vm: LibraryViewModel,
    ): List<String> {
        val messages = mutableListOf<String>()
        backgroundScope.launch { vm.userMessages.collect { messages.add(it) } }
        runCurrent()
        return messages
    }

    private fun playerRepoMock(): PlayerRepository = mock {
        on { playerState } doReturn MutableStateFlow(PlayerState())
    }

    private fun musicRepoMock(): MusicRepository = mock {
        on { getAllTracks() } doReturn flowOf(emptyList())
        on { getAllPlaylists() } doReturn flowOf(emptyList())
        on { getAllArtists() } doReturn flowOf(emptyList())
        on { getAllAlbums() } doReturn flowOf(emptyList())
        on { getUserCreatedPlaylists() } doReturn flowOf(emptyList())
        onBlocking { queueDownload(any()) } doReturn true
        onBlocking { deleteTrack(any()) } doReturn true
    }

    private fun tokenManagerMock(): TokenManager = mock {
        on { spotifyAuthState } doReturn MutableStateFlow<AuthState>(AuthState.NotConnected)
        on { youTubeAuthState } doReturn MutableStateFlow<AuthState>(AuthState.NotConnected)
    }

    private fun libraryPreferencesStoreMock(): LibraryPreferencesStore = mock {
        onBlocking { getSortOrder() } doReturn com.stash.feature.library.SortOrder.RECENT
        onBlocking { getSourceFilter() } doReturn com.stash.feature.library.SourceFilter.ALL
    }

    /**
     * Builds a [LibraryViewModel] for tests. All collaborators default to
     * plain mocks with the minimum stubs needed for the VM's `init`/`stateIn`
     * flows to start up without NPEs. Tests that care about a specific
     * collaborator pass in their own configured mock.
     */
    private fun buildVm(
        playbackPolicy: LibraryPlaybackPolicy = testPlaybackPolicy(),
        playerRepository: PlayerRepository = playerRepoMock(),
        musicRepository: MusicRepository = musicRepoMock(),
        tokenManager: TokenManager = tokenManagerMock(),
        playlistImageHelper: PlaylistImageHelper = mock(),
        localImportCoordinator: LocalImportCoordinator = mock {
            on { state } doReturn MutableStateFlow<LocalImportState>(LocalImportState.Idle)
        },
        streamingPreference: StreamingPreference = mock { on { enabled } doReturn flowOf(false) },
        libraryPreferencesStore: LibraryPreferencesStore = libraryPreferencesStoreMock(),
        artistImageDao: ArtistImageDao = mock { on { observeAll() } doReturn flowOf(emptyList()) },
    ): LibraryViewModel = LibraryViewModel(
        playbackPolicy = playbackPolicy,
        musicRepository = musicRepository,
        playerRepository = playerRepository,
        tokenManager = tokenManager,
        playlistImageHelper = playlistImageHelper,
        localImportCoordinator = localImportCoordinator,
        streamingPreference = streamingPreference,
        flacUpgradeEnqueuer = org.mockito.kotlin.mock(),
        ytMusicApiClient = org.mockito.kotlin.mock(),
        libraryPreferencesStore = libraryPreferencesStore,
        libraryDeepLinkController = com.stash.core.data.navigation.LibraryDeepLinkController(),
        artistImageDao = artistImageDao,
        sharedMixRepository = org.mockito.kotlin.mock { on { observeActiveFollowedIds() }.thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
    )
}
