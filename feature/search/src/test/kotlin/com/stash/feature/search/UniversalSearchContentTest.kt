package com.stash.feature.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.stash.core.ui.visual.VisualTheme
import com.stash.data.ytmusic.YouTubeWebVideo
import com.stash.feature.search.contract.CatalogIdentity
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.CatalogSource.SPOTIFY
import com.stash.feature.search.contract.CatalogSource.YOUTUBE
import com.stash.feature.search.contract.CatalogSource.YOUTUBE_MUSIC
import com.stash.feature.search.contract.SearchReleaseMetadata
import com.stash.feature.search.contract.SearchResultAction
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.SearchSourceSelection
import com.stash.feature.search.contract.SourceSearchState
import com.stash.feature.search.contract.UniversalSearchActions
import com.stash.feature.search.contract.UniversalSearchResult
import com.stash.feature.search.contract.UniversalSearchUiState
import com.stash.feature.search.contract.VideoContinuation
import com.stash.feature.search.engine.queryHistoryItem
import com.stash.feature.search.engine.toUniversalSearchResult
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-w390dp-h840dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UniversalSearchContentTest {
    @get:Rule val compose = createComposeRule()
    private val actions = mock<UniversalSearchActions>()

    @Test
    fun `empty query shows history without Spotify selector or category chips`() {
        show(UniversalSearchUiState())
        compose.onNodeWithText("Search for a song, video, artist, or album.").assertExists()
        compose.onNodeWithText("Spotify").assertDoesNotExist()
        compose.onNodeWithText("YouTube").assertDoesNotExist()
        compose.onNodeWithText("YouTube Music").assertDoesNotExist()
        compose.onNodeWithTag("searchPin").assertDoesNotExist()
        compose.onNodeWithTag("searchRestoreDefaults").assertDoesNotExist()
        compose.onNodeWithText("Sources").assertDoesNotExist()
        compose.onNodeWithTag("searchCategories").assertDoesNotExist()
        compose.onNodeWithTag("searchSourceSettings").assertDoesNotExist()
        compose.onNodeWithTag("searchQuery").performTextInput("a")
        compose.onNodeWithTag("searchQuery").performImeAction()
        verify(actions).onQueryChanged("a")
        verify(actions).onSearchSubmitted()
        verify(actions, never()).onSourceToggled(any())
    }

    @Test
    fun `categories scroll at 280 dp and 150 percent font scale`() {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.5f)) {
                Box(Modifier.width(280.dp)) {
                    VisualTheme {
                        UniversalSearchContent(UniversalSearchUiState(query = "rock"), actions, autoFocus = false)
                    }
                }
            }
        }
        selectCategory("SONGS")
        compose.onNodeWithTag("searchCategorySONGS").assertIsSelected()
        selectCategory("TOP")
        compose.onNodeWithTag("searchCategoryTOP").assertIsSelected()
        compose.onNodeWithTag("searchSourceSettings").assertDoesNotExist()
    }

    @Test
    fun `changing query resets Top while updates to the same query preserve the category`() {
        val state = mutableStateOf(UniversalSearchUiState(query = "radiohead"))
        compose.setContent {
            VisualTheme { UniversalSearchContent(state.value, actions, autoFocus = false) }
        }
        selectCategory("ALBUMS")
        compose.onNodeWithTag("searchCategoryALBUMS").assertIsSelected()

        // A recomposition of the same query (including navigation back) keeps the chosen category.
        compose.runOnIdle {
            state.value = state.value.copy(recentSearches = listOf(queryHistoryItem("older")))
        }
        compose.onNodeWithTag("searchCategoryALBUMS").assertIsSelected()

        // Replacing one nonempty query with another must restore Top.
        compose.runOnIdle { state.value = state.value.copy(query = "slipknot") }
        compose.onNodeWithTag("searchCategoryTOP").assertIsSelected()
    }

    @Test
    fun `rapid category changes keep YouTube usable with music disabled`() {
        val video = YouTubeWebVideo("ABCDEFGHIJK", "Rock recording", "Artist", null, null, 0).toUniversalSearchResult()
        show(UniversalSearchUiState(
            query = "rock",
            selection = SearchSourceSelection(emptySet(), isPinned = true),
            sourceStates = mapOf(YOUTUBE to SourceSearchState.Data("rock", listOf(video))),
            orderedResults = listOf(video),
        ))
        for (chip in listOf("YOUTUBE", "TOP", "SONGS", "YOUTUBE")) selectCategory(chip)
        compose.onNodeWithTag("searchCategoryYOUTUBE").assertIsSelected()
        compose.onNodeWithTag(video.stableKey).assertHasClickAction().performClick()
        verify(actions).onResultAction(video, SearchResultAction.PLAY, null)
        verify(actions, never()).onSourceToggled(any())
        verify(actions, never()).onQueryChanged(any())
        verify(actions, never()).onLoadMore(any(), any())
    }

    @Test
    fun nativeVideoCannotBecomeTheBestMatchOrTriggerWeb() {
        val video = com.stash.data.ytmusic.YTMusicCatalogItem(
            com.stash.data.ytmusic.YTMusicCatalogItem.Kind.VIDEO, "ABCDEFGHIJK", "Native video",
            "Channel", null, 123000L, false, 0,
        ).toUniversalSearchResult()
        show(UniversalSearchUiState(
            query = "native",
            sourceStates = mapOf(YOUTUBE_MUSIC to SourceSearchState.Data("native", listOf(video))),
            orderedResults = listOf(video),
        ))
        compose.onNodeWithTag(video.stableKey).assertDoesNotExist()
        compose.onNodeWithText("Best match").assertDoesNotExist()
        selectCategory("SONGS")
        compose.onNodeWithTag(video.stableKey).assertDoesNotExist()
        verify(actions, never()).onVideosRequested(any())
    }

    @Test
    fun `Top and each music category exclude even the highest ranked YouTube result`() {
        val artist = hit(YOUTUBE_MUSIC, "artist", "Best artist", SearchResultType.ARTIST)
        val related = hit(YOUTUBE_MUSIC, "related", "Related artist", SearchResultType.ARTIST)
        val album = hit(YOUTUBE_MUSIC, "album", "A single", SearchResultType.ALBUM)
            .copy(release = SearchReleaseMetadata("A single", "2025", "single"))
        val track = hit(YOUTUBE_MUSIC, "shared", "Same recording", SearchResultType.TRACK)
        val musicVideo = hit(YOUTUBE_MUSIC, "ytm", "Music video", SearchResultType.VIDEO)
        val webVideo = hit(YOUTUBE, "shared", "Same recording", SearchResultType.VIDEO)
        val misclassifiedWeb = hit(YOUTUBE, "web-artist", "Non-catalog artist", SearchResultType.ARTIST)
        val music = listOf(artist, related, album, track)
        show(UniversalSearchUiState(
            query = "rock",
            sourceStates = mapOf(
                YOUTUBE_MUSIC to SourceSearchState.Data("rock", music + musicVideo),
                YOUTUBE to SourceSearchState.Data("rock", listOf(webVideo, misclassifiedWeb)),
            ),
            orderedResults = listOf(webVideo, misclassifiedWeb, musicVideo) + music,
        ))
        compose.onNodeWithText("Best match").assertExists()
        compose.onNodeWithTag(artist.stableKey).assertExists()
        compose.onNodeWithTag(musicVideo.stableKey).assertDoesNotExist()
        compose.onNodeWithTag(webVideo.stableKey).assertDoesNotExist()
        compose.onNodeWithTag(misclassifiedWeb.stableKey).assertDoesNotExist()
        compose.onNodeWithContentDescription("See all: Artists").performClick()
        compose.onNodeWithText("Best match").assertDoesNotExist()
        compose.onNodeWithTag("searchCategoryARTISTS").assertIsSelected()
        compose.onNodeWithTag(artist.stableKey).assertExists()
        compose.onNodeWithTag(related.stableKey).assertExists()
        compose.onNodeWithTag(album.stableKey).assertDoesNotExist()
        compose.onNodeWithTag(misclassifiedWeb.stableKey).assertDoesNotExist()
        selectCategory("ALBUMS")
        compose.onNodeWithTag(album.stableKey).assertExists()
        compose.onNodeWithTag(webVideo.stableKey).assertDoesNotExist()
        selectCategory("SONGS")
        compose.onNodeWithTag(track.stableKey).assertExists()
        compose.onNodeWithTag(musicVideo.stableKey).assertDoesNotExist()
        compose.onNodeWithTag(webVideo.stableKey).assertDoesNotExist()
        selectCategory("YOUTUBE")
        compose.onNodeWithTag(webVideo.stableKey).assertExists()
        compose.onNodeWithTag(track.stableKey).assertDoesNotExist()
        compose.onNodeWithTag(musicVideo.stableKey).assertDoesNotExist()
        verify(actions, never()).onQueryChanged(any())
        verify(actions, never()).onSearchSubmitted()
        verify(actions, never()).onSourceToggled(any())
        selectCategory("ALBUMS")
        compose.onNodeWithTag(album.stableKey).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("YouTube Music · Single").assertExists()
    }

    @Test
    fun `history supports open remove and clear even with no selected sources`() {
        val recent = queryHistoryItem("demo")
        show(UniversalSearchUiState(selection = SearchSourceSelection(emptySet()), recentSearches = listOf(recent)))
        compose.onNodeWithText("Select at least one source to search.").assertDoesNotExist()
        compose.onNodeWithTag("searchPin").assertDoesNotExist()
        compose.onNodeWithText("demo").performClick()
        compose.onNodeWithContentDescription("Remove demo from history").performClick()
        compose.onNodeWithText("Clear history").performClick()
        verify(actions).onRecentSelected(recent)
        verify(actions).onRecentRemoved(recent)
        verify(actions).onRecentCleared()
    }

    @Test
    fun `only a valid playback row can be tapped and only the pending row is disabled`() {
        val first = YouTubeWebVideo("ABCDEFGHIJK", "Track", "Artist", null, null, 0).toUniversalSearchResult()
        val second = YouTubeWebVideo("ABCDEFGHIJL", "Track (Live)", "Artist", null, null, 1).toUniversalSearchResult()
        val invalid = YouTubeWebVideo("invalid", "Unavailable", "Artist", null, null, 2).toUniversalSearchResult()
        val results = listOf(first, second, invalid)
        val state = UniversalSearchUiState(
            query = "track",
            sourceStates = mapOf(YOUTUBE to SourceSearchState.Data("track", results)),
            orderedResults = results,
        )
        val preparing = mutableStateOf<String?>(null)
        compose.setContent {
            VisualTheme { UniversalSearchContent(state, actions, autoFocus = false, preparingKey = preparing.value) }
        }
        selectCategory("YOUTUBE")
        compose.onNodeWithTag(invalid.stableKey).assertHasNoClickAction()
        compose.onNodeWithTag(first.stableKey).assertHasClickAction().performClick()
        verify(actions).onResultAction(first, SearchResultAction.PLAY, null)
        compose.runOnIdle { preparing.value = first.stableKey }
        compose.onNodeWithTag(first.stableKey).assertIsNotEnabled()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Preparing playback")).assertExists()
        compose.onNodeWithTag(second.stableKey).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("YouTube · Video").assertExists()
        compose.onNodeWithText("Play").performClick()
        verify(actions).onResultAction(second, SearchResultAction.PLAY, null)
    }

    @Test
    fun `lazy list reports result keys entering the viewport and ignores unrelated recomposition`() {
        val hits = (1..30).map { hit(YOUTUBE_MUSIC, "id$it", "Song $it", SearchResultType.TRACK) }
        val state = mutableStateOf(
            UniversalSearchUiState(
                query = "rock",
                sourceStates = mapOf(YOUTUBE_MUSIC to SourceSearchState.Data("rock", hits)),
                orderedResults = hits,
            ),
        )
        compose.setContent { VisualTheme { UniversalSearchContent(state.value, actions, autoFocus = false) } }
        selectCategory("SONGS")
        compose.waitForIdle()
        val initial = argumentCaptor<Set<String>>()
        verify(actions, atLeastOnce()).onVisibleResultsChanged(eq("rock"), initial.capture())
        assertTrue(hits.first().stableKey in initial.lastValue)
        assertFalse(initial.allValues.any { hits.last().stableKey in it })
        assertTrue(initial.allValues.flatten().all { key -> hits.any { it.stableKey == key } })

        clearInvocations(actions)
        compose.runOnIdle { state.value = state.value.copy(recentSearches = listOf(queryHistoryItem("demo"))) }
        compose.waitForIdle()
        verify(actions, never()).onVisibleResultsChanged(any(), any())

        compose.onNodeWithTag("searchList").performScrollToKey(hits.last().stableKey)
        compose.waitForIdle()
        val scrolled = argumentCaptor<Set<String>>()
        verify(actions, atLeastOnce()).onVisibleResultsChanged(eq("rock"), scrolled.capture())
        assertTrue(hits.last().stableKey in scrolled.lastValue)
        assertFalse(hits.first().stableKey in scrolled.lastValue)
    }

    @Test
    fun `YTM music list never invokes obsolete Spotify pagination`() {
        val tracks = (1..20).map { hit(YOUTUBE_MUSIC, "track$it", "Rock song $it", SearchResultType.TRACK) }
        show(UniversalSearchUiState(
            query = "rock",
            sourceStates = mapOf(YOUTUBE_MUSIC to SourceSearchState.Data("rock", tracks)),
            orderedResults = tracks,
        ))
        selectCategory("SONGS")
        compose.onNodeWithTag("searchList").performScrollToKey(tracks.last().stableKey)
        compose.waitForIdle()
        verify(actions, never()).onLoadMore(any(), any())
    }

    @Test
    fun `qualified miss offers explicit video search without presenting the original as a best match`() {
        val original = hit(SPOTIFY, "id", "Bound 2", SearchResultType.TRACK).copy(topRank = 0)
        show(UniversalSearchUiState(
            query = "bound 2 slowed", generation = 19,
            selection = SearchSourceSelection(spotifyPrimary = true),
            sourceStates = mapOf(SPOTIFY to SourceSearchState.Data("bound 2 slowed", listOf(original))),
            orderedResults = listOf(original),
        ))
        compose.onNodeWithText("All").assertExists()
        val xs = listOf("TOP", "SONGS", "ARTISTS", "ALBUMS", "YOUTUBE").map {
            compose.onNodeWithTag("searchCategory$it").getUnclippedBoundsInRoot().left.value
        }
        assertTrue(xs.zipWithNext().all { (a, b) -> b > a })
        compose.onNodeWithText("Best match").assertDoesNotExist()
        compose.onNodeWithTag(original.stableKey).assertIsDisplayed()
        verify(actions, never()).onVideosRequested(any())
        compose.onNodeWithText("Search YouTube").performClick()
        verify(actions).onVideosRequested(19)
        compose.onNodeWithTag("searchCategoryYOUTUBE").assertIsSelected()
    }

    @Test
    fun `each chip restores its own position after a route return and second page`() {
        val songs = (1..30).map { hit(SPOTIFY, "s$it", "Song $it", SearchResultType.TRACK).copy(providerRank = it) }
        val videos = (1..40).map { hit(YOUTUBE, "v$it", "Video $it", SearchResultType.VIDEO).copy(providerRank = it) }
        fun page(length: Int) = UniversalSearchUiState(
            query = "song", generation = 12,
            selection = SearchSourceSelection(spotifyPrimary = true),
            sourceStates = mapOf(
                SPOTIFY to SourceSearchState.Data("song", songs),
                YOUTUBE to SourceSearchState.Data("song", videos.take(length)),
            ),
            orderedResults = songs + videos.take(length),
        )
        val state = mutableStateOf(page(20))
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            VisualTheme { UniversalSearchContent(state.value, actions, autoFocus = false) }
        }
        selectCategory("SONGS")
        compose.onNodeWithTag("searchList").performScrollToIndex(14)
        compose.onNodeWithTag(songs[14].stableKey).assertIsDisplayed()
        val position = compose.onNodeWithTag(songs[14].stableKey).getUnclippedBoundsInRoot().top
        selectCategory("YOUTUBE")
        compose.onNodeWithTag("searchList").performScrollToIndex(10)
        compose.runOnIdle { state.value = page(40) }
        compose.onNodeWithTag("searchList").performScrollToIndex(26)
        compose.onNodeWithTag(videos[26].stableKey).assertIsDisplayed()
        selectCategory("SONGS")
        assertEquals(position, compose.onNodeWithTag(songs[14].stableKey).getUnclippedBoundsInRoot().top)
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("searchCategorySONGS").assertIsSelected()
        assertEquals(position, compose.onNodeWithTag(songs[14].stableKey).getUnclippedBoundsInRoot().top)
        selectCategory("YOUTUBE")
        compose.onNodeWithTag(videos[26].stableKey).assertIsDisplayed()
        verify(actions, never()).onQueryChanged(any())
    }

    @Test
    fun `a failed video page keeps rows and has a scoped retry`() {
        val video = hit(YOUTUBE, "first", "First video", SearchResultType.VIDEO)
        val page = SourceSearchState.Data(
            "rock", listOf(video), nextPage = VideoContinuation("next", 3),
            pageError = SourceSearchState.Error("rock", "internal", true),
        )
        show(UniversalSearchUiState(
            query = "rock", sourceStates = mapOf(YOUTUBE to page), orderedResults = listOf(video),
        ))
        selectCategory("YOUTUBE")
        compose.onNodeWithTag(video.stableKey).assertIsDisplayed()
        compose.onNodeWithText("internal").assertDoesNotExist()
        compose.onNodeWithContentDescription("Try searching again").performClick()
        verify(actions).onRetrySource(YOUTUBE)
        verify(actions, never()).onRetrySource(SPOTIFY)
        verify(actions, never()).onLoadMore(any(), any())
    }

    @Test
    fun `retry from the playback notice keeps the original selection and reports continuing audio`() {
        val song = hit(SPOTIFY, "id", "Song", SearchResultType.TRACK).copy(
            topRank = 0, supportedActions = setOf(SearchResultAction.PLAY),
        )
        val state = UniversalSearchUiState(
            query = "song", generation = 4,
            selection = SearchSourceSelection(spotifyPrimary = true),
            sourceStates = mapOf(SPOTIFY to SourceSearchState.Data("song", listOf(song))),
            orderedResults = listOf(song),
        )
        val notice = SearchNotice(
            SearchFailureCopy(R.string.universal_search_lookup_incomplete), song, 4, previousPlaying = true,
        )
        compose.setContent {
            VisualTheme { UniversalSearchContent(state, actions, autoFocus = false, notice = notice) }
        }
        compose.onNodeWithText("The previous track is still playing.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        compose.waitForIdle()
        verify(actions).onResultAction(song, SearchResultAction.PLAY, null)
        verify(actions, never()).onVideosRequested(any())
    }

    private fun selectCategory(category: String) {
        compose.onNodeWithTag("searchCategory$category").performScrollTo().performClick()
    }

    private fun show(state: UniversalSearchUiState) {
        compose.setContent { VisualTheme { UniversalSearchContent(state, actions, autoFocus = false) } }
    }

    private fun hit(source: CatalogSource, id: String, title: String, type: SearchResultType) =
        UniversalSearchResult(
            identity = CatalogIdentity(source, id),
            type = type, title = title, providerRank = 0, rankingScore = 1.0,
            supportedActions = if (type == SearchResultType.ARTIST) setOf(SearchResultAction.NAVIGATE) else emptySet(),
        )
}
