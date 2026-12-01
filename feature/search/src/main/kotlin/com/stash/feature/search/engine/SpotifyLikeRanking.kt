package com.stash.feature.search.engine

import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.UniversalSearchResult

/**
 * A like is evidence only for the exact catalog identity and an exact textual
 * intent. Never inject a local approximation, change an ID or infer its audio.
 */
internal fun prioritizeExactSpotifyLikes(
    query: String,
    results: List<UniversalSearchResult>,
    likedUris: Set<String>,
): List<UniversalSearchResult> {
    if (likedUris.isEmpty()) return results
    val intent = searchTextKey(query)
    if (intent.isBlank()) return results
    return results.map { item ->
        if (item.identity.source != CatalogSource.SPOTIFY || item.type != SearchResultType.TRACK ||
            item.identity.catalogUri !in likedUris) return@map item
        val title = searchTextKey(item.title)
        val exact = intent == title || item.artistNames.any { artist ->
            intent == searchTextKey(item.title + " " + artist) ||
                intent == searchTextKey(artist + " " + item.title)
        }
        if (exact) item.copy(rankingScore = 1.0) else item
    }
}
