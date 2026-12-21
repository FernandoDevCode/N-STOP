package com.stash.core.media.streaming

import com.stash.data.download.preview.StreamAccessException
import com.stash.data.download.preview.StreamAccessReason
import com.stash.core.data.recording.knownRecordingVideoId
import com.stash.data.download.prefs.StreamingQualityPreferences
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.data.prefs.StreamingPreference
import com.stash.core.media.diagnostics.PlaybackDiagnosticsLog
import com.stash.data.download.lossless.LosslessSourcePreferences
import com.stash.data.ytmusic.RecordingTarget
import com.stash.data.ytmusic.MusicFailure
import com.stash.data.ytmusic.MusicRequestException
import com.stash.data.ytmusic.YTMusicApiClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/** YouTube is the only active streaming provider. Old provider toggles do not change routing.
 *  A shared extraction is cancelled once its last consumer leaves. */
@Singleton
class StreamSourceRegistry internal constructor(
    private val kennyy: KennyyStreamResolver,
    private val qobuz: QobuzStreamResolver,
    private val qbdlx: QbdlxStreamResolver,
    private val jiosaavn: JioSaavnStreamResolver,
    private val youtube: YouTubeStreamResolver,
    private val streamingPreference: StreamingPreference,
    private val losslessSourceHealth: LosslessSourceHealth,
    private val losslessPrefs: LosslessSourcePreferences,
    resolveDispatcher: CoroutineDispatcher,
    private val diagnosticsLog: PlaybackDiagnosticsLog = PlaybackDiagnosticsLog(),
    private val quality: StreamingQualityPreferences? = null,
    private val music: YTMusicApiClient? = null,
) {
    @Inject
    constructor(
        kennyy: KennyyStreamResolver,
        qobuz: QobuzStreamResolver,
        qbdlx: QbdlxStreamResolver,
        jiosaavn: JioSaavnStreamResolver,
        youtube: YouTubeStreamResolver,
        streamingPreference: StreamingPreference,
        losslessSourceHealth: LosslessSourceHealth,
        losslessPrefs: LosslessSourcePreferences,
        diagnosticsLog: PlaybackDiagnosticsLog,
        quality: StreamingQualityPreferences,
        music: YTMusicApiClient,
    ) : this(
        kennyy, qobuz, qbdlx, jiosaavn, youtube, streamingPreference,
        losslessSourceHealth, losslessPrefs, Dispatchers.IO, diagnosticsLog, quality, music,
    )

    /** Share effective access only after resolving the recording. */
    suspend fun resolve(
        track: TrackEntity,
        allowYouTube: Boolean = true,
        allowYtDlp: Boolean = true,
    ): StreamUrl? {
        currentCoroutineContext().ensureActive()
        // An unverified row may require an independent lookup and a transactional write.
        // Only verified access is shareable. Never deduplicate a placeholder by numeric id.
        val videoId = track.knownRecordingVideoId()
        if (videoId == null) return doResolve(track, allowYouTube, allowYtDlp)
        val key = ResolveKey(videoId, track.spotifyUri, track.matchPickedAt != null,
            quality?.saveDataNow() ?: false, allowYouTube, allowYtDlp)
        val flight = synchronized(inFlight) {
            val active = inFlight[key]?.takeUnless { it.work.isCompleted }
                ?: Flight(resolveScope.async(start = CoroutineStart.LAZY) {
                    doResolve(track, allowYouTube, allowYtDlp)
                }).also { inFlight[key] = it }
            active.users++
            active
        }
        return try {
            flight.work.await()
        } finally {
            synchronized(inFlight) {
                if (--flight.users == 0) {
                    if (inFlight[key] === flight) inFlight.remove(key)
                    flight.work.cancel()
                }
            }
        }
    }

    suspend fun resolveYouTubeRefresh(track: TrackEntity): StreamUrl? =
        youtube.resolve(track, allowYtDlp = true)

    suspend fun resolveVerifiedSpotifySearch(track: TrackEntity, target: RecordingTarget): StreamUrl? =
        youtube.resolve(track, allowYtDlp = true, selectedTarget = target)

    /** No Spotify matching, Sonora extractor or WEB fallback for a music occurrence. */
    internal suspend fun musicAccess(
        videoId: String, prepare: Boolean = false, rejected: String? = null, variant: Boolean? = null,
    ): StreamUrl {
        val save = variant ?: quality?.saveDataNow() ?: false
        val audio = try {
            requireNotNull(music).musicAudio(videoId, save, prepare, rejected != null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: MusicRequestException) {
            throw StreamAccessException(when (e.kind) {
                MusicFailure.LOGIN -> StreamAccessReason.AUTHENTICATION
                MusicFailure.RESTRICTED -> StreamAccessReason.RESTRICTED
                MusicFailure.BUSY -> StreamAccessReason.RATE_LIMITED
                MusicFailure.UNAVAILABLE -> StreamAccessReason.UNPLAYABLE
                MusicFailure.NETWORK -> StreamAccessReason.TECHNICAL
            })
        } catch (_: Exception) {
            throw StreamAccessException(StreamAccessReason.TECHNICAL)
        }
        if (audio.url == rejected) throw StreamAccessException(StreamAccessReason.UNCHANGED)
        return StreamUrl(audio.url, System.currentTimeMillis() + audio.lifetimeSeconds * 1000L,
            codec = audio.codec, sampleRateHz = audio.sampleRate, bitrateKbps = audio.bitrate,
            origin = YouTubeStreamResolver.ORIGIN, videoId = videoId, saveData = save, sabr = audio.sabr)
    }

    internal suspend fun accessApproved(videoId: String): StreamUrl? =
        youtube.access(videoId, allowYtDlp = true)

    /** Access only. The caller owns the selection, current row checks and byte continuity. */
    internal suspend fun renew(videoId: String, rejected: String, saveData: Boolean? = null): StreamUrl? =
        youtube.renew(videoId, rejected, saveData)

    private data class ResolveKey(
        val videoId: String,
        val spotifyUri: String?,
        val manual: Boolean,
        val saveData: Boolean,
        val allowYouTube: Boolean,
        val allowYtDlp: Boolean,
    )
    private class Flight(val work: Deferred<StreamUrl?>, var users: Int = 0)
    private val resolveScope = CoroutineScope(SupervisorJob() + resolveDispatcher)
    private val inFlight = mutableMapOf<ResolveKey, Flight>()

    private suspend fun doResolve(
        track: TrackEntity,
        allowYouTube: Boolean,
        allowYtDlp: Boolean,
    ): StreamUrl? {
        val start = System.nanoTime()
        fun record(outcome: String) = diagnosticsLog.recordResolve(
            track.id, outcome, (System.nanoTime() - start) / 1_000_000L, false,
        )
        val result = try {
            withTimeout(LazyResolvingDataSource.RESOLVE_DEADLINE_MS) {
                if (allowYouTube) youtube.resolve(track, allowYtDlp) else null
            }
        } catch (timeout: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            record("none (timed out)")
            throw StreamAccessException(StreamAccessReason.TIMEOUT)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: StreamAccessException) {
            currentCoroutineContext().ensureActive()
            record("none (${failure.reason.name})")
            throw failure
        } catch (_: Exception) {
            null
        }
        currentCoroutineContext().ensureActive()
        record(if (result == null) "none (all missed)" else "youtube")
        return result
    }
}
