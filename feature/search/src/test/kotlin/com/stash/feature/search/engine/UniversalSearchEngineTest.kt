package com.stash.feature.search.engine

import com.google.common.truth.Truth.assertThat
import com.stash.feature.search.contract.CatalogIdentity
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.SearchSourceSelection
import com.stash.feature.search.contract.SourceSearchState
import com.stash.feature.search.contract.UnavailableReason
import com.stash.feature.search.contract.UniversalSearchResult
import org.junit.Test

class UniversalSearchEngineTest {
    @Test
    fun spotifyTopAndCategoryRanksStayIndependentOfWebScores() {
        val top = result(CatalogSource.SPOTIFY, "album", 0.2, 9, SearchResultType.ALBUM).copy(topRank = 0)
        val other = result(CatalogSource.SPOTIFY, "single", 0.5, 0, SearchResultType.ALBUM)
        val videos = (0..2).map { result(CatalogSource.YOUTUBE, "video$it", 1.0, it) }
        val state = UniversalSearchEngine.aggregate(
            QUERY, SearchSourceSelection(spotifyPrimary = true),
            mapOf(CatalogSource.SPOTIFY to data(other, top), CatalogSource.YOUTUBE to data(*videos.toTypedArray())),
        )
        assertThat(state.orderedResults).containsExactlyElementsIn(listOf(top, other) + videos).inOrder()
        assertThat((state.sourceStates[CatalogSource.SPOTIFY] as SourceSearchState.Data).items)
            .containsExactly(other, top).inOrder()
    }

    @Test
    fun aggregate_interleavesProviderDataIntoOneList() {
        val music = result(CatalogSource.YOUTUBE_MUSIC, "ytm-track", score = 0.82)
        val youtube = result(CatalogSource.YOUTUBE, "youtube-video", score = 0.91)

        val state = aggregate(
            states = mapOf(
                CatalogSource.YOUTUBE_MUSIC to data(music),
                CatalogSource.YOUTUBE to data(youtube),
            ),
        )

        assertThat(state.orderedResults).containsExactly(youtube, music).inOrder()
        assertThat(state.sourceStates[CatalogSource.SPOTIFY])
            .isEqualTo(SourceSearchState.Idle)
    }

    @Test
    fun ordering_usesScoreRankSourceThenStableKey() {
        val lowerScore = result(CatalogSource.YOUTUBE_MUSIC, "lower", score = 0.7, rank = 0)
        val higherRank = result(CatalogSource.YOUTUBE, "higher-rank", score = 0.8, rank = 2)
        val musicZ = result(CatalogSource.YOUTUBE_MUSIC, "z", score = 0.8, rank = 1)
        val musicA = result(CatalogSource.YOUTUBE_MUSIC, "a", score = 0.8, rank = 1)
        val youtube = result(CatalogSource.YOUTUBE, "a", score = 0.8, rank = 1)

        val state = aggregate(
            enabled = CatalogSource.entries.toSet(),
            states = mapOf(
                CatalogSource.YOUTUBE_MUSIC to data(lowerScore, musicZ, musicA),
                CatalogSource.YOUTUBE to data(higherRank, youtube),
            ),
        )

        assertThat(state.orderedResults).containsExactly(
            youtube,
            musicA,
            musicZ,
            higherRank,
            lowerScore,
        ).inOrder()
    }

    @Test
    fun deduplication_removesOnlySameSourceTypeAndCatalogId() {
        val first = result(CatalogSource.YOUTUBE, "same", title = "First")
        val repeatedIdentity = result(CatalogSource.YOUTUBE, "same", title = "Duplicate")
        val differentType = result(
            CatalogSource.YOUTUBE,
            "same",
            type = SearchResultType.TRACK,
            title = "Track identity",
        )
        val differentSource = result(CatalogSource.YOUTUBE_MUSIC, "same", title = "YouTube Music identity")

        val state = aggregate(
            states = mapOf(
                CatalogSource.YOUTUBE_MUSIC to data(differentSource),
                CatalogSource.YOUTUBE to data(first, repeatedIdentity, differentType),
            ),
        )

        assertThat(state.orderedResults)
            .containsExactly(differentSource, first, differentType)
    }

    @Test
    fun partialFailure_preservesSuccessfulProviderResults() {
        val youtube = result(CatalogSource.YOUTUBE, "video")

        val state = aggregate(
            states = mapOf(
                CatalogSource.YOUTUBE_MUSIC to SourceSearchState.Unavailable(
                    QUERY,
                    UnavailableReason.AUTHENTICATION_REQUIRED,
                ),
                CatalogSource.YOUTUBE to data(youtube),
            ),
        )

        assertThat(state.orderedResults).containsExactly(youtube)
        assertThat(state.hasPartialSuccess).isTrue()
    }

    @Test
    fun disabledSource_neverPublishesItsStateOrResults() {
        // Spotify is no longer an active search source, even for a legacy pinned selection.
        val disabled = result(CatalogSource.SPOTIFY, "disabled")

        val state = aggregate(
            enabled = setOf(CatalogSource.SPOTIFY),
            states = mapOf(CatalogSource.SPOTIFY to data(disabled)),
        )

        assertThat(state.orderedResults).isEmpty()
        assertThat(state.sourceStates[CatalogSource.SPOTIFY])
            .isEqualTo(SourceSearchState.Idle)
    }

    @Test
    fun oldQueryState_isDiscardedInsteadOfMixedWithCurrentQuery() {
        val stale = result(CatalogSource.YOUTUBE, "stale")

        val state = aggregate(
            states = mapOf(
                CatalogSource.YOUTUBE to SourceSearchState.Data("old query", listOf(stale)),
            ),
        )

        assertThat(state.orderedResults).isEmpty()
        assertThat(state.sourceStates[CatalogSource.YOUTUBE])
            .isEqualTo(SourceSearchState.Idle)
    }

    @Test
    fun retryOfSameQuery_canKeepPreviousResultsVisible() {
        val previous = result(CatalogSource.YOUTUBE, "previous")

        val state = aggregate(
            states = mapOf(
                CatalogSource.YOUTUBE to SourceSearchState.Loading(
                    query = QUERY,
                    previous = listOf(previous),
                    isRetry = true,
                ),
            ),
        )

        assertThat(state.orderedResults).containsExactly(previous)
    }

    @Test
    fun retryFromOldQuery_cannotKeepPreviousResultsVisible() {
        val previous = result(CatalogSource.YOUTUBE, "previous")

        val state = aggregate(
            states = mapOf(
                CatalogSource.YOUTUBE to SourceSearchState.Loading(
                    query = "old query",
                    previous = listOf(previous),
                    isRetry = true,
                ),
            ),
        )

        assertThat(state.orderedResults).isEmpty()
        assertThat(state.sourceStates[CatalogSource.YOUTUBE])
            .isEqualTo(SourceSearchState.Idle)
    }

    @Test
    fun alternativeVersions_remainSeparateAndKeepOriginalIds() {
        val studio = result(CatalogSource.YOUTUBE, "studio-id", title = "Song")
        val live = result(CatalogSource.YOUTUBE, "live-id", title = "Song", version = "Live")
        val cover = result(CatalogSource.YOUTUBE, "cover-id", title = "Song", version = "Cover")

        val state = aggregate(
            states = mapOf(CatalogSource.YOUTUBE to data(studio, live, cover)),
        )

        assertThat(state.orderedResults).containsExactly(studio, live, cover)
        assertThat(state.orderedResults.map { it.identity.catalogId })
            .containsExactly("studio-id", "live-id", "cover-id")
    }

    private fun aggregate(
        enabled: Set<CatalogSource> = setOf(CatalogSource.SPOTIFY, CatalogSource.YOUTUBE),
        states: Map<CatalogSource, SourceSearchState>,
    ) = UniversalSearchEngine.aggregate(
        query = QUERY,
        selection = SearchSourceSelection(enabled = enabled, isPinned = false),
        sourceStates = states,
    )

    private fun data(vararg items: UniversalSearchResult) =
        SourceSearchState.Data(QUERY, items.toList())

    private fun result(
        source: CatalogSource,
        id: String,
        score: Double = 0.8,
        rank: Int = 0,
        type: SearchResultType = SearchResultType.VIDEO,
        title: String = id,
        version: String? = null,
    ) = UniversalSearchResult(
        identity = CatalogIdentity(source = source, catalogId = id),
        type = type,
        title = title,
        providerRank = rank,
        rankingScore = score,
        versionLabel = version,
    )

    private companion object {
        const val QUERY = "song"
    }
}
