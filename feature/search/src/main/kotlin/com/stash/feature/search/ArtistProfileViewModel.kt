package com.stash.feature.search

import android.os.SystemClock
import android.net.Uri
import com.stash.data.spotify.SpotifyArtistPhoto
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stash.core.data.artistphotos.ArtistIdentityKind
import com.stash.core.common.perf.PerfLog
import com.stash.core.data.cache.AlbumCache
import com.stash.core.data.cache.ArtistCache
import com.stash.core.data.musicbrainz.MusicBrainzClient
import com.stash.data.ytmusic.YTMusicApiClient
import com.stash.core.data.artistphotos.SelectedArtistPhotoRepository
import com.stash.core.data.artistphotos.ArtistPhotoOrigin
import com.stash.core.data.cache.CachedProfile
import com.stash.core.data.repository.MusicRepository
import com.stash.core.media.PlayerRepository
import com.stash.core.media.actions.TrackActionsDelegate
import com.stash.core.media.preview.LosslessUrlPrefetcher
import com.stash.core.model.MusicSource
import com.stash.core.model.Playlist
import com.stash.core.model.RadioStartResult
import com.stash.core.model.Track
import com.stash.core.model.TrackItem
import com.stash.data.ytmusic.model.AlbumSource
import com.stash.data.ytmusic.model.ArtistProfile
import com.stash.data.ytmusic.model.TrackSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ViewModel for the Artist Profile screen.
 *
 * Responsibilities (spec §8.3):
 *  - Hydrate the [ArtistProfileUiState.hero] from the three nav args
 *    (`artistId`, `name`, `avatarUrl`) on construction so the first frame
 *    after navigation paints a name + avatar — the < 50 ms hero target.
 *  - Subscribe to [ArtistCache.get] for the full profile and fold each
 *    [CachedProfile] emission into the state, flipping `status` between
 *    [ArtistProfileStatus.Fresh] and [ArtistProfileStatus.Stale].
 *  - On a [CachedProfile.Stale] with `refreshFailed = true`, emit a
 *    one-shot snackbar message via [userMessages] WITHOUT flipping status
 *    to [ArtistProfileStatus.Error] — the cached data keeps rendering.
 *
 * Per-row preview + download state was extracted to [TrackActionsDelegate]
 * in the Album Discovery phase-1 migration so this VM (and [SearchViewModel])
 * share the exact same code paths. The screen reads `downloadingIds`,
 * `downloadedIds`, `previewLoadingId`, and `previewState` from
 * `vm.delegate.*` directly.
 */
@HiltViewModel
class ArtistProfileViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val artistCache: ArtistCache,
    private val spotifyArtistLookup: SpotifyArtistPhotoLookup,
    private val artistPhotoResolutionFinder: ArtistPhotoResolutionFinder,
    private val artistHeroPhotoStore: ArtistHeroPhotoStore,
    private val selectedArtistPhotos: SelectedArtistPhotoRepository,
    private val appleAlbumMetadata: AppleMusicAlbumMetadataLookup,
    private val albumCache: AlbumCache,
    private val musicBrainz: MusicBrainzClient,
    private val ytMusic: YTMusicApiClient,
    private val playerRepository: PlayerRepository,
    private val musicRepository: MusicRepository,
    private val streamingPreference: com.stash.core.data.prefs.StreamingPreference,
    val delegate: TrackActionsDelegate,
    val losslessPrefetcher: LosslessUrlPrefetcher,
) : ViewModel() {

    private val fromMusicSearch = savedStateHandle.get<Boolean>("fromMusicSearch") == true
    private val artistId: String = requireNotNull(savedStateHandle["artistId"]) {
        "SearchArtistRoute requires a non-null artistId nav arg"
    }
    private val initialName: String = savedStateHandle["name"] ?: ""
    private val initialAvatar: String? = savedStateHandle["avatarUrl"]
    private val initialFocusAlbum: String? = savedStateHandle["focusAlbum"]
    private var customPhotoUrl: String? = artistHeroPhotoStore.get(artistId)
    private var failedCustomPhotoUrl: String? = null
    private var failedSavedPhotoUrl: String? = null
    private var spotifyPhoto: SpotifyArtistPhoto? = null
    private var nativeAvatarUrl: String? = initialAvatar
    private var photoJob: Job? = null

    private val _uiState = MutableStateFlow(
        ArtistProfileUiState(
            hero = HeroState(
                name = initialName,
                avatarUrl = customPhotoUrl ?: selectedArtistPhotos.get(artistId)?.photoUrl ?: initialAvatar,
                subscribersText = null,
            ),
            status = ArtistProfileStatus.Loading,
            focusAlbum = initialFocusAlbum,
        ),
    )
    val uiState: StateFlow<ArtistProfileUiState> = _uiState.asStateFlow()

    private val _discography = MutableStateFlow(MusicBrainzDiscoveryState())
    internal val discography: StateFlow<MusicBrainzDiscoveryState> = _discography.asStateFlow()
    private var discographyJob: Job? = null
    private var audioLookupJob: Job? = null

    fun openFullDiscography() {
        discographyJob?.cancel()
        _discography.value = MusicBrainzDiscoveryState(open = true, loading = true)
        discographyJob = viewModelScope.launch {
            val groups = musicBrainz.albumGroups(_uiState.value.hero.name.ifBlank { initialName })
            if (!_discography.value.open) return@launch
            _discography.update {
                it.copy(loading = false, groups = groups.orEmpty(),
                    error = if (groups == null) "Não foi possível consultar a discografia." else null)
            }
        }
    }

    fun closeFullDiscography() {
        discographyJob?.cancel()
        audioLookupJob?.cancel()
        _discography.value = MusicBrainzDiscoveryState()
    }

    fun openReleaseGroup(group: com.stash.core.data.musicbrainz.MusicBrainzAlbumGroup) {
        discographyJob?.cancel()
        audioLookupJob?.cancel()
        _discography.update {
            it.copy(selectedGroup = group, selectedEdition = null, editions = emptyList(),
                tracks = emptyList(), resolved = emptyMap(), unavailable = emptySet(),
                resolving = null, loading = true, error = null)
        }
        discographyJob = viewModelScope.launch {
            val releases = musicBrainz.editions(group.id)
            if (_discography.value.selectedGroup?.id != group.id) return@launch
            _discography.update {
                it.copy(loading = false, editions = releases.orEmpty(),
                    error = if (releases == null) "Não foi possível consultar as edições." else null)
            }
        }
    }

    fun openReleaseEdition(edition: com.stash.core.data.musicbrainz.MusicBrainzEdition) {
        discographyJob?.cancel()
        audioLookupJob?.cancel()
        _discography.update {
            it.copy(selectedEdition = edition, tracks = emptyList(), resolved = emptyMap(),
                unavailable = emptySet(), resolving = null, loading = true, error = null)
        }
        discographyJob = viewModelScope.launch {
            val tracks = musicBrainz.releaseTracks(edition.id)
            if (_discography.value.selectedEdition?.id != edition.id) return@launch
            _discography.update {
                it.copy(loading = false, tracks = tracks.orEmpty(),
                    error = if (tracks == null) "Não foi possível obter as faixas desta edição." else null)
            }
        }
    }

    fun backFullDiscography() {
        discographyJob?.cancel()
        audioLookupJob?.cancel()
        _discography.update { state ->
            when {
                state.selectedEdition != null -> state.copy(
                    selectedEdition = null, tracks = emptyList(), resolved = emptyMap(),
                    unavailable = emptySet(), resolving = null, error = null, loading = false,
                )
                state.selectedGroup != null -> state.copy(
                    selectedGroup = null, editions = emptyList(), error = null, loading = false,
                )
                else -> MusicBrainzDiscoveryState()
            }
        }
    }

    /**
     * Resolve individual album tracks on demand only, without replacing another recording.
     * Album identities stay in MusicBrainz; audio IDs stay in YouTube Music.
     */
    fun useEditionTrack(index: Int, download: Boolean) {
        val snapshot = _discography.value
        val track = snapshot.tracks.getOrNull(index) ?: return
        val edition = snapshot.selectedEdition ?: return
        if (snapshot.resolving != null) return
        audioLookupJob?.cancel()
        audioLookupJob = viewModelScope.launch {
            _discography.update { it.copy(resolving = index, error = null) }
            try {
                val item = snapshot.resolved[index] ?: run {
                    val artist = _uiState.value.hero.name.ifBlank { initialName }
                    val options = ytMusic.searchMusicPage("$artist ${track.title}",
                        com.stash.data.ytmusic.MusicSearchFilter.SONG).items
                    val found = findMusicBrainzTrackAudio(artist, track, options)
                    if (found == null) {
                        _discography.update { it.copy(unavailable = it.unavailable + index) }
                        _userMessages.tryEmit("Não encontramos esta gravação.")
                        return@launch
                    }
                    TrackItem(
                        videoId = found.id, title = track.title, musicSearchSelection = true,
                        artist = artist, durationSeconds = (found.durationMs ?: track.durationMs ?: 0L) / 1000.0,
                        thumbnailUrl = found.artworkUrl,
                        album = edition.title, albumArtist = artist,
                    ).also { matched ->
                        _discography.update { it.copy(resolved = it.resolved + (index to matched), unavailable = it.unavailable - index) }
                    }
                }
                if (edition.id != _discography.value.selectedEdition?.id) return@launch
                if (download) delegate.downloadTrack(item)
                else {
                    when (playerRepository.playExactSearchResult(item)) {
                        com.stash.core.media.StreamRoutingResult.NotAvailable ->
                            _userMessages.tryEmit("Esta gravação está indisponível.")
                        com.stash.core.media.StreamRoutingResult.NoConnectivity ->
                            _userMessages.tryEmit("Sem conexão para reproduzir.")
                        com.stash.core.media.StreamRoutingResult.CellularRefused ->
                            _userMessages.tryEmit("Reprodução por dados móveis desativada.")
                        else -> Unit
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _userMessages.tryEmit("Falha ao consultar a gravação. Tente novamente.")
            } finally {
                if (edition.id == _discography.value.selectedEdition?.id) {
                    _discography.update { it.copy(resolving = null) }
                }
            }
        }
    }

    /**
     * One-shot user-facing messages (snackbars). Uses a [MutableSharedFlow]
     * with a small buffer so rapid emissions during startup aren't dropped
     * when the UI hasn't subscribed yet.
     *
     * The screen merges this with [TrackActionsDelegate.userMessages] so
     * preview/download errors surface through the same snackbar host.
     */
    private val _userMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val userMessages: SharedFlow<String> = _userMessages.asSharedFlow()

    // Add-to-playlist picker: the item awaiting a playlist choice (null = sheet closed).
    private val _playlistSheetItem = MutableStateFlow<TrackItem?>(null)
    val playlistSheetItem: StateFlow<TrackItem?> = _playlistSheetItem.asStateFlow()

    val userPlaylists: StateFlow<List<Playlist>> =
        delegate.userPlaylists.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** youtubeId of the currently-playing track, for the SongRow now-playing indicator. */
    val currentPlayingYoutubeId: StateFlow<String?> =
        playerRepository.playerState
            .map { it.currentTrack?.youtubeId }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)

    /** Online/Offline mode for the profile-header chip. */
    val streamingEnabled: StateFlow<Boolean> =
        streamingPreference.enabled.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), false)

    fun applyStreamingMode(enabled: Boolean) {
        viewModelScope.launch { streamingPreference.setEnabled(enabled) }
    }

    fun onPlayNext(item: TrackItem) = delegate.playNext(item)

    fun onStartRadio(item: TrackItem) = delegate.startRadio(item)
    fun onAddToQueue(item: TrackItem) = delegate.addToQueue(item)
    fun onRequestAddToPlaylist(item: TrackItem) { _playlistSheetItem.value = item }
    fun onDismissPlaylistSheet() { _playlistSheetItem.value = null }
    fun onSaveToPlaylist(playlistId: Long) {
        _playlistSheetItem.value?.let { delegate.addToPlaylist(it, playlistId) }
        _playlistSheetItem.value = null
    }
    fun onCreatePlaylistAndAdd(name: String) {
        _playlistSheetItem.value?.let { delegate.createPlaylistAndAdd(it, name) }
        _playlistSheetItem.value = null
    }

    private var lastPopularIds = emptyList<String>()
    private var appleMetadataJob: Job? = null
    private var appleMetadata: Map<String, AppleAlbumMetadata> = emptyMap()

    /** Both screens read exactly one persistent photo selection by stable browse ID. */
    private fun chosenHeroPhoto(): String? =
        customPhotoUrl?.takeUnless { it == failedCustomPhotoUrl }
            ?: selectedArtistPhotos.get(artistId)?.photoUrl?.takeUnless { it == failedSavedPhotoUrl }
            ?: spotifyPhoto?.imageUrl?.takeUnless { it == failedSavedPhotoUrl }
            ?: nativeAvatarUrl

    private fun updateHeroPhoto() {
        _uiState.update { state ->
            val selection = selectedArtistPhotos.get(artistId)
            val spotifyActive = (customPhotoUrl == null || customPhotoUrl == failedCustomPhotoUrl) &&
                (selection?.origin == ArtistPhotoOrigin.SPOTIFY ||
                    (selection == null && spotifyPhoto != null)) &&
                (selection == null || selection.photoUrl != failedSavedPhotoUrl)
            state.copy(hero = state.hero.copy(
                avatarUrl = chosenHeroPhoto(),
                artworkKind = ArtistIdentityKind.PHOTO,
                spotifyArtistUrl = if (spotifyActive)
                    selection?.spotifyArtistUrl ?: spotifyPhoto?.artistUrl else null,
            ))
        }
    }

    /** Saved portraits remain available. Search only requests a Spotify portrait on explicit restore. */
    private fun maybeLoadPhoto(name: String) {
        if (name.isBlank() || photoJob != null ||
            (customPhotoUrl != null && customPhotoUrl != failedCustomPhotoUrl)) return
        photoJob = viewModelScope.launch {
            val pinned = selectedArtistPhotos.get(artistId)?.spotifyArtistUrl
            val official = if (pinned == null) spotifyArtistLookup.find(name)
                else spotifyArtistLookup.find(name, pinned)
            if (official != null) {
                spotifyPhoto = official
                selectedArtistPhotos.selectSpotify(artistId, official.imageUrl, official.artistUrl)
                failedSavedPhotoUrl = null
                updateHeroPhoto()

                // Matching starts on opening, can finish after Back to Search.
                artistPhotoResolutionFinder.refreshIfNeeded(
                    artistId, name, official.imageUrl,
                )
            } else {
                // Never replace Spotify with Deezer because a token/API failed.
                // On first visit, the native catalog avatar is a neutral
                // placeholder until official Spotify identity can be resolved.
                updateHeroPhoto()
            }
        }
    }

    /** Revert a broken high-res candidate to the ORIGINAL Spotify photo. */
    fun onHeroArtworkLoadFailed(url: String) {
        if (chosenHeroPhoto() != url) return
        when {
            customPhotoUrl == url -> {
                failedCustomPhotoUrl = url
                failedSavedPhotoUrl = url
                updateHeroPhoto()
                _userMessages.tryEmit("Imagem indisponível no momento. Mostrando foto padrão.")
            }
            selectedArtistPhotos.get(artistId)?.photoUrl == url -> {
                selectedArtistPhotos.rejectHighResIfSelected(artistId, url)
                if (selectedArtistPhotos.get(artistId)?.photoUrl == url) {
                    failedSavedPhotoUrl = url
                }
                updateHeroPhoto()
            }
            spotifyPhoto?.imageUrl == url -> {
                failedSavedPhotoUrl = url
                updateHeroPhoto()
            }
        }
    }

    fun setPhotoLink(input: String) {
        if (!artistHeroPhotoStore.saveLink(artistId, input)) {
            _userMessages.tryEmit("Use um link HTTPS válido para uma imagem.")
            return
        }
        customPhotoUrl = input.trim()
        failedCustomPhotoUrl = null
        failedSavedPhotoUrl = null
        selectedArtistPhotos.selectManual(artistId, customPhotoUrl!!)
        updateHeroPhoto()
    }

    fun setLocalPhoto(uri: Uri) {
        viewModelScope.launch {
            try {
                val saved = artistHeroPhotoStore.saveImage(artistId, uri)
                customPhotoUrl = saved
                failedCustomPhotoUrl = null
                failedSavedPhotoUrl = null
                selectedArtistPhotos.selectManual(artistId, saved)
                updateHeroPhoto()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _userMessages.emit("Não foi possível usar a imagem. Escolha outra foto.")
            }
        }
    }

    fun restoreSpotifyPhoto() {
        artistHeroPhotoStore.clear(artistId)
        customPhotoUrl = null
        failedCustomPhotoUrl = null
        failedSavedPhotoUrl = null
        selectedArtistPhotos.restoreAutomatic(artistId)
        updateHeroPhoto()
        photoJob?.cancel()
        photoJob = null
        maybeLoadPhoto(_uiState.value.hero.name)
    }

    /** Apple is preferred for existing album artwork/year, never playback IDs. */
    private fun maybeLoadAppleCatalog(name: String) {
        if (appleMetadataJob != null || name.isBlank()) return
        appleMetadataJob = viewModelScope.launch {
            val found = try {
                val result: Map<String, AppleAlbumMetadata>? = appleAlbumMetadata.find(name)
                result.orEmpty()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyMap()
            }
            if (found.isEmpty()) return@launch
            appleMetadata = found
            _uiState.update { state ->
                state.copy(
                    albums = AppleMusicAlbumMetadataLookup.enrich(state.albums, found),
                    singles = AppleMusicAlbumMetadataLookup.enrich(state.singles, found),
                )
            }
        }
    }

    /**
     * Job running the current [observeCache] subscription. Stored so
     * [retry] can cancel the old subscription before relaunching.
     */
    private var cacheJob: Job? = null

    init {
        // Must happen before any delegate action — the delegate reads
        // `scope()` lazily and throws if invoked before binding.
        delegate.bindToScope(viewModelScope)
        // v194 could permanently store Deezer as FALLBACK. Only a Spotify
        // portrait or user-owned override may be the permanent selection.
        selectedArtistPhotos.clearLegacyFallback(artistId)
        // One-time compatibility bridge for previously saved manual photo links
        // and imported files. Old preferences/files are not deleted or moved.
        if (customPhotoUrl != null) {
            selectedArtistPhotos.selectManual(artistId, customPhotoUrl!!)
        } else if (selectedArtistPhotos.get(artistId)?.origin == ArtistPhotoOrigin.USER) {
            selectedArtistPhotos.restoreAutomatic(artistId)
        }
        updateHeroPhoto()
        if (!fromMusicSearch) maybeLoadPhoto(initialName)

        // Nav-args hero already painted by the MutableStateFlow seed above —
        // this bookend marks the "first-frame" moment so latency verification
        // can diff skeleton → paint against spec §4.1 <50ms hero target.
        PerfLog.d { "ArtistProfile hero first-frame nav-args (name=$initialName)" }
        cacheJob = viewModelScope.launch { observeCache() }
        // High-res matching is owned by a singleton and can finish after
        // the profile leaves foreground; both screens observe this selection.
        viewModelScope.launch {
            selectedArtistPhotos.photos
                .map { it[artistId] }
                .distinctUntilChanged()
                .collect { updateHeroPhoto() }
        }
    }

    /**
     * Subscribes to [ArtistCache.get] for [artistId] and folds each emission
     * into the UI state. Extracted into a suspend function so [retry] can
     * re-run the exact same pipeline after a cold-miss failure without
     * duplicating the body.
     */
    private suspend fun observeCache() {
        val t0 = SystemClock.elapsedRealtime()
        artistCache.get(artistId)
            .catch { t ->
                // Cold miss with no cached fallback — the flow throws and
                // would otherwise crash viewModelScope. Flip to Error and
                // let the screen render a message instead. `flow.catch`
                // intentionally does not swallow CancellationException.
                Log.e(TAG, "cache failure for $artistId", t)
                _uiState.value = _uiState.value.copy(
                    status = ArtistProfileStatus.Error(
                        t.message ?: "Something went wrong.",
                    ),
                )
                _userMessages.emit("Couldn't load artist — tap Retry.")
            }
            .collect { cached ->
                when (cached) {
                    // The YouTube profile alone, painted at once; the enriched
                    // Fresh replaces it a moment later (About section, Qobuz albums).
                    is CachedProfile.Partial -> apply(
                        profile = cached.profile,
                        status = ArtistProfileStatus.Fresh,
                        t0 = t0,
                    )
                    is CachedProfile.Fresh -> apply(
                        profile = cached.profile,
                        status = ArtistProfileStatus.Fresh,
                        t0 = t0,
                    )
                    is CachedProfile.Stale -> {
                        apply(
                            profile = cached.profile,
                            status = ArtistProfileStatus.Stale,
                            t0 = t0,
                        )
                        if (cached.refreshFailed) {
                            _userMessages.emit("Couldn't refresh — showing cached.")
                        }
                    }
                }
            }
    }

    internal suspend fun playlistSongs(id: String) = ytMusic.getPlaylistTracks(id, maxPages = 4)

    private var shelfPlayback: Job? = null

    internal fun playShelfItem(item: TrackItem) {
        shelfPlayback?.cancel()
        shelfPlayback = viewModelScope.launch {
            try {
                when (playerRepository.playExactSearchResult(item)) {
                    is com.stash.core.media.StreamRoutingResult.Item,
                    com.stash.core.media.StreamRoutingResult.Deduped -> Unit
                    com.stash.core.media.StreamRoutingResult.NoConnectivity ->
                        _userMessages.tryEmit("Sem conexão para reproduzir.")
                    else -> _userMessages.tryEmit("Não foi possível reproduzir este item.")
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _userMessages.tryEmit("Não foi possível reproduzir este item.")
            }
        }
    }

    /**
     * Re-runs the cache subscription after a cold-miss failure. The screen
     * calls this from its error-card "Retry" button. Flips status back to
     * [ArtistProfileStatus.Loading] before relaunching so the error card
     * disappears while the new subscription is in flight.
     */
    fun retry() {
        cacheJob?.cancel()
        _uiState.update { it.copy(status = ArtistProfileStatus.Loading) }
        cacheJob = viewModelScope.launch { observeCache() }
    }

    private var popularMoreJob: Job? = null

    /** Five songs at first glance; expand real catalog rows on demand. */
    fun togglePopularExpanded() {
        val current = _uiState.value
        if (current.popularExpanded) {
            _uiState.update { it.copy(popularExpanded = false) }
            return
        }
        _uiState.update { it.copy(popularExpanded = true) }
        val browseId = current.popularBrowseId ?: return
        if (current.popularMoreLoaded || current.popularLoadingMore) return
        popularMoreJob?.cancel()
        popularMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(popularLoadingMore = true) }
            try {
                val more = ytMusic.getArtistPopularMore(browseId)
                if (_uiState.value.popularBrowseId != browseId) return@launch
                if (more == null) {
                    _userMessages.tryEmit("Não foi possível carregar mais músicas.")
                } else {
                    _uiState.update {
                        it.copy(
                            popular = (it.popular + more).distinctBy { song -> song.videoId }.take(30),
                            popularMoreLoaded = true,
                        )
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _userMessages.tryEmit("Não foi possível carregar mais músicas.")
            } finally {
                if (_uiState.value.popularBrowseId == browseId) {
                    _uiState.update { it.copy(popularLoadingMore = false) }
                }
            }
        }
    }

    /**
     * Job running the current background catalog-fill for [playArtist]. Stored
     * so a rapid second tap on the Play Artist button cancels the prior fill
     * before relaunching — prevents addToQueue racing against itself with
     * stale album-cache-hit data.
     */
    private var fillCatalogJob: Job? = null

    /**
     * Start playing this artist. Hybrid strategy:
     *  1. Instant start with the cached popular tracks (immediate setQueue).
     *  2. Background-fill the queue from albums then singles via [albumCache].
     *  3. Stop at [CATALOG_CAP] tracks total (soft cap, ~hours of playback).
     *
     * Double-tap-safe: a second invocation cancels the prior fill job before
     * relaunching. Per spec, no Snackbar — actual playback IS the feedback.
     */
    /**
     * Start an artist radio seeded from this artist. The browseId is already in
     * hand (nav arg), so the generator skips a resolveArtist hop. On a
     * non-Started result (streaming off/offline, or no seed tracks) we surface
     * a one-shot hint instead of a dead tap.
     */
    fun startRadio() {
        viewModelScope.launch {
            val name = _uiState.value.hero.name.ifBlank { initialName }
            val started = playerRepository.startRadio(
                com.stash.core.data.radio.RadioSeed.Artist(name, ytBrowseId = artistId),
            ) is RadioStartResult.Started
            if (!started) _userMessages.emit("Couldn't start a radio from this artist — try again in a moment.")
        }
    }

    fun playArtist() {
        fillCatalogJob?.cancel()
        fillCatalogJob = viewModelScope.launch {
            val state = _uiState.value
            val artistName = state.hero.name
            val seen = mutableSetOf<String>()

            // Popular is always YT-sourced (real videoIds), so keying on
            // videoId is safe here.
            val popularTracks = state.popular
                .filter { seen.add(trackKey(it)) }
                .map { it.toDomainTrack(albumFallback = artistName) }

            if (popularTracks.isEmpty() && state.albums.isEmpty() && state.singles.isEmpty()) {
                _userMessages.emit("No tracks available for this artist")
                return@launch
            }

            var appended = popularTracks.size
            if (popularTracks.isNotEmpty()) {
                playerRepository.setQueue(popularTracks, startIndex = 0)
            }

            val catalog = state.albums + state.singles
            for (album in catalog) {
                if (appended >= CATALOG_CAP) break
                // Route the album fetch by its source — a merged-in Qobuz album
                // (numeric id, source=QOBUZ) would otherwise 404 on the YT path
                // and be silently dropped from Play Artist.
                val detail = runCatching { albumCache.get(album.id, album.source) }
                    .getOrNull() ?: continue
                val remaining = CATALOG_CAP - appended
                val domain = detail.tracks
                    // trackKey, not videoId: Qobuz tracks share blank videoIds,
                    // so a raw-videoId seen-set would drop all but the first.
                    .filter { seen.add(trackKey(it)) }
                    .take(remaining)
                    .map { domainTrackFor(it, album.source, album.title, artistName) }
                if (domain.isEmpty()) continue

                // Qobuz tracks carry no videoId — persist by canonical identity
                // to a real PK so the queue survives resume (same as the album
                // screen's play path). YT tracks keep their synthetic id.
                val albumTracks = if (album.source == AlbumSource.QOBUZ) {
                    domain.map { it.copy(id = musicRepository.ensureTrackPersisted(it)) }
                } else {
                    domain
                }

                if (appended == 0) {
                    playerRepository.setQueue(albumTracks, startIndex = 0)
                } else {
                    playerRepository.addToQueue(albumTracks)
                }
                appended += albumTracks.size
            }
        }
    }

    /** Dedup key for the catalog fill: videoId when present (YT), else a
     *  title|artist identity (Qobuz tracks all carry a blank videoId). */
    private fun trackKey(t: TrackSummary): String =
        t.videoId.ifBlank { "${t.title}|${t.artist}" }

    /** Build a domain [Track] for a catalog track, branching on the album's
     *  source. Qobuz → no videoId, id=0 (a real PK is assigned by
     *  [MusicRepository.ensureTrackPersisted] before queueing); YT → the
     *  existing synthetic-id mapping. */
    private fun domainTrackFor(
        t: TrackSummary,
        source: AlbumSource,
        albumTitle: String,
        artistName: String,
    ): Track = if (source == AlbumSource.QOBUZ) {
        Track(
            id = 0L,
            title = t.title,
            artist = t.artist.ifBlank { artistName },
            album = albumTitle,
            durationMs = (t.durationSeconds * 1000.0).toLong(),
            albumArtUrl = t.thumbnailUrl,
            youtubeId = null,
            source = MusicSource.YOUTUBE,
            isStreamable = true,
        )
    } else {
        t.toDomainTrack(
            albumFallback = artistName,
            albumTitle = albumTitle,
            albumArtist = artistName,
        )
    }

    private fun TrackSummary.toDomainTrack(
        albumFallback: String,
        albumTitle: String = album ?: "",
        albumArtist: String = albumFallback,
    ): Track = Track(
        id = videoId.hashCode().toLong(),
        title = title,
        artist = artist.ifBlank { albumArtist },
        album = albumTitle,
        durationMs = (durationSeconds * 1000.0).toLong(),
        albumArtUrl = thumbnailUrl,
        youtubeId = videoId,
        musicSearchSelection = true,
        source = MusicSource.YOUTUBE,
        isStreamable = true,
    )

    private fun apply(
        profile: ArtistProfile,
        status: ArtistProfileStatus,
        t0: Long,
    ) {
        nativeAvatarUrl = profile.avatarUrl
        val selection = selectedArtistPhotos.get(artistId)
        val spotifyActive = (customPhotoUrl == null || customPhotoUrl == failedCustomPhotoUrl) &&
            (selection?.origin == ArtistPhotoOrigin.SPOTIFY || (selection == null && spotifyPhoto != null)) &&
            selection?.photoUrl != failedSavedPhotoUrl
        _uiState.value = _uiState.value.copy(
            hero = HeroState(
                name = profile.name,
                avatarUrl = chosenHeroPhoto(),
                subscribersText = profile.subscribersText,
                monthlyAudienceText = profile.monthlyAudienceText,
                artworkKind = ArtistIdentityKind.PHOTO,
                spotifyArtistUrl = if (spotifyActive) selection?.spotifyArtistUrl ?: spotifyPhoto?.artistUrl else null,
            ),
            popular = if (_uiState.value.popularMoreLoaded &&
                _uiState.value.hero.name == profile.name) _uiState.value.popular else profile.popular,
            popularBrowseId = profile.popularBrowseId,
            albums = AppleMusicAlbumMetadataLookup.enrich(profile.albums, appleMetadata),
            singles = AppleMusicAlbumMetadataLookup.enrich(profile.singles, appleMetadata),
            related = profile.related,
            extraShelves = profile.extraShelves,
            status = status,
            about = profile.about,
        )
        if (!fromMusicSearch) maybeLoadPhoto(profile.name)
        maybeLoadAppleCatalog(profile.name)
        // Populate download badges locally, including after a stale profile refresh.
        val videoIds = profile.popular.map { it.videoId }
        if (videoIds.isNotEmpty() && videoIds != lastPopularIds) {
            lastPopularIds = videoIds
            viewModelScope.launch { delegate.refreshDownloadedIds(videoIds) }
        }
        PerfLog.d {
            "ArtistProfile paint after ${SystemClock.elapsedRealtime() - t0}ms (status=$status)"
        }
    }

    override fun onCleared() {
        super.onCleared()
        delegate.onOwnerCleared()
    }

    companion object {
        /**
         * Error log tag for cache-failure paths. Latency bookends route
         * through [PerfLog] (tag `Perf`) and do NOT use [TAG].
         */
        private const val TAG = "ArtistProfileVM"

        /**
         * Soft cap on the total tracks the Play Artist hybrid-fill will
         * append. 30 tracks ≈ enough hours of playback for a normal session
         * without over-queuing or burning album-detail network calls on
         * artists with deep discographies.
         */
        private const val CATALOG_CAP = 30
    }
}
