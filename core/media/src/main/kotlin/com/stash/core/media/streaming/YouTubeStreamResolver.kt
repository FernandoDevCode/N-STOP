package com.stash.core.media.streaming

import com.stash.core.data.recording.knownRecordingVideoId
import com.stash.core.data.recording.recordingTarget
import com.stash.data.download.preview.StreamAccessException
import com.stash.data.download.preview.StreamAccessReason
import com.stash.data.download.preview.NoFastStreamException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.stash.core.common.ArtUrlUpgrader
import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.model.YouTubeVideoId
import com.stash.data.download.preview.PreviewUrlExtractor
import com.stash.data.ytmusic.YTMusicApiClient
import com.stash.data.ytmusic.RecordingResolver
import com.stash.data.ytmusic.RecordingTarget
import com.stash.core.data.db.dao.TrackDao
import com.stash.data.ytmusic.model.SearchResultSection
import com.stash.data.ytmusic.model.TopResultItem
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Selects an effective recording before requesting temporary access. Explicit video
 * choices and stored proofs bypass catalog lookup. A failed extraction is terminal
 * for that recording and never falls back to another title match.
 */
@Singleton
class YouTubeStreamResolver @Inject constructor(
    private val urlExtractor: PreviewUrlExtractor,
    private val ytMusicApiClient: YTMusicApiClient,
    private val qualityPolicy: StreamQualityPolicy,
    private val recordingResolver: RecordingResolver? = null,
    private val trackDao: TrackDao? = null,
) {
    /**
     * @param allowYtDlp when `false`, resolve via the fast InnerTube engine
     *   only (no slow yt-dlp); used by the background queue-fill path.
     */
    suspend fun resolve(
        track: TrackEntity,
        allowYtDlp: Boolean = true,
        selectedTarget: RecordingTarget? = null,
    ): StreamUrl? {
        val spotifyUri = track.spotifyUri
        if (selectedTarget != null && (spotifyUri == null || selectedTarget.spotifyUri != spotifyUri ||
                !YouTubeVideoId.isValid(track.youtubeId))) return null
        val videoId = when {
            spotifyUri != null -> {
                if (!spotifyUri.matches(Regex("spotify:track:[A-Za-z0-9]{22}")) ||
                    track.matchFlagged || track.matchDismissed) return null
                val target = selectedTarget ?: track.recordingTarget()
                track.knownRecordingVideoId(target) ?: run {
                    if (track.matchPickedAt != null) return null
                    val resolver = recordingResolver ?: return null
                    val matched = try {
                        withTimeoutOrNull(20_000L) { resolver.resolve(target) }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        null
                    } ?: return null
                    if (track.youtubeId != null && track.youtubeId != matched.videoId) return null
                    if (track.id > 0 && selectedTarget == null) {
                        val dao = trackDao ?: return null
                        currentCoroutineContext().ensureActive()
                        if (!dao.persistRecordingBinding(track, matched)) return null
                    }
                    matched.videoId
                }
            }
            else -> track.youtubeId?.takeIf(YouTubeVideoId::isValid)
                ?: searchYouTubeForVideoId(track)
        } ?: return null
        if (selectedTarget != null && videoId != track.youtubeId) return null
        val stream = access(videoId, allowYtDlp) ?: return null
        if (spotifyUri != null && selectedTarget == null && track.id > 0 && trackDao != null) {
            val current = trackDao.getById(track.id) ?: return null
            if (current.spotifyUri != spotifyUri || current.knownRecordingVideoId() != videoId) return null
        }
        return stream
    }

    internal suspend fun renew(videoId: String, rejected: String, saveData: Boolean?): StreamUrl? =
        access(videoId, allowYtDlp = true, rejected = rejected, variant = saveData)

    /** Extract only after the caller has fixed a recording. No title or catalog fallback here. */
    internal suspend fun access(
        videoId: String,
        allowYtDlp: Boolean,
        rejected: String? = null,
        variant: Boolean? = null,
    ): StreamUrl? {
        if (!YouTubeVideoId.isValid(videoId)) return null
        val saveData = variant ?: qualityPolicy.saveData()
        val url = try {
            withTimeoutOrNull(YT_RESOLVE_TIMEOUT_MS) {
                if (rejected != null) urlExtractor.renewStreamUrl(videoId, rejected, saveData)
                else urlExtractor.extractStreamUrl(videoId, allowYtDlp = allowYtDlp, lowestQuality = saveData)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (known: StreamAccessException) {
            throw known
        } catch (_: NoFastStreamException) {
            return null
        } catch (_: Exception) {
            throw StreamAccessException(StreamAccessReason.TECHNICAL)
        } ?: throw StreamAccessException(StreamAccessReason.TIMEOUT)
        if (url == rejected) throw StreamAccessException(StreamAccessReason.UNCHANGED)
        return StreamUrl(
            url = url,
            expiresAtMs = parseExpireMs(url) ?: (System.currentTimeMillis() + DEFAULT_TTL_MS),
            codec = urlExtractor.observedCodec(videoId) ?: "opus",
            coverArtUrl = ArtUrlUpgrader.youTubeThumbnail(videoId),
            origin = ORIGIN,
            videoId = videoId,
            saveData = saveData,
        )
    }

    private suspend fun searchYouTubeForVideoId(track: TrackEntity): String? {
        val artist = track.artist.trim()
        val title = track.title.trim()
        if (artist.isBlank() && title.isBlank()) return null

        // Primary: the songs-FILTERED canonical matcher the download path uses.
        // It returns a single predictable Songs shelf, is title-agnostic, and
        // prefers Topic/official audio (ATV/OMV) — so it finds a videoId for
        // catalog tracks (older / compilation, e.g. "Demis Roussos - Forever
        // and Ever") that the legacy unfiltered searchAll mislabels and drops
        // as "0 sections". That drop silently broke YouTube-fallback playback:
        // no videoId -> no stream URL -> nothing to play or auto-advance to.
        val canonical = withTimeoutOrNull(YT_SEARCH_TIMEOUT_MS) {
            runCatching { ytMusicApiClient.searchCanonicalVideoId(artist, title) }
                .onFailure { t ->
                    if (t is CancellationException) throw t
                }
                .getOrNull()
        }
        if (YouTubeVideoId.isValid(canonical)) {
            return canonical
        }

        // Backstop: the legacy tabbed searchAll — covers anything the canonical
        // (ATV/OMV-preferring) matcher skips, e.g. UGC-only uploads.
        val query = "$artist $title".trim()
        if (query.isBlank()) return null
        return withTimeoutOrNull(YT_SEARCH_TIMEOUT_MS) {
            val results = runCatching { ytMusicApiClient.searchAll(query) }
                .onFailure { t ->
                    // CancellationException MUST propagate — see resolve()
                    // above for the rationale (NotAvailable snackbar on a
                    // tap-supersede would be wrong).
                    if (t is CancellationException) throw t
                }
                .getOrNull() ?: return@withTimeoutOrNull null

            // YT Music search returns sections of various kinds — Top
            // result card, Songs shelf, Albums shelf, Artists shelf,
            // Videos shelf, etc. For our streaming-fallback purpose, we
            // want a *playable* videoId. Try in priority order:
            //   1. Songs shelf — exact track matches with audio-stream
            //      playback. Best signal.
            //   2. Top result card — when YT decides the first hit is
            //      authoritative; carries a videoId for Song/Video tops.
            //   3. Videos shelf — music videos, fine for audio playback.
            // For underground / Bandcamp-uploaded tracks (Vril releases,
            // niche electronic, etc.) YT Music often returns ONLY a Top
            // result card and a Videos shelf, no Songs shelf — those used
            // to fall through to null with the original Songs-only lookup.
            val songFirst = results.sections
                .filterIsInstance<SearchResultSection.Songs>()
                .firstOrNull()
                ?.tracks?.firstOrNull()
                ?.videoId
                ?.takeIf(YouTubeVideoId::isValid)
            if (songFirst != null) {
                return@withTimeoutOrNull songFirst
            }

            val topVideoId = results.sections
                .filterIsInstance<SearchResultSection.Top>()
                .firstOrNull()
                ?.item
                ?.let { it as? TopResultItem.TrackTop }
                ?.track
                ?.videoId
                ?.takeIf(YouTubeVideoId::isValid)
            if (topVideoId != null) {
                return@withTimeoutOrNull topVideoId
            }

            // Last resort: scan every section type for a TrackSummary-
            // shaped item. Defensive against future shelf variants we
            // haven't enumerated above.
            null
        }
    }

    private fun parseExpireMs(url: String): Long? {
        val match = EXPIRE_REGEX.find(url) ?: return null
        val secs = match.groupValues[1].toLongOrNull() ?: return null
        return secs * 1000L
    }

    companion object {

        /**
         * `StreamUrl.origin` stamp for YouTube-extracted (lossy) results.
         * Public so the player can recognise a lossy fallback — e.g. to
         * avoid caching a provisional YouTube URL produced by an
         * antra-disallowed speculative resolve. See
         * [com.stash.core.media.PlayerRepositoryImpl.buildMediaItemForTrack].
         */
        const val ORIGIN = "youtube"

        /**
         * Total budget for the YT-fallback extraction. The fast InnerTube
         * path usually returns in ~1-2s — but tracks with `UNPLAYABLE`
         * InnerTube status (common for licensed music releases not
         * cleared for anonymous /player extraction, like Vril releases
         * on Delsin Records) only resolve via the heavier yt-dlp +
         * QuickJS signature path, which takes ~10-15s on a typical
         * Android device. 35s gives that path room to finish without
         * stalling forever on a genuinely unavailable video.
         *
         * Trade-off: for setQueue background-fill, every track that
         * needs yt-dlp eats up to 35s of one of the 16 parallel resolve
         * slots. With ~5% YT-fallback hit rate, a 2700-track Liked Songs
         * queue takes ~5 min of background fill at the tail end (the
         * head plays immediately — playback starts as soon as the start
         * track resolves). Acceptable trade for actually playing music
         * that the previous 5s timeout silently dropped.
         */
        private const val YT_RESOLVE_TIMEOUT_MS = 35_000L

        /**
         * Budget for the YT Music search when the track has no stored
         * youtubeId. InnerTube search typically returns in ~500ms; 3s
         * is enough headroom even on slow connections without keeping
         * the queue waiting too long on a track that might not be on
         * YouTube either.
         */
        private const val YT_SEARCH_TIMEOUT_MS = 3_000L

        /** Fallback expiry when the YT URL has no `expire=` parameter. */
        private const val DEFAULT_TTL_MS = 60 * 60 * 1000L

        val EXPIRE_REGEX = Regex("""[?&]expire=(\d+)""")
    }
}
