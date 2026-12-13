package com.stash.core.model

/**
 * NONE for unfailed rows. Absent, ambiguous and insufficient matches go to the
 * matching layer and surfaced in FailedMatchesScreen. The remaining buckets
 * are produced by [DownloadFailureClassifier] in the data/download module and
 * surfaced in FailedDownloadsScreen.
 */
enum class DownloadFailureType {
    NONE,
    NO_MATCH,
    AUTH_EXPIRED,
    NETWORK,
    PROVIDER_UNAVAILABLE,
    FFMPEG_ERROR,
    STORAGE_ERROR,
    UNKNOWN,
    LOOKUP_INCOMPLETE,
    AMBIGUOUS,
    INSUFFICIENT_EVIDENCE,
    RESTRICTED,
    INVALID_FILE,
    TARGET_CHANGED,
    PERSISTENCE_ERROR,
}
