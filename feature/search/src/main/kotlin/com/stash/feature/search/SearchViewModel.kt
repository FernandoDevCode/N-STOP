package com.stash.feature.search

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stash.core.data.artistphotos.SelectedArtistPhotoRepository
import com.stash.core.media.PlayerRepository
import com.stash.core.model.TrackItem
import com.stash.data.ytmusic.model.AlbumSummary
import com.stash.core.media.NativeCatalog
import com.sonora.music.MusicTab
import com.stash.feature.search.contract.CatalogIdentity
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.RecentSearchItem
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.UniversalSearchResult
import com.stash.feature.search.engine.UniversalSearchSession
import com.stash.feature.search.engine.UniversalSearchSessionFactory
import com.stash.feature.search.engine.exactPlaybackVideoId
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val factory: UniversalSearchSessionFactory,
    savedStateHandle: SavedStateHandle,
    artistPhotos: SelectedArtistPhotoRepository,
    private val player: PlayerRepository,
    private val music: NativeCatalog? = null,
) : ViewModel() {
    internal val selectedArtistPhotos = artistPhotos.photos
    private val openedSession = MutableStateFlow<UniversalSearchSession?>(null)
    val session = openedSession.asStateFlow()

    private val navigation = MutableSharedFlow<SearchNavigation>(extraBufferCapacity = 1)
    internal val destinations = navigation.asSharedFlow()
    private val playbackErrors = MutableStateFlow<SearchNotice?>(null)
    internal val playErrors = playbackErrors.asStateFlow()

    internal fun dismissNotice(notice: SearchNotice) {
        playbackErrors.compareAndSet(notice, null)
    }
    private val pendingPlayback = MutableStateFlow<UniversalSearchResult?>(null)
    internal val playingRequest = pendingPlayback.asStateFlow()
    private var playbackJob: Job? = null

    init {
        viewModelScope.launch {
            val session = factory.open(
                scope = viewModelScope,
                onNavigate = ::openResult,
                onOpenRecent = { item -> item.destination()?.let { navigation.tryEmit(it) } },
                onPlay = ::play,
            )
            savedStateHandle.get<String>(KEY_QUERY)?.let(session::onQueryChanged)
            openedSession.value = session
            session.state.map { it.query }.distinctUntilChanged().collect { savedStateHandle[KEY_QUERY] = it }
        }
    }

    private fun openResult(result: UniversalSearchResult) {
        if (result.identity.source == CatalogSource.SPOTIFY) {
            runResultAction(result, R.string.universal_search_details_failed) { generation ->
                val query = listOfNotNull(result.title, result.subtitle).joinToString(" ")
                val tab = if (result.type == SearchResultType.ARTIST) MusicTab.ARTISTS else MusicTab.ALBUMS
                val candidate = music?.search(query, tab, null)?.items?.singleOrNull {
                    it.title.equals(result.title, ignoreCase = true)
                }
                val identity = candidate?.let { CatalogIdentity(CatalogSource.YOUTUBE_MUSIC, it.id) }
                val destination = identity?.let {
                    searchDestination(it, result.type, result.title, result.subtitle, result.artworkUrl)
                }
                currentCoroutineContext().ensureActive()
                if (openedSession.value?.state?.value?.generation != generation) return@runResultAction
                if (destination == null || identity == null) {
                    playbackErrors.value = SearchNotice(
                        SearchFailureCopy(R.string.universal_search_details_unavailable, null), result, generation,
                    )
                    return@runResultAction
                }
                openedSession.value?.recordNavigation(result, identity)
                navigation.tryEmit(destination)
            }
            return
        }
        val start = android.os.SystemClock.elapsedRealtime()
        searchDestination(result.identity, result.type, result.title, result.subtitle, result.artworkUrl, result.release?.year)
            ?.let { navigation.tryEmit(it) }
        Log.d("SonoraPerf", "search_detail_route_ms="+(android.os.SystemClock.elapsedRealtime()-start))
    }

    private fun play(result: UniversalSearchResult, artworkUrl: String?) {
        runResultAction(result, R.string.universal_search_play_unknown) { generation ->
            val spotifyId = result.identity.catalogId.takeIf { result.identity.source == CatalogSource.SPOTIFY }
            // Route the untouched catalog identity first. Only the player can validate
            // a local file or an existing binding before asking for a new lookup.
            val videoId = if (spotifyId != null) "" else result.exactPlaybackVideoId() ?: return@runResultAction
            val previous = player.playerState.value.currentTrack
            val outcome = player.playExactSearchResult(
                TrackItem(
                    videoId = videoId,
                    title = result.title,
                    artist = result.subtitle.orEmpty(),
                    durationSeconds = (result.durationMs ?: 0L) / 1000.0,
                    thumbnailUrl = artworkUrl,
                    album = result.release?.title,
                    spotifyId = spotifyId,
                    musicSearchSelection = result.identity.source == CatalogSource.YOUTUBE_MUSIC &&
                        result.type == SearchResultType.TRACK,
                    explicit = result.isExplicit.takeIf { result.explicitKnown },
                    spotifyReleaseYear = result.release?.year.takeIf { spotifyId != null },
                    isrc = result.isrc.takeIf { spotifyId != null },
                ),
            )
            currentCoroutineContext().ensureActive()
            if (outcome is com.stash.core.media.StreamRoutingResult.Item) {
                openedSession.value?.recordPlayedTrack(result, artworkUrl)
            }
            val failure = outcome.searchFailure() ?: return@runResultAction
            val current = player.playerState.value
            playbackErrors.value = SearchNotice(
                failure, result, generation,
                previousPlaying = previous != null && previous == current.currentTrack && current.isPlaying,
            )
        }
    }

    private fun runResultAction(
        result: UniversalSearchResult,
        failureMessage: Int,
        action: suspend (generation: Long) -> Unit,
    ) {
        val generation = openedSession.value?.state?.value?.generation ?: return
        val pending = pendingPlayback.value
        if (pending?.stableKey == result.stableKey ||
            (result.identity.source != CatalogSource.SPOTIFY && pending?.identity?.source != CatalogSource.SPOTIFY &&
                result.audioIdentity != null && pending?.audioIdentity == result.audioIdentity)
        ) return
        playbackJob?.cancel()
        playbackErrors.value = null
        pendingPlayback.value = result
        playbackJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                action(generation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                Log.w("SearchViewModel", "selection_failure kind=${error.javaClass.simpleName}")
                playbackErrors.value = SearchNotice(SearchFailureCopy(failureMessage), result, generation)
            } finally {
                if (playbackJob === coroutineContext[Job]) {
                    playbackJob = null
                    pendingPlayback.value = null
                }
            }
        }
        playbackJob?.start()
    }

    internal fun cancelPendingPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        playbackErrors.value = null
        pendingPlayback.value = null
    }

    internal companion object {
        const val KEY_QUERY = "search_query"
    }
}

internal sealed interface SearchNavigation {
    data class Artist(val id: String, val name: String, val artworkUrl: String?) : SearchNavigation
    data class Album(val album: AlbumSummary) : SearchNavigation
}

internal fun RecentSearchItem.destination(): SearchNavigation? =
    (browseIdentity ?: resultIdentity)?.let { searchDestination(it, resultType, label, subtitle, artworkUrl) }

internal fun searchDestination(
    identity: CatalogIdentity,
    type: SearchResultType?,
    title: String,
    subtitle: String?,
    artworkUrl: String?,
    year: String? = null,
): SearchNavigation? {
    if (identity.source != CatalogSource.YOUTUBE_MUSIC) return null
    return when (type) {
        SearchResultType.ARTIST -> SearchNavigation.Artist(identity.catalogId, title, artworkUrl)
        SearchResultType.ALBUM -> SearchNavigation.Album(
            AlbumSummary(identity.catalogId, title, subtitle.orEmpty(), artworkUrl, year = year),
        )
        else -> null
    }
}
