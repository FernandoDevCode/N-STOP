package com.stash.feature.home

import com.stash.core.data.db.dao.ListeningEventDao
import com.stash.core.data.db.dao.TrackTagDao
import com.stash.core.data.repository.MusicRepository
import com.stash.core.model.Track
import com.stash.data.spotify.SpotifyApiClient
import com.stash.data.ytmusic.YTMusicApiClient
import com.stash.data.ytmusic.model.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class SonoraLibraryDiscoveryEngineTest {
    @Test fun noSpotifySessionStillProducesActualCatalogContentWithoutInventingHistory() = runTest {
        val saved = Track(id = 1L, title = "Saved song", artist = "Seed artist",
            album = "Saved album", youtubeId = "aaaaaaaaaaa", savedInCollection = true)
        val music = mock<MusicRepository> {
            on { getAllTracks() } doReturn flowOf(listOf(saved))
        }
        val tags = mock<TrackTagDao> { onBlocking { getByTracks(any()) } doReturn emptyList() }
        val events = mock<ListeningEventDao> { onBlocking { getPlayCountsSince(any()) } doReturn emptyList() }
        val spotify = mock<SpotifyApiClient> {
            onBlocking { getFollowedArtistNames(any()) } doReturn emptyList()
            onBlocking { searchRecentArtistAlbums(any(), any()) } doReturn emptyList()
            onBlocking { searchTracksGraphQL(any(), any()) } doReturn emptyList()
        }
        val artist = ArtistSummary("UCseed", "Seed artist", null)
        val neighbor = ArtistSummary("UCneighbor", "Related artist", null)
        val newSong = TrackSummary("bbbbbbbbbbb", "Unheard song", artist.name, null, 180.0, null)
        val oldSong = TrackSummary("aaaaaaaaaaa", saved.title, artist.name, saved.album, 180.0, null)
        val rejected = TrackSummary("ccccccccccc", "Rejected song", artist.name, null, 180.0, null)
        val album = AlbumSummary("MPREb_album", "Unowned album", artist.name, null, "2023")
        val profile = ArtistProfile(artist.id, artist.name, null, null,
            listOf(oldSong, newSong, rejected), listOf(album,
                AlbumSummary("MPREb_owned", saved.album, artist.name, null, "2024")),
            emptyList(), listOf(artist, neighbor))
        val youtube = mock<YTMusicApiClient> {
            onBlocking { resolveArtist(artist.name) } doReturn artist
            onBlocking { getArtist(artist.id) } doReturn profile
        }
        val cache = mock<SonoraWeeklyDiscoveryCache>()
        val feedback = mock<SonoraDiscoveryFeedbackStore> {
            on { rejectedVideoIds() } doReturn setOf(rejected.videoId)
        }
        val result = SonoraWeeklyDiscoveryEngine(music, tags, events, spotify, youtube, cache, feedback).generate()
        assertTrue(result.releases.isEmpty())
        assertTrue(result.current.isEmpty())
        assertTrue(result.forgotten.isEmpty())
        assertEquals(listOf(newSong), result.libraryRecommendations)
        assertEquals(listOf(album), result.albumsToExplore)
        assertEquals(listOf(neighbor), result.relatedArtists)
        verify(cache).write(eq(result), any())
    }
}
