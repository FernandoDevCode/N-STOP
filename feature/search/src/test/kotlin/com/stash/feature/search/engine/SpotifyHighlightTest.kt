package com.stash.feature.search.engine

import com.stash.feature.search.contract.CatalogIdentity
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchReleaseMetadata
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.UniversalSearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyHighlightTest {
    @Test fun musicalEditionsKeepTheirNativeOrderAndExactAudioEvenWithIdenticalVideoTitles() {
        val items = listOf("Cover", "Live", "Remix", "Acoustic").mapIndexed { rank, version ->
            com.stash.data.ytmusic.YTMusicCatalogItem(
                com.stash.data.ytmusic.YTMusicCatalogItem.Kind.TRACK, "ABCDEFGHIJ$rank", "Song ($version)",
                "Artist", null, 123000, false, rank, verifiedAudio = true,
            )
        }
        val clips = items.map { it.copy(kind = com.stash.data.ytmusic.YTMusicCatalogItem.Kind.VIDEO,
            id = "ZZZZZZZZZZ" + it.rank, verifiedAudio = false,
            audioProvenance = com.stash.data.ytmusic.AudioProvenance.UNSPECIFIED) }
        val music = (clips + items).musicSearchResults()
        assertEquals(items.map { it.id }, music.map { it.exactPlaybackVideoId() })
        for (item in items) {
            assertEquals(item.id, musicHighlight(item.title, music).result?.identity?.catalogId)
        }
    }

    @Test fun nativeMusicUsesProviderOrderAndDoesNotInferCleanFromMissingBadge() {
        val studio = track("Song", 1).copy(identity = CatalogIdentity(CatalogSource.YOUTUBE_MUSIC, "ABCDEFGHIJK"))
        val live = track("Song (Live)", 2).copy(identity = CatalogIdentity(CatalogSource.YOUTUBE_MUSIC, "ABCDEFGHIJL"))
        val rows = listOf(studio, live)
        assertEquals(studio, musicHighlight("Song", rows).result)
        assertEquals(live, musicHighlight("Song live", rows).result)
        assertTrue(musicHighlight("Song clean", rows).versionMissing)
        assertTrue(musicHighlight("Song slowed", rows).versionMissing)
    }

    private fun track(title: String, rank: Int, top: Int? = null) = UniversalSearchResult(
        identity = CatalogIdentity(CatalogSource.SPOTIFY, "id$rank"),
        type = SearchResultType.TRACK, title = title, subtitle = "Band",
        providerRank = rank, topRank = top, rankingScore = 1.0 / (rank + 1),
        explicitKnown = false,
    )

    @Test fun `a requested slowed version may replace the featured row but never rewrites provider ranks`() {
        val original = track("Bound 2", 0, 0)
        val studio = track("Bound 2", 1)
        val wrongVersion = track("Bound 2 (Slowed Remix)", 2, 1)
        val matching = track("Bound 2 - Slowed + Reverb", 3)
        val rows = listOf(original, wrongVersion, studio, matching)
        assertEquals(original, musicHighlight("Bound 2", rows).result)
        assertEquals(matching, musicHighlight("bound 2 slowed", rows).result)
        assertEquals(listOf(0, 2, 1, 3), rows.map { it.providerRank })
        assertEquals(listOf(0, 1, null, null), rows.map { it.topRank })
        val missing = musicHighlight("bound 2 slowed", rows.dropLast(1))
        assertNull(missing.result)
        assertTrue(missing.versionMissing)
    }

    @Test fun `a matching Top row takes precedence over a lower category index`() {
        val studio = track("Duality", 0, 0)
        val alternative = track("Duality (Live)", 1)
        val top = track("Duality - Live at the Hall", 2, 2)
        val rows = listOf(studio, alternative, top)
        assertEquals(top, musicHighlight("duality live", rows).result)
        assertEquals(top, musicHighlight("Duality ao vivo", rows).result)
        assertEquals(top, musicHighlight("Band Duality Live", rows).result)
        assertTrue(musicHighlight("Duality Live at the Park", rows).versionMissing)
        assertNull(musicHighlight("Duality", listOf(alternative)).result)
    }

    @Test fun `qualifiers require a compatible recording with a complete title`() {
        val original = track("Time", 0, 0)
        val wrong = track("Time After Time (Remastered)", 1)
        val remastered = track("Time - 2011 Remaster", 2)
        val rows = listOf(original, wrong, remastered)
        assertEquals(remastered, musicHighlight("Time remastered", rows).result)
        assertEquals(remastered, musicHighlight("time 2011 remastered", rows).result)
        assertTrue(musicHighlight("time 1990 remastered", rows).versionMissing)
        assertTrue(musicHighlight("Time remastered", rows.take(2)).versionMissing)
        for (version in listOf("Sped Up", "Instrumental", "Acoustic", "Cover", "Remix", "Radio Edit", "Demo")) {
            val match = track("Time ($version)", 3)
            assertEquals(version, match, musicHighlight("Time $version", rows + match).result)
            assertTrue(musicHighlight("Time $version", rows).versionMissing)
        }
        val edition = original.copy(release = SearchReleaseMetadata("Album (Remastered)"))
        assertEquals(edition, musicHighlight("Time remaster", listOf(edition)).result)
    }

    @Test fun `homonyms and normal words keep the provider decision`() {
        for (name in listOf("Live", "Live Forever", "Cover Me", "Under Cover", "Delivery", "The Dark Side of the Moon", "Pink Floyd")) {
            val exact = track(name, 0, 0)
            assertEquals(exact, musicHighlight(name, listOf(exact)).result)
        }
        val band = track("Live", 0, 0).copy(type = SearchResultType.ARTIST)
        assertEquals(band, musicHighlight("Live", listOf(band)).result)
        val song = track("Song", 0, 0).copy(subtitle = "Live")
        assertEquals(song, musicHighlight("Song Live", listOf(song)).result)
        val literal = track("Live Forever", 0, 0)
        val acoustic = track("Live Forever (Acoustic)", 1)
        assertEquals(acoustic, musicHighlight("Live Forever acoustic", listOf(literal, acoustic)).result)
        val album = track("Album Live", 0, 0).copy(type = SearchResultType.ALBUM)
        assertEquals(album, musicHighlight("Album Live", listOf(album)).result)
    }

    @Test fun `unknown advisory is not evidence of clean or explicit`() {
        val original = track("Song", 0, 0)
        val clean = track("Song", 1).copy(explicitKnown = true, isExplicit = false)
        val explicit = track("Song", 2).copy(explicitKnown = true, isExplicit = true)
        val rows = listOf(original, clean, explicit)
        assertEquals(clean, musicHighlight("song clean", rows).result)
        assertEquals(explicit, musicHighlight("song explicit", rows).result)
        assertTrue(musicHighlight("song clean", listOf(original, explicit)).versionMissing)
        assertTrue(musicHighlight("song explicit", listOf(original, clean)).versionMissing)
    }
}
