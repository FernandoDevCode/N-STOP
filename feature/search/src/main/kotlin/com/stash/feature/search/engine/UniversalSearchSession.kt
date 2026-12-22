package com.stash.feature.search.engine

import android.util.Log
import com.sonora.music.MusicTab
import com.sonora.music.MusicSearchRows
import com.stash.core.media.NativeCatalog
import com.stash.core.model.MusicEngineTrace
import com.stash.core.model.MusicEngineTrace.Outcome
import com.stash.core.model.MusicEngineTrace.Source
import com.stash.core.model.MusicEngineTrace.Stage
import com.stash.feature.search.contract.VideoContinuation
import androidx.annotation.MainThread
import com.stash.core.data.db.dao.TrackDao
import com.stash.data.ytmusic.SearchUnavailableException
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
import com.stash.feature.search.contract.CatalogFailure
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
import okhttp3.OkHttpClient

// Only initial, read-only catalog requests may retry. Never replay a cursor or an
// explicit server denial. The session's outer deadline still bounds both attempts.
internal suspend fun <T : Any> initialMusicSearch(request: suspend () -> T): T {
    val first = try {
        withTimeoutOrNull(10_000L) { request() }
    } catch (_: java.net.SocketTimeoutException) {
        null
    }
    if (first != null) return first
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
    return request()
}

class UniversalSearchSessionFactory @Inject internal constructor(
    http: OkHttpClient,
    private val preferences: SearchSourcePreferences,
    private val history: UniversalSearchHistory,
    private val music: NativeCatalog,
    private val trackDao: TrackDao,
) {
    private val youtube = YouTubeWebSearchClient(http)

    /** The scope belongs to one Search back-stack entry and runs on the main dispatcher. */
    @MainThread
    suspend fun open(
        scope: CoroutineScope,
        onNavigate: (UniversalSearchResult) -> Unit,
        onOpenRecent: (RecentSearchItem) -> Unit,
        onPlay: (UniversalSearchResult, String?) -> Unit,
    ): UniversalSearchSession {
        val session = UniversalSearchSession(
            scope, mapOf(CatalogSource.YOUTUBE_MUSIC to { query ->
                MusicSearchRows.from(query, 0, initialMusicSearch { music.search(query, MusicTab.ALL, null) }).state.orderedResults
            }),
            SearchSourceSelection.Default, preferences::save, history,
            onNavigate, onOpenRecent, play = onPlay, timeoutMs = 22_000, webTimeoutMs = 30_000,
            filtered = { query, type, cursor ->
                val filter = when (type) {
                    SearchResultType.TRACK -> MusicTab.SONGS
                    SearchResultType.ARTIST -> MusicTab.ARTISTS
                    SearchResultType.ALBUM -> MusicTab.ALBUMS
                    else -> error("Not a music category")
                }
                val page = if (cursor == null) initialMusicSearch { music.search(query, filter, null) }
                    else music.search(query, filter, cursor.token)
                val offset = cursor?.nextRank ?: 0
                val rows = MusicSearchRows.from(query, 0, page, filter).state.orderedResults.mapIndexed { index, row ->
                    row.copy(providerRank = offset + index, rankingScore = 1.0 / (offset + index + 1))
                }
                CatalogPage(rows, page.continuation?.takeIf { it.isNotBlank() && it != cursor?.token }
                    ?.let { VideoContinuation(it, offset + rows.size) })
            },
            videos = { query, cursor ->
                youtube.search(query, cursor?.token, cursor?.nextRank ?: 0).toCatalogPage()
            },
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
                Log.w("UniversalSearch", "Could not read local liked metadata kind=${error.javaClass.simpleName}")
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
    private val videos: suspend (String, VideoContinuation?) -> CatalogPage = { query, _ ->
        CatalogPage(providers.getValue(CatalogSource.YOUTUBE)(query))
    },
    private val filtered: (suspend (String, SearchResultType, VideoContinuation?) -> CatalogPage)? = null,
) : UniversalSearchActions {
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

    private var generation = kotlin.random.Random.nextLong()
    private var trace: MusicEngineTrace.Attempt? = null
    private val displayed = mutableSetOf<CatalogSource>()
    private val consumedTokens = mutableSetOf<Pair<SearchResultType?, String>>()
    private val musicPages = mutableMapOf<SearchResultType?, SourceSearchState>()
    private var musicCategory: SearchResultType? = null
    private val attempts = mutableMapOf<CatalogSource, Int>()
    private var pendingQuery: Job? = null
    private val jobs = mutableMapOf<CatalogSource, Job>()
    private var artworkJob: Job? = null
    private var visibleResultKeys = emptySet<String>()
    private val attemptedArtwork = mutableSetOf<String>()

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion { finishQuery(Outcome.CANCELLED) }
        scope.launch {
            history.recent.catch { error ->
                if (error !is IOException) throw error
                Log.w("UniversalSearch", "Could not read recent searches kind=${error.javaClass.simpleName}")
            }.collect { recent ->
                mutableState.value = state.value.copy(recentSearches = recent.filter {
                    it.resultIdentity?.source != CatalogSource.SPOTIFY || it.browseIdentity?.source == CatalogSource.YOUTUBE_MUSIC
                })
            }
        }
    }

    private fun finishQuery(interrupted: Outcome) {
        val statuses = state.value.sourceStates.values
        trace?.finish(when {
            statuses.any { it is SourceSearchState.Data || it is SourceSearchState.Empty } -> Outcome.SUCCEEDED
            statuses.any { it is SourceSearchState.Loading } -> interrupted
            statuses.any { it is SourceSearchState.Error || it is SourceSearchState.Unavailable } -> Outcome.FAILED
            else -> interrupted
        })
    }

    override fun onQueryChanged(query: String) {
        val current = state.value
        if (query == current.query) return
        if (queryKey(query) == queryKey(current.query)) {
            // Preserve exactly what the IME sent, including a space before the next word.
            mutableState.value = current.copy(
                query = query, sourceStates = current.sourceStates.mapValues { it.value.forQuery(query) },
            )
            return
        }
        finishQuery(Outcome.SUPERSEDED)
        generation++
        displayed.clear()
        consumedTokens.clear()
        musicCategory = null
        musicPages.clear()
        attempts.clear()
        pendingQuery?.cancel()
        pendingQuery = null
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        resetArtworkWork()
        trace = if (eligible(query)) MusicEngineTrace.Attempt(Source.SESSION) else null
        trace?.mark(Stage.INPUT)
        publish(query, current.selection, emptyMap())
        if (!eligible(query)) return
        val expected = generation
        pendingQuery = scope.launch {
            delay(debounceMs)
            if (expected != generation) return@launch
            pendingQuery = null
            startQuery()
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
        val music = state.value.selection.musicCatalog
        if (state.value.sourceStates[music] == SourceSearchState.Idle) start(music)
    }

    override fun onMusicCategoryRequested(generation: Long, type: SearchResultType?) {
        if (filtered == null || this.generation != generation || type == SearchResultType.VIDEO ||
            musicCategory == type || !eligible(state.value.query)) return
        val source = CatalogSource.YOUTUBE_MUSIC
        jobs.remove(source)?.cancel()
        val previous = state.value.sourceStates[source]
        if (previous is SourceSearchState.Data) musicPages[musicCategory] = previous.copy(loadingPage = false)
        if (previous is SourceSearchState.Empty) musicPages[musicCategory] = previous
        musicCategory = type
        val saved = musicPages[type]
        if (saved != null) update(source, saved.forQuery(state.value.query)) else start(source)
    }

    override fun onVideosRequested(generation: Long) {
        if (this.generation != generation || !eligible(state.value.query)) return
        if (state.value.sourceStates[CatalogSource.YOUTUBE] == SourceSearchState.Idle) {
            start(CatalogSource.YOUTUBE)
        }
    }

    override fun onResultsDisplayed(generation: Long, source: CatalogSource) {
        if (generation != this.generation || state.value.orderedResults.none { it.identity.source == source }) return
        if (displayed.add(source)) trace?.mark(Stage.VISIBLE, source = source.traceSource)
    }

    override fun onClearQuery() = onQueryChanged("")

    // Sources are fixed in the UI. Retain the actions interface for old callers.
    override fun onSourceToggled(source: CatalogSource) = Unit
    override fun onPinToggled() = Unit
    override fun onRestoreDefaultSources() = Unit
    override fun onRetrySource(source: CatalogSource) {
        if (source !in state.value.selection.activeCatalogs) return
        when (val failed = state.value.sourceStates[source]) {
            is SourceSearchState.Error -> if (failed.canRetry) start(source, isRetry = true)
            is SourceSearchState.Data -> if (failed.pageError?.canRetry == true) {
                start(source, isRetry = true, previous = failed)
            }
            else -> Unit
        }
    }

    override fun onLoadMore(query: String, type: SearchResultType) {
        if (query != state.value.query) return
        val source = when (type) {
            SearchResultType.VIDEO -> CatalogSource.YOUTUBE
            musicCategory -> CatalogSource.YOUTUBE_MUSIC
            else -> return
        }
        val previous = state.value.sourceStates[source] as? SourceSearchState.Data ?: return
        if (previous.nextPage == null || previous.loadingPage || previous.pageError != null) return
        start(source, previous = previous)
    }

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

    internal fun recordPlayedTrack(result: UniversalSearchResult, artworkUrl: String?) {
        if (result.type != SearchResultType.TRACK || result.identity.source != CatalogSource.YOUTUBE_MUSIC ||
            result.exactPlaybackVideoId() == null) return
        val item = resultHistoryItem(
            result.title, result.subtitle, result.identity.copy(catalogUri = null), result.type, artworkUrl,
        ).copy(
            durationMs = result.durationMs,
            albumTitle = result.release?.title,
            explicit = result.isExplicit.takeIf { result.explicitKnown },
        )
        writeHistory { record(item) }
    }

    override fun onRecentSelected(item: RecentSearchItem) {
        if (item !in state.value.recentSearches) return
        item.replayTrack()?.let { track ->
            play(track, track.artworkUrl)
            return
        }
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
                Log.w("UniversalSearch", "Could not save recent searches kind=${error.javaClass.simpleName}")
            }
        }
    }

    private fun start(
        source: CatalogSource,
        isRetry: Boolean = false,
        previous: SourceSearchState.Data? = null,
    ) {
        val query = state.value.query
        val expected = generation
        val cursor = previous?.nextPage
        val category = if (source == CatalogSource.YOUTUBE) SearchResultType.VIDEO else musicCategory
        val sourceTrace = source.traceSource
        attempts[source] = (attempts[source] ?: 0) + 1
        update(source, previous?.copy(loadingPage = true, pageError = null)
            ?: SourceSearchState.Loading(query, isRetry = isRetry))
        jobs[source] = scope.launch {
            val attempt = MusicEngineTrace.Attempt(sourceTrace)
            attempt.mark(Stage.INPUT)
            var outcome = Outcome.CANCELLED
            try {
                val status = try {
                    val term = query.trim().replace(querySpaces, " ")
                    val web = source == CatalogSource.YOUTUBE
                    trace?.mark(Stage.NETWORK, source = sourceTrace, count = attempts[source])
                    attempt.mark(Stage.NETWORK)
                    val page = withTimeoutOrNull(if (web) webTimeoutMs else timeoutMs) {
                        when {
                            web -> videos(term, cursor)
                            category != null && filtered != null -> filtered.invoke(term, category, cursor)
                            else -> CatalogPage(providers.getValue(source)(term))
                        }
                    }
                    ensureActive()
                    if (expected != generation) return@launch
                    page?.let { attempt.mark(Stage.PARSE, count = it.items.size) }
                    when {
                        page == null -> SourceSearchState.Error(
                            query, "Search timed out", canRetry = true, kind = CatalogFailure.TIMEOUT,
                        )
                        page.items.any { it.identity.source != source || (web && it.type != SearchResultType.VIDEO) } ->
                            SourceSearchState.Error(
                                query, "Invalid catalog response", canRetry = true, kind = CatalogFailure.INVALID_RESPONSE,
                            )
                        else -> {
                            // Commit the cursor only on success. A failed page is retried explicitly.
                            cursor?.let { consumedTokens.add(category to it.token) }
                            val next = page.next?.takeUnless { (category to it.token) in consumedTokens }
                            val prior = previous?.items.orEmpty()
                            val items = (prior + page.items).distinctBy(UniversalSearchResult::stableKey)
                            if (items.isEmpty() && (next == null || !web)) SourceSearchState.Empty(query)
                            else SourceSearchState.Data(query, items, next)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    ensureActive()
                    val kind = if (error is YouTubeWebTransportException) error.cause ?: error else error
                    Log.w("UniversalSearch", "source=$source kind=${kind.javaClass.simpleName}")
                    failure(query, error)
                }
                ensureActive()
                if (expected != generation) return@launch
                val result = if (previous != null && status is SourceSearchState.Error) {
                    previous.copy(loadingPage = false, pageError = status)
                } else status
                update(source, result.forQuery(state.value.query))
                if (status is SourceSearchState.Data) {
                    attempt.mark(Stage.RANK, count = status.items.size - previous?.items.orEmpty().size)
                }
                outcome = if (status is SourceSearchState.Error) Outcome.FAILED else Outcome.SUCCEEDED
            } finally {
                attempt.finish(if (generation == expected) outcome else Outcome.SUPERSEDED)
            }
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
            else error is IOException || error is IllegalArgumentException
        val kind = when {
            status == 429 -> CatalogFailure.BUSY
            status == 408 || error is java.net.SocketTimeoutException ||
                error.cause is java.net.SocketTimeoutException -> CatalogFailure.TIMEOUT
            error is IllegalArgumentException -> CatalogFailure.INVALID_RESPONSE
            else -> CatalogFailure.UNKNOWN
        }
        return SourceSearchState.Error(query, "Catalog search failed", canRetry, kind)
    }

    private fun update(source: CatalogSource, status: SourceSearchState) {
        val current = state.value
        publish(
            current.query, current.selection, current.sourceStates + (source to status),
            refreshPreviews = source != CatalogSource.YOUTUBE,
        )
    }

    private fun publish(
        query: String,
        selection: SearchSourceSelection,
        sourceStates: Map<CatalogSource, SourceSearchState>,
        refreshPreviews: Boolean = true,
    ) {
        val current = state.value
        val base = UniversalSearchEngine.aggregate(query, selection, sourceStates, current.recentSearches)
        val previews = when {
            !refreshPreviews -> current.personalizedPreviewKeys
            else -> personalizedTopPreviewKeys(query, base.orderedResults, likedAffinity)
        }
        val overrides = if (generation == current.generation && current.artworkOverrides.isNotEmpty()) {
            val keys = base.orderedResults.mapTo(hashSetOf()) { it.stableKey }
            current.artworkOverrides.filterKeys { it in keys }
        } else emptyMap()
        mutableState.value = base.copy(
            generation = generation, personalizedPreviewKeys = previews, artworkOverrides = overrides,
        )
    }

    private fun eligible(query: String): Boolean = query.isNotBlank()
}

private val querySpaces = Regex("\\s+")
internal fun queryKey(query: String) = query.trim().replace(querySpaces, " ").lowercase()

private val CatalogSource.traceSource: Source
    get() = when (this) {
        CatalogSource.SPOTIFY -> Source.SPOTIFY
        CatalogSource.YOUTUBE -> Source.YOUTUBE
        CatalogSource.YOUTUBE_MUSIC -> Source.YTM
    }

private fun SourceSearchState.forQuery(query: String): SourceSearchState = when (this) {
    SourceSearchState.Idle -> this
    is SourceSearchState.Data -> copy(query = query, pageError = pageError?.copy(query = query))
    is SourceSearchState.Empty -> copy(query = query)
    is SourceSearchState.Error -> copy(query = query)
    is SourceSearchState.Loading -> copy(query = query)
    is SourceSearchState.Unavailable -> copy(query = query)
}

/** Replay only a validated music ID. A video, term or legacy label cannot become a song. */
internal fun RecentSearchItem.replayTrack(): UniversalSearchResult? {
    val identity = resultIdentity ?: return null
    if (identity.source != CatalogSource.YOUTUBE_MUSIC || resultType != SearchResultType.TRACK) return null
    return UniversalSearchResult(
        identity = identity,
        audioIdentity = identity.exactYouTubeAudio(SearchResultType.TRACK) ?: return null,
        type = SearchResultType.TRACK,
        title = label,
        subtitle = subtitle,
        artworkUrl = artworkUrl,
        durationMs = durationMs,
        isExplicit = explicit == true,
        explicitKnown = explicit != null,
        release = albumTitle?.let { com.stash.feature.search.contract.SearchReleaseMetadata(it) },
        providerRank = 0,
        rankingScore = 1.0,
        supportedActions = setOf(SearchResultAction.PLAY),
    )
}
