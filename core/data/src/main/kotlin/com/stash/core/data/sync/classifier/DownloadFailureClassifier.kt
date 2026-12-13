package com.stash.core.data.sync.classifier

import com.stash.core.model.DownloadFailureType
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure classifier that maps a [FailureContext] to a [DownloadFailureType]
 * bucket. Patterns are ordered — first match wins. Add new patterns to the
 * top of the chain unless the new pattern is strictly more specific than
 * an existing one.
 */
@Singleton
class DownloadFailureClassifier @Inject constructor() {

    fun classify(ctx: FailureContext): DownloadFailureType {
        val text = ctx.errorText?.lowercase().orEmpty()
        val causes = ctx.causeChain

        if (ctx.httpStatus == 401 || AUTH_TEXT.any { it in text }) return DownloadFailureType.AUTH_EXPIRED
        if (RESTRICTED_TEXT.any { it in text }) return DownloadFailureType.RESTRICTED
        if (ctx.httpStatus == 403 || ctx.httpStatus == 410) return DownloadFailureType.PROVIDER_UNAVAILABLE
        if (causes.any { it.startsWith("SQLite") }) return DownloadFailureType.PERSISTENCE_ERROR
        if ("downloaded file too small" in text || "file failed validation" in text) {
            return DownloadFailureType.INVALID_FILE
        }

        // An incomplete lookup is not a missing recording or proof of a network failure.
        if ("recording lookup incomplete" in text || "recording lookup failed" in text) {
            return DownloadFailureType.LOOKUP_INCOMPLETE
        }

        // 2. Provider unavailability
        if (PROVIDER_TEXT.any { it in text }) return DownloadFailureType.PROVIDER_UNAVAILABLE

        // 3. Network
        if (NETWORK_TEXT.any { it in text }) return DownloadFailureType.NETWORK
        if (causes.any { it in NETWORK_CAUSES }) return DownloadFailureType.NETWORK

        // 4. ffmpeg — text patterns are specific enough that phase gating
        // isn't needed (worker can't distinguish sub-phases anyway).
        if (FFMPEG_TEXT.any { it in text }) return DownloadFailureType.FFMPEG_ERROR

        // 5. Storage
        if (ctx.phase == DownloadPhase.STORAGE) return DownloadFailureType.STORAGE_ERROR
        if (STORAGE_TEXT.any { it in text }) return DownloadFailureType.STORAGE_ERROR

        return DownloadFailureType.UNKNOWN
    }

    companion object {
        /** Stop unattended retries on definitive media failures and requests needing human review. */
        fun isTerminal(type: DownloadFailureType): Boolean = when (type) {
            DownloadFailureType.PROVIDER_UNAVAILABLE,
            DownloadFailureType.AMBIGUOUS,
            DownloadFailureType.INSUFFICIENT_EVIDENCE,
            DownloadFailureType.RESTRICTED,
            DownloadFailureType.INVALID_FILE,
            DownloadFailureType.TARGET_CHANGED,
            DownloadFailureType.PERSISTENCE_ERROR,
            DownloadFailureType.FFMPEG_ERROR -> true
            else -> false
        }

        private val AUTH_TEXT = listOf(
            "login required", "sign in", "unauthorized", "http error 401", "http 401",
        )
        private val RESTRICTED_TEXT = listOf(
            "private video", "not available in your country", "copyright", "age-restricted", "age restricted",
        )
        private val PROVIDER_TEXT = listOf(
            "video unavailable", "unable to extract", "this video has been removed",
            "403 forbidden", "http error 403", "http error 410",
        )
        private val NETWORK_TEXT = listOf(
            "timed out", "timeout", "unable to resolve host", "no address",
            "connection reset", "connection refused", "unreachable",
        )
        private val NETWORK_CAUSES = setOf(
            "SocketTimeoutException", "UnknownHostException",
            "ConnectException", "SSLException",
        )
        private val FFMPEG_TEXT = listOf(
            "ffmpeg", "exit code", "muxer", "codec",
        )
        private val STORAGE_TEXT = listOf(
            "enospc", "no space left", "permission denied",
            "saf permission", "no such file", "eacces",
        )
    }
}
