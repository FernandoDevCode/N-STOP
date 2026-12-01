package com.stash.feature.search.spotify

import com.stash.feature.search.contract.CatalogIdentity
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchReleaseMetadata
import com.stash.feature.search.contract.SearchResultAction
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.UniversalSearchResult
import org.json.JSONObject
import java.io.IOException

/** Only bounded catalog metadata crosses the origin-restricted message listener. */
internal object SpotifyWebCatalogParser {
    fun parse(root: JSONObject): List<UniversalSearchResult> {
        if (root.has("error")) throw IOException("Spotify catalog unavailable")
        val groups = root.getJSONArray("results")
        require(groups.length() in 3..4)
        val topRanks = mutableMapOf<String, Int>()
        val seen = mutableSetOf<String>()
        for (i in 0 until groups.length()) {
            val group = groups.getJSONObject(i)
            if (group.getString("kind") != "top") continue
            require(seen.add("top"))
            if (group.has("error")) continue
            val rows = group.getJSONArray("rows")
            require(rows.length() <= 20)
            for (j in 0 until rows.length()) {
                val row = rows.getJSONObject(j)
                val uri = row.getString("uri")
                val rank = row.getInt("position")
                require(uri.matches(Regex("spotify:(track|artist|album):[A-Za-z0-9]{22}")) && rank in 0..19)
                topRanks.putIfAbsent(uri, rank)
            }
        }
        val out = mutableListOf<UniversalSearchResult>()
        for (i in 0 until groups.length()) {
            val group = groups.getJSONObject(i)
            val kind = group.getString("kind")
            if (kind == "top") continue
            require(seen.add(kind))
            val type = when (kind) {
                "track" -> SearchResultType.TRACK
                "artist" -> SearchResultType.ARTIST
                "album" -> SearchResultType.ALBUM
                else -> throw IOException("Unknown catalog kind")
            }
            if (group.has("error")) throw IOException("Spotify category request failed")
            val rows = group.getJSONArray("rows")
            require(rows.length() <= 10)
            for (rank in 0 until rows.length()) {
                val row = rows.getJSONObject(rank)
                val id = row.getString("id")
                require(SpotifyWebConfig.isSpotifyId(id))
                val uri = "spotify:$kind:$id"
                require(row.getString("uri") == uri)
                val title = row.getString("title").trim()
                require(title.isNotEmpty() && title.length <= 500)
                val credits = row.optJSONArray("artists")
                val artists = if (credits == null) emptyList() else (0 until credits.length().coerceAtMost(20))
                    .mapNotNull { index -> credits.optString(index).trim().takeIf { it.isNotEmpty() && it.length <= 300 } }
                val ids = row.optJSONArray("artistIds")
                val artistIds = if (ids == null) emptyList() else (0 until ids.length().coerceAtMost(20))
                    .map { ids.optString(it) }.filter(SpotifyWebConfig::isSpotifyId)
                val duration = row.optLong("durationMs", -1).takeIf { it > 0 }
                val album = row.optString("album").takeIf { !row.isNull("album") && it.isNotBlank() }
                if (type == SearchResultType.TRACK) require(duration != null && artists.isNotEmpty() && album != null)
                val art = row.optString("artworkUrl").takeIf {
                    !row.isNull("artworkUrl") && it.matches(Regex("https://i\\.scdn\\.co/image/[A-Za-z0-9]+"))
                }
                val topRank = topRanks[uri]
                val releaseType = row.optString("releaseType").takeIf { it in setOf("album","single","compilation","ep") }
                val year = row.optString("releaseYear").takeIf { it.matches(Regex("[0-9]{4}")) }
                val explicit = row.opt("explicit") as? Boolean
                out += UniversalSearchResult(
                    identity = CatalogIdentity(CatalogSource.SPOTIFY, id, uri),
                    type = type,
                    title = title,
                    subtitle = artists.joinToString(", ").takeIf(String::isNotBlank),
                    artworkUrl = art,
                    durationMs = duration,
                    isExplicit = explicit == true,
                    explicitKnown = explicit != null,
                    providerRank = rank,
                    rankingScore = if (topRank != null) 1.0 - topRank / 40.0 else 0.4 / (rank + 1.0),
                    supportedActions = if (type == SearchResultType.TRACK) setOf(SearchResultAction.PLAY)
                        else setOf(SearchResultAction.NAVIGATE),
                    release = album?.let { SearchReleaseMetadata(it, year, releaseType) },
                    artistNames = artists,
                    artistIds = artistIds,
                    topRank = topRank,
                )
            }
        }
        require(seen.containsAll(listOf("track","artist","album")))
        return out.distinctBy(UniversalSearchResult::stableKey)
    }
}
