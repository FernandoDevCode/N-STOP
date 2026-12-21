package com.stash.feature.home

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stash.core.data.radio.RadioSeed
import com.stash.core.ui.components.bottomChromePadding
import com.stash.core.ui.visual.*
import com.stash.data.ytmusic.model.AlbumSummary
import com.stash.data.ytmusic.model.ArtistSummary

internal data class DiscoveryLabels(
    val releases: String = "Lançamentos para você",
    val albums: String = "Álbuns para explorar",
    val recommendations: String = "Descobertas para você",
    val related: String = "Artistas relacionados",
    val savedArtists: String = "Artistas da sua biblioteca",
    val artistRadio: String = "Rádio de artista",
    val songRadio: String = "Rádio de música",
    val stations: String = "Suas estações",
    val mixes: String = "Seus mixes",
    val moods: String = "Redescobrir",
    val forYou: String = "Para você",
    val emptyExplore: String = "Salve músicas para personalizar suas descobertas.",
    val emptyRadio: String = "Salve músicas para iniciar uma rádio a partir delas.",
    val emptyAction: String = "Buscar músicas",
    val building: String = "Preparando…",
    val emptyMix: String = "Mix vazio",
)

internal fun HomeUiState.discoveryPresentation(
    radio: Boolean,
    seeds: LibraryDiscoverySeeds = LibraryDiscoverySeeds(),
    weekly: SonoraWeeklyDiscovery = SonoraWeeklyDiscovery(),
    labels: DiscoveryLabels = DiscoveryLabels(),
): VisualScreenState {
    fun mixes(id: String, title: String, values: List<HomeMix>) = VisualSection(id, title,
        values.map { VisualCard("mix:${it.id}", it.title, when (it.buildState) {
            com.stash.core.data.mix.MixBuildState.BUILDING -> labels.building
            com.stash.core.data.mix.MixBuildState.EMPTY -> labels.emptyMix
            else -> ""
        }, it.artUrl) })
    fun albums(id: String, title: String, values: List<AlbumSummary>) = VisualSection(id, title,
        values.distinctBy { it.id }.map { VisualCard("album:${it.id}", it.title, it.artist, it.thumbnailUrl) })
    val recommendations = (weekly.current + weekly.forgotten + weekly.libraryRecommendations).distinctBy { it.videoId }
    val rails = if (radio) listOf(
        VisualSection("artist-radio", labels.artistRadio, seeds.artists.map {
            VisualCard("radio-artist:${it.id}", it.artist, labels.artistRadio, it.albumArtUrl)
        }),
        VisualSection("song-radio", labels.songRadio, seeds.songs.map {
            VisualCard("radio-song:${it.id}", it.title, it.artist, it.albumArtUrl)
        }),
        mixes("radio", labels.stations, radios),
        mixes("again", labels.forYou, madeForYou),
    ) else listOf(
        albums("releases", labels.releases, weekly.releases),
        VisualSection("recommendations", labels.recommendations, recommendations.map {
            VisualCard("song:${it.videoId}", it.title, it.artist, it.thumbnailUrl)
        }),
        VisualSection("related", labels.related, weekly.relatedArtists.distinctBy { it.id }.map {
            VisualCard("artist:${it.id}", it.name, "", it.avatarUrl)
        }),
        albums("albums", labels.albums, weekly.albumsToExplore.filterNot { candidate ->
            weekly.releases.any { it.id == candidate.id }
        }),
        mixes("again", labels.forYou, madeForYou),
        mixes("mood", labels.moods, moodDecades),
        mixes("mine", labels.mixes, yourMixes),
        VisualSection("saved-artists", labels.savedArtists, seeds.artists.map {
            VisualCard("saved-artist:${it.id}", it.artist, "", it.albumArtUrl)
        }),
    ).let { sections ->
        // Keep actual recommendations first; show the local artist shortcuts
        // only if discovery has no content yet. They are not recommendations.
        if (sections.dropLast(1).any { it.cards.isNotEmpty() }) sections.dropLast(1) else sections
    }
    val empty = rails.all { it.cards.isEmpty() }
    return VisualScreenState(page = if (radio) VisualPage.Radio else VisualPage.Explore,
        sections = rails,
        status = when { !empty -> VisualStatus.Content; isLoading -> VisualStatus.Loading; else -> VisualStatus.Empty },
        message = if (radio) labels.emptyRadio else labels.emptyExplore,
        emptyAction = labels.emptyAction)
}

@Composable
private fun discoveryLabels() = DiscoveryLabels(
    releases = stringResource(R.string.sonora_discovery_releases),
    albums = stringResource(R.string.sonora_discovery_albums),
    recommendations = stringResource(R.string.sonora_discovery_recommendations),
    related = stringResource(R.string.sonora_discovery_related),
    savedArtists = stringResource(R.string.sonora_discovery_saved_artists),
    artistRadio = stringResource(R.string.sonora_radio_artist),
    songRadio = stringResource(R.string.sonora_radio_song),
    stations = stringResource(R.string.sonora_radio_stations),
    mixes = stringResource(R.string.sonora_discovery_mixes),
    moods = stringResource(R.string.sonora_discovery_moods),
    forYou = stringResource(R.string.sonora_discovery_for_you),
    emptyExplore = stringResource(R.string.sonora_discovery_empty),
    emptyRadio = stringResource(R.string.sonora_radio_empty),
    emptyAction = stringResource(R.string.sonora_discovery_search),
    building = stringResource(R.string.sonora_discovery_building),
    emptyMix = stringResource(R.string.sonora_discovery_empty_mix),
)

@Composable
fun NonstopExploreScreen(onOpenAlbum: (AlbumSummary) -> Unit, onOpenMix: (Long) -> Unit,
    onSettings: () -> Unit = {}, onSearch: () -> Unit = onSettings,
    onOpenArtist: (ArtistSummary) -> Unit = {}, onOpenSavedArtist: (String) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val seeds by viewModel.librarySeeds.collectAsStateWithLifecycle()
    val weekly by viewModel.weeklyDiscovery.collectAsStateWithLifecycle()
    val local = seeds ?: LibraryDiscoverySeeds()
    VisualScreen(state.discoveryPresentation(false, local, weekly, discoveryLabels()), VisualActions(
        onSettings = onSettings, onEmpty = onSearch,
        onCard = { key -> when {
            key.startsWith("mix:") -> key.substringAfter(':').toLongOrNull()?.let(onOpenMix)
            key.startsWith("album:") -> (weekly.releases + weekly.albumsToExplore)
                .firstOrNull { it.id == key.substringAfter(':') }?.let(onOpenAlbum)
            key.startsWith("artist:") -> weekly.relatedArtists.firstOrNull { it.id == key.substringAfter(':') }?.let(onOpenArtist)
            key.startsWith("saved-artist:") -> local.artists.firstOrNull { it.id.toString() == key.substringAfter(':') }
                ?.let { onOpenSavedArtist(it.artist) }
            key.startsWith("song:") -> (weekly.current + weekly.forgotten + weekly.libraryRecommendations)
                .firstOrNull { it.videoId == key.substringAfter(':') }?.let(viewModel::playWeeklyDiscovery)
            else -> Unit
        } }), Modifier.padding(bottom = bottomChromePadding(0.dp)))
}

internal fun LibraryDiscoverySeeds.radioSeedFor(key: String): RadioSeed? {
    val id = key.substringAfter(':').toLongOrNull() ?: return null
    return when {
        key.startsWith("radio-artist:") -> artists.firstOrNull { it.id == id }?.let { RadioSeed.Artist(it.artist) }
        key.startsWith("radio-song:") -> songs.firstOrNull { it.id == id }?.let {
            RadioSeed.Song(it.title, it.artist, it.youtubeId?.takeIf(com.stash.core.model.YouTubeVideoId::isValid))
        }
        else -> null
    }
}

@Composable
fun NonstopRadioScreen(onOpenMix: (Long) -> Unit, onSettings: () -> Unit = {},
    onSearch: () -> Unit = onSettings, viewModel: HomeViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val seeds by viewModel.librarySeeds.collectAsStateWithLifecycle()
    val starting by viewModel.radioStarting.collectAsStateWithLifecycle()
    val local = seeds ?: LibraryDiscoverySeeds()
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.userMessages.collect { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    Box(Modifier.fillMaxSize()) {
        VisualScreen(state.discoveryPresentation(true, local, labels = discoveryLabels()),
            VisualActions(onSettings = onSettings, onEmpty = onSearch, onCard = { key ->
                if (key.startsWith("mix:")) key.substringAfter(':').toLongOrNull()?.let(onOpenMix)
                else if (!starting) local.radioSeedFor(key)?.let(viewModel::startLibraryRadio)
            }), Modifier.padding(bottom = bottomChromePadding(0.dp)))
        if (starting) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
    }
}
