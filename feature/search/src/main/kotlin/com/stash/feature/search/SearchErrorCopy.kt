package com.stash.feature.search

import androidx.annotation.StringRes
import com.stash.core.media.PlaybackFailure
import com.stash.core.media.StreamRoutingResult
import com.stash.data.ytmusic.SearchUnavailableException
import com.stash.feature.search.contract.UniversalSearchResult
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.coroutines.cancellation.CancellationException

/** Error-screen copy for a failed search. */
internal object SearchErrorCopy {
    const val OFFLINE = "You're offline, or YouTube Music can't be reached."
    const val SLOW = "YouTube Music took too long to answer. Try again."
    const val BUSY = "YouTube Music is busy right now. Try again in a minute."
    const val NO_ANSWER = "YouTube Music didn't answer. Try again."
}

/**
 * Plain words for a failed search, instead of the raw exception text
 * ("Unable to resolve host music.youtube.com: No address associated…").
 *
 * Null for a cancellation: a newer keystroke superseding this search is not a
 * failure, so the caller rethrows it rather than showing an error screen (and
 * `flatMapLatest` needs it to propagate to tear the old search down).
 */
internal fun searchErrorMessage(t: Throwable): String? = when {
    t is CancellationException -> null
    t is UnknownHostException || t is ConnectException || t is NoRouteToHostException ->
        SearchErrorCopy.OFFLINE
    t is SocketTimeoutException -> SearchErrorCopy.SLOW
    // YouTube Music's client reports "no answer" as a status, not its cause:
    // no response at all is most often no connection.
    t is SearchUnavailableException && t.noResponse -> SearchErrorCopy.OFFLINE
    t is SearchUnavailableException && t.statusCode == 429 -> SearchErrorCopy.BUSY
    else -> SearchErrorCopy.NO_ANSWER
}

internal enum class Recovery { RETRY, VIDEOS }

internal data class SearchFailureCopy(
    @StringRes val message: Int,
    val recovery: Recovery? = Recovery.RETRY,
)

/** Tied to a specific action. A late snackbar cannot repeat a different result. */
internal class SearchNotice(
    val failure: SearchFailureCopy,
    val result: UniversalSearchResult,
    val generation: Long,
    val previousPlaying: Boolean = false,
)

internal fun StreamRoutingResult.searchFailure(): SearchFailureCopy? = when (this) {
    StreamRoutingResult.Deduped, is StreamRoutingResult.Item -> null
    StreamRoutingResult.NotAvailable -> SearchFailureCopy(R.string.universal_search_play_unknown)
    StreamRoutingResult.NoConnectivity -> SearchFailureCopy(R.string.universal_search_play_offline)
    StreamRoutingResult.CellularRefused -> SearchFailureCopy(R.string.universal_search_play_cellular, null)
    is StreamRoutingResult.Failure -> when (cause) {
        PlaybackFailure.NO_MATCH -> SearchFailureCopy(R.string.universal_search_no_match, Recovery.VIDEOS)
        PlaybackFailure.AMBIGUOUS -> SearchFailureCopy(R.string.universal_search_ambiguous, Recovery.VIDEOS)
        PlaybackFailure.INCOMPLETE -> SearchFailureCopy(R.string.universal_search_lookup_incomplete)
        PlaybackFailure.AUTH_REQUIRED -> SearchFailureCopy(R.string.universal_search_auth_required, null)
        PlaybackFailure.RESTRICTED -> SearchFailureCopy(R.string.universal_search_restricted, null)
        PlaybackFailure.EXPIRED -> SearchFailureCopy(R.string.universal_search_expired)
        PlaybackFailure.PLAYER -> SearchFailureCopy(R.string.universal_search_play_failed)
        PlaybackFailure.MISSING_FILE -> SearchFailureCopy(R.string.universal_search_missing_file)
        PlaybackFailure.UNKNOWN -> SearchFailureCopy(R.string.universal_search_play_unknown)
    }
}
