package com.stash.core.media

import androidx.media3.common.MediaItem
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.shared.model.SongItem
import com.sonora.music.MusicTab
import com.sonora.music.sonoraState
import com.stash.core.data.radio.RadioSeed
import com.stash.core.data.repository.MusicRepository
import com.stash.core.model.*
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Only an explicit video-chip tap creates the Sonora video controller.
 * A playback error never switches providers. */
@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class MusicPlayer @Inject constructor(
    private val catalog: NativeCatalog,
    private val videoProvider: Provider<PlayerRepositoryImpl>,
    private val library: MusicRepository,
) : PlayerRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val native = MutableStateFlow<PlayerConnection?>(null)
    private val video = MutableStateFlow<PlayerRepository?>(null)
    private val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private val station = MutableStateFlow<String?>(null)
    private val selection = java.util.concurrent.atomic.AtomicLong()

    override val radioSeedLabel = station.asStateFlow()
    override val userMessages = merge(messages, video.flatMapLatest { it?.userMessages ?: emptyFlow() })
        .shareIn(scope, SharingStarted.Eagerly)
    override val streamingHaltedEvents = video.flatMapLatest { it?.streamingHaltedEvents ?: emptyFlow() }
        .shareIn(scope, SharingStarted.Eagerly)
    override val playerState = video.flatMapLatest { web ->
        web?.playerState ?: native.filterNotNull().flatMapLatest { it.sonoraState().map { row -> row.state } }
    }.stateIn(scope, SharingStarted.Eagerly, PlayerState())
    override val currentPosition = video.flatMapLatest { web ->
        web?.currentPosition ?: native.filterNotNull().flatMapLatest { it.currentPosition }
    }
    override val playbackSpeed = video.flatMapLatest { web ->
        web?.playbackSpeed ?: native.filterNotNull().flatMapLatest { it.playbackSpeedFlow }
    }.stateIn(scope, SharingStarted.Eagerly, 1f)

    private suspend fun connection(): PlayerConnection {
        val player = catalog.open().player
        player.awaitConnected()
        if (native.value == null) {
            native.value = player
            scope.launch {
                player.loadError.filterNotNull().collect { if (video.value == null) messages.emit(it) }
            }
        }
        return player
    }

    private suspend fun select(request: Long, action: (PlayerConnection) -> Unit): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val player = connection()
            if (request != selection.get()) return@withContext false
            video.value?.pause()
            ensureActive()
            if (request != selection.get()) return@withContext false
            video.value = null
            station.value = null
            action(player)
            true
        }

    private suspend fun start(track: Track): StreamRoutingResult {
        val request = selection.incrementAndGet()
        val song = catalog.library(listOf(track)).single()
            ?: return StreamRoutingResult.Failure(PlaybackFailure.NO_MATCH)
        if (song.isUnavailable) return StreamRoutingResult.NotAvailable
        if (!select(request) { it.playSong(song, "") }) return StreamRoutingResult.NotAvailable
        return StreamRoutingResult.Item(MediaItem.Builder().setMediaId(song.id).build())
    }

    private fun TrackItem.track() = Track(title = title, artist = artist, album = album.orEmpty(),
        durationMs = (durationSeconds * 1000).toLong(), albumArtUrl = thumbnailUrl, explicit = explicit,
        youtubeId = videoId.takeIf { it.isNotBlank() }, musicSearchSelection = musicSearchSelection,
        source = if (spotifyId == null) MusicSource.YOUTUBE else MusicSource.SPOTIFY)

    override suspend fun playTrack(track: Track) = start(track)
    override suspend fun playFromStream(item: TrackItem) = start(item.track())
    override suspend fun playExactSearchResult(item: TrackItem): StreamRoutingResult {
        if (item.musicSearchSelection || item.spotifyId != null) return start(item.track())
        return withContext(Dispatchers.Main.immediate) {
            val request = selection.incrementAndGet()
            val web = videoProvider.get()
            val prior = native.value
            val resume = prior?.isPlaying?.value == true && video.value == null
            if (video.value == null) prior?.setPlayingFromRemote(false)
            try {
                val result = web.playExactSearchResult(item)
                if (selection.get() == request && result is StreamRoutingResult.Item) {
                    station.value = null
                    video.value = web
                } else if (selection.get() != request && video.value == null) {
                    web.pause()
                }
                result
            } finally {
                if (resume && video.value == null && selection.get() == request) prior?.play()
            }
        }
    }

    private suspend fun control(web: suspend PlayerRepository.() -> Unit, music: PlayerConnection.() -> Unit) {
        withContext(Dispatchers.Main.immediate) {
            val active = video.value
            if (active != null) web(active) else music(connection())
        }
    }
    override suspend fun play(): Unit = control({ play() }, { play() })
    override suspend fun pause(): Unit = control({ pause() }, { setPlayingFromRemote(false) })
    override suspend fun seekTo(positionMs: Long): Unit = control({ seekTo(positionMs) }, { seekTo(positionMs) })
    override suspend fun skipNext(): Unit = control({ skipNext() }, { skipToNext() })
    override suspend fun skipPrevious(): Unit = control({ skipPrevious() }, { skipToPrevious() })
    override suspend fun toggleShuffle(): Unit = control({ toggleShuffle() }, { toggleShuffle() })
    override suspend fun cycleRepeatMode(): Unit = control({ cycleRepeatMode() }, { cycleRepeatMode() })
    override suspend fun skipToQueueIndex(index: Int): Unit = control({ skipToQueueIndex(index) }, { skipToQueueItem(index) })
    override suspend fun moveInQueue(from: Int, to: Int): Unit = control({ moveInQueue(from, to) }, { moveQueueItem(from, to) })
    override suspend fun removeFromQueue(index: Int): Unit = control({ removeFromQueue(index) }, {
        queueState.value.entries.getOrNull(index)?.let { removeQueueEntry(it.key) }
    })
    override fun setVolume(volume: Float) { scope.launch { control({ setVolume(volume) }, { setVolume(volume) }) } }
    override fun setPlaybackSpeed(speed: Float) { scope.launch { control({ setPlaybackSpeed(speed) }, { setPlaybackSpeed(speed) }) } }
    override fun resumeLastQueue() { scope.launch { loadRestoredQueue() } }
    override suspend fun loadRestoredQueue() = withContext(Dispatchers.Main.immediate) {
        video.value?.loadRestoredQueue() ?: (connection().currentSong.value != null)
    }

    private suspend fun queue(tracks: List<Track>, index: Int, shuffle: Boolean): Boolean {
        if (index !in tracks.indices) return false
        val request = selection.incrementAndGet()
        val items = catalog.library(tracks)
        if (items[index] == null) return false
        val start = items.take(index).count { it != null }
        return select(request) { it.playQueue(items.filterNotNull(), startIndex = start,
            shuffleModeEnabled = shuffle, songsOnly = true) }
    }
    override suspend fun setQueue(tracks: List<Track>, startIndex: Int, source: PlaybackSource) {
        queue(tracks, startIndex, false)
    }
    override suspend fun shuffleLibrary() = queue(library.getAllDownloadedTracks().shuffled(), 0, true)
    override suspend fun addNext(track: Track) = append(listOf(track), true)
    override suspend fun addToQueue(track: Track) = append(listOf(track), false)
    override suspend fun addToQueue(tracks: List<Track>) = append(tracks, false)
    private suspend fun append(tracks: List<Track>, next: Boolean): Boolean {
        if (video.value != null || tracks.isEmpty()) return false
        val songs = catalog.library(tracks).filterNotNull()
        if (songs.isEmpty()) return false
        return withContext(Dispatchers.Main.immediate) {
            val player = connection()
            if (video.value != null) return@withContext false
            player.addToQueue(songs, next)
            true
        }
    }

    override suspend fun startRadio(seed: RadioSeed, keepCurrent: Boolean): RadioStartResult {
        val request = selection.incrementAndGet()
        val song = when (seed) {
            is RadioSeed.Song -> catalog.library(listOf(Track(title = seed.title, artist = seed.artist,
                youtubeId = seed.ytVideoId))).single()
            is RadioSeed.Artist -> catalog.search(seed.name, MusicTab.SONGS, null).items
                .filterIsInstance<SongItem>().firstOrNull { song ->
                    song.artists.any { if (seed.ytBrowseId != null) it.id == seed.ytBrowseId else it.name.equals(seed.name, true) }
                }
        } ?: return RadioStartResult.NoStation
        if (!select(request) { it.startRadio(song) }) return RadioStartResult.PlayerNotReady
        station.value = song.title
        return RadioStartResult.Started
    }
    override fun stopRadio() {
        if (station.value == null) return
        station.value = null
        scope.launch {
            val player = native.value ?: return@launch
            val state = player.queueState.value
            val keys = state.entries.drop(state.currentIndex + 1).map { it.key }.toSet()
            if (keys.isNotEmpty()) player.removeQueueEntries(keys)
        }
    }
}
