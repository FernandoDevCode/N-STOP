package com.stash.feature.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.stash.core.model.MusicSource
import com.stash.core.model.Track
import com.stash.core.ui.components.TrackListItem
import com.stash.core.ui.theme.StashTheme
import com.stash.core.ui.visual.VisualTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "pt-rBR-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryReferenceVisualTest {
    @get:Rule val compose = createComposeRule()

    @Test fun underlinedTabsKeepRealCategoryAndOriginSelection() {
        compose.setContent {
            StashTheme(darkTheme = true) {
                VisualTheme {
                    var category by remember { mutableStateOf("Curtidas") }
                    var source by remember { mutableStateOf("Todas") }
                    Column(Modifier.width(360.dp)) {
                        LibraryUnderlineTabs(
                            labels = listOf("Curtidas", "Playlists", "Artistas", "Álbuns"),
                            selected = category,
                            onSelect = { category = it },
                        )
                        LibraryOriginSelector(
                            labels = listOf("Todas", "Sonora", "Spotify"),
                            selected = source,
                            onSelect = { source = it },
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("Curtidas").assertIsSelected()
        compose.onNodeWithText("Todas").assertIsSelected()
        compose.onNodeWithText("Spotify").performClick().assertIsSelected()
        compose.onNodeWithText("Curtidas").assertIsSelected()
        compose.onNodeWithText("Músicas").assertDoesNotExist()
        compose.onNodeWithText("Playlists").performClick().assertIsSelected()
        compose.onNodeWithText("Curtidas").assertIsNotSelected()
        compose.onNodeWithText("Spotify").assertIsSelected()
    }

    @Test fun libraryTrackKeepsPrimaryAndContextActionsWithoutPermanentOverflow() {
        var plays = 0
        var menus = 0
        compose.setContent {
            StashTheme(darkTheme = true) {
                VisualTheme {
                    TrackListItem(
                        track = Track(id = 1L, title = "Faixa", artist = "Artista", album = "Álbum",
                            durationMs = 240_000L, source = MusicSource.BOTH),
                        onClick = { plays++ },
                        onLongPress = { menus++ },
                        onMoreClick = { menus++ },
                        isPlaying = true,
                        libraryAppearance = true,
                        modifier = Modifier.testTag("library-track"),
                    )
                }
            }
        }
        compose.onNodeWithTag("library-track").performClick()
        compose.onNodeWithTag("library-track").performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(1, plays)
            assertEquals(1, menus)
        }
        compose.onNodeWithContentDescription("More options").assertDoesNotExist()
    }
}
