package com.stash.data.download.search

import android.content.Context
import android.util.Log
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.SimpleCache
import com.stash.core.common.TrackCanonical
import com.stash.core.data.db.dao.DownloadQueueDao
import com.stash.core.data.files.PendingDownloadFiles
import com.stash.core.data.files.validDownload
import com.stash.core.data.recording.knownRecordingVideoId
import com.stash.core.data.prefs.QualityPreference
import com.stash.core.data.audio.AudioDurationExtractor
import com.stash.core.model.DownloadStatus
import com.stash.core.model.TrackItem
import com.stash.core.model.YouTubeVideoId
import com.stash.data.download.DownloadExecutor
import com.stash.data.download.DownloadResult
import com.stash.data.download.files.FileOrganizer.CommittedTrack
import com.stash.data.download.lossless.AudioFormat
import com.stash.data.download.lossless.LosslessSourcePreferences
import com.stash.data.download.lossless.LosslessSourceRegistry
import com.stash.data.download.lossless.SourceResult
import com.stash.data.download.lossless.TrackQuery
import com.stash.data.download.lyrics.LyricsFetchTrigger
import com.stash.data.download.prefs.toYtDlpArgs
import com.stash.data.download.shared.TrackFinalizer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Replaces the direct [DownloadExecutor.download] call in
 * [com.stash.core.media.actions.TrackActionsDelegate.downloadTrack].
 *
 * Workflow:
 *   1. Dedupe — if a download for this trackKey is already in flight,
 *      join it.
 *   2. Re-resolve via [LosslessSourceRegistry] (don't reuse the
 *      prefetcher's cached match — its signed URL may be stale).
 *   3. Hit (confidence >= 0.65): use CacheDataSource to read upstream
 *      bytes through the preview cache into tempFile. Any preview-cached
 *      ranges are reused; missing ranges fetched fresh. Then hand off to
 *      TrackFinalizer for embed/commit/probe; do search-specific DB writes
 *      inline (insert/update Track row, link to "Your Downloads" playlist).
 *   4. Miss: fall through to existing yt-dlp DownloadExecutor.
 *
 * Note on [CacheKeyFactory]: this coordinator lives in `:data:download`,
 * which cannot depend on `:core:media` (circular — `:core:media` already
 * depends on `:data:download`). The concrete [com.stash.core.media.preview.TrackKeyCacheKeyFactory]
 * is therefore injected through the interface, bound in
 * `core/media/.../di/PreviewCacheModule.provideCacheKeyFactory()`.
 */
@Singleton
class SearchDownloadCoordinator @Inject constructor(
    private val registry: LosslessSourceRegistry,
    private val previewCache: SimpleCache,
    private val httpDataSourceFactory: HttpDataSource.Factory,
    /** Resolved at runtime to TrackKeyCacheKeyFactory via PreviewCacheModule. */
    private val cacheKeyFactory: CacheKeyFactory,
    private val downloadExecutor: DownloadExecutor,
    private val trackFinalizer: TrackFinalizer,
    private val trackDao: com.stash.core.data.db.dao.TrackDao,
    private val musicRepository: com.stash.core.data.repository.MusicRepository,
    private val blocklistGuard: com.stash.core.data.blocklist.BlocklistGuard,
    @ApplicationContext private val context: Context,
    /**
     * v0.9.17: Used by the strict-FLAC defer branch. When the lossless
     * registry can't serve the track and the user has yt-dlp fallback off,
     * the coordinator emits [SearchDownloadStatus.WaitingForLossless] and
     * marks the queue row [DownloadStatus.WAITING_FOR_LOSSLESS] instead
     * of falling through to yt-dlp.
     */
    private val losslessPrefs: LosslessSourcePreferences,
    private val audioDurationExtractor: AudioDurationExtractor,
    private val downloadQueueDao: DownloadQueueDao,
    private val localFileOps: com.stash.core.data.files.LocalFileOps,
    private val loudnessMeasurer: com.stash.core.data.audio.LoudnessMeasurer,
    /**
     * v0.9.36: enqueue a [com.stash.data.lyrics.worker.LyricsFetchWorker]
     * after a successful finalize on either branch. Interface lives in
     * `:data:download` and the production binding in `:app`, mirroring
     * the [com.stash.data.download.DownloadManager] hookup — see
     * [LyricsFetchTrigger] for the cyclic-dep rationale.
     */
    private val lyricsFetchTrigger: LyricsFetchTrigger,
    /**
     * The user's YouTube quality tier, turned into yt-dlp `-f` args for the
     * fallback path. Without it yt-dlp picks its default `bv*+ba/b` (video).
     */
    private val qualityPrefs: QualityPreference,
) {
    // App-lifetime scope. Class is @Singleton.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * In-flight download map keyed by videoId. Protected by [mutex].
     *
     * A [Deferred] is inserted before the download starts and removed in the
     * `finally` block of [download], so a concurrent caller on the same
     * videoId joins the same coroutine rather than launching a duplicate
     * network+disk operation.
     */
    private val pendingFiles = PendingDownloadFiles(context)
    private val inFlight = mutableMapOf<String, Deferred<DownloadJobResult>>()
    private val mutex = Mutex()

    /**
     * Initiates or joins an in-flight download for [track] and emits status
     * updates as a cold [Flow].
     *
     * Emitted sequence:
     *   [SearchDownloadStatus.Resolving] → [SearchDownloadStatus.Downloading] →
     *   [SearchDownloadStatus.Completed] | [SearchDownloadStatus.Failed]
     *
     * v0.9.17 strict-FLAC: when the lossless registry returns null AND
     * [LosslessSourcePreferences.youtubeFallbackEnabledNow] is false the
     * sequence shortens to:
     *   [SearchDownloadStatus.Resolving] → [SearchDownloadStatus.WaitingForLossless]
     *
     * No Stash-Mix exemption here — the search-tab pipeline is always an
     * explicit user action on a specific track, so the user's fallback
     * preference governs unconditionally.
     *
     * Operational errors are mapped to [SearchDownloadStatus.Failed].
     * [CancellationException] still propagates for cooperative cancellation.
     *
     * A [TrackItem.videoId] without the YouTube video-id shape fails at once
     * ([SearchDownloadStatus.Resolving] → [SearchDownloadStatus.Failed]).
     *
     * Only the selected video with a verified local file can be reused.
     *   [SearchDownloadStatus.Resolving] → [SearchDownloadStatus.AlreadyInLibrary]
     */
    fun download(track: TrackItem): Flow<SearchDownloadStatus> = flow {
        val key = track.videoId
        emit(SearchDownloadStatus.Resolving)

        // The id names this download's temp files and its yt-dlp URL, and is
        // stored as the track's youtube_id. It comes from a server response, so
        // one without the YouTube video-id shape goes no further: no lookup,
        // no temp file, no download, no library row.
        if (!YouTubeVideoId.isValid(key)) {
            Log.w(TAG, "refusing a download whose id isn't a YouTube video id")
            emit(SearchDownloadStatus.Failed("Not a valid YouTube video"))
            return@flow
        }

        // A song the user blocked is refused before anything is fetched. The
        // check in upsertSearchTrack alone ran only once the whole file (up
        // to 140 MB of FLAC) was downloaded and committed to the library,
        // where it then sat with no row recording it.
        if (isBlocked(track)) {
            Log.w(TAG, "Refused download of blocked")
            emit(SearchDownloadStatus.Failed("Track is blocked"))
            return@flow
        }

        val local = try {
            libraryCopyOf(track)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emit(SearchDownloadStatus.Failed("Unable to verify the local recording"))
            return@flow
        }
        if (local != null) {
            emit(SearchDownloadStatus.AlreadyInLibrary)
            return@flow
        }

        val deferred = mutex.withLock {
            inFlight[key] ?: scope.async { performDownload(track) }.also { created ->
                inFlight[key] = created
                // The producer belongs to the singleton scope, not to any one
                // collector. Remove it only when the producer completes.
                created.invokeOnCompletion {
                    scope.launch {
                        mutex.withLock {
                            if (inFlight[key] === created) inFlight.remove(key)
                        }
                    }
                }
            }
        }

        when (val job = deferred.await()) {
            is DownloadJobResult.Resolved -> {
                // Signal which source is delivering bytes now that resolution is done.
                emit(SearchDownloadStatus.Downloading(job.source))
                emit(
                    when (val r = job.outcome) {
                        is TrackFinalizer.FinalizeResult.Success -> SearchDownloadStatus.Completed
                        is TrackFinalizer.FinalizeResult.Failed -> SearchDownloadStatus.Failed("Unable to download this recording")
                    }
                )
            }
            is DownloadJobResult.Deferred -> {
                emit(SearchDownloadStatus.WaitingForLossless)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Internal: resolve + route
    // -------------------------------------------------------------------------

    private suspend fun performDownload(track: TrackItem): DownloadJobResult {
        // Master lossless switch OFF → skip the registry (and the strict-FLAC
        // defer) entirely and go straight to yt-dlp, mirroring
        // DownloadManager.executeDownload. Without this, "lossless off" still
        // resolved the registry, missed (sources down / no captcha cookie),
        // and — with fallback also off — deferred to WAITING_FOR_LOSSLESS, so
        // artist-page / search downloads hung on "waiting for lossless" forever.
        if (!losslessPrefs.enabledNow()) {
            return finalizeFromYouTube(track)
        }

        val match = runCatching { registry.resolve(track.toQuery()) }
            .onFailure { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "Registry lookup failed")
            }
            .getOrNull()

        if (match != null && match.confidence >= MIN_SEARCH_CONFIDENCE) {
            return DownloadJobResult.Resolved(
                source = SearchDownloadStatus.Source.LOSSLESS,
                outcome = finalizeFromLossless(track, match),
            )
        }

        // v0.9.17 strict-FLAC defer branch — mirrors DownloadManager.
        // No Stash-Mix exemption: search-tab is always an explicit user
        // action, so the fallback pref governs unconditionally.
        if (!losslessPrefs.youtubeFallbackEnabledNow()) {
            Log.i(
                TAG,
                "Deferring download",
            )
            // Mark the queue row WAITING_FOR_LOSSLESS so the retry scheduler
            // (Task 9) can pick it up later. Lookup is best-effort and
            // chained on the local Track row — the search-tab path bypasses
            // download_queue for fresh tracks, so most search defers won't
            // find a row here. The write only matters when the user re-taps
            // Download on a track the sync pipeline previously deferred. It also
            // marks the row as the user's ask, a sync's too: otherwise the leftover
            // cleanup would drop it, and the lossless retry skip it (#532).
            runCatching {
                val trackId = trackDao.findByYoutubeId(track.videoId)?.id
                if (trackId != null) {
                    downloadQueueDao.getByTrackId(trackId)?.let { row ->
                        downloadQueueDao.deferForTap(row.id)
                    }
                }
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "Unable to defer transfer")
            }
            return DownloadJobResult.Deferred
        }

        return finalizeFromYouTube(track)
    }

    private suspend fun finalizeFromYouTube(track: TrackItem): DownloadJobResult.Resolved {
        return DownloadJobResult.Resolved(
            source = SearchDownloadStatus.Source.YOUTUBE,
            outcome = finalizeFromYtDlp(track),
        )
    }

    // -------------------------------------------------------------------------
    // Lossless path — ExoPlayer CacheDataSource → temp file → TrackFinalizer
    // -------------------------------------------------------------------------

    private suspend fun finalizeFromLossless(
        track: TrackItem,
        match: SourceResult,
    ): TrackFinalizer.FinalizeResult = when (val attempt = finalizeFromSource(track, match)) {
        is SourceFinalizeAttempt.BeforeCommitFailure ->
            TrackFinalizer.FinalizeResult.Failed(attempt.message)
        is SourceFinalizeAttempt.AfterCommit -> attempt.outcome
    }

    private suspend fun finalizeFromSource(
        track: TrackItem,
        match: SourceResult,
    ): SourceFinalizeAttempt {
        // SearchPreviewMediaSource's key: only used to free the preview's bytes
        // once this download is committed. The lossless fetch below reads under
        // its own key, which names the exact file (SearchLosslessFile.cacheKey):
        // the preview key names only the song, and reading under it spliced a
        // previewed file's spans into a different file's download.
        val previewKey = "lossless:${track.videoId}"
        val cacheKey = SearchLosslessFile.cacheKey(match)
        var bytesWritten = 0L
        var expectedBytes = C.LENGTH_UNSET.toLong()
        val tempFile = File(
            context.cacheDir,
            "search_lossless_${track.videoId}.${match.format.fileExtension}",
        )
        runCatching { tempFile.delete() }

        run {
            // CacheDataSource with FLAG_BLOCK_ON_CACHE reads cached spans first,
            // then fills missing byte ranges from upstream HTTP. Returns bytes
            // contiguously regardless of which spans an earlier attempt pre-filled.
            val dataSource = CacheDataSource.Factory()
                .setCache(previewCache)
                .setUpstreamDataSourceFactory(httpDataSourceFactory)
                .setCacheKeyFactory(cacheKeyFactory)
                .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)
                .createDataSource()

            runCatching {
                val spec = DataSpec.Builder()
                    .setUri(match.downloadUrl)
                    .setKey(cacheKey)
                    .build()

                expectedBytes = dataSource.open(spec)
                tempFile.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = dataSource.read(buf, 0, buf.size)
                        if (n == C.RESULT_END_OF_INPUT) break
                        out.write(buf, 0, n)
                        bytesWritten += n
                    }
                }
            }.onFailure { error ->
                runCatching { dataSource.close() }
                if (error is CancellationException) throw error
                Log.w(TAG, "Cache copy failed")
                return SourceFinalizeAttempt.BeforeCommitFailure(
                    "Cache fill failed: ${error.message}",
                )
            }
            runCatching { dataSource.close() }
        }

        run {
            // The checks DownloadManager's lossless path has: a short copy, a file
            // that isn't the codec asked for, or a preview-length stub never commits.
            val metadata = audioDurationExtractor.extract(tempFile.absolutePath)
            val problem = SearchLosslessFile.problem(
                expectedCodec = match.format.codec,
                bytesWritten = bytesWritten,
                expectedBytes = expectedBytes,
                probedFormat = metadata?.format,
                probedMs = metadata?.durationMs,
                expectedMs = (track.durationSeconds * 1_000).toLong(),
            )
            if (problem != null) {
                Log.w(TAG, "Invalid cached file")
                runCatching { tempFile.delete() }
                runCatching { previewCache.removeResource(cacheKey) }
                return SourceFinalizeAttempt.BeforeCommitFailure("Lossless file rejected: $problem")
            }
        }

        if (!localFileOps.acceptDownloadOrDelete(tempFile.absolutePath)) {
            return SourceFinalizeAttempt.BeforeCommitFailure("Downloaded file failed validation")
        }

        val finalized = trackFinalizer.finalizeFile(
            sourceFile = tempFile,
            track = track.toDomainStub(existingTrackId(track)),
            format = match.format,
        )

        // TrackFinalizer success proves only that the file was committed.
        // Completed additionally requires validation and durable library state.
        var outcome: TrackFinalizer.FinalizeResult = finalized
        if (finalized is TrackFinalizer.FinalizeResult.Success) {
            outcome = persistFinalizedTrack(
                track,
                match.format,
                finalized,
                match.coverArtUrl,
            )
            if (outcome is TrackFinalizer.FinalizeResult.Success) {
                // v0.9.36 lyrics integration: chain the lyrics-fetch enqueue off
                // the stamp's resolved trackId so we don't repeat findByYoutubeId.
                // If the stamp lookup failed (returned null), skip lyrics too —
                // we have no stable id to key the worker on.
                stampEmbeddedAt(track.videoId)?.let { lyricsFetchTrigger.enqueueFor(it) }
            }
        }

        // Free preview-cache space now that bytes are on permanent storage.
        listOf(previewKey, cacheKey).distinct().forEach { key ->
            runCatching { previewCache.removeResource(key) }
                .onFailure { e -> Log.w(TAG, "Resource removal failed") }
        }

        return SourceFinalizeAttempt.AfterCommit(outcome)
    }

    // -------------------------------------------------------------------------
    // YouTube / yt-dlp fallback path
    // -------------------------------------------------------------------------

    /**
     * Converts file-finalization success into end-to-end success only after
     * the required database state is durable. Expected validation rejections
     * and persistence failures become [TrackFinalizer.FinalizeResult.Failed];
     * cooperative cancellation is never converted into a terminal status.
     */
    private suspend fun persistFinalizedTrack(
        track: TrackItem,
        format: AudioFormat,
        finalized: TrackFinalizer.FinalizeResult.Success,
        coverArtUrl: String?,
    ): TrackFinalizer.FinalizeResult = try {
        upsertSearchTrack(track, format, finalized, coverArtUrl)
        finalized
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Search download persistence failed")
        TrackFinalizer.FinalizeResult.Failed("Unable to save download")
    }

    // A direct search result might not have a Room ID until after publication. Negative
    // keys are private to these receipts and never used as track IDs in the database.
    // The full ID and catalog fields are still checked by PendingDownloadFiles.
    private fun TrackItem.receiptTarget(): com.stash.core.model.Track {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
        return toDomainStub(java.nio.ByteBuffer.wrap(digest).long or Long.MIN_VALUE)
    }

    private suspend fun finalizeFromYtDlp(track: TrackItem): TrackFinalizer.FinalizeResult {
        // download() already refused a malformed id; built from the checked id all the same.
        val url = YouTubeVideoId.watchUrl(track.videoId)
            ?: return TrackFinalizer.FinalizeResult.Failed("Not a valid YouTube video")
        val target = track.receiptTarget()
        val format = AudioFormat(codec = "opus", bitrateKbps = 0)
        // Recover only this explicit request, before starting a new transfer. Room
        // publication below rechecks the current owner, blocklist and final file.
        val recovered = try {
            pendingFiles.recover(target, track.videoId)?.let { saved ->
                TrackFinalizer.FinalizeResult.Success(
                    CommittedTrack(saved.path, saved.size), audioDurationExtractor.extract(saved.path),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return TrackFinalizer.FinalizeResult.Failed("Unable to verify saved audio")
        }
        if (recovered != null) return publishYouTube(track, target.id, format, recovered)
        val tempDir = File(context.cacheDir, "search_ytdlp").also { it.mkdirs() }
        val filename = "search_${track.videoId}"

        val ytDlpResult = runCatching {
            downloadExecutor.download(
                url = url,
                outputDir = tempDir,
                filename = filename,
                qualityArgs = qualityPrefs.qualityTier.first().toYtDlpArgs(),
            )
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            return TrackFinalizer.FinalizeResult.Failed("Unable to download this recording")
        }

        val tempFile = when (ytDlpResult) {
            is DownloadResult.Success -> ytDlpResult.file
            is DownloadResult.YtDlpError ->
                return TrackFinalizer.FinalizeResult.Failed("Unable to download this recording")
            is DownloadResult.Error ->
                return TrackFinalizer.FinalizeResult.Failed("Unable to download this recording")
            is DownloadResult.NoOutput ->
                return TrackFinalizer.FinalizeResult.Failed("Unable to download this recording")
        }

        // Checked before the commit: a junk body (a ~274-byte yt-dlp error)
        // committed first would take the place of the song's own library file
        // at the same name before upsertSearchTrack rejected it.
        if (!localFileOps.acceptDownloadOrDelete(tempFile.absolutePath)) {
            return TrackFinalizer.FinalizeResult.Failed("Downloaded file failed validation")
        }

        val finalized = trackFinalizer.finalizeFile(
            sourceFile = tempFile,
            track = track.toDomainStub(existingTrackId(track)),
            format = format,
            beforeWrite = { path -> pendingFiles.prepare(target, track.videoId, tempFile, path) },
        )
        if (finalized !is TrackFinalizer.FinalizeResult.Success) return finalized
        return publishYouTube(track, target.id, format, finalized)
    }

    private suspend fun publishYouTube(
        track: TrackItem,
        receiptId: Long,
        format: AudioFormat,
        finalized: TrackFinalizer.FinalizeResult.Success,
    ): TrackFinalizer.FinalizeResult {
        val outcome = persistFinalizedTrack(track, format, finalized, track.thumbnailUrl)
        if (outcome is TrackFinalizer.FinalizeResult.Success) {
            runCatching { pendingFiles.published(receiptId, finalized.committed.filePath) }
            stampEmbeddedAt(track.videoId)?.let { lyricsFetchTrigger.enqueueFor(it) }
        }
        return outcome
    }

    /**
     * Stamps `tracks.metadata_embedded_at` after a successful finalize so the
     * v0.9.35 backfill worker skips this row. Lookup is best-effort: when the
     * Track row isn't found by videoId (rare — `upsertSearchTrack` always
     * inserts before we get here, but defensive against a concurrent delete)
     * the stamp is simply skipped. Failure is non-fatal — the file is on
     * disk and playable regardless.
     *
     * v0.9.36: returns the resolved Long trackId so the caller can hand it
     * straight to [LyricsFetchTrigger.enqueueFor] without repeating the
     * `findByYoutubeId` lookup. Returns null when the row isn't found OR
     * the DAO call threw — both cases mean we couldn't establish a stable
     * trackId, so the lyrics enqueue must also be skipped.
     */
    private suspend fun stampEmbeddedAt(videoId: String): Long? {
        return runCatching {
            val trackId = trackDao.findByYoutubeId(videoId)?.id ?: return null
            trackDao.setMetadataEmbeddedAt(trackId, System.currentTimeMillis())
            trackId
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.w(TAG, "setMetadataEmbeddedAt failed")
        }.getOrNull()
    }

    // -------------------------------------------------------------------------
    // DB upsert — search-specific path
    // -------------------------------------------------------------------------

    /**
     * Reuses only the row for the selected ID. Then records the
     * download columns and links to the "Your Downloads" playlist so
     * orphan-cleanup cannot delete the file.
     */
    private suspend fun upsertSearchTrack(
        track: TrackItem,
        format: AudioFormat,
        finalized: TrackFinalizer.FinalizeResult.Success,
        coverArtUrl: String?,
    ) {
        // v0.9.15: Reject blocklisted identities. Without this, tapping
        // "Download" on a search result for a song the user previously
        // blocked would silently resurrect the file + create a new
        // "Your Downloads" link.
        if (blocklistGuard.isBlocked(
                artist = track.artist, title = track.title,
                spotifyUri = null, youtubeId = track.videoId,
            )) {
            Log.w(TAG, "Refused download of blocked")
            throw PersistenceRejectedException("Track is blocked")
        }
        // A failed probe of a final document must not delete it or an older file.
        if (!localFileOps.validDownload(
                finalized.committed.filePath, finalized.meta, (track.durationSeconds * 1_000).toLong(),
                finalized.committed.sizeBytes,
            )
        ) throw PersistenceRejectedException("Downloaded file failed validation")
        val existing = findReusableRow(track)
        if (existing != null && (existing.selectedVideoId() != track.videoId || existing.filePath != null)) {
            throw PersistenceRejectedException("Recording target changed")
        }

        val albumName = track.album.orEmpty()
        val albumArtistName = track.albumArtist.orEmpty()
        val trackId: Long = existing?.id ?: trackDao.insert(
            com.stash.core.data.db.entity.TrackEntity(
                title = track.title,
                artist = track.artist,
                // Album from the discovery-screen context (set by
                // AlbumDiscoveryScreen / AlbumDiscoveryViewModel when the user
                // taps Download All on an album, or null when downloading a
                // loose search result). Without this the row lands with
                // album = "" and TrackDao.getAllAlbums (filtered by
                // album != '') never surfaces it in the Library Albums tab.
                album = albumName,
                // v0.9.26 — album_artist disambiguates same-titled releases
                // by different artists ("Singles" by Usher vs "Singles" by
                // Drake) and lets multi-artist collab albums stay grouped
                // even when per-track artist credits vary.
                albumArtist = albumArtistName,
                youtubeId = track.videoId,
                canonicalTitle = TrackCanonical.title(track.title),
                canonicalArtist = TrackCanonical.artist(track.artist),
                // (durationSeconds * 1_000).toLong() preserves sub-second precision.
                // Doing .toLong() first then * 1_000L would truncate 3.7s → 3_000ms.
                durationMs = (track.durationSeconds * 1_000).toLong(),
                source = com.stash.core.model.MusicSource.YOUTUBE,
                albumArtUrl = track.thumbnailUrl,
            )
        )

        // If the row already existed (from a prior sync or a different
        // identity-equivalent download) and has no album/album_artist
        // recorded, fill them in now that we know them. Same fix as the
        // insert path — without this, an imported-then-redownloaded track
        // would still hide its album from the Library tab.
        if (existing != null && existing.album.isBlank() && albumName.isNotBlank()) {
            runCatching { trackDao.updateAlbumIfEmpty(trackId, albumName) }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "updateAlbumIfEmpty failed")
                }
        }
        if (existing != null && existing.albumArtist.isBlank() && albumArtistName.isNotBlank()) {
            runCatching { trackDao.updateAlbumArtistIfEmpty(trackId, albumArtistName) }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "updateAlbumArtistIfEmpty failed")
                }
        }

        // Establish orphan-sweep protection before flipping isDownloaded. A
        // failed link therefore leaves a retryable streamable row rather than
        // a downloaded row whose file can be deleted on the next cleanup.
        musicRepository.linkTrackToDownloadsMix(trackId)

        val updated = trackDao.markExactDownload(
            videoId = track.videoId,
            trackId = trackId,
            filePath = finalized.committed.filePath,
            fileSizeBytes = finalized.committed.sizeBytes,
            sampleRateHz = finalized.meta?.sampleRateHz,
            bitsPerSample = finalized.meta?.bitsPerSample,
        )

        check(updated == 1) {
            "Track disappeared before download state could be persisted: trackId=$trackId"
        }
        finalized.meta?.let { meta ->
            // Only write probed values when the probe succeeded and reported
            // a real codec. "unknown" indicates MediaMetadataRetriever returned
            // no MIME type — writing it would corrupt the format column.
            if (meta.format != "unknown") {
                runCatching { trackDao.setFormatAndQuality(trackId, meta.format, meta.bitrateKbps) }
                    .onFailure { e ->
                        if (e is CancellationException) throw e
                        Log.w(TAG, "setFormatAndQuality failed")
                    }
            }
        }

        // Trigger loudness measurement off the download thread. The
        // measurement (~25–50 s of ffmpeg ebur128) used to run synchronously
        // inside TrackFinalizer and serialised entire albums behind a
        // single measurer mutex. Now it's fire-and-forget — the row gets
        // updated whenever the background scan completes, the download flow
        // returns immediately.
        loudnessMeasurer.measureAndPersistInBackground(
            trackId = trackId,
            file = java.io.File(finalized.committed.filePath),
        )

        coverArtUrl?.let {
            runCatching { trackDao.fillMissingAlbumArtUrl(trackId, it) }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "fillMissingAlbumArtUrl failed")
                }
        }

    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** Converts a [TrackItem] to a [TrackQuery] for the lossless registry.
     *  Passes [TrackItem.album] through so lossless matching can use it as
     *  a tie-breaker on releases with the same track title across albums. */
    private fun TrackItem.toQuery() = TrackQuery(
        artist = artist,
        title = title,
        album = album?.takeIf { it.isNotBlank() },
        isrc = null,
        // (durationSeconds * 1_000).toLong() preserves sub-second precision —
        // .toLong().times(1_000L) would truncate 3.7s → 3_000ms (wrong).
        durationMs = durationSeconds.takeIf { it > 0 }?.let { (it * 1_000).toLong() },
        // TrackItem is the YouTube/search-tab flow (videoId/title/artist/
        // duration only) — no Spotify URI exists, so search-tab downloads
        // correctly skip antra (which requires a spotify track URL).
        spotifyUri = null,
    )

    /**
     * Whether the user blocked this song. A failed lookup reads as not
     * blocked: [upsertSearchTrack] checks again before anything is recorded.
     */
    private suspend fun isBlocked(track: TrackItem): Boolean = try {
        blocklistGuard.isBlocked(
            artist = track.artist,
            title = track.title,
            spotifyUri = null,
            youtubeId = track.videoId,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Blocklist lookup failed")
        true
    }

    private suspend fun libraryCopyOf(track: TrackItem) = findReusableRow(track)?.takeIf { row ->
        val path = row.filePath
        row.isDownloaded && path != null && row.selectedVideoId() == track.videoId &&
            localFileOps.validDownload(path, audioDurationExtractor.extract(path), (track.durationSeconds * 1000).toLong())
    }

    // A direct video selection can use the owner of a legacy Spotify row without
    // promoting its old ID into automatic evidence for future Spotify resolution.
    private fun com.stash.core.data.db.entity.TrackEntity.selectedVideoId(): String? = when {
        matchFlagged || matchDismissed -> null
        matchPickedAt != null -> knownRecordingVideoId()
        else -> youtubeId
    }

    private suspend fun findReusableRow(track: TrackItem) = trackDao.findByYoutubeId(track.videoId)

    /**
     * The library row this download will be recorded on, when there is one:
     * the same lookup [upsertSearchTrack] makes. The commit replaces a file
     * at its name only when no OTHER track records it; without the row's id
     * every row counts as another, so re-downloading a song already in the
     * library would step around its own file and orphan it.
     */
    private suspend fun existingTrackId(track: TrackItem): Long? = try {
        findReusableRow(track)?.id
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "existing-row lookup failed")
        null
    }

    /**
     * Builds a minimal [com.stash.core.model.Track] stub for [TrackFinalizer].
     * The finalizer uses title/artist/album for metadata embedding and
     * artist/title for the library file path.
     *
     * [TrackItem.album] flows through here so album-context downloads land
     * with a non-empty `tracks.album` value. Without that, downloaded album
     * tracks don't show up in the Library's Albums view (TrackDao.getAllAlbums
     * filters out tracks with empty album values).
     */
    private fun TrackItem.toDomainStub(existingId: Long?) = com.stash.core.model.Track(
        id = existingId ?: 0L,
        title = title,
        artist = artist,
        album = album.orEmpty(),
        albumArtist = albumArtist.orEmpty(),
        durationMs = (durationSeconds * 1_000).toLong(),
        albumArtUrl = thumbnailUrl,
        youtubeId = videoId,
    )

    /**
     * Outcome of [performDownload]. Either:
     *  - [Resolved]: a source was chosen and bytes were finalized (or
     *    finalization failed) — flow emits Downloading + Completed/Failed.
     *  - [Deferred]: v0.9.17 strict-FLAC defer — registry returned null and
     *    the user has yt-dlp fallback off — flow emits WaitingForLossless.
     */
    private sealed interface DownloadJobResult {
        /** Pairs a [SearchDownloadStatus.Source] with the [TrackFinalizer.FinalizeResult]. */
        data class Resolved(
            val source: SearchDownloadStatus.Source,
            val outcome: TrackFinalizer.FinalizeResult,
        ) : DownloadJobResult

        /** v0.9.17: lossless unavailable + fallback off → WaitingForLossless. */
        data object Deferred : DownloadJobResult
    }

    /** Distinguishes fallback-safe temp failures from terminal post-commit outcomes. */
    private sealed interface SourceFinalizeAttempt {
        data class BeforeCommitFailure(val message: String) : SourceFinalizeAttempt
        data class AfterCommit(
            val outcome: TrackFinalizer.FinalizeResult,
        ) : SourceFinalizeAttempt
    }

    /** Expected policy/file rejection while converting a committed file into durable library state. */
    private class PersistenceRejectedException(message: String) : Exception(message)

    companion object {
        private const val TAG = "SearchDownloadCoordinator"

        /** Minimum confidence threshold for accepting a lossless source match. */
        const val MIN_SEARCH_CONFIDENCE = 0.65f
    }
}
