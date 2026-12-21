package com.sonora.music

import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.stash.feature.search.contract.AudioIdentity
import com.stash.feature.search.contract.CatalogIdentity
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchReleaseMetadata
import com.stash.feature.search.contract.SearchResultAction
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.SourceSearchState
import com.stash.feature.search.contract.UniversalSearchResult
import com.stash.feature.search.contract.UniversalSearchUiState

/** One presentation snapshot. Keep the original native objects, including endpoint parameters. */
class MusicSearchRows private constructor(
    val state: UniversalSearchUiState,
    private val originals: Map<String, YTItem>,
) {
    fun original(row: UniversalSearchResult): YTItem? =
        if (row.identity.source == CatalogSource.YOUTUBE_MUSIC && state.orderedResults.any { it === row })
            originals[row.stableKey] else null

    companion object {
        fun from(query: String, generation: Long, page: MusicPage): MusicSearchRows {
            require(query.isNotBlank())
            val items = linkedMapOf<String, YTItem>()
            val rows = buildList {
                for (item in page.items) {
                    val row = item.row(size) ?: continue
                    if (items.putIfAbsent(row.stableKey, item) == null) add(row)
                }
            }
            val source = if (rows.isEmpty()) SourceSearchState.Empty(query) else SourceSearchState.Data(query, rows)
            val ui = UniversalSearchUiState(
                query = query,
                generation = generation,
                orderedResults = rows,
                sourceStates = UniversalSearchUiState().sourceStates + (CatalogSource.YOUTUBE_MUSIC to source),
            )
            return MusicSearchRows(ui, items)
        }
    }
}

private fun YTItem.row(rank: Int): UniversalSearchResult? {
    if (!isMusicResult() || id.isBlank() || title.isBlank()) return null
    val song = this as? SongItem
    val record = this as? AlbumItem
    val credits = song?.artists ?: record?.artists.orEmpty()
    val type = when (this) {
        is SongItem -> SearchResultType.TRACK
        is AlbumItem -> SearchResultType.ALBUM
        is ArtistItem -> SearchResultType.ARTIST
        else -> return null
    }
    val explicit = song?.isExplicit ?: record?.isExplicit ?: false
    return UniversalSearchResult(
        identity = CatalogIdentity(CatalogSource.YOUTUBE_MUSIC, id),
        audioIdentity = song?.takeUnless { it.isUnavailable }?.let { AudioIdentity("youtube", it.id) },
        type = type,
        title = title,
        subtitle = credits.joinToString(", ") { it.name }.takeIf { it.isNotBlank() },
        artworkUrl = thumbnail?.takeIf { it.isNotBlank() },
        durationMs = song?.duration?.takeIf { it in 0..Long.MAX_VALUE / 1000 }?.times(1000L),
        isExplicit = explicit,
        explicitKnown = explicit,
        providerRank = rank,
        rankingScore = 1.0 / (rank + 1),
        supportedActions = when {
            song == null -> setOf(SearchResultAction.NAVIGATE)
            song.isUnavailable -> emptySet()
            else -> setOf(SearchResultAction.PLAY)
        },
        artistIds = credits.mapNotNull { it.id },
        artistNames = credits.map { it.name },
        release = song?.album?.name?.let { SearchReleaseMetadata(it, song.year?.toString()) }
            ?: record?.let { SearchReleaseMetadata(it.title, it.year, it.type) },
    )
}

fun SonoraMusic.playSelection(snapshot: MusicSearchRows, row: UniversalSearchResult): Boolean {
    val song = snapshot.original(row) as? SongItem ?: return false
    if (!row.supports(SearchResultAction.PLAY)) return false
    play(song)
    return true
}
