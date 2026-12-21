package com.stash.feature.library

import com.stash.core.data.social.LikeCoordinator
import com.stash.core.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Only local membership can be changed directly from a library row. */
internal class LibraryLikeActions(private val coordinator: LikeCoordinator?) {
    private val pending = mutableSetOf<Long>()

    fun toggle(scope: CoroutineScope, track: Track, notify: (String) -> Unit) {
        if (coordinator == null || track.id <= 0) return
        if (track.importedLiked && track.stashLikedAt == null) {
            notify("Curtida importada. Gerencie a origem em Curtidas.")
            return
        }
        if (!pending.add(track.id)) return
        scope.launch {
            try {
                coordinator.setLiked(track.id, track.stashLikedAt == null)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notify("Não foi possível atualizar as curtidas.")
            } finally {
                pending.remove(track.id)
            }
        }
    }
}
