package com.stash.feature.search.engine

import com.stash.data.ytmusic.YouTubeWebVideo
import com.stash.data.ytmusic.YouTubeWebSearchPage
import com.stash.feature.search.contract.*
import org.junit.Assert.*
import org.junit.Test

class YouTubeWebSearchAdapterTest {
    @Test fun preservesSelectedVersionsAndOrdinalPositionWithExactPlayback() {
        listOf("JOvAJJI2Ui8" to "Demo", "JQ2pTamaqQ4" to "Live", "MoL0u4fxUW4" to "Cover").forEachIndexed { index, (id, title) ->
            val result = YouTubeWebVideo(id, title, "Channel", "https://img/art", 1234L, index + 5).toUniversalSearchResult()
            assertEquals(CatalogIdentity(CatalogSource.YOUTUBE, id), result.identity)
            assertEquals(SearchResultType.VIDEO, result.type)
            assertEquals(title, result.title)
            assertEquals(index + 5, result.providerRank)
            assertEquals(1.0 / (index + 6.0), result.rankingScore, 0.0)
            assertEquals("Channel", result.subtitle)
            assertEquals(1234L, result.durationMs)
            assertEquals(setOf(SearchResultAction.PLAY), result.supportedActions)
            assertEquals(AudioIdentity("youtube", id), result.audioIdentity)
        }
    }

    @Test fun continuationUsesProviderOffsetEvenWhenSomeItemsWereFiltered() {
        val hit = YouTubeWebVideo("ABCDEFGHIJK", "Track", "Channel", null, null, 5)
        val page = YouTubeWebSearchPage(listOf(hit), "opaque", nextRank = 9).toCatalogPage()
        assertEquals(5, page.items.single().providerRank)
        assertEquals(9, page.next?.nextRank)
        assertEquals("opaque", page.next?.token)
        assertFalse(page.toString().contains("opaque"))
        assertNull(YouTubeWebSearchPage(listOf(hit), null, 6).toCatalogPage().next)
    }

    @Test fun invalidVideoIdDoesNotOfferPlayback() {
        val result = YouTubeWebVideo("bad-id", "Title", "Channel", null, null, 0).toUniversalSearchResult()
        assertTrue(result.supportedActions.isEmpty())
        assertNull(result.audioIdentity)
    }
}
