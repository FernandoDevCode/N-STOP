package com.stash.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlaylistAddCheck
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.stash.core.data.mix.MixBuildState
import com.stash.core.media.BulkPlayAction
import com.stash.core.model.PlaylistType
import com.stash.core.model.Track
import com.stash.core.ui.components.VerticalScrollbar
import com.stash.core.ui.components.NowPlayingJumpChip
import com.stash.core.ui.components.DetailTrackRow
import com.stash.core.ui.components.SearchFilterBar
import com.stash.core.ui.components.SourceIndicator
import com.stash.core.ui.components.TrackOptionsSheet
import com.stash.core.ui.selection.RemoveDownloadsConfirmDialog
import com.stash.core.ui.selection.SelectionAction
import com.stash.core.ui.selection.removeDownloadsNeedsConfirm
import com.stash.core.ui.selection.SelectionScaffoldOverlay
import com.stash.core.ui.selection.rememberSelectionState
import com.stash.core.ui.theme.StashTheme
import com.stash.core.ui.util.formatTotalDuration
import com.stash.core.ui.components.bottomChromePadding

/**
 * Playlist Detail screen entry point.
 *
 * Displays the playlist header (artwork, name, source, action buttons)
 * followed by a scrollable track list. Tapping a track starts playback;
 * long-pressing opens a bottom sheet with queue actions.
 *
 * @param onBack   Callback invoked when the back arrow is tapped.
 * @param viewModel Injected via Hilt; extracts `playlistId` from nav args.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    onBack: () -> Unit,
    onSelectionModeChanged: (Boolean) -> Unit = {},
    viewModel: PlaylistDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val tappedTrackId by viewModel.tappedTrackId.collectAsStateWithLifecycle()
    val buildState by viewModel.buildState.collectAsStateWithLifecycle()
    val bulkPlayInFlight by viewModel.bulkPlayInFlight.collectAsStateWithLifecycle()
    // An active follow (spec §6) is read-only: no delete, no batch delete, no cover change.
    val follow by viewModel.follow.collectAsStateWithLifecycle()
    val imported = state.playlist?.let { it.source == com.stash.core.model.MusicSource.SPOTIFY && it.type == PlaylistType.CUSTOM } == true
    val readOnly = follow?.readOnly == true || imported
    val localPlaylistEdit = state.playlist.isEditableLocalPlaylist() && !readOnly
    // The page's Download button (#474); null on pages that have none.
    val downloadButton by viewModel.downloadButton.collectAsStateWithLifecycle()
    val extendedColors = StashTheme.extendedColors

    // Bottom sheet state for the ⋮ track menu.
    var selectedTrack by remember { mutableStateOf<Track?>(null) }
    var trackToShare by remember { mutableStateOf<Track?>(null) }
    var trackToSave by remember { mutableStateOf<Track?>(null) }
    var trackToDelete by remember { mutableStateOf<Track?>(null) }
    var showShareSheet by rememberSaveable { mutableStateOf(viewModel.openShare) }
    val sheetState = rememberModalBottomSheetState()

    // Multi-select state. `isActive` (non-empty selection) drives the contextual
    // chrome and is signalled out so the host can hide the mini-player (Task 7).
    val selection = rememberSelectionState()
    LaunchedEffect(selection.isActive) { onSelectionModeChanged(selection.isActive) }
    BackHandler(enabled = selection.isActive) { selection.clear() }

    // Batch-flow flags: distinguish the batch Save / Delete surfaces from the
    // single-track paths that share the same sheet/dialog composables.
    var showBatchSave by remember { mutableStateOf(false) }
    var showBatchDelete by remember { mutableStateOf(false) }

    // Snackbar for the cascade-removal summary so users see what
    // happened (e.g. "Kept on disk — also in Liked Songs").
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.userMessages.collect { snackbarHostState.showSnackbar(it) }
    }
    val userPlaylists by viewModel.userPlaylists.collectAsStateWithLifecycle(initialValue = emptyList())

    // Image picker for custom playlist cover art
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val playlist = state.playlist ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            viewModel.setPlaylistImage(playlist.id, uri)
        }
    }

    val listState = rememberLazyListState()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (state.isLoading) {
            // -- Loading indicator centered on screen --
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // Task 7 hides the mini-player while selecting, but the bottom
                // selection bar (~100dp + nav insets) then takes its place. Pad
                // enough that the last row clears it in either state.
                contentPadding = PaddingValues(bottom = bottomChromePadding(if (selection.isActive) 140.dp else 120.dp)),
            ) {
                // ── Header section ──────────────────────────────────────
                item(key = "header") {
                    val copyName = stringResource(R.string.sonora_playlist_copy_name, state.playlist?.name.orEmpty())
                    PlaylistHeader(
                        state = state,
                        bulkPlayInFlight = bulkPlayInFlight,
                        onBack = onBack,
                        onPlayAll = { viewModel.playAll() },
                        onShuffle = { viewModel.shuffleAll() },
                        onToggleSearch = { viewModel.toggleSearch() },
                        onShare = { showShareSheet = true },
                        readOnly = readOnly,
                        onCopy = if (imported) {
                            { viewModel.saveImportedCopy(copyName) }
                        } else null,
                        onSetImage = {
                            imagePickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                    )
                }

                // ── Download button (#474); a followed mix has it in its follow block ──
                downloadButton?.takeIf { !it.followed }?.let { button ->
                    item(key = "download") {
                        DownloadButton(
                            state = button,
                            onClick = { viewModel.toggleDownload() },
                            modifier = Modifier.padding(start = HeaderGutter, end = HeaderGutter, bottom = 8.dp),
                        )
                    }
                }

                // ── Followed mix: sharer, Download, Unfollow ────────────
                follow?.takeIf { it.readOnly }?.let { f ->
                    item(key = "follow") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = HeaderGutter, vertical = 8.dp)) {
                            Text("Following · from ${f.sharedBy ?: "a friend"}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            downloadButton?.takeIf { it.followed }?.let { button ->
                                DownloadButton(
                                    state = button,
                                    onClick = { viewModel.toggleDownload() },
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                            // Unfollow removes the playlist (and can take its downloads): second tap confirms.
                            var confirmUnfollow by remember { mutableStateOf(false) }
                            TextButton(onClick = { if (confirmUnfollow) viewModel.unfollow(onBack) else confirmUnfollow = true }) {
                                Text(if (confirmUnfollow) "Tap again to unfollow" else "Unfollow", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                // ── Search filter bar ───────────────────────────────────
                if (state.showSearch) {
                    item(key = "search") {
                        SearchFilterBar(
                            query = state.searchQuery,
                            onQueryChanged = viewModel::onSearchQueryChanged,
                            onClear = viewModel::clearSearch,
                        )
                    }
                }

                // ── Empty search results ───────────────────────────────
                if (state.tracks.isEmpty() && state.searchQuery.isNotEmpty()) {
                    item(key = "no-results") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "No matching songs",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // ── Custom-mix building / empty state ───────────────────
                // A freshly created mix populates asynchronously; show a
                // "Building…" state instead of a blank body, and a clear
                // "found nothing" state if discovery comes up empty.
                if (state.tracks.isEmpty() && state.searchQuery.isEmpty()) {
                    when (buildState) {
                        MixBuildState.BUILDING -> item(key = "mix-building") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 56.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = "Building your mix…",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Finding fresh tracks from your genres — this can take a moment.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 32.dp),
                                )
                            }
                        }
                        MixBuildState.EMPTY -> item(key = "mix-empty") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 56.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Couldn't find tracks",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Try editing this mix with different genres or moods.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 32.dp),
                                )
                            }
                        }
                        MixBuildState.READY -> Unit
                    }
                }

                // ── Track list ──────────────────────────────────────────
                itemsIndexed(
                    items = state.tracks,
                    key = { index, track -> "${track.id}:${track.collectionPosition ?: index}" },
                ) { index, track ->
                    DetailTrackRow(
                        track = track,
                        trackNumber = index + 1,
                        isPlaying = track.id == state.currentlyPlayingTrackId,
                        onClick = {
                            if (selection.isActive) selection.toggle(track.id)
                            else viewModel.playTrack(track.id, track.collectionPosition)
                        },
                        onLongPress = { if (!selection.isActive) selectedTrack = track else selection.toggle(track.id) },
                        isResolving = track.id == tappedTrackId,
                        selectionActive = selection.isActive,
                        selected = selection.isSelected(track.id),
                        onMoreClick = { selectedTrack = track },
                    )

                    // Subtle divider between rows (skip after last item).
                    if (index < state.tracks.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 80.dp, end = 20.dp),
                            thickness = 0.5.dp,
                            color = extendedColors.glassBorder,
                        )
                    }
                }
            }
            VerticalScrollbar(state = listState)
            // "Now playing ↑/↓" while the playing song is scrolled out of sight.
            NowPlayingJumpChip(
                listState = listState,
                trackIndex = remember(state.tracks, state.currentlyPlayingTrackId) {
                    state.tracks.indexOfFirst { it.id == state.currentlyPlayingTrackId }
                },
                trackCount = state.tracks.size,
                enabled = !selection.isActive,
            )
        }

        // ── Selection chrome (overlaid contextual top + bottom bars) ────────
        val selectedTracks = state.tracks.filter { it.id in selection.selectedIds }
        val selectedIds = selection.selectedIds.toList()

        // Aggregate download state: if every selected track is already on disk,
        // offer Remove download; otherwise offer Download.
        val allDownloaded = selectedTracks.isNotEmpty() && selectedTracks.all { it.isDownloaded }

        // Action order: Delete must stay within the first four (visible) and
        // Play next collapses into the ⋮ overflow as the least-used action.
        // In a Listen Together session "Add to queue" hides; Play next says what it does there (as in TrackOptionsSheet).
        val listenRole = com.stash.core.ui.components.LocalListenTogetherRole.current
        // Batch "Remove download" deletes files that can take hours to fetch again (a whole
        // Select all, one mis-tap from the confirmed Delete): confirm it first (shared dialog).
        var confirmRemoveDownloads by remember { mutableStateOf<List<Track>?>(null) }
        confirmRemoveDownloads?.let { tracks ->
            RemoveDownloadsConfirmDialog(
                count = tracks.size,
                totalBytes = tracks.sumOf { it.fileSizeBytes },
                onConfirm = {
                    viewModel.removeDownloadsForSelected(tracks.map { it.id })
                    selection.clear()
                    confirmRemoveDownloads = null
                },
                onDismiss = { confirmRemoveDownloads = null },
            )
        }
        val selectionActions = listOfNotNull(
            SelectionAction("add_queue", "Add to queue", Icons.Default.PlaylistAdd) {
                viewModel.addSelectedToQueue(selectedTracks); selection.clear()
            }.takeIf { listenRole == com.stash.core.ui.components.ListenTogetherRole.NONE },
            SelectionAction("add_playlist", "Add to playlist", Icons.Default.PlaylistAddCheck) {
                showBatchSave = true
            },
            if (allDownloaded) {
                SelectionAction("remove_download", "Remove download", Icons.Default.DownloadDone) {
                    if (removeDownloadsNeedsConfirm(selectedTracks.size)) {
                        confirmRemoveDownloads = selectedTracks
                    } else {
                        viewModel.removeDownloadsForSelected(selectedIds); selection.clear()
                    }
                }
            } else {
                SelectionAction("download", "Download", Icons.Default.Download) {
                    viewModel.downloadSelected(selectedIds); selection.clear()
                }
            },
            if (readOnly) null else SelectionAction("delete", "Delete", Icons.Default.Delete) {
                showBatchDelete = true
            },
            SelectionAction("play_next", com.stash.core.ui.components.playNextLabel(listenRole, "Play next"), Icons.Default.PlaylistPlay) {
                viewModel.playSelectedNext(selectedTracks); selection.clear()
            },
        )

        SelectionScaffoldOverlay(
            selection = selection,
            allIds = state.tracks.map { it.id },
            actions = selectionActions,
        )
    }

    // ── Track options bottom sheet ───────────────────────────────────────
    if (selectedTrack != null) {
        ModalBottomSheet(
            onDismissRequest = { selectedTrack = null },
            sheetState = sheetState,
            containerColor = extendedColors.elevatedSurface,
        ) {
            TrackOptionsSheet(
                track = selectedTrack!!,
                onSelectMultiple = { selected ->
                    selectedTrack = null
                    selection.enter(selected.id)
                },
                onPlayNext = {
                    viewModel.playNext(it)
                    selectedTrack = null
                },
                onAddToQueue = {
                    viewModel.addToQueue(it)
                    selectedTrack = null
                },
                onSaveToPlaylist = {
                    trackToSave = it
                    selectedTrack = null
                },
                onDismiss = { selectedTrack = null },
                onDelete = { t: Track ->
                    // Hand off to the confirmation dialog so the user can
                    // choose "delete only" vs "delete and block future
                    // syncs". Closing the sheet here prevents it from
                    // lingering behind the dialog.
                    trackToDelete = t
                    selectedTrack = null
                }.takeUnless { readOnly },
                onDownload = {
                    viewModel.queueDownload(it.id)
                    selectedTrack = null
                },
                onRemoveDownload = {
                    viewModel.removeDownload(it.id)
                    selectedTrack = null
                },
                onShare = { trackToShare = it; selectedTrack = null },
            )
        }
    }

    // ── Share mix sheet ──
    if (showShareSheet) state.playlist?.let { p ->
        com.stash.feature.library.share.ShareMixSheet(p.id, p.name, p.trackCount, onDismiss = { showShareSheet = false })
    }

    // ── Share links sheet ──────────────────────────────────────────────────
    trackToShare?.let { t ->
        com.stash.core.ui.components.ShareTrackSheet(
            track = t,
            onDismiss = { trackToShare = null },
        )
    }

    // ── Save to Playlist sheet ─────────────────────────────────────────────
    if (trackToSave != null) {
        com.stash.core.ui.components.SaveToPlaylistSheet(
            playlists = userPlaylists.map {
                com.stash.core.ui.components.PlaylistInfo(it.id, it.name, it.trackCount)
            },
            onSaveToPlaylist = { playlistId ->
                viewModel.saveTrackToPlaylist(trackToSave!!.id, playlistId)
                trackToSave = null
            },
            onCreatePlaylist = { name ->
                viewModel.createPlaylistAndAddTrack(name, trackToSave!!.id)
                trackToSave = null
            },
            onDismiss = { trackToSave = null },
        )
    }

    // ── Batch Save to Playlist sheet ───────────────────────────────────────
    // Reuses the same composable as the single-track path; the batch flag picks
    // the multi-id callbacks and clears the selection once the save dispatches.
    if (showBatchSave) {
        val batchIds = selection.selectedIds.toList()
        com.stash.core.ui.components.SaveToPlaylistSheet(
            playlists = userPlaylists.map {
                com.stash.core.ui.components.PlaylistInfo(it.id, it.name, it.trackCount)
            },
            onSaveToPlaylist = { playlistId ->
                viewModel.saveSelectedToPlaylist(batchIds, playlistId)
                showBatchSave = false
                selection.clear()
            },
            onCreatePlaylist = { name ->
                viewModel.createPlaylistAndAddTracks(name, batchIds)
                showBatchSave = false
                selection.clear()
            },
            onDismiss = { showBatchSave = false },
        )
    }

    // ── Delete track confirmation dialog ──────────────────────────────────
    trackToDelete?.let { track ->
        val isDownloadsMix = state.playlist?.type == PlaylistType.DOWNLOADS_MIX
        var alsoBlacklist by remember(track.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { trackToDelete = null },
            title = {
                Text(
                    if (localPlaylistEdit) stringResource(R.string.sonora_playlist_remove_occurrence_title, track.title)
                    else if (isDownloadsMix) "Delete from library?" else "Delete ${track.title}?"
                )
            },
            text = {
                Column {
                    Text(
                        text = if (localPlaylistEdit) {
                            stringResource(R.string.sonora_playlist_remove_occurrence_message)
                        } else if (isDownloadsMix) {
                            "This track will be deleted from your library and the audio file removed from disk."
                        } else {
                            "Removes the song from this playlist. If it's also in Liked Songs or an in-app playlist, the file stays so those lists keep playing."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (!isDownloadsMix && !localPlaylistEdit) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { alsoBlacklist = !alsoBlacklist },
                        ) {
                            Checkbox(
                                checked = alsoBlacklist,
                                onCheckedChange = { alsoBlacklist = it },
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Also block this song from future syncs",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = "Blocked songs never re-download. Unblock in Settings later.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteTrackFromPlaylist(track, alsoBlacklist && !localPlaylistEdit)
                        trackToDelete = null
                    },
                ) {
                    Text(
                        text = if (localPlaylistEdit) stringResource(R.string.sonora_playlist_remove_occurrence_action)
                        else if (isDownloadsMix) "Delete" else if (alsoBlacklist) "Delete & Block" else "Delete",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { trackToDelete = null }) { Text("Cancel") }
            },
        )
    }

    // ── Batch delete confirmation dialog ──────────────────────────────────
    // Mirrors the single-track dialog (same wording / "also block" toggle),
    // pluralised across the current selection.
    if (showBatchDelete) {
        val isDownloadsMix = state.playlist?.type == PlaylistType.DOWNLOADS_MIX
        val batchTracks = state.tracks.filter { it.id in selection.selectedIds }
        val n = batchTracks.size
        var alsoBlacklist by remember(showBatchDelete) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showBatchDelete = false },
            title = {
                Text(
                    if (isDownloadsMix) "Delete $n song${if (n != 1) "s" else ""} from library?"
                    else "Remove $n song${if (n != 1) "s" else ""} from this playlist?"
                )
            },
            text = {
                Column {
                    Text(
                        text = if (localPlaylistEdit) {
                            stringResource(R.string.sonora_playlist_remove_selection_message)
                        } else if (isDownloadsMix) {
                            "These tracks will be deleted from your library and their audio files removed from disk."
                        } else {
                            "Removes the songs from this playlist. If any are also in Liked Songs or an in-app playlist, the file stays so those lists keep playing."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (!isDownloadsMix && !localPlaylistEdit) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { alsoBlacklist = !alsoBlacklist },
                        ) {
                            Checkbox(
                                checked = alsoBlacklist,
                                onCheckedChange = { alsoBlacklist = it },
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Also block these songs from future syncs",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = "Blocked songs never re-download. Unblock in Settings later.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteSelected(batchTracks, alsoBlacklist && !localPlaylistEdit)
                        showBatchDelete = false
                        selection.clear()
                    },
                ) {
                    Text(
                        text = if (localPlaylistEdit) stringResource(R.string.sonora_playlist_remove_occurrence_action)
                        else if (isDownloadsMix) "Delete" else if (alsoBlacklist) "Delete & Block" else "Delete",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDelete = false }) { Text("Cancel") }
            },
        )
    }

    SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
    ) { data -> Snackbar(snackbarData = data) }
}

// ── Header composable ───────────────────────────────────────────────────────

/** Side padding of the header's text, shared by the Download button and follow block under it so they line up. */
private val HeaderGutter = 20.dp

/**
 * Displays the playlist artwork, title, metadata subtitle, and action buttons.
 * A gradient scrim overlays the bottom of the artwork for text readability.
 */
@Composable
private fun PlaylistHeader(
    state: PlaylistDetailUiState,
    bulkPlayInFlight: BulkPlayAction?,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onToggleSearch: () -> Unit,
    onShare: () -> Unit,
    readOnly: Boolean,
    onCopy: (() -> Unit)? = null,
    onSetImage: () -> Unit,
) {
    val playlist = state.playlist ?: return
    val mayEditCover = playlist.type == PlaylistType.CUSTOM && !readOnly
    var actionsExpanded by remember { mutableStateOf(false) }

    NonstopCollectionHero(
        title = playlist.name,
        subtitle = null,
        artwork = playlist.artUrl,
        fallbackIcon = Icons.Default.MusicNote,
        onBack = onBack,
        metadata = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceIndicator(source = playlist.source, size = 8.dp, showLabel = true)
                Text(
                    text = "•",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val trackCount = state.tracks.size
                Text(
                    text = "$trackCount track${if (trackCount != 1) "s" else ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val duration = state.tracks.sumOf { it.durationMs }
                if (duration > 0) {
                    Text(
                        text = "• ${formatTotalDuration(duration)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        actions = {
            // Play and shuffle no longer compete with three icon buttons on
            // small phones. Search, share and editable cover live in a real
            // overflow menu, keeping every original action one extra tap away.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                BulkPlayButtonBox(
                    modifier = Modifier.weight(1f),
                    showProgress = bulkPlayInFlight == BulkPlayAction.PLAY_ALL,
                ) {
                    Button(
                        onClick = onPlayAll,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(21.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.nonstop_collection_play), maxLines = 1, style = MaterialTheme.typography.labelLarge)
                    }
                }
                BulkPlayButtonBox(
                    modifier = Modifier.weight(1f),
                    showProgress = bulkPlayInFlight == BulkPlayAction.SHUFFLE_ALL,
                ) {
                    OutlinedButton(
                        onClick = onShuffle,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.nonstop_collection_shuffle), maxLines = 1, style = MaterialTheme.typography.labelLarge)
                    }
                }
                Box {
                    IconButton(onClick = { actionsExpanded = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.nonstop_collection_more),
                        )
                    }
                    DropdownMenu(
                        expanded = actionsExpanded,
                        onDismissRequest = { actionsExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.nonstop_collection_search)) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            onClick = { actionsExpanded = false; onToggleSearch() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.nonstop_collection_share)) },
                            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                            onClick = { actionsExpanded = false; onShare() },
                        )
                        if (onCopy != null) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.shared_mix_save_copy)) },
                                onClick = { actionsExpanded = false; onCopy() })
                        }
                        if (mayEditCover) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.nonstop_collection_cover)) },
                                leadingIcon = { Icon(Icons.Default.Image, contentDescription = null) },
                                onClick = { actionsExpanded = false; onSetImage() },
                            )
                        }
                    }
                }
            }
        },
    )
}

/**
 * A header button's icon + label that never wraps. With three icon buttons beside them (an editable
 * playlist), Play All and Shuffle get ~70dp each on a 392dp phone (Pixel 5, default scale), less than
 * icon + gap + "Shuffle", so the label broke as "Shuffl / e". The icon drops out when both don't fit,
 * measured against the real text, so it adapts to font scale and language.
 */
@Composable
private fun IconLabel(icon: ImageVector, text: String) {
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        val textWidth = with(density) { measurer.measure(text, style, maxLines = 1).size.width.toDp() }
        val showIcon = textWidth + 28.dp <= maxWidth // 20dp icon + 8dp gap
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showIcon) {
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(text = text, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The page's Download button (#474), after Spotify's: "Download" while off; "Downloading 3 of 12"
 * with a ring that fills as songs land; "Downloaded", in the primary color (Spotify's green), once
 * every song is on the phone. Shaped like the header's Shuffle button, but in the plain text color
 * until it's done, so it stays quieter than Play All. It wraps its label and resizes smoothly.
 */
@Composable
private fun DownloadButton(state: DownloadButtonState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = if (state.complete) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    OutlinedButton(
        onClick = onClick,
        // TalkBack: "Downloading 3 of 12, On, Button", as the switch it replaced said On/Off.
        modifier = modifier
            .animateContentSize()
            .semantics { stateDescription = if (state.on) "On" else "Off" },
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
    ) {
        // One 20dp slot for the icon or the ring, so the label never shifts between states.
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            when {
                !state.on -> Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                state.complete -> Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                else -> CircularProgressIndicator(
                    progress = { state.downloaded.toFloat() / state.total },
                    // The label already says how far along it is; "25 percent" would repeat it.
                    modifier = Modifier.size(18.dp).clearAndSetSemantics {},
                    strokeWidth = 2.dp,
                    trackColor = StashTheme.extendedColors.glassBorderBright,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(state.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
