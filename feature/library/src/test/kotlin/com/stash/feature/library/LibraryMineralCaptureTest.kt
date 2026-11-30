package com.stash.feature.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.stash.core.model.MusicSource
import com.stash.core.model.Track
import com.stash.core.ui.selection.rememberSelectionState
import com.stash.core.ui.theme.StashTheme
import com.stash.core.ui.visual.VisualTheme
import com.stash.data.download.files.LocalImportState
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Render the actual LibraryContent with fixture data; no network, no mock layout. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [28, 34], qualifiers = "pt-rBR-w412dp-h960dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryMineralCaptureTest(private val width: Int, private val fontScale: Float) {
    @get:Rule val compose = createComposeRule()

    @Test fun captureProductionLibraryAndVerifyNavigation() {
        val tracks = listOf(
            Track(id = 1L, title = "CAN YOU FEEL IT", artist = "Polyphia", album = "Polyphia",
                source = MusicSource.BOTH, durationMs = 240_000L),
            Track(id = 2L, title = "Palco", artist = "Gilberto Gil", album = "Luar",
                source = MusicSource.SPOTIFY, durationMs = 267_000L),
            Track(id = 3L, title = "Decode", artist = "Paramore", album = "Decode",
                source = MusicSource.YOUTUBE, durationMs = 250_000L),
        )
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                StashTheme(darkTheme = true) {
                    VisualTheme {
                        var tab by remember { mutableStateOf(LibraryTab.LIKED) }
                        var origin by remember { mutableStateOf(LikedFilter.ALL) }
                        Box(Modifier.requiredSize(width.dp, 740.dp).testTag("library-capture")) {
                            LibraryContent(
                                state = LibraryUiState(activeTab = tab, isLoading = false,
                                    currentlyPlayingTrackId = 1L, tracks = tracks),
                                searchQuery = "", importState = LocalImportState.Idle,
                                onShuffleLibrary = {}, onShuffleLiked = {},
                                onTabSelected = { tab = it }, onOpenDownloads = { tab = LibraryTab.TRACKS },
                                onSearchQueryChanged = {}, onSortOrderChanged = {}, onSourceFilterChanged = {},
                                onTrackClick = {}, onPlayNext = {}, onAddToQueue = {}, onDeleteTrack = { _, _ -> },
                                onPlayPlaylist = {}, onAddPlaylistToQueue = {}, onRemovePlaylist = {},
                                onDeletePlaylist = { _, _, _ -> }, onSetPlaylistImage = { _, _ -> },
                                onRemovePlaylistImage = {}, onTogglePlaylistPinned = {}, onTogglePlaylistOnHome = {},
                                onViewAlbum = {}, onPlayArtist = {}, onAddArtistToQueue = {}, onDeleteArtist = {},
                                onPlayAlbum = { _, _ -> }, onAddAlbumToQueue = { _, _ -> }, onOpenAlbum = {},
                                onStartImport = {}, onCancelImport = {}, onDismissImport = {},
                                selection = rememberSelectionState(), userPlaylists = emptyList(),
                                onSaveToPlaylist = { _, _ -> }, onCreatePlaylistWithTrack = { _, _ -> },
                                onDownloadTrack = {}, onRemoveDownloadTrack = {},
                                likedTracks = tracks, likedFilter = origin,
                                likedSources = setOf(LikedFilter.STASH, LikedFilter.SPOTIFY),
                                onSelectLikedSource = { origin = it }, onPlayLikedTrack = {},
                            )
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("library-category-tabs").assertExists()
        compose.onNodeWithTag("library-liked-origins").assertExists()
        compose.onNodeWithText("Músicas").assertDoesNotExist()
        compose.onNodeWithText("Curtidas").assertIsSelected()
        compose.onNodeWithText("Todas").assertIsSelected()
        for (label in listOf("Curtidas", "Playlists", "Artistas", "Álbuns")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals("Category must not break: $label", 1, layouts.single().lineCount)
        }
        val bounds = compose.onNodeWithTag("library-capture").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val output = File("build/reports/tests/testDebugUnitTest/sonora-library").apply { mkdirs() }
            val bitmap = Bitmap.createBitmap(width, 740, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.translate(-bounds.left, -bounds.top)
            view.draw(canvas)
            File(output, "library-api${android.os.Build.VERSION.SDK_INT}-${width}-font${fontScale}.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        compose.onNodeWithText("Spotify").performClick().assertIsSelected()
        compose.onNodeWithText("Curtidas").assertIsSelected()
    }

    companion object {
        @JvmStatic @Parameters(name = "{0}dp-font{1}")
        fun sizes() = listOf(arrayOf<Any>(360, 1f), arrayOf<Any>(393, 1f), arrayOf<Any>(360, 1.5f))
    }
}
