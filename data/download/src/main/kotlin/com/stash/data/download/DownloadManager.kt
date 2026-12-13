package com.stash.data.download

import android.util.Log
import com.stash.core.data.db.dao.TrackDao
import com.stash.core.data.files.LocalFileOps
import com.stash.core.data.mapper.toDomain
import com.stash.core.data.recording.knownRecordingVideoId
import com.stash.core.data.recording.recordingTarget
import com.stash.core.model.DownloadFailureType
import com.stash.core.data.sync.classifier.DownloadFailureClassifier
import com.stash.core.data.sync.classifier.DownloadPhase
import com.stash.core.data.sync.classifier.FailureContext
import com.stash.data.ytmusic.RecordingLookupIssue
import com.stash.core.model.Track
import com.stash.core.model.YouTubeVideoId
import com.stash.data.download.BuildConfig
import com.stash.data.download.files.AlbumArtCache
import com.stash.data.download.files.FileOrganizer
import com.stash.data.download.files.MetadataEmbedder
import com.stash.data.download.lyrics.LyricsFetchTrigger
import com.stash.data.download.shared.TrackFinalizer
import com.stash.core.data.audio.AudioDurationExtractor
import com.stash.data.download.lossless.LosslessSourceHealthGate
import com.stash.data.download.lossless.LosslessSourcePreferences
import com.stash.data.download.lossless.LosslessSourceRegistry
import com.stash.data.download.lossless.LosslessUrlDownloader
import com.stash.data.download.lossless.SourceResult
import com.stash.data.download.lossless.TrackQuery
import com.stash.data.download.lossless.relay.LosslessDownloadPurpose
import java.io.File
import com.stash.data.download.model.DownloadProgress
import com.stash.data.download.model.DownloadStatus
import com.stash.data.download.prefs.QualityPreferencesManager
import com.stash.data.download.prefs.toYtDlpArgs
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Result of the full download pipeline for a single track.
 */
sealed class TrackDownloadResult {
    /** Download succeeded. [filePath] is the absolute path on disk. */
    data class Success(val filePath: String, val videoId: String? = null, val sizeBytes: Long? = null) : TrackDownloadResult()

    /** No YouTube match found for the track. [rejectedVideoId] is the best candidate that failed verification. */
    data class Unmatched(val rejectedVideoId: String? = null) : TrackDownloadResult()

    /** Download failed. [error] describes why. */
    data class Failed(val error: String, val failureType: DownloadFailureType? = null) : TrackDownloadResult()

    /**
     * v0.9.17+: lossless registry returned null and the user opted out
     * of yt-dlp fallback — or the relay paced this download (streams come
     * first; it waits for FLAC whatever the fallback setting). The track stays in the queue under
     * DownloadStatus.WAITING_FOR_LOSSLESS until LosslessRetryWorker
     * re-resolves successfully.
     */
    data object Deferred : TrackDownloadResult()
}

/** Absolute ceiling (ms) under which a finished file is "sample-length". */
internal const val LOSSLESS_SAMPLE_MAX_MS = 35_000L

/** A degraded file must also be below this fraction of the expected duration. */
internal const val LOSSLESS_SAMPLE_FRACTION = 0.5

/**
 * True when a finished lossless download is a preview stub: a readable
 * duration that is both absolutely short (≤ [LOSSLESS_SAMPLE_MAX_MS]) AND far
 * below the track's known duration (< [LOSSLESS_SAMPLE_FRACTION] of expected).
 * Requires a known expected duration (> 0) and a readable probe; otherwise
 * returns false — never reject on missing data (that's the yt-dlp path's job).
 */
internal fun isLosslessDurationDegraded(probedMs: Long?, expectedMs: Long): Boolean {
    if (probedMs == null || probedMs <= 0L) return false
    if (expectedMs <= 0L) return false
    return probedMs <= LOSSLESS_SAMPLE_MAX_MS && probedMs < expectedMs * LOSSLESS_SAMPLE_FRACTION
}

/**
 * Orchestrates the full download pipeline for a single track:
 *
 * 1. Search YouTube for the track (or use a pre-resolved URL).
 * 2. Score results and select the best match.
 * 3. Download native Opus audio via yt-dlp (metadata embedded via --embed-metadata).
 * 4. Move the file to the organized artist/album directory.
 *
 * Concurrency is limited to 8 simultaneous downloads via a [Semaphore].
 * Real-time progress is emitted through the [progress] shared flow.
 */
@Singleton
class DownloadManager @Inject constructor(
    private val downloadExecutor: DownloadExecutor,
    private val fileOrganizer: FileOrganizer,
    private val qualityPrefs: QualityPreferencesManager,
    private val trackDao: TrackDao,
    private val losslessRegistry: LosslessSourceRegistry,
    private val losslessUrlDownloader: LosslessUrlDownloader,
    private val losslessPrefs: LosslessSourcePreferences,
    private val trackFinalizer: TrackFinalizer,
    private val loudnessMeasurer: com.stash.core.data.audio.LoudnessMeasurer,
    private val metadataEmbedder: MetadataEmbedder,
    private val albumArtCache: AlbumArtCache,
    /**
     * v0.9.36: enqueue a [com.stash.data.lyrics.worker.LyricsFetchWorker]
     * immediately after a successful download stamps
     * `metadata_embedded_at`. The interface lives in `:data:download`
     * (this module) and the production binding in `:app` so
     * `:data:download` stays free of a cyclic `:data:lyrics` dependency.
     */
    private val lyricsFetchTrigger: LyricsFetchTrigger,
    /**
     * Degradation-detection (2026-06-05): probes a finished lossless file's
     * duration to catch a preview-stub whose URL lacked the `range=` marker,
     * and the per-source cooldown gate the duration backstop records into.
     */
    private val audioDurationExtractor: AudioDurationExtractor,
    private val losslessHealthGate: LosslessSourceHealthGate,
    /** Checks each fetched temp file before the commit ([acceptBeforeCommit]). */
    private val localFileOps: LocalFileOps,
    private val pendingFiles: com.stash.core.data.files.PendingDownloadFiles,
    private val recordingResolver: com.stash.data.ytmusic.RecordingResolver? = null,
) {
    /**
     * Test/build seam for the debug-build lossy-fallback carve-out below.
     * Defaults to the real [BuildConfig.DEBUG] so production behavior is
     * unchanged, but unit tests — which always run under the debug test
     * variant, where BuildConfig.DEBUG is unconditionally true — can flip
     * this to false to actually exercise the release strict-FLAC deferral
     * path instead of it being permanently unreachable in tests.
     */
    internal var forceYoutubeFallbackOnDebugBuilds: Boolean = BuildConfig.DEBUG

    private val concurrencySemaphore = Semaphore(8)
    // Keep the review screen's two-transfer budget when Approve All goes through WorkManager.
    private val approvedSlots = Semaphore(2)

    // The extra buffer keeps intermediate tryEmit()s from being dropped whenever the
    // Main-thread collector is a step behind (8 parallel downloads emit every ~64 KB);
    // with replay = 1 alone, tryEmit failed as soon as one event was unread.
    private val _progress = MutableSharedFlow<DownloadProgress>(replay = 1, extraBufferCapacity = 64)

    /** Emits real-time progress snapshots for all in-flight downloads. */
    val progress: SharedFlow<DownloadProgress> = _progress.asSharedFlow()

    companion object {
        private const val TAG = "DownloadManager"

        /**
         * Max lossless resolve→download→probe attempts per track. Each
         * duration-backstop rejection cools a source down and re-resolves;
         * the cap bounds that retry to the small set of lossless sources
         * (kennyy, squid, + headroom) so it can't spin.
         */
        internal const val MAX_LOSSLESS_FAILOVER_ATTEMPTS = 3

        /**
         * A short random tag that gives each download attempt a temp file of
         * its own. Named by track id alone, two downloads of one track at
         * once (a double tap on Find in FLAC, or a tap while the FLAC upgrade
         * sweep reaches the same song) shared one file: the second open
         * truncated it under the first, and the interleaved FLAC, whose header
         * still probed fine, was committed as the download.
         */
        internal fun attemptTag(): String = java.util.UUID.randomUUID().toString().substring(0, 8)

    }

    /**
     * Downloads a single track through the full pipeline.
     *
     * @param track          The track to download.
     * @param preResolvedUrl Optional YouTube URL if already known (skips search).
     * @return A [TrackDownloadResult] with either the file path or a detailed error.
     */
    suspend fun downloadTrack(
        track: Track,
        preResolvedUrl: String? = null,
    ): TrackDownloadResult {
        return if (track.matchPickedAt != null) {
            approvedSlots.withPermit { performDownload(track, preResolvedUrl) }
        } else {
            performDownload(track, preResolvedUrl)
        }
    }

    private suspend fun performDownload(track: Track, preResolvedUrl: String?): TrackDownloadResult {
        concurrencySemaphore.acquire()
        try {
            val result = try {
                executeDownload(track, preResolvedUrl)
            } catch (e: Throwable) {
                // Cancellation or a throw from a later step: without this the row
                // kept its last live status (Downloading) indefinitely.
                emitProgress(track.id, 0f, DownloadStatus.FAILED)
                throw e
            }
            emitFinalStatus(track.id, result)
            return result
        } finally {
            concurrencySemaphore.release()
        }
    }

    /**
     * Ends [trackId]'s live progress with the status [result] implies. Every exit
     * gets one here: a Deferred track used to end on the lossless attempt's
     * DOWNLOADING, so Downloads showed it "Downloading" while it sat in
     * WAITING_FOR_LOSSLESS, and the pipeline's own terminal emits were tryEmit()s
     * a slow collector could lose. This one suspends rather than drop.
     */
    private suspend fun emitFinalStatus(trackId: Long, result: TrackDownloadResult) {
        val (progress, status) = when (result) {
            is TrackDownloadResult.Success -> 1f to DownloadStatus.PROCESSING
            is TrackDownloadResult.Unmatched -> 0f to DownloadStatus.UNMATCHED
            is TrackDownloadResult.Failed -> 0f to DownloadStatus.FAILED
            TrackDownloadResult.Deferred -> 0f to DownloadStatus.DEFERRED
        }
        _progress.emit(DownloadProgress(trackId, progress, 0, status))
    }

    /**
     * Result of URL resolution: the accepted URL (or null) plus the best
     * rejected candidate's video ID for user preview on the unmatched screen.
     */
    private data class ResolveResult(val url: String?, val rejectedVideoId: String? = null)

    /**
     * Executes the download pipeline for a single track.
     */
    private suspend fun executeDownload(track: Track, preResolvedUrl: String?): TrackDownloadResult {
        emitProgress(track.id, 0f, DownloadStatus.MATCHING)
        val strict = losslessPrefs.enabledNow() && !losslessPrefs.youtubeFallbackEnabledNow() &&
            !forceYoutubeFallbackOnDebugBuilds
        if (strict) return TrackDownloadResult.Deferred
        if (track.matchPickedAt != null || track.spotifyUri != null) {
            val current = trackDao.getById(track.id) ?: return targetChanged()
            if (current.spotifyUri != track.spotifyUri || current.matchFlagged || current.matchDismissed ||
                current.matchPickedAt != track.matchPickedAt || current.youtubeId != track.youtubeId ||
                current.filePath != track.filePath
            ) return targetChanged()
            val target = current.recordingTarget()
            val known = current.knownRecordingVideoId(target)
            if (known != null) {
                return downloadFromYouTube(track, ResolveResult(YouTubeVideoId.watchUrl(known)))
            }
            if (current.matchPickedAt != null) return TrackDownloadResult.Unmatched()
            if (track.spotifyUri?.matches(Regex("spotify:track:[A-Za-z0-9]{22}")) != true) {
                return targetChanged()
            }
            val lookup = try {
                recordingResolver?.resolveForDownload(target)
                    ?: return lookupFailed(DownloadFailureType.LOOKUP_INCOMPLETE)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                return lookupFailed(DownloadFailureType.LOOKUP_INCOMPLETE)
            }
            val candidate = lookup.candidate ?: return when (lookup.issue) {
                RecordingLookupIssue.NO_MATCH -> TrackDownloadResult.Unmatched()
                RecordingLookupIssue.AMBIGUOUS -> lookupFailed(DownloadFailureType.AMBIGUOUS)
                RecordingLookupIssue.INSUFFICIENT_EVIDENCE -> lookupFailed(DownloadFailureType.INSUFFICIENT_EVIDENCE)
                RecordingLookupIssue.INCOMPLETE, null -> lookupFailed(DownloadFailureType.LOOKUP_INCOMPLETE)
            }
            val saved = try {
                trackDao.persistRecordingBinding(current, candidate)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                return lookupFailed(DownloadFailureType.PERSISTENCE_ERROR)
            }
            if (!saved) return targetChanged()
            return downloadFromYouTube(track, ResolveResult(YouTubeVideoId.watchUrl(candidate.videoId)))
        }

        // An approved queue entry must never substitute a recording chosen by text or duration.
        if (track.youtubeId != null && preResolvedUrl != null &&
            YouTubeVideoId.fromWatchUrl(preResolvedUrl) != track.youtubeId
        ) return targetChanged()
        val resolveResult = when {
            track.youtubeId != null -> ResolveResult(YouTubeVideoId.watchUrl(track.youtubeId))
            preResolvedUrl != null -> ResolveResult(YouTubeVideoId.rebuildWatchUrl(preResolvedUrl))
            else -> return lookupFailed(DownloadFailureType.INSUFFICIENT_EVIDENCE)
        }
        return downloadFromYouTube(track, resolveResult)
    }

    /** The YouTube rung: download [resolveResult]'s URL with yt-dlp, tag it, and file it. */
    private fun lookupFailed(type: DownloadFailureType) = TrackDownloadResult.Failed(type.name, type)
    private fun targetChanged() = lookupFailed(DownloadFailureType.TARGET_CHANGED)
    private fun providerFailure(message: String?) = lookupFailed(
        DownloadFailureClassifier().classify(FailureContext(DownloadPhase.DOWNLOADING, message)),
    )

    private suspend fun downloadFromYouTube(track: Track, resolveResult: ResolveResult): TrackDownloadResult {
        if (resolveResult.url == null) {
            emitProgress(track.id, 0f, DownloadStatus.UNMATCHED)
            return TrackDownloadResult.Unmatched(rejectedVideoId = resolveResult.rejectedVideoId)
        }
        val youtubeUrl = resolveResult.url
        val videoId = YouTubeVideoId.fromWatchUrl(youtubeUrl) ?: return targetChanged()
        // The snapshot can predate a manual pick even when the original had no ID at all.
        val initial = trackDao.getById(track.id) ?: return targetChanged()
        if (initial.matchPickedAt != track.matchPickedAt || initial.spotifyUri != track.spotifyUri ||
            initial.matchDismissed || initial.matchFlagged || initial.filePath != track.filePath ||
            initial.isDownloaded != track.isDownloaded
        ) return targetChanged()
        val queuedOnly = track.spotifyUri == null && track.matchPickedAt == null &&
            track.youtubeId == null && initial.youtubeId == null
        if (!queuedOnly && initial.knownRecordingVideoId() != videoId) return targetChanged()
        val effectiveTrack = initial.toDomain()
        val saved = try {
            pendingFiles.recover(effectiveTrack, videoId)
        } catch (_: java.io.IOException) {
            return lookupFailed(DownloadFailureType.STORAGE_ERROR)
        } catch (_: SecurityException) {
            return lookupFailed(DownloadFailureType.STORAGE_ERROR)
        }
        if (saved != null) return TrackDownloadResult.Success(saved.path, videoId, saved.size)

        emitProgress(track.id, 0.1f, DownloadStatus.DOWNLOADING)

        // Step 2: Get quality args from user preferences
        val qualityTier = qualityPrefs.qualityTier.first()
        val qualityArgs = qualityTier.toYtDlpArgs()

        // Step 3: Download via yt-dlp
        val tempDir = fileOrganizer.getTempDir()
        val tempFilename = "dl_${track.id}_${attemptTag()}"

        val dlResult = downloadExecutor.download(
            url = youtubeUrl,
            outputDir = tempDir,
            filename = tempFilename,
            qualityArgs = qualityArgs,
            onProgress = { progress ->
                emitProgress(track.id, 0.1f + progress * 0.7f, DownloadStatus.DOWNLOADING)
            },
        )

        val downloadedFile = when (dlResult) {
            is DownloadResult.Success -> dlResult.file
            is DownloadResult.YtDlpError -> return providerFailure(dlResult.message)
            is DownloadResult.NoOutput -> return providerFailure(dlResult.stderr)
            is DownloadResult.Error -> return providerFailure(dlResult.message)
        }

        // The message TrackDownloaderImpl gave the same junk when it found it
        // after the commit, so the worker classifies and retries it as before.
        if (!acceptBeforeCommit(downloadedFile, effectiveTrack, "yt-dlp")) {
            emitProgress(track.id, 0f, DownloadStatus.FAILED)
            return TrackDownloadResult.Failed("Downloaded file too small — discarded as a failed download")
        }

        // From here until the commit moves it into the library, the temp file
        // is this attempt's alone: every attempt names its own, so one that a
        // failed commit or a cancel left behind was never reused or cleaned,
        // one leftover per retry. The finally deletes it unless the commit
        // took it (commitDownload deletes it then). File.delete doesn't
        // suspend, so it runs even when the coroutine is cancelled.
        var committedFile = false
        val committed = try {
            // Embed clean Stash-side tags + cover art into the file before
            // commit. yt-dlp's --embed-metadata leaves YouTube-flavoured tags
            // (uploader, video title); our pass overwrites them with the clean
            // Spotify/YT-Music identity already on the Track row. Failure is
            // non-fatal: the file remains playable and yt-dlp's fallback tags
            // stay in place. A cancel is not a failure: it propagates.
            val art = runCatching { albumArtCache.resolveArt(effectiveTrack) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .getOrNull()
            runCatching { metadataEmbedder.embedMetadata(downloadedFile, effectiveTrack, art) }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    Log.w(TAG, "Metadata embedding failed")
                }

            // Metadata + cover art written above by MetadataEmbedder. yt-dlp's
            // --embed-metadata still runs as a fallback layer (see toYtDlpArgs).

            emitProgress(track.id, 0.9f, DownloadStatus.PROCESSING)

            // Step 4: Move to organized destination (internal or user-selected SAF target).
            val latest = trackDao.getById(track.id) ?: return targetChanged()
            if (latest.recordingTarget() != initial.recordingTarget() ||
                latest.knownRecordingVideoId() != initial.knownRecordingVideoId() ||
                latest.matchPickedAt != initial.matchPickedAt || latest.filePath != initial.filePath ||
                latest.isDownloaded != initial.isDownloaded || latest.matchFlagged || latest.matchDismissed
            ) return targetChanged()
            fileOrganizer.commitDownload(
                tempFile = downloadedFile,
                asNewFile = true,
                beforeWrite = { path -> pendingFiles.prepare(effectiveTrack, videoId, downloadedFile, path) },
                artist = effectiveTrack.artist,
                album = effectiveTrack.album.ifEmpty { null },
                title = effectiveTrack.title,
                format = downloadedFile.extension,
                trackId = track.id,
            ).also { committedFile = true }
        } finally {
            if (!committedFile) runCatching { downloadedFile.delete() }
        }

        // title → new path), is deleted by the download worker once the row
        // records the new file (TrackFileReplacement), for every source.

        Log.i(TAG, "Transfer ready for validation")
        runCatching { trackDao.setMetadataEmbeddedAt(track.id, System.currentTimeMillis()) }
            .onFailure { Log.w(TAG, "Tag timestamp update failed") }
        // v0.9.36 lyrics integration: fire the post-download lyrics fetch
        // on the same success boundary as the metadata stamp so any track
        // that survives to a stamped state also gets a lyrics-fetch attempt.
        lyricsFetchTrigger.enqueueFor(track.id)
        return TrackDownloadResult.Success(committed.filePath, videoId, committed.sizeBytes)
    }

    /**
     * Checks [file], a fetched temp file, BEFORE it is committed. A
     * "successful" fetch can still be junk (a ~274-byte yt-dlp error body, an
     * error page saved as audio). Committed first, it took the place of the
     * song's own library file whenever it landed on the same name (a
     * re-download or upgrade usually does), and the check after the commit
     * (TrackDownloaderImpl) then deleted the very file the row records, so the
     * song had none. [LocalFileOps.acceptDownloadOrDelete] deletes the junk.
     * Search and the wrong-match swap check their temp file the same way.
     */
    private fun acceptBeforeCommit(file: File, track: Track, source: String): Boolean {
        if (localFileOps.acceptDownloadOrDelete(file.absolutePath)) return true
        Log.w(TAG, "Transfer rejected by size check")
        return false
    }

    /** Separate, explicitly requested lossless upgrades only. */
    internal suspend fun tryLosslessDownload(track: Track, forced: Boolean = false): TrackDownloadResult? {
        val query = TrackQuery(
            artist = track.artist,
            title = track.title,
            album = track.album.takeIf { it.isNotBlank() },
            isrc = track.isrc,
            durationMs = track.durationMs.takeIf { it > 0 },
            explicit = track.explicit,
            spotifyUri = track.spotifyUri,
            trackId = track.id,
        )

        // Bounded failover loop: the duration backstop can reject a degraded
        // source's preview-stub and record it degraded, after which the
        // registry skips it — so we re-resolve to reach the next lossless
        // source. Capped so a pathologically-degrading set can't spin.
        repeat(MAX_LOSSLESS_FAILOVER_ATTEMPTS) {
        val match: SourceResult = runCatching { losslessRegistry.resolve(query) }
            .onFailure { e ->
                // A stop lands here more than anywhere (the resolve is the long network
                // wait). Swallowing it ran the lossy fallbacks for a cancelled download.
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "lossless registry threw for '${track.artist} - ${track.title}'", e)
            }
            .getOrNull() ?: return null
        // A lossless copy exists. If the fetch or the save below fails, the null we return
        // is not "no match", and the FLAC upgrade sweep reads this to tell the two apart.
        kotlinx.coroutines.currentCoroutineContext()[LosslessDownloadPurpose]?.matchFound = true

        Log.d(
            TAG,
            "lossless match: ${match.sourceId} for '${track.artist} - ${track.title}' " +
                "(${match.format.codec} ${match.format.bitsPerSample}bit/${match.format.sampleRateHz}Hz, " +
                "confidence=${"%.2f".format(match.confidence)}" +
                if (forced) ", forced=upgrade)" else ")",
        )

        emitProgress(track.id, 0.1f, DownloadStatus.DOWNLOADING)

        // Choose extension from the source's stated codec rather than
        // hardcoding "flac" — sources may legitimately return "alac",
        // "mp3", etc. and the file organizer just plumbs through.
        val ext = match.format.fileExtension.lowercase()
            .ifBlank { match.format.codec.lowercase().ifBlank { "flac" } }
        val tempFile = File(fileOrganizer.getTempDir(), "lossless_${track.id}_${attemptTag()}.$ext")

        val fetched = losslessUrlDownloader.download(
            source = match,
            destination = tempFile,
            onProgress = { read, total ->
                val frac = if (total > 0) read.toFloat() / total else 0f
                emitProgress(track.id, 0.1f + frac * 0.7f, DownloadStatus.DOWNLOADING)
            },
        ).getOrElse { e ->
            Log.w(TAG, "lossless fetch failed for '${track.artist} - ${track.title}': ${e.message}")
            runCatching { tempFile.delete() }
            return null
        }
        // A junk body probes as "unknown length", which the duration backstop
        // lets through, so it is checked here. A failed fetch, like the one above.
        if (!acceptBeforeCommit(fetched, track, "lossless")) return null

        // Duration backstop (degradation detection): a degraded source can
        // serve a 30s preview whose URL lacked the `range=` marker the
        // inspector keys on. Probe the fetched file; if it's a sample-length
        // stub far short of the known duration, reject it, cool the source
        // down, and re-resolve so the registry fails over to the next source.
        val probedMs = runCatching { audioDurationExtractor.extractMs(fetched.absolutePath) }
            .getOrNull()
        if (isLosslessDurationDegraded(probedMs, track.durationMs)) {
            Log.w(
                TAG,
                "duration backstop: ${match.sourceId} returned ${probedMs}ms vs expected " +
                    "${track.durationMs}ms for '${track.artist} - ${track.title}' — " +
                    "rejecting + failing over",
            )
            losslessHealthGate.recordDegraded(match.sourceId)
            runCatching { fetched.delete() }
            return@repeat
        }

        emitProgress(track.id, 0.85f, DownloadStatus.PROCESSING)

        // album_artist (or other tag-bearing fields) that landed between
        // sync and download is picked up before TrackFinalizer embeds
        // tags. Mirrors the pattern in executeDownload (line ~199).
        // Fallback to the in-memory copy if the row was deleted mid-flight.
        val effectiveTrack = trackDao.getById(track.id)?.toDomain() ?: track

        // Delegate embed + commit + probe to the shared TrackFinalizer.
        // TrackFinalizer is stateless w.r.t. DB — all DB writes remain here
        // so the full domain Track (spotifyUri, isrc, album, explicit, etc.)
        // is preserved without being funnelled through a thinner data class.
        val finalized = trackFinalizer.finalizeFile(
            sourceFile = fetched,
            track = effectiveTrack,
            format = match.format,
        )
        when (finalized) {
            is TrackFinalizer.FinalizeResult.Success -> {
                Log.i(
                    TAG,
                    "Lossless downloaded (${match.sourceId}): ${effectiveTrack.artist} - ${effectiveTrack.title}" +
                        " → ${finalized.committed.filePath}",
                )

                // Persist album art surfaced by the source's catalog API.
                // We OVERWRITE when the stored URL is blank OR is a YouTube
                // *video* thumbnail (`i.ytimg.com/vi/...`) — both YOUTUBE-
                // sourced rows AND Spotify rows that got deduped against a
                // YT-Music match can carry these. We leave other URLs alone
                // (proper YT Music catalog art on lh3.googleusercontent.com,
                // Spotify scdn art) since those are generally fine.
                // Mirrors PlayerRepositoryImpl's on-stream art swap (A1) for
                // the download path. Failure here is non-fatal — file is on
                // disk and playable; only the visual is degraded.
                match.coverArtUrl?.let { url ->
                    runCatching {
                        val existingArt = trackDao.getById(effectiveTrack.id)?.albumArtUrl
                        val needsUpgrade = existingArt.isNullOrBlank() ||
                            com.stash.core.common.ArtUrlUpgrader.isYouTubeVideoThumbnail(existingArt)
                        if (needsUpgrade) {
                            trackDao.updateAlbumArtUrl(effectiveTrack.id, url)
                        }
                    }.onFailure { e ->
                        Log.w(TAG, "lossless: album-art update failed for ${effectiveTrack.id}: ${e.message}")
                    }
                }

                // Trigger loudness measurement off the download thread. The
                // measurement (~25–50 s of ffmpeg ebur128) used to run
                // synchronously inside TrackFinalizer and serialised entire
                // albums behind it. Now it's fire-and-forget: the DB row
                // gets updated whenever the background scan completes, the
                // download flow returns immediately.
                loudnessMeasurer.measureAndPersistInBackground(
                    trackId = track.id,
                    file = File(finalized.committed.filePath),
                )

                runCatching { trackDao.setMetadataEmbeddedAt(track.id, System.currentTimeMillis()) }
                    .onFailure { Log.w(TAG, "Tag timestamp update failed") }
                // v0.9.36 lyrics integration: mirrors the yt-dlp branch in
                // executeDownload — enqueue lyrics on the same success
                // boundary as the metadata stamp.
                lyricsFetchTrigger.enqueueFor(track.id)
                return TrackDownloadResult.Success(finalized.committed.filePath)
            }
            is TrackFinalizer.FinalizeResult.Failed -> {
                Log.w(TAG, "lossless finalize failed for ${track.id}: ${finalized.message}")
                // fetched is managed by TrackFinalizer's internal runCatching;
                // if commitDownload threw, the temp file may still be on disk.
                // Best-effort cleanup to avoid leaving orphans in the temp dir.
                runCatching { fetched.delete() }
                return null  // fall through to yt-dlp — same semantics as before
            }
        }
        }
        // Every failover attempt this call rejected its source on the
        // duration backstop → yt-dlp fallthrough (same null semantics).
        Log.w(
            TAG,
            "lossless: exhausted failover attempts for '${track.artist} - ${track.title}'",
        )
        return null
    }

    private fun emitProgress(trackId: Long, progress: Float, status: DownloadStatus) {
        _progress.tryEmit(DownloadProgress(trackId, progress, 0, status))
    }
}
