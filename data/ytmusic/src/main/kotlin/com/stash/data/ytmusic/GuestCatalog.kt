package com.stash.data.ytmusic

import com.metrolist.android.App
import com.metrolist.shared.api.playlistSongs
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.sonora.music.*
import com.stash.data.ytmusic.model.*
import kotlinx.coroutines.CancellationException

/** Convert native catalog objects to the existing Compose presentation models. */
internal object GuestCatalog {
    private suspend fun native() = SonoraMusic.open(App.instance)
    private fun SongItem.row() = TrackSummary(id, title, artists.joinToString(", ") { it.name },
        album?.name, duration?.toDouble() ?: 0.0, thumbnail)
    private fun AlbumItem.card() = AlbumSummary(id, title, artists.joinToString(", ") { it.name },
        thumbnail, year, releaseType = type, trackCount = songCount)
    private fun ArtistItem.card() = ArtistSummary(id, title, thumbnail)

    suspend fun match(artist: String, title: String): CanonicalMatch? {
        native()
        val input = com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack(title, artist, null)
        val song = App.instance.importMatcher().resolveImportTracks(listOf(input), null, null).singleOrNull()?.second
        return song?.let { CanonicalMatch(it.id, it.thumbnail) }
    }

    suspend fun page(query: String, filter: MusicSearchFilter?, cursor: String?): MusicSearchPage {
        val tab = when (filter) {
            null -> MusicTab.ALL
            MusicSearchFilter.SONG -> MusicTab.SONGS
            MusicSearchFilter.ARTIST -> MusicTab.ARTISTS
            MusicSearchFilter.ALBUM -> MusicTab.ALBUMS
        }
        val page = native().search(query, tab, cursor)
        val rows = page.items.mapIndexedNotNull { index, item ->
            val kind = when (item) {
                is SongItem -> YTMusicCatalogItem.Kind.TRACK
                is AlbumItem -> YTMusicCatalogItem.Kind.ALBUM
                is ArtistItem -> YTMusicCatalogItem.Kind.ARTIST
                else -> return@mapIndexedNotNull null
            }
            val song = item as? SongItem
            val album = item as? AlbumItem
            val credits = song?.artists ?: album?.artists.orEmpty()
            YTMusicCatalogItem(kind, item.id, item.title, credits.joinToString(", ") { it.name },
                item.thumbnail, song?.duration?.times(1000L), song?.isExplicit ?: album?.isExplicit ?: false,
                index, song?.album?.name ?: album?.title, album?.year ?: song?.year?.toString(),
                album?.type, credits.firstOrNull()?.id, verifiedAudio = song?.musicVideoType == "MUSIC_VIDEO_TYPE_ATV")
        }
        return MusicSearchPage(rows, page.continuation)
    }

    suspend fun sections(query: String): SearchAllResults {
        val items = native().search(query, MusicTab.ALL).items
        return SearchAllResults(buildList {
            val tracks = items.filterIsInstance<SongItem>().map { it.row() }
            val artists = items.filterIsInstance<ArtistItem>().map { it.card() }
            val albums = items.filterIsInstance<AlbumItem>().map { it.card() }
            if (tracks.isNotEmpty()) add(SearchResultSection.Songs(tracks))
            if (artists.isNotEmpty()) add(SearchResultSection.Artists(artists))
            if (albums.isNotEmpty()) add(SearchResultSection.Albums(albums))
        }, (items.firstOrNull() as? AlbumItem)?.card())
    }

    suspend fun album(id: String): AlbumDetail? {
        val page = native().album(id) ?: return null
        val header = page.album
        val tracks = page.songs.filter { it.isMusicResult() }
        return AlbumDetail(header.id, header.title, header.artists.joinToString(", ") { it.name },
            header.artists.firstOrNull()?.id, header.thumbnail, header.year, tracks.map { it.row() },
            page.artistAlbums.map { it.card() },
            verifiedAudioTrackIds = tracks.filter { it.musicVideoType == "MUSIC_VIDEO_TYPE_ATV" }.map { it.id }.toSet())
    }

    suspend fun albums(album: String, artist: String): AlbumSearch = try {
        val records = native().search(listOf(album, artist).joinToString(" ").trim(), MusicTab.ALBUMS)
        AlbumSearch.Answered(null, records.items.filterIsInstance<AlbumItem>().map { it.card() })
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        AlbumSearch.Failed
    }

    suspend fun artistByName(name: String): ArtistSummary? = if (name.isBlank()) null else
        native().search(name, MusicTab.ARTISTS).items.filterIsInstance<ArtistItem>().firstOrNull()?.card()

    suspend fun artist(id: String): ArtistProfile {
        val page = native().artist(id)
        val header = page.sections["header"].orEmpty().filterIsInstance<ArtistItem>().first()
        val items = page.sections.filterKeys { it != "header" }.values.flatten()
        val songs = items.filterIsInstance<SongItem>().filter { it.isMusicResult() }
        val (singles, albums) = items.filterIsInstance<AlbumItem>().distinctBy { it.id }.partition {
            it.type.equals("single", true) || it.type.equals("EP", true) || it.songCount == 1
        }
        val shelves = page.sections.mapNotNull { (title, rows) ->
            val entries = rows.filterIsInstance<PlaylistItem>().map {
                ArtistShelfEntry(it.id, it.title, ArtistShelfEntry.Kind.PLAYLIST, it.author, it.thumbnail)
            }
            if (entries.isEmpty()) null else ArtistShelf(title, entries)
        }
        return ArtistProfile(header.id, header.title, header.thumbnail, header.subscribers,
            songs.distinctBy { it.id }.map { it.row() }, albums.map { it.card() }, singles.map { it.card() },
            items.filterIsInstance<ArtistItem>().map { it.card() }, monthlyAudienceText = header.monthlyListeners,
            popularBrowseId = id, extraShelves = shelves)
    }

    suspend fun songs(id: String) = native().artistSongs(id).filter { it.isMusicResult() }.map { it.row() }

    suspend fun playlist(id: String): PagedTracks {
        val songs = native().playlist(id).getOrThrow().playlistSongs().filter { it.isMusicResult() }
        return PagedTracks(songs.map { YTMusicTrack(it.id, it.title, it.artists.joinToString(", ") { a -> a.name },
            it.album?.name, it.duration?.times(1000L), it.thumbnail) })
    }
}
