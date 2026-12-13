package com.stash.feature.search.spotify

import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchSourceSelection
import com.stash.feature.search.contract.SourceSearchState
import com.stash.feature.search.engine.UniversalSearchEngine
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpotifyWebCatalogParserTest {
    private val fixture = """
        {"results":[
          {"kind":"track","rows":[
            {"id":"AAAAAAAAAAAAAAAAAAAAAA","uri":"spotify:track:AAAAAAAAAAAAAAAAAAAAAA","title":"Chop Suey!","artists":["System Of A Down"],"album":"Toxicity","durationMs":210000,"explicit":false},
            {"id":"BBBBBBBBBBBBBBBBBBBBBB","uri":"spotify:track:BBBBBBBBBBBBBBBBBBBBBB","title":"Chop Suey","artists":["Other Artist"],"album":"Single","durationMs":210000}]},
          {"kind":"artist","rows":[]},
          {"kind":"album","rows":[{"id":"CCCCCCCCCCCCCCCCCCCCCC","uri":"spotify:album:CCCCCCCCCCCCCCCCCCCCCC","title":"Chop Suey","artists":["First To Eleven"],"album":"Chop Suey","releaseType":"single","releaseYear":2026}]},
          {"kind":"top","rows":[{"uri":"spotify:track:AAAAAAAAAAAAAAAAAAAAAA","position":0},{"uri":"spotify:album:CCCCCCCCCCCCCCCCCCCCCC","position":1}]}
        ]}
    """.trimIndent()

    @Test fun `mixed Top rank beats local textual ranking without changing category ranks`() {
        val results = SpotifyWebCatalogParser.parse(JSONObject(fixture))
        val state = UniversalSearchEngine.aggregate("chop suey",
            SearchSourceSelection.Default.copy(spotifyPrimary = true),
            mapOf(CatalogSource.SPOTIFY to SourceSearchState.Data("chop suey", results)))
        assertEquals("Chop Suey!", state.orderedResults.first().title)
        assertEquals(0, state.orderedResults.first().topRank)
        assertEquals(0, results.single { it.identity.catalogId.startsWith("C") }.providerRank)
        assertEquals(1, results.single { it.identity.catalogId.startsWith("B") }.providerRank)
        assertTrue(results.single { it.identity.catalogId.startsWith("A") }.explicitKnown)
        assertFalse(results.single { it.identity.catalogId.startsWith("B") }.explicitKnown)
    }

    @Test fun `optional ISRC belongs to its exact track and must be well formed`() {
        val raw = JSONObject(fixture)
        val groups = raw.getJSONArray("results")
        groups.getJSONObject(0).getJSONArray("rows").getJSONObject(0).put("isrc", "usabc1234567")
        groups.getJSONObject(0).getJSONArray("rows").getJSONObject(1).put("isrc", "invalid")
        groups.getJSONObject(2).getJSONArray("rows").getJSONObject(0).put("isrc", "USCCC1234567")
        val results = SpotifyWebCatalogParser.parse(raw)
        assertEquals(listOf("USABC1234567", null, null), results.map { it.isrc })
    }

    @Test fun `missing Top cannot manufacture a best match`() {
        val raw = JSONObject(fixture)
        raw.getJSONArray("results").getJSONObject(3).put("error", "template_unavailable")
        assertTrue(SpotifyWebCatalogParser.parse(raw).all { it.topRank == null })
    }

    @Test fun `Top-only result remains featured without polluting category ranking`() {
        val raw = JSONObject(fixture)
        val top = raw.getJSONArray("results").getJSONObject(3).getJSONArray("rows")
        top.getJSONObject(0).put("uri", "spotify:track:DDDDDDDDDDDDDDDDDDDDDD")
            .put("id", "DDDDDDDDDDDDDDDDDDDDDD")
            .put("title", "Top-only recording")
            .put("artists", org.json.JSONArray(listOf("Artist")))
            .put("album", "Album")
            .put("durationMs", 210000)
        val results = SpotifyWebCatalogParser.parse(raw)
        val result = results.single { it.topRank == 0 }
        assertEquals("Top-only recording", result.title)
        assertFalse(result.inCategory)
        assertEquals(listOf("Chop Suey!", "Chop Suey"),
            results.filter { it.inCategory && it.type == com.stash.feature.search.contract.SearchResultType.TRACK }
                .sortedBy { it.providerRank }.map { it.title })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `reject forged Spotify URI`() {
        val raw = JSONObject(fixture)
        raw.getJSONArray("results").getJSONObject(0).getJSONArray("rows").getJSONObject(0)
            .put("uri", "spotify:track:BBBBBBBBBBBBBBBBBBBBBB")
        SpotifyWebCatalogParser.parse(raw)
    }
}
