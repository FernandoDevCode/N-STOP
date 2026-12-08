package com.stash.feature.search.engine

import android.util.Log
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import com.stash.feature.search.spotify.SpotifyWebCatalog
import android.os.SystemClock
import androidx.annotation.MainThread
import com.stash.core.data.db.dao.TrackDao
import com.stash.data.ytmusic.SearchUnavailableException
import com.stash.data.ytmusic.YTMusicApiClient
import com.stash.data.ytmusic.YouTubeWebHttpException
import com.stash.data.ytmusic.YouTubeWebTransportException
import com.stash.data.ytmusic.YouTubeWebSearchClient
import com.stash.feature.search.SearchSourcePreferences
import com.stash.feature.search.contract.CatalogIdentity
import com.stash.feature.search.contract.CatalogSource
import com.stash.feature.search.contract.RecentSearchItem
import com.stash.feature.search.contract.RecentSearchKind
import com.stash.feature.search.contract.SearchResultAction
import com.stash.feature.search.contract.SearchResultType
import com.stash.feature.search.contract.SearchSourceSelection
import com.stash.feature.search.contract.SourceSearchState
import com.stash.feature.search.contract.UniversalSearchActions
import com.stash.feature.search.contract.UniversalSearchResult
import com.stash.feature.search.contract.UnavailableReason
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.OkHttpClient

class UniversalSearchSessionFactory @Inject internal constructor(
    private val music: YTMusicApiClient,
    http: OkHttpClient,
    private val preferences: SearchSourcePreferences,
    private val history: UniversalSearchHistory,
    @ApplicationContext private val context: Context,
    private val trackDao: TrackDao,
) {
    private val youtube = YouTubeWebSearchClient(http)
    private val providers: Map<CatalogSource, CatalogSearch> = mapOf(
        CatalogSource.YOUTUBE to { query ->
            youtube.search(query).videos.map { it.toUniversalSearchResult() }
        },
        CatalogSource.YOUTUBE_MUSIC to { query ->
            rankMusicSearch(query, music.searchCatalog(query).map { it.toUniversalSearchResult() })
        },
    )

    /** The scope belongs to one Search back-stack entry and runs on the main dispatcher. */
    @MainThread
    suspend fun open(
        scope: CoroutineScope,
        onNavigate: (UniversalSearchResult) -> Unit,
        onOpenRecent: (RecentSearchItem) -> Unit,
        onPlay: (UniversalSearchResult, String?) -> Unit,
    ): UniversalSearchSession {
        val catalog = SpotifyWebCatalog(context)
        scope.coroutineContext[Job]?.invokeOnCompletion { catalog.close() }
        val session = UniversalSearchSession(
            scope, providers + (CatalogSource.SPOTIFY to { query: String -> catalog.search(query) }),
            preferences.read().copy(spotifyPrimary = true), preferences::save, history,
            onNavigate, onOpenRecent, play = onPlay, webTimeoutMs = 30_000,
            timeoutMs = 45_000, releaseCatalog = catalog::close, catalogVisibility = catalog::setVisible,
        )
        // A local snapshot is optional evidence: never delay the first provider request
        // or recompute the whole library on every keystroke/download status change.
        scope.launch {
            try {
                val affinity = withContext(Dispatchers.Default) {
                    LikedSearchAffinity.from(trackDao.getLikedSearchMetadata())
                }
                session.updateLikedAffinity(affinity)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Log.w("UniversalSearch", "Could not read local liked metadata", error)
            }
        }
        return session
    }
}

internal typealias CatalogSearch = suspend (String) -> List<UniversalSearchResult>

/** Keep this instance as long as the Search back-stack entry exists. */
@MainThread
class UniversalSearchSession internal constructor(
    private val scope: CoroutineScope,
    private val providers: Map<CatalogSource, CatalogSearch>,
    initialSelection: SearchSourceSelection,
    private val saveSelection: (SearchSourceSelection) -> Unit,
    private val history: UniversalSearchHistory,
    private val navigate: (UniversalSearchResult) -> Unit,
    private val openRecent: (RecentSearchItem) -> Unit,
    private val debounceMs: Long = 300,
    private val timeoutMs: Long = 15_000,
    private val artwork: suspend (UniversalSearchResult) -> String? = { null },
    private val play: (UniversalSearchResult, String?) -> Unit = { _, _ -> },
    private val webTimeoutMs: Long = timeoutMs,
    private val releaseCatalog: () -> Unit = {},
    private val catalogVisibility: (Boolean) -> Unit = {},
) : UniversalSearchActions {
    internal fun setCatalogVisible(visible: Boolean) = catalogVisibility(visible)

    private val mutableState = MutableStateFlow(
        UniversalSearchEngine.aggregate("", initialSelection.normalizedVisibleFilters(), emptyMap()),
    )
    val state = mutableState.asStateFlow()

    private var likedAffinity = LikedSearchAffinity.empty()

    internal fun updateLikedAffinity(affinity: LikedSearchAffinity) {
        likedAffinity = affinity
        val current = state.value
        if (current.query.isNotBlank()) publish(current.query, current.selection, current.sourceStates)
    }

    private var queryEnteredAtMs = 0L
    private var firstResultsMeasured = false
    private var pendingQuery: Job? = null
    private val jobs = mutableMapOf<CatalogSource, Job>()
    private var artworkJob: Job? = null
    private var visibleResultKeys = emptySet<String>()
    private val attemptedArtwork = mutableSetOf<String>()

    init {
        scope.launch {
            history.recent.catch { error ->
                if (error !is IOException) throw error
                Log.w("UniversalSearch", "Could not read recent searches", error)
            }.collect { recent ->
                mutableState.value = state.value.copy(recentSearches = recent.filter { it.resultIdentity?.source != CatalogSource.SPOTIFY || (state.value.selection.spotifyPrimary && it.browseIdentity != null) })
            }
        }
    }

    override fun onQueryChanged(query: String) {
        val current = state.value
        if (query == current.query) return
        queryEnteredAtMs = SystemClock.elapsedRealtime()
        firstResultsMeasured = false
        pendingQuery?.cancel()
        pendingQuery = null
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        resetArtworkWork()
        publish(query, current.selection, emptyMap())
        if (!eligible(query)) releaseCatalog()
        if (eligible(query)) {
            pendingQuery = scope.launch {
                delay(debounceMs)
                pendingQuery = null
                startQuery()
            }
        }
    }

    override fun onSearchSubmitted() {
        val query = state.value.query
        if (!eligible(query)) return
        writeHistory { record(queryHistoryItem(query)) }
        if (pendingQuery != null) {
            pendingQuery?.cancel()
            pendingQuery = null
            startQuery()
        }
    }

    private fun startQuery() {
        // Independent requests; neither provider can inject into the other's chip.
        state.value.selection.activeCatalogs.forEach { start(it) }
    }

    override fun onClearQuery() = onQueryChanged("")

    // Sources are fixed in the UI. Retain the actions interface for old callers.
    override fun onSourceToggled(source: CatalogSource) = Unit
    override fun onPinToggled() = Unit
    override fun onRestoreDefaultSources() = Unit
    override fun onRetrySource(source: CatalogSource) {
        val failure = state.value.sourceStates[source] as? SourceSearchState.Error ?: return
        if (source in state.value.selection.activeCatalogs && failure.canRetry) start(source, isRetry = true)
    }
    override fun onLoadMore(query: String, type: SearchResultType) = Unit

    override fun onResultAction(
        result: UniversalSearchResult,
        action: SearchResultAction,
        displayedArtworkUrl: String?,
    ) {
        val current = state.value
        if (!result.supports(action) || result !in current.orderedResults) return
        val artworkUrl = displayedArtworkUrl?.takeIf {
            current.artworkOverrides[result.stableKey] == it
        } ?: result.artworkUrl
        if (action == SearchResultAction.PLAY && result.canPlayFromSearch()) {
            play(result, artworkUrl)
        } else if (action == SearchResultAction.NAVIGATE) {
            val routeArtwork = if (result.type == SearchResultType.ALBUM) artworkUrl else result.artworkUrl
            val target = result.copy(artworkUrl = routeArtwork)
            if (result.identity.source != CatalogSource.SPOTIFY) recordNavigation(target)
            navigate(target)
        }
    }

    internal fun recordNavigation(result: UniversalSearchResult, browseIdentity: CatalogIdentity? = null) {
        val item = resultHistoryItem(
            result.title, result.subtitle, result.identity, result.type, result.artworkUrl, browseIdentity,
        )
        writeHistory { record(item) }
    }

    override fun onRecentSelected(item: RecentSearchItem) {
        if (item !in state.value.recentSearches) return
        writeHistory { record(item) }
        when (item.kind) {
            RecentSearchKind.QUERY -> onQueryChanged(item.label)
            RecentSearchKind.RESULT -> openRecent(item)
        }
    }

    override fun onRecentRemoved(item: RecentSearchItem) = writeHistory { remove(item) }
    override fun onRecentCleared() = writeHistory { clear() }

    private fun writeHistory(write: suspend UniversalSearchHistory.() -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // A recorded action must survive leaving this Search entry.
            try {
                withContext(NonCancellable) { history.write() }
            } catch (error: IOException) {
                Log.w("UniversalSearch", "Could not save recent searches", error)
            }
        }
    }

    private fun start(source: CatalogSource, isRetry: Boolean = false) {
        val query = state.value.query
        jobs[source]?.cancel()
        update(source, SourceSearchState.Loading(query, isRetry = isRetry))
        jobs[source] = scope.launch {
            val status = try {
                val search = providers.getValue(source)
                val items = withTimeoutOrNull(if (source == CatalogSource.YOUTUBE) webTimeoutMs else timeoutMs) {
                    search(query.trim()).distinctBy(UniversalSearchResult::stableKey)
                }
                when {
                    items == null -> {
                        Log.w("UniversalSearch", "source=$source failure=timeout")
                        SourceSearchState.Error(query, "Search timed out", canRetry = true)
                    }
                    items.any { it.identity.source != source } ->
                        SourceSearchState.Error(query, "Invalid catalog response", canRetry = false)
                    items.isEmpty() -> SourceSearchState.Empty(query)
                    else -> SourceSearchState.Data(query, items)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (source == CatalogSource.YOUTUBE) {
                    val detail = when (error) {
                        is YouTubeWebHttpException -> "stage=${error.stage} status=${error.statusCode}"
                        is YouTubeWebTransportException -> "stage=${error.stage} kind=${error.cause?.javaClass?.simpleName}"
                        else -> "kind=${error.javaClass.simpleName}"
                    }
                    Log.w("UniversalSearch", "source=YOUTUBE $detail")
                }
                failure(query, error)
            }
            ensureActive()
            update(source, status)
        }
    }

    private fun resetArtworkWork() {
        artworkJob?.cancel()
        artworkJob = null
        visibleResultKeys = emptySet()
        attemptedArtwork.clear()
    }

    override fun onVisibleResultsChanged(query: String, stableKeys: Set<String>) {
        if (query != state.value.query || stableKeys == visibleResultKeys) return
        visibleResultKeys = stableKeys
        if (stableKeys.isEmpty() || artworkJob?.isActive == true) return

        artworkJob = scope.launch {
            // Keep one request in flight and take the next candidate from the latest viewport.
            while (true) {
                val result = state.value.orderedResults.firstOrNull {
                    it.stableKey in visibleResultKeys && it.stableKey !in attemptedArtwork && it.artworkKind() != null
                } ?: break
                val url = artwork(result)
                ensureActive()
                attemptedArtwork += result.stableKey
                val current = state.value
                if (url != null && result in current.orderedResults) {
                    mutableState.value = current.copy(artworkOverrides = current.artworkOverrides + (result.stableKey to url))
                }
            }
        }
    }

    private fun failure(query: String, error: Exception): SourceSearchState {
        val status = when (error) {
            is YouTubeWebHttpException -> error.statusCode
            is SearchUnavailableException -> error.statusCode
            else -> null
        }
        val canRetry = if (status != null) status < 0 || status in 500..599 || status in setOf(408, 429)
            else error is IOException
        return SourceSearchState.Error(query, "Catalog search failed", canRetry)
    }

    private fun update(source: CatalogSource, status: SourceSearchState) {
        val current = state.value
        publish(current.query, current.selection, current.sourceStates + (source to status))
    }

    private fun publish(
        query: String,
        selection: SearchSourceSelection,
        sourceStates: Map<CatalogSource, SourceSearchState>,
    ) {
        val current = state.value
        val base = UniversalSearchEngine.aggregate(query, selection, sourceStates, current.recentSearches)
        val aggregated = if (selection.spotifyPrimary) base.copy(
            personalizedPreviewKeys = personalizedTopPreviewKeys(query, base.orderedResults, likedAffinity),
        ) else base
        mutableState.value = if (query == current.query && current.artworkOverrides.isNotEmpty()) {
            val visibleKeys = aggregated.orderedResults.mapTo(hashSetOf()) { it.stableKey }
            aggregated.copy(artworkOverrides = current.artworkOverrides.filterKeys { it in visibleKeys })
        } else aggregated
        if (!firstResultsMeasured && query.isNotBlank() && mutableState.value.orderedResults.isNotEmpty()) {
            firstResultsMeasured = true
            Log.d("SonoraPerf", "search_first_results_ms=${SystemClock.elapsedRealtime() - queryEnteredAtMs}")
        }
    }

    private fun eligible(query: String): Boolean = query.isNotBlank()
}
