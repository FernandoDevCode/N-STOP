package com.stash.core.media

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.metrolist.android.App
import com.metrolist.shared.model.*
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.sonora.music.*
import com.stash.core.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import java.io.File

@Singleton
class NativeCatalog @Inject constructor(@ApplicationContext private val context: Context,
    private val dao: com.stash.core.data.db.dao.TrackDao) {
    private val origins by lazy { context.getSharedPreferences("search_playback_origins", Context.MODE_PRIVATE) }
    fun remember(id: String, video: Boolean) {
        if (id.isNotBlank()) origins.edit().putString(id, if (video) "video" else "music").apply()
    }
    suspend fun videoRoute(track: Track): Boolean = withContext(Dispatchers.IO) {
        val id = track.youtubeId ?: return@withContext false
        if (track.filePath?.let { it.startsWith("content://") || File(it).isFile } == true) return@withContext false
        val route = origins.getString(id, null)
        val kind = if (route == null && track.id > 0) dao.getById(track.id)?.takeIf { it.youtubeId == id }?.musicVideoType else null
        useVideoChip(track, route, kind)
    }
    private val app get() = context.applicationContext as App
    private val items = android.util.LruCache<String, SongItem>(512)
    suspend fun open() = SonoraMusic.open(app)

    suspend fun search(query: String, tab: MusicTab, cursor: String?): MusicPage =
        open().search(query, tab, cursor).also { page ->
            page.items.filterIsInstance<SongItem>().forEach { items.put(it.id, it) }
        }

    // Direct selections retain the native endpoint. Never substitute a different recording.
    fun recording(id: String, title: String, artist: String, album: String?, image: String?,
                  seconds: Long, explicit: Boolean?): SongItem =
        items.get(id) ?: SongItem(id, title, image, listOf(ArtistTiny(null, artist)),
            album?.let { AlbumTiny(null, it) }, duration = seconds.takeIf { it > 0 },
            isExplicit = explicit == true, musicVideoType = "MUSIC_VIDEO_TYPE_ATV")

    suspend fun library(tracks: List<Track>): List<SongItem?> {
        open()
        val pending = linkedMapOf<Int, CsvTrack>()
        val result = tracks.mapIndexed { i, track ->
            val local = track.filePath?.takeIf { it.startsWith("content://") || File(it).isFile }
            val id = track.youtubeId?.takeIf { it.isNotBlank() }
            if (local == null && id != null) {
                recording(id, track.title, track.artist, track.album, track.albumArtUrl, track.durationMs / 1000, track.explicit)
            } else {
                val uri = local?.let { if (it.startsWith("content://")) it else android.net.Uri.fromFile(File(it)).toString() }
                pending[i] = CsvTrack(track.title, track.artist, null, directReference = uri,
                    isResolvedLocalReference = uri != null, album = track.album,
                    durationSeconds = (track.durationMs / 1000).takeIf { it > 0 })
                null
            }
        }.toMutableList()
        if (pending.isNotEmpty()) {
            val matches = app.importMatcher().resolveImportTracks(pending.values.distinct(), null, null).toMap()
            pending.forEach { (index, input) -> result[index] = matches[input] }
        }
        return result
    }
}
