package com.stash.core.data.sync.workers

import androidx.room.withTransaction
import com.stash.core.data.audio.AudioDurationExtractor
import com.stash.core.data.db.StashDatabase
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.data.files.LocalFileOps
import com.stash.core.data.files.TrackFileReplacement
import com.stash.core.data.files.validDownload
import com.stash.core.data.recording.knownRecordingVideoId
import com.stash.core.data.recording.recordingTarget
import com.stash.core.data.sync.TrackDownloadOutcome
import com.stash.core.model.DownloadFailureType
import com.stash.core.model.DownloadStatus
import com.stash.core.model.YouTubeVideoId
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

/** All workers use this publication boundary, including the existing-file shortcut. */
class QueueDownloadPublication @Inject constructor(
    private val db: StashDatabase,
    private val files: LocalFileOps,
    private val audio: AudioDurationExtractor,
    private val replacement: TrackFileReplacement,
    private val pendingFiles: com.stash.core.data.files.PendingDownloadFiles,
) {
    /** Returns committed byte count, or null if the claim failed or was cancelled. */
    suspend fun complete(
        queueId: Long,
        original: TrackEntity,
        downloaded: TrackDownloadOutcome.Success? = null,
    ): Long? {
        val queue = db.downloadQueueDao()
        val tracks = db.trackDao()
        suspend fun reject(type: DownloadFailureType): Long? {
            queue.failIfInProgress(queueId, type.name, type, System.currentTimeMillis())
            replacement.restoreKeptFile(original.id, original.filePath)
            return null
        }

        val path = downloaded?.filePath ?: original.filePath ?: return reject(DownloadFailureType.INVALID_FILE)
        val metadata = try {
            audio.extract(path)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        // A manual choice may deliberately have a different duration than the catalogue.
        val expectedDuration = if (original.matchPickedAt == null) original.durationMs else 0L
        val size = files.sizeBytes(path)
        if (metadata == null || !files.validDownload(path, metadata, expectedDuration, downloaded?.sizeBytes ?: size)) {
            return reject(DownloadFailureType.INVALID_FILE)
        }

        val published = try {
            db.withTransaction {
                val row = queue.getById(queueId) ?: return@withTransaction false
                if (row.status != DownloadStatus.IN_PROGRESS || row.trackId != original.id) return@withTransaction false
                val current = tracks.getById(original.id) ?: return@withTransaction false
                val audioId = current.knownRecordingVideoId()
                val changed = current.recordingTarget() != original.recordingTarget() ||
                    current.matchPickedAt != original.matchPickedAt || current.filePath != original.filePath ||
                    current.matchFlagged || current.matchDismissed || current.isDownloaded != original.isDownloaded
                if (changed) return@withTransaction false
                if (downloaded != null) {
                    val selected = downloaded.videoId ?: return@withTransaction false
                    if (audioId == null) {
                        // Some legacy entries carry the exact selection only in the queue.
                        // Claim it here, in the same transaction as both file and completion.
                        if (current.spotifyUri != null || current.matchPickedAt != null ||
                            current.youtubeId != null || original.youtubeId != null ||
                            YouTubeVideoId.fromWatchUrl(row.youtubeUrl) != selected ||
                            tracks.updateYoutubeIdIfUnclaimed(current.id, selected) != 1
                        ) return@withTransaction false
                    } else if (selected != audioId) return@withTransaction false
                    check(tracks.markAsDownloaded(
                        trackId = original.id, filePath = path, fileSizeBytes = size,
                        sampleRateHz = metadata.sampleRateHz, bitsPerSample = metadata.bitsPerSample,
                    ) == 1)
                    tracks.setFormatAndQuality(original.id, metadata.format, metadata.bitrateKbps)
                    if (current.spotifyUri == null && current.durationMs <= 0) {
                        tracks.fillMissingDuration(current.id, metadata.durationMs)
                    }
                } else if (!current.isDownloaded || current.knownRecordingVideoId() != original.knownRecordingVideoId()) {
                    return@withTransaction false
                }
                check(queue.completeIfInProgress(queueId, System.currentTimeMillis()) == 1)
                true
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return reject(DownloadFailureType.PERSISTENCE_ERROR)
        }
        if (!published) return reject(DownloadFailureType.TARGET_CHANGED)
        // A leftover receipt after a completed transaction is harmless.
        runCatching { pendingFiles.published(original.id, path) }
        if (downloaded != null) replacement.deleteReplacedFile(original.id, original.filePath, path)
        return size
    }
}
