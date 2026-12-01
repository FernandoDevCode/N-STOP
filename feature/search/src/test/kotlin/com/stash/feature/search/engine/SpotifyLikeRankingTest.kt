package com.stash.feature.search.engine

import com.stash.feature.search.contract.CatalogIdentity
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.UniversalSearchResult
import org.junit.Assert.assertEquals
import org.junit.Test

class SpotifyLikeRankingTest {
    private fun song(id: String, title: String, artist: String, rank: Int) = UniversalSearchResult(
        identity = CatalogIdentity(CatalogSource.SPOTIFY, id, "spotify:track:$id"),
        type = SearchResultType.TRACK, title = title, subtitle = artist, artistNames = listOf(artist),
        providerRank = rank, rankingScore = 0.9 / (rank + 1),
    )

    @Test fun boostsOnlyLikedExactIntentWithoutChangingIdentity() {
        val other = song("other", "Plastic Love", "Cover", 0)
        val liked = song("liked", "Plastic Love", "Mariya Takeuchi", 1)
        val unrelated = song("unrelated", "Time", "Pink Floyd", 2)
        val input = listOf(other, liked, unrelated)
        val results = prioritizeExactSpotifyLikes("Plastic Love", input,
            setOf("spotify:track:liked", "spotify:track:unrelated"))
        assertEquals(input.map { it.identity }, results.map { it.identity })
        assertEquals(1.0, results[1].rankingScore, 0.0)
        assertEquals(other, results[0])
        assertEquals(unrelated, results[2])
    }

    @Test fun noLikeOrDifferentIntentDoesNotReorderProvider() {
        val track = song("liked", "Plastic Love", "Mariya Takeuchi", 1)
        assertEquals(listOf(track), prioritizeExactSpotifyLikes("Time", listOf(track), setOf("spotify:track:liked")))
        assertEquals(listOf(track), prioritizeExactSpotifyLikes("Plastic Love", listOf(track), emptySet()))
    }
}
