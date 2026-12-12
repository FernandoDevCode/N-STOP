package com.stash.feature.home

import com.google.common.truth.Truth.assertThat
import com.stash.core.data.prefs.HomeSection
import org.junit.Test

class HomeUiStateTest {
    @Test fun `defaults are discovery-shaped`() {
        val s = HomeUiState()
        assertThat(s.hero).isNull()
        assertThat(s.isColdStart).isTrue()
        assertThat(s.isLoading).isTrue()
    }

    @Test fun `Home leaves Community out before the preference loads`() {
        assertThat(HomeUiState().sections).doesNotContain(HomeSection.COMMUNITY)
    }
    @Test fun `cold start is false once a hero exists`() {
        val s = HomeUiState(
            hero = DiscoverHeroState("Discover", "30 tracks", null, 7L),
            isLoading = false,
        )
        assertThat(s.isColdStart).isFalse()
    }

    // -- The "Personalize your Home" card only belongs to an empty Home ------------

    @Test fun `an empty home shows the cold-start card`() {
        assertThat(HomeUiState().showColdStartCard).isTrue()
    }

    /** Daily Discover not built yet, but forty synced mixes on the rails: the rails lead. */
    @Test fun `a rail with content hides the card even with no hero`() {
        val s = HomeUiState(madeForYou = listOf(mix(1L, "Release Radar")))
        assertThat(s.hero).isNull()
        assertThat(s.showColdStartCard).isFalse()
    }

    @Test fun `a hero hides the card`() {
        val s = HomeUiState(hero = DiscoverHeroState("Discover", "30 tracks", null, 7L))
        assertThat(s.showColdStartCard).isFalse()
    }

    @Test fun `a liked songs card is content too`() {
        val s = HomeUiState(likedCard = LikedCardState(trackCount = 1229))
        assertThat(s.showColdStartCard).isFalse()
    }

    @Test fun `catalog content hides personalization without a personal library`() {
        val album = com.stash.data.ytmusic.model.AlbumSummary(
            id = "catalog", title = "Album", artist = "Artist", thumbnailUrl = null,
            year = null, source = com.stash.data.ytmusic.model.AlbumSource.QOBUZ,
        )
        assertThat(HomeUiState(newReleases = listOf(album)).showColdStartCard).isFalse()
        assertThat(HomeUiState(topAlbums = listOf(album)).showColdStartCard).isFalse()
    }

    @Test fun `real preparation replaces personalization`() {
        assertThat(HomeUiState(heroBuilding = true).showColdStartCard).isFalse()
        assertThat(HomeUiState(heroBuilding = true).hasDiscoverySpotlight(false)).isTrue()
    }

    @Test fun `empty and loading homes reserve no spotlight`() {
        assertThat(HomeUiState().hasDiscoverySpotlight(false)).isFalse()
        assertThat(HomeUiState(isLoading = false).hasDiscoverySpotlight(false)).isFalse()
    }

    @Test fun `minimize removes only daily discovery and preserves mix pages`() {
        val state = HomeUiState(hero = DiscoverHeroState("Discover", "30 tracks", null, 7L))
        assertThat(state.hasDiscoverySpotlight(false)).isTrue()
        assertThat(state.hasDiscoverySpotlight(true)).isFalse()
        assertThat(state.copy(yourMixes = listOf(mix(2L, "Mix"))).hasDiscoverySpotlight(true)).isTrue()
    }

    @Test fun `local fallback never overrides pins or hidden sections`() {
        val state = HomeUiState(isLoading = false, hasLibraryContent = true,
            libraryPlaylists = listOf(mix(9L, "Saved")))
        assertThat(state.displayedPlaylists.map { it.id }).containsExactly(9L)
        assertThat(state.showColdStartCard).isFalse()
        assertThat(state.copy(yourPlaylists = listOf(mix(4L, "Pinned")))
            .displayedPlaylists.map { it.id }).containsExactly(4L)
        val hidden = state.copy(sections = emptyList())
        assertThat(hidden.fallbackPlaylists).isEmpty()
        assertThat(hidden.showColdStartCard).isFalse()
        assertThat(hidden.showLibraryReadyCard).isTrue()
        assertThat(state.copy(madeForYou = listOf(mix(7L, "Mix"))).fallbackPlaylists).isEmpty()
    }

    private fun mix(id: Long, title: String) = HomeMix(
        id = id, title = title, artUrl = null, source = com.stash.core.model.MusicSource.SPOTIFY,
    )
}
