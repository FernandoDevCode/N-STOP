package com.stash.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.stash.core.model.SyncResult
import com.stash.core.model.TrackItem
import com.stash.core.model.YouTubeVideoId
import com.stash.data.ytmusic.model.ArtistShelf
import com.stash.data.ytmusic.model.ArtistShelfEntry
import com.stash.data.ytmusic.model.PagedTracks
import kotlinx.coroutines.CancellationException

internal fun LazyListScope.artistShelves(shelves: List<ArtistShelf>, open: (ArtistShelfEntry) -> Unit) {
    shelves.forEachIndexed { index, shelf ->
        item("extra-shelf-$index") {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Text(shelf.title, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleMedium)
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shelf.entries, key = { "${it.kind}:${it.id}" }) { entry ->
                        Surface(onClick = { open(entry) }, modifier = Modifier.width(192.dp).padding(top = 8.dp),
                            shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .45f)) {
                            Column(Modifier.padding(12.dp)) {
                                val kind = when (entry.kind) {
                                    ArtistShelfEntry.Kind.VIDEO -> "Vídeo"
                                    ArtistShelfEntry.Kind.ALBUM -> "Álbum"
                                    ArtistShelfEntry.Kind.PLAYLIST -> "Playlist"
                                }
                                Text(kind, style = MaterialTheme.typography.labelSmall)
                                Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleSmall)
                                entry.subtitle?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArtistPlaylistSheet(entry: ArtistShelfEntry, vm: ArtistProfileViewModel, onDismiss: () -> Unit) {
    var attempt by remember(entry.id) { mutableIntStateOf(0) }
    val result by produceState<SyncResult<PagedTracks>?>(null, entry.id, attempt) {
        value = null
        value = try {
            vm.playlistSongs(entry.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SyncResult.Error("Playlist indisponível")
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleLarge)
            when (val response = result) {
                null -> CircularProgressIndicator(Modifier.padding(16.dp))
                is SyncResult.Empty -> Text("Playlist vazia")
                is SyncResult.Error -> TextButton(onClick = { attempt++ }) { Text("Tentar carregar de novo") }
                is SyncResult.Success -> {
                    val tracks = response.data.tracks.filter { YouTubeVideoId.isValid(it.videoId) }
                    if (response.data.partial) Text("Parte da playlist não foi carregada.")
                    if (tracks.isEmpty()) Text("Nenhuma faixa disponível.")
                    LazyColumn(Modifier.heightIn(max = 480.dp)) {
                        items(tracks) { track ->
                            Column(Modifier.fillMaxWidth().clickable {
                                onDismiss()
                                vm.playShelfItem(TrackItem(track.videoId, track.title, track.artists,
                                    (track.durationMs ?: 0L) / 1000.0, track.thumbnailUrl, track.album, musicSearchSelection = true))
                            }.padding(vertical = 12.dp)) {
                                Text(track.title, style = MaterialTheme.typography.titleSmall)
                                val video = track.musicVideoType == com.stash.data.ytmusic.model.MusicVideoType.OMV ||
                                    track.musicVideoType == com.stash.data.ytmusic.model.MusicVideoType.UGC
                                Text(if (video) "Vídeo · ${track.artists}" else track.artists,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
