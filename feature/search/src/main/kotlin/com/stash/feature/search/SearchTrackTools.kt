package com.stash.feature.search

import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.stash.core.data.db.dao.TrackDao
import com.stash.core.data.repository.MusicRepository
import com.stash.core.data.social.LikeCoordinator
import com.stash.core.media.actions.TrackActionsDelegate
import com.stash.core.model.TrackItem
import com.stash.core.model.share.SharedTrack
import com.stash.data.ytmusic.YTMusicApiClient
import com.stash.data.ytmusic.model.AlbumSummary
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.UniversalSearchResult
import com.stash.feature.search.engine.exactPlaybackVideoId
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal fun UniversalSearchResult.musicItem(): TrackItem? {
    if (identity.source != CatalogSource.YOUTUBE_MUSIC || type != SearchResultType.TRACK) return null
    return TrackItem(exactPlaybackVideoId() ?: return null, title, subtitle.orEmpty(),
        (durationMs ?: 0L) / 1000.0, artworkUrl, album = release?.title, musicSearchSelection = true, explicit = isExplicit.takeIf { explicitKnown })
}

internal data class SearchMembership(val liked: Boolean, val importedOnly: Boolean)

@HiltViewModel
internal class SearchTrackTools @Inject constructor(
    val delegate: TrackActionsDelegate,
    private val tracks: TrackDao,
    private val likes: LikeCoordinator,
    private val repository: MusicRepository,
    private val music: YTMusicApiClient,
) : ViewModel() {
    init { delegate.bindToScope(viewModelScope) }

    var saveItem by mutableStateOf<TrackItem?>(null)
    val errors = MutableSharedFlow<String>(extraBufferCapacity = 2)
    private val pending = mutableStateMapOf<String, Boolean>()
    fun busy(id: String) = pending.containsKey(id)
    fun membership(id: String) = tracks.observeLikeStateByYoutubeId(id).map { row ->
        SearchMembership(row?.isLikedInSonora == true, row?.importedLiked == true && row.stashLikedAt == null)
    }

    fun changeLike(item: TrackItem, liked: Boolean) {
        if (busy(item.videoId)) return
        pending[item.videoId] = true
        viewModelScope.launch {
            try {
                val row = if (liked) repository.ensureExactTrackPersisted(
                    SharedTrack(title = item.title, artist = item.artist, album = item.album,
                        durationMs = (item.durationSeconds * 1000).toLong(),
                        youtubeId = item.videoId, artUrl = item.thumbnailUrl)
                ) else tracks.findByYoutubeId(item.videoId)?.id ?: return@launch
                likes.setLiked(row, liked)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                errors.tryEmit("Não foi possível atualizar as curtidas.")
            } finally {
                pending.remove(item.videoId)
            }
        }
    }

    suspend fun album(item: TrackItem): AlbumSummary? = try {
        val name = item.album
        if (name.isNullOrBlank()) null else music.resolveAlbum(name, item.artist)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) { null }

    override fun onCleared() {
        delegate.onOwnerCleared()
        super.onCleared()
    }
}

@Composable
internal fun SearchHeart(tools: SearchTrackTools, item: TrackItem) {
    val membership = remember(tools, item.videoId) { tools.membership(item.videoId) }
    val state by membership.collectAsStateWithLifecycle(initialValue = null)
    val liked = state?.liked == true
    val importedOnly = state?.importedOnly == true
    IconButton(enabled = state != null && !tools.busy(item.videoId), onClick = {
        if (importedOnly) tools.errors.tryEmit("Curtida importada. Gerencie a origem em Curtidas.")
        else tools.changeLike(item, !liked)
    }) {
        Icon(if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = when {
                importedOnly -> "Curtida importada"
                liked -> "Remover das curtidas do Sonora"
                else -> "Curtir no Sonora"
            }, tint = if (liked) com.stash.core.ui.visual.VisualDesign.Ink else com.stash.core.ui.visual.VisualDesign.Muted)
    }
}

@Composable
internal fun SearchTrackMenu(
    tools: SearchTrackTools, item: TrackItem, result: UniversalSearchResult,
    artist: (String, String, String?) -> Unit, album: (AlbumSummary) -> Unit, close: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var resolving by remember(item.videoId) { mutableStateOf(false) }
    var failed by remember(item.videoId) { mutableStateOf(false) }
    @Composable fun option(label: String, action: () -> Unit) {
        TextButton(onClick = { close(); action() }) { Text(label) }
    }
    SearchHeart(tools, item)
    option("Tocar a seguir") { tools.delegate.playNext(item) }
    option("Adicionar à fila") { tools.delegate.addToQueue(item) }
    option("Salvar em playlist") { tools.saveItem = item }
    option("Iniciar rádio") { tools.delegate.startRadio(item) }
    result.artistIds.firstOrNull()?.takeIf { it.isNotBlank() }?.let { id ->
        option("Abrir artista") { artist(id, item.artist, null) }
    }
    if (!item.album.isNullOrBlank()) {
        TextButton(enabled = !resolving, onClick = {
            resolving = true
            scope.launch {
                val target = tools.album(item)
                resolving = false
                failed = target == null
                if (target != null) { close(); album(target) }
            }
        }) { Text(if (failed) "Álbum indisponível · tentar de novo" else "Abrir álbum") }
    }
    option("Compartilhar") {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=${item.videoId}")
        try {
            context.startActivity(Intent.createChooser(send, null))
        } catch (_: android.content.ActivityNotFoundException) {
            tools.errors.tryEmit("Não há um aplicativo disponível para compartilhar.")
        }
    }
    option("Baixar") { tools.delegate.downloadTrack(item) }
}
