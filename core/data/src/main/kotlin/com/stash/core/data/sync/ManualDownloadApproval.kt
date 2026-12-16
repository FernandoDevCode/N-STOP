package com.stash.core.data.sync

import androidx.room.withTransaction
import com.stash.core.data.blocklist.BlocklistGuard
import com.stash.core.data.db.StashDatabase
import com.stash.core.model.DownloadStatus
import com.stash.core.model.YouTubeVideoId
import javax.inject.Inject

/** The review screen's explicit download action. The worker alone publishes completion. */
class ManualDownloadApproval @Inject constructor(
    private val db: StashDatabase,
    private val blocklist: BlocklistGuard,
) {
    suspend fun queue(trackId: Long, queueId: Long, videoId: String): Boolean {
        if (!YouTubeVideoId.isValid(videoId)) return false
        return db.withTransaction {
            val queue = db.downloadQueueDao()
            val tracks = db.trackDao()
            val entry = queue.getById(queueId) ?: return@withTransaction false
            if (entry.status != DownloadStatus.FAILED || entry.trackId != trackId) return@withTransaction false
            val target = tracks.getById(trackId) ?: return@withTransaction false
            if (target.matchDismissed || target.matchFlagged || target.isDownloaded || target.filePath != null ||
                blocklist.isBlocked(target.artist, target.title, target.spotifyUri, videoId)
            ) return@withTransaction false
            if (!queue.queueApproved(queueId, trackId)) return@withTransaction false
            // Roll the queue transition back as well on a concurrent edit or a rejected manual choice.
            check(tracks.approveManualRecording(target, videoId, System.currentTimeMillis())) {
                "Recording target changed"
            }
            true
        }
    }
}
