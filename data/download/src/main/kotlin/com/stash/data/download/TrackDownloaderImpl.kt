package com.stash.data.download

import com.stash.core.common.constants.StashConstants
import com.stash.core.data.db.dao.DownloadQueueDao
import com.stash.core.data.files.LocalFileOps
import com.stash.core.data.files.TrackFileReplacement
import com.stash.core.data.sync.TrackDownloadOutcome
import com.stash.core.data.sync.TrackDownloader
import com.stash.core.model.Track
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Concrete implementation of [TrackDownloader] that delegates to [DownloadManager].
 *
 * Bound into the Hilt graph via [di.DownloadModule] so that any component
 * depending on the [TrackDownloader] interface (e.g. TrackDownloadWorker in
 * `:core:data`) receives this implementation without a circular module dependency.
 */
@Singleton
class TrackDownloaderImpl @Inject constructor(
    private val downloadManager: DownloadManager,
    private val downloadQueueDao: DownloadQueueDao,
    private val localFileOps: LocalFileOps,
    private val fileReplacement: TrackFileReplacement,
) : TrackDownloader {

    override suspend fun downloadTrack(track: Track, preResolvedUrl: String?): TrackDownloadOutcome {
        return when (val result = downloadManager.downloadTrack(track, preResolvedUrl)) {
            is TrackDownloadResult.Success -> {
                // This path may already belong to the user. Never delete it after an
                // inconclusive SAF read. Publication checks metadata and identity again.
                val size = localFileOps.sizeBytes(result.filePath)
                if (size >= StashConstants.MIN_PLAYABLE_LOCAL_BYTES) {
                    TrackDownloadOutcome.Success(result.filePath, result.videoId, result.sizeBytes)
                } else {
                    // The committer creates a new file. Only dispose of a positive,
                    // known-small local body distinct from the retained recording.
                    if (size > 0L && !result.filePath.startsWith("content://") &&
                        !localFileOps.isSameFile(track.filePath, result.filePath)
                    ) localFileOps.delete(result.filePath)
                    val type = com.stash.core.model.DownloadFailureType.INVALID_FILE
                    TrackDownloadOutcome.Failed(type.name, type)
                }
            }
            is TrackDownloadResult.Unmatched -> TrackDownloadOutcome.Unmatched(result.rejectedVideoId)
            is TrackDownloadResult.Failed -> TrackDownloadOutcome.Failed(result.error, result.failureType)
            // v0.9.17: Deferred is the strict-FLAC stay-in-queue signal.
            // Translate to a DownloadStatus.WAITING_FOR_LOSSLESS DAO write so
            // the row persists in the queue (out of the retryable-FAILED set)
            // until the LosslessRetryScheduler re-resolves it. The benign
            // [TrackDownloadOutcome.Deferred] outcome tells [TrackDownloadWorker]
            // not to increment retries, not to mark FAILED, and not to fail
            // the worker chain.
            //
            // A track handed back for a better copy with its file kept
            // (TrackDao.markForReplacement) gets that file back as its download
            // meanwhile, or it would vanish from the Library while it waits.
            TrackDownloadResult.Deferred -> {
                val queueEntry = downloadQueueDao.getByTrackId(track.id)
                queueEntry?.let {
                    downloadQueueDao.deferIfInProgress(it.id)
                }
                fileReplacement.restoreKeptFile(track.id, track.filePath)
                TrackDownloadOutcome.Deferred
            }
        }
    }
}
