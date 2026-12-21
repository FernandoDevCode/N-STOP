package com.sonora.music

import com.metrolist.android.App
import com.metrolist.android.locale.AppLocale
import com.metrolist.shared.auth.AuthManager
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.applyContentRegion
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.state.GlobalYouTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.get

/** Presentation choices only. The dedicated YouTube chip is outside this API. */
enum class MusicTab(internal val filter: SearchFilter?) {
    ALL(null), SONGS(SearchFilter.SONG), ARTISTS(SearchFilter.ARTIST), ALBUMS(SearchFilter.ALBUM)
}

internal fun YTItem.isMusicResult(): Boolean = when (this) {
    is SongItem -> !isVideoSong && !isPodcast
    is ArtistItem, is AlbumItem -> true
    else -> false
}

data class MusicPage(val items: List<YTItem>, val continuation: String?)

/**
 * Native objects from the same Metrolist process. The UI never resolves media URLs,
 * constructs a second queue, or asks an import account for credentials.
 */
class SonoraMusic private constructor(
    private val catalog: YouTubeRepository,
    val player: PlayerConnection,
) {
    companion object {
        private val initialization = Mutex()
        private var opened: SonoraMusic? = null

        // MetrolistApp normally initializes the visitor before a user selects a song.
        // This host has its own screens, so run the same native initialization once.
        suspend fun open(app: App): SonoraMusic = initialization.withLock {
            app.startup.await()
            withContext(Dispatchers.Main.immediate) {
                val settings = Settings.shared
                check(settings.innerTubeCookie.isBlank() && settings.dataSyncId.isBlank() &&
                    !settings.credentialsPending && GlobalYouTube.innerTube.cookie.isNullOrBlank()) {
                    "Music process must have guest-only storage"
                }
                opened?.let { return@withContext it }
                GlobalYouTube.applyContentRegion(
                    contentCountry = settings.contentCountry,
                    contentLanguage = settings.contentLanguage,
                    systemLocale = AppLocale.systemLocale(app),
                )
                AuthManager().restoreSession()
                check(GlobalYouTube.innerTube.cookie.isNullOrBlank()) { "Expected guest music session" }
                val connection = app.get<PlayerConnection>()
                connection.ensureConnected()
                SonoraMusic(GlobalYouTube.repository, connection).also { opened = it }
            }
        }
    }

    suspend fun search(query: String, tab: MusicTab, continuation: String? = null): MusicPage {
        val filter = tab.filter
        if (filter == null) {
            require(continuation == null)
            return MusicPage(catalog.search(query).filter { it.isMusicResult() }, null)
        }
        val page = catalog.searchFiltered(query, filter, continuation, allowOfflineFallback = false)
        return MusicPage(page.items.filter { it.isMusicResult() }, page.continuation)
    }

    suspend fun results(query: String, generation: Long, tab: MusicTab) =
        MusicSearchRows.from(query, generation, search(query, tab), tab)

    suspend fun album(id: String) = catalog.getAlbum(id)
    suspend fun artist(id: String) = catalog.getArtist(id)
    suspend fun artistSongs(id: String) = catalog.getArtistSongs(id)
    suspend fun playlist(id: String) = catalog.getPlaylistResult(id)

    fun play(song: SongItem) {
        require(song.isMusicResult())
        player.playSong(song, "")
    }

    fun playQueue(songs: List<SongItem>, index: Int) {
        require(index in songs.indices && songs.all { it.isMusicResult() })
        player.playQueue(songs, startIndex = index, songsOnly = true)
    }
}
