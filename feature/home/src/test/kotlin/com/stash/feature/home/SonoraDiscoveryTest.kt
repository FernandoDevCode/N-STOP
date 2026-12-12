package com.stash.feature.home

import com.stash.core.model.MusicSource
import com.stash.core.ui.visual.VisualPage
import com.stash.core.ui.visual.VisualStatus
import org.junit.Assert.*
import org.junit.Test

class SonoraDiscoveryTest {
    @Test fun emptyLibraryDoesNotSeedDemoRadios() {
        val state = HomeUiState(isLoading = false).discoveryPresentation(true)
        assertEquals(VisualPage.Radio, state.page)
        assertEquals(VisualStatus.Empty, state.status)
        assertTrue(state.sections.all { it.cards.isEmpty() })
    }
    @Test fun realMixIdentityAndArtworkReachTheRadio() {
        val mix = HomeMix(987, "Minha estação", "https://example.invalid/art", MusicSource.SPOTIFY)
        val state = HomeUiState(isLoading = false, radios = listOf(mix)).discoveryPresentation(true)
        val card = state.sections.first { it.id == "radio" }.cards.single()
        assertEquals("mix:987", card.id)
        assertEquals(mix.artUrl, card.artwork)
        assertEquals(mix.title, card.title)
        assertEquals(VisualStatus.Content, state.status)
    }
    @Test fun loadingAndDisabledProviderAreRepresentedWithoutFakeContent() {
        val state = HomeUiState(qobuzDiscoveryEnabled = false).discoveryPresentation(false)
        assertEquals(VisualStatus.Loading, state.status)
        assertTrue(state.filters.isEmpty())
        assertTrue(state.sections.all { it.cards.isEmpty() })
    }

    @Test fun importedMusicProvidesRealRadioSeedsWithoutAccountOrHistory() {
        val track = com.stash.core.model.Track(id = 42L, title = "Saved song", artist = "Saved artist",
            youtubeId = "abcdefghijk", source = MusicSource.SPOTIFY, savedInCollection = true)
        val seeds = libraryDiscoverySeeds(listOf(track))
        val radio = HomeUiState(isLoading = false).discoveryPresentation(true, seeds)
        assertEquals(VisualStatus.Content, radio.status)
        assertEquals("radio-artist:42", radio.sections[0].cards.single().id)
        assertEquals(com.stash.core.data.radio.RadioSeed.Artist("Saved artist"), seeds.radioSeedFor("radio-artist:42"))
        assertEquals(com.stash.core.data.radio.RadioSeed.Song("Saved song", "Saved artist", "abcdefghijk"),
            seeds.radioSeedFor("radio-song:42"))
        assertNull(seeds.radioSeedFor("radio-song:999"))
        assertNull(seeds.radioSeedFor("mix:42"))
        assertEquals(0, track.playCount)
    }

    @Test fun exploreDoesNotCallSavedArtistsRecommendations() {
        val seeds = libraryDiscoverySeeds(listOf(com.stash.core.model.Track(id = 42L, title = "Saved song", artist = "Saved artist")))
        val fallback = HomeUiState(isLoading = false).discoveryPresentation(false, seeds)
        assertEquals(VisualStatus.Content, fallback.status)
        assertEquals("saved-artist:42", fallback.sections.last().cards.single().id)
        val weekly = SonoraWeeklyDiscovery(
            relatedArtists = listOf(com.stash.data.ytmusic.model.ArtistSummary("UCrelated", "Related", null)),
            albumsToExplore = listOf(com.stash.data.ytmusic.model.AlbumSummary("album", "An album", "Saved artist", null, "2024")),
        )
        val discovery = HomeUiState(isLoading = false).discoveryPresentation(false, seeds, weekly)
        assertTrue(discovery.sections.first { it.id == "releases" }.cards.isEmpty())
        assertEquals("artist:UCrelated", discovery.sections.first { it.id == "related" }.cards.single().id)
        assertEquals("album:album", discovery.sections.first { it.id == "albums" }.cards.single().id)
        assertFalse(discovery.sections.any { it.id == "saved-artists" })
    }

    @Test fun seedSelectionIsBoundedAndDistinct() {
        val tracks = (1L..30L).map { com.stash.core.model.Track(id = it, title = "Song $it",
            artist = "Artist ${it % 15}", dateAdded = it) }
        val seeds = libraryDiscoverySeeds(tracks)
        assertEquals(12, seeds.artists.size)
        assertEquals(12, seeds.songs.size)
        assertEquals(12, seeds.songs.map { it.artist }.distinct().size)
    }
}
