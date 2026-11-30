package com.stash.feature.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.stash.core.ui.visual.MineralEmission
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.stash.core.ui.visual.MineralGlow
import com.stash.core.ui.visual.MineralLight
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.stash.core.model.MusicSource
import com.stash.core.model.Track
import com.stash.core.model.Playlist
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
                        var tab by remember { mutableStateOf(LibraryTab.OVERVIEW) }
                        var origin by remember { mutableStateOf(LikedFilter.ALL) }
                        Box(Modifier.requiredSize(width.dp, 740.dp).testTag("library-capture")) {
                            LibraryContent(
                                state = LibraryUiState(activeTab = tab, isLoading = false,
                                    currentlyPlayingTrackId = 1L, tracks = tracks,
                                    playlists = listOf(Playlist(id = 10L, name = "Road trip", source = MusicSource.SPOTIFY)),
                                    artists = listOf(ArtistInfo("Polyphia", 3, 720_000L)),
                                    albums = listOf(AlbumInfo("Luar", "Gilberto Gil", 2))),
                                searchQuery = "", importState = LocalImportState.Idle,
                                onShuffleLibrary = {}, onShuffleLiked = {},
                                onTabSelected = { tab = it }, onOpenDownloads = { tab = LibraryTab.TRACKS },
                                onReturnToCollections = { tab = LibraryTab.OVERVIEW },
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
        compose.onNodeWithTag("library-liked-origins").assertDoesNotExist()
        compose.onNodeWithText("Músicas").assertDoesNotExist()
        compose.onNodeWithText("Todas").assertIsSelected()
        compose.onNodeWithText("Curtidas").assertExists()
        compose.onNodeWithText("CAN YOU FEEL IT").assertDoesNotExist()
        for (label in listOf("Todas", "Playlists", "Artistas", "Álbuns")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals("Category must not break: $label", 1, layouts.single().lineCount)
        }
        val bounds = compose.onNodeWithTag("library-capture").fetchSemanticsNode().boundsInRoot
        fun capture(name: String) {
            compose.runOnIdle {
                val output = File("build/reports/tests/testDebugUnitTest/sonora-library").apply { mkdirs() }
                val bitmap = Bitmap.createBitmap(width, 740, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.translate(-bounds.left, -bounds.top)
                view.draw(canvas)
                File(output, "${name}-api${android.os.Build.VERSION.SDK_INT}-${width}-font${fontScale}.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
        }
        capture("library-collections")
        compose.onNodeWithText("Curtidas").performClick()
        compose.onNodeWithTag("library-category-tabs").assertDoesNotExist()
        compose.onNodeWithTag("library-liked-origins").assertDoesNotExist()
        compose.onNodeWithText("CAN YOU FEEL IT").assertExists()
        capture("library-liked")
        compose.onNodeWithContentDescription("Ordenar e filtrar").performClick()
        compose.onNodeWithTag("library-liked-origins").assertExists()
        compose.onNode(hasText("Spotify") and hasClickAction()).performScrollTo().performClick().assertIsSelected()
        // System back dismisses the contextual sheet, not the collection.
        compose.onNodeWithTag("library-filter-close").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Voltar").performClick()
        compose.onNodeWithTag("library-category-tabs").assertExists()
        compose.onNodeWithText("Todas").assertIsSelected()
        compose.onNodeWithTag("library-liked-origins").assertDoesNotExist()
        compose.onNodeWithText("Artistas").also { if (fontScale > 1f) it.performScrollTo() }.performClick().assertIsSelected()
        compose.onNodeWithText("Polyphia").assertExists()
        compose.onNodeWithText("Road trip").assertDoesNotExist()
        compose.onNodeWithText("Todas").also { if (fontScale > 1f) it.performScrollTo() }.performClick().assertIsSelected()
        compose.onNodeWithText("Músicas baixadas").performClick()
        compose.onNodeWithTag("library-category-tabs").assertDoesNotExist()
        compose.onNodeWithContentDescription("Voltar").performClick()
        compose.onNodeWithTag("library-category-tabs").assertExists()
    }

    /** Fail on the old API-34 capture (zero halo) and the old weak API-28 bloom. */
    @Test fun glowHasMeasuredFalloffOnActualCanvas() {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                VisualTheme {
                    Box(
                        Modifier.requiredSize(100.dp, 64.dp)
                            .background(MineralLight.Background).testTag("glow-probe"),
                        contentAlignment = Alignment.Center,
                    ) {
                        MineralGlow(width = 44.dp, height = 2.25.dp)
                    }
                }
            }
        }
        val bounds = compose.onNodeWithTag("glow-probe").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(100, 64, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.translate(-bounds.left, -bounds.top)
            view.draw(canvas)
            fun red(y: Int) = android.graphics.Color.red(bitmap.getPixel(50, y))
            val center = (29..35).maxByOrNull { red(it) }!!
            val background = red(10)
            val near = maxOf(red(center - 3), red(center + 3))
            val far = maxOf(red(center - 6), red(center + 6))
            assertTrue("Mineral core must stay crisp: ${red(center)}", red(center) >= 230)
            assertTrue("Near halo must emit light, not disappear: ${near - background}", near - background >= 40)
            assertTrue("Outer halo must remain visible: ${far - background}", far - background >= 8)
            assertTrue("Halo must dissipate gradually", near > far && far > red(10))
            assertTrue("Both sides must emit light", minOf(red(center - 3), red(center + 3)) - background >= 25)
            assertTrue("No solid gray border outside the optical falloff", red(12) - background <= 2)
            val output = File("build/reports/tests/testDebugUnitTest/sonora-library").apply { mkdirs() }
            File(output, "glow-api${android.os.Build.VERSION.SDK_INT}-${width}-font${fontScale}.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }

    @Test fun opticalMaskIsLazyAndSurvivesReenteringComposition() {
        lateinit var view: View
        var shown by mutableStateOf(true)
        var active by mutableStateOf(false)
        val key = Any()
        var rasterizations = 0
        val mask: DrawScope.(Color) -> Unit = { color ->
            if (color == Color.White) rasterizations++
            drawRect(color, topLeft = Offset(size.width / 2f - 1f, 4f),
                size = Size(2f, size.height - 8f))
        }
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                VisualTheme {
                    Box(Modifier.requiredSize(100.dp, 64.dp)) {
                        if (shown) MineralEmission(active, Modifier.size(24.dp, 48.dp),
                            mask = mask, cacheKey = key)
                    }
                }
            }
        }
        fun draw() {
            compose.waitForIdle()
            compose.runOnIdle {
                val bitmap = Bitmap.createBitmap(100, 64, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                bitmap.recycle()
            }
        }
        draw()
        assertEquals(0, rasterizations)
        compose.runOnIdle { active = true }
        draw()
        assertEquals(1, rasterizations)
        compose.runOnIdle { shown = false }
        draw()
        compose.runOnIdle { shown = true }
        draw()
        assertEquals(1, rasterizations)
    }

    companion object {
        @JvmStatic @Parameters(name = "{0}dp-font{1}")
        fun sizes() = listOf(arrayOf<Any>(360, 1f), arrayOf<Any>(393, 1f), arrayOf<Any>(360, 1.5f))
    }
}
