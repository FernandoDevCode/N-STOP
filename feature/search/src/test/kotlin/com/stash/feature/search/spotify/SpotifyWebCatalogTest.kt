package com.stash.feature.search.spotify

import android.net.Uri
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchResultAction
import com.stash.feature.search.contract.SearchResultType
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpotifyWebCatalogTest {
    private val id = "7rU6Iebxzlvqy5t857bKFq"
    private fun payload(uri: String = "spotify:track:$id") = JSONObject("""
        {"results":[
            {"kind":"track","status":200,"rows":[
                {"id":"$id","uri":"$uri","title":"Plastic Love","artists":["Mariya Takeuchi"],
                 "album":"Expressions","durationMs":294493,"artworkUrl":"https://i.scdn.co/image/abcdef"}
            ]},
            {"kind":"artist","status":200,"rows":[]},
            {"kind":"album","status":200,"rows":[]}
        ]}
    """)

    @Test fun exactTrackIdentityAndDuration() {
        val item = SpotifyWebCatalogParser.parse(payload()).single()
        assertEquals(CatalogSource.SPOTIFY, item.identity.source)
        assertEquals(id, item.identity.catalogId)
        assertEquals("spotify:track:$id", item.identity.catalogUri)
        assertEquals(294493L, item.durationMs)
        assertEquals(setOf(SearchResultAction.PLAY), item.supportedActions)
        assertNull(item.audioIdentity) // never fabricate a Media3/YouTube identity
        assertEquals("https://open.spotify.com/track/$id", SpotifyWebConfig.page(item.type, id))
    }

    @Test fun mismatchedUriIsRejected() {
        assertTrue(runCatching { SpotifyWebCatalogParser.parse(payload("spotify:artist:$id")) }.isFailure)
    }

    @Test fun noUntrustedPageOrVideoId() {
        assertNull(SpotifyWebConfig.page(SearchResultType.TRACK, "ABCDEFGHIJK"))
        assertNull(SpotifyWebConfig.page(SearchResultType.VIDEO, id))
        assertTrue(SpotifyWebConfig.isAllowedPage(Uri.parse("https://open.spotify.com/track/$id"), false))
        assertFalse(SpotifyWebConfig.isAllowedPage(Uri.parse("https://open.spotify.com.evil.test/"), true))
        assertFalse(SpotifyWebConfig.isAllowedPage(Uri.parse("https://open.spotify.com:8080/"), true))
        assertFalse(SpotifyWebConfig.isAllowedPage(Uri.parse("http://open.spotify.com/"), true))
        assertFalse(SpotifyWebConfig.isAllowedPage(Uri.parse("https://accounts.spotify.com/login"), false))
        assertTrue(SpotifyWebConfig.isAllowedPage(Uri.parse("https://accounts.spotify.com/login"), true))
    }
}
