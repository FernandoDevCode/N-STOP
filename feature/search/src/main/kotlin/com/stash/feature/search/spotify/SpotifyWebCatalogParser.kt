package com.stash.feature.search.spotify

import com.stash.feature.search.contract.CatalogIdentity
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchReleaseMetadata
import com.stash.feature.search.contract.SearchResultAction
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.UniversalSearchResult
import org.json.JSONObject
import java.io.IOException

/** Only bounded catalog metadata crosses the origin-restricted WebView message listener. */
internal object SpotifyWebCatalogParser {
    fun parse(root: JSONObject): List<UniversalSearchResult> {
        if (root.has("error")) throw IOException("Spotify catalog unavailable")
        val groups = root.getJSONArray("results")
        val seen = mutableSetOf<String>()
        val out = mutableListOf<UniversalSearchResult>()
        require(groups.length() == 3)
        for (i in 0 until groups.length()) {
            val group = groups.getJSONObject(i)
            val kind = group.getString("kind")
            require(seen.add(kind))
            val type = when (kind) {
                "track" -> SearchResultType.TRACK
                "artist" -> SearchResultType.ARTIST
                "album" -> SearchResultType.ALBUM
                else -> throw IOException("Unknown catalog kind")
            }
            if (group.has("error")) throw IOException("Spotify catalog request failed")
            val rows = group.getJSONArray("rows")
            require(rows.length() <= 10)
            for (rank in 0 until rows.length()) {
                val row = rows.getJSONObject(rank)
                val id = row.getString("id")
                require(SpotifyWebConfig.isSpotifyId(id))
                require(row.getString("uri") == "spotify:$kind:$id")
                val title = row.getString("title").trim()
                require(title.isNotEmpty() && title.length <= 500)
                val credits = row.optJSONArray("artists")
                val artists = if (credits == null) emptyList() else (0 until credits.length().coerceAtMost(20))
                    .mapNotNull { index -> credits.optString(index).trim().takeIf { it.isNotEmpty() && it.length <= 300 } }
                val duration = row.optLong("durationMs", -1).takeIf { it > 0 }
                val album = row.optString("album").takeIf { !row.isNull("album") && it.isNotBlank() }
                if (type == SearchResultType.TRACK) require(duration != null && artists.isNotEmpty() && album != null)
                val art = row.optString("artworkUrl").takeIf {
                    !row.isNull("artworkUrl") && it.matches(Regex("https://i\\.scdn\\.co/image/[A-Za-z0-9]+"))
                }
                out += UniversalSearchResult(
                    identity = CatalogIdentity(CatalogSource.SPOTIFY, id, "spotify:$kind:$id"),
                    type = type,
                    title = title,
                    subtitle = artists.joinToString(", ").takeIf(String::isNotBlank),
                    artworkUrl = art,
                    durationMs = duration,
                    providerRank = rank,
                    // Keep provider order within categories. Reserve a small score band for exact local likes.
                    rankingScore = 0.9 / (rank + 1.0) * if (type == SearchResultType.TRACK) 1.0 else 0.95,
                    supportedActions = if (type == SearchResultType.TRACK) setOf(SearchResultAction.PLAY)
                        else setOf(SearchResultAction.NAVIGATE),
                    release = album?.let { SearchReleaseMetadata(it) },
                    artistNames = artists,
                )
            }
        }
        return out.distinctBy(UniversalSearchResult::stableKey)
    }
}
