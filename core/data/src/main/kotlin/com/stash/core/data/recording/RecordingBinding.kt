package com.stash.core.data.recording

import com.stash.core.data.db.entity.TrackEntity
import com.stash.core.model.YouTubeVideoId
import com.stash.data.ytmusic.RecordingCandidate
import com.stash.data.ytmusic.RecordingEquivalence
import com.stash.data.ytmusic.RecordingEvidence
import com.stash.data.ytmusic.RecordingTarget
import com.stash.data.ytmusic.normalizedRecordingIsrc
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

private const val FORMAT_VERSION = 2
private val spotifyTrackUri = Regex("spotify:track:[A-Za-z0-9]{22}")

@Serializable
private data class StoredRecording(
    val format: Int,
    val video: String,
    val manual: Boolean,
    val rule: Int? = null,
    val target: String? = null,
    val evidence: RecordingEvidence? = null,
    val audioAlbum: String? = null,
    val audioDurationMs: Long? = null,
    val audioExplicit: Boolean? = null,
    val year: String? = null,
    val isrc: String? = null,
)

private val bindingJson = Json { ignoreUnknownKeys = true }

private fun TrackEntity.storedRecording() = recordingBinding?.takeIf { it.length <= 2_048 }?.let { data ->
    runCatching { bindingJson.decodeFromString<StoredRecording>(data) }.getOrNull()?.takeIf {
        it.format == FORMAT_VERSION && YouTubeVideoId.isValid(it.video)
    }
}

fun TrackEntity.recordingTarget() = RecordingTarget(
    title = title,
    artist = artist,
    album = album.takeIf(String::isNotBlank),
    durationMs = durationMs.takeIf { it > 0L },
    explicit = explicit,
    spotifyUri = spotifyUri,
    isrc = normalizedRecordingIsrc(isrc),
)

fun TrackEntity.manualRecordingVideoId(): String? {
    if (matchPickedAt == null) return null
    return storedRecording()?.takeIf { it.manual }?.video ?: youtubeId?.takeIf(YouTubeVideoId::isValid)
}

fun TrackEntity.knownRecordingVideoId(target: RecordingTarget = recordingTarget()): String? {
    if (matchFlagged || matchDismissed || spotifyUri != target.spotifyUri) return null
    if (matchPickedAt != null) return manualRecordingVideoId()
    if (spotifyUri == null) return youtubeId?.takeIf(YouTubeVideoId::isValid)
    if (!spotifyTrackUri.matches(spotifyUri)) return null
    val proof = storedRecording()?.takeUnless { it.manual } ?: return null
    val catalog = recordingTarget()
    val fingerprint = catalog.fingerprint()
    val evidence = proof.evidence ?: return null
    if (proof.rule != RecordingEquivalence.RULE_VERSION || proof.target != fingerprint ||
        (youtubeId != null && youtubeId != proof.video)) return null
    // The original decision applied to the current row. A route with fuller
    // metadata may need stronger proof; reuse only if the stored evidence still passes.
    val audio = RecordingCandidate(proof.video, catalog.title, catalog.artist, proof.audioAlbum,
        proof.audioDurationMs, proof.audioExplicit, evidence, proof.year, proof.isrc)
    return proof.video.takeIf { target == catalog || RecordingEquivalence.accepts(target, audio) }
}

/** Check the row again in the transaction before using this decision. */
internal fun TrackEntity.approvedAutomaticBinding(candidate: RecordingCandidate): String? {
    val uri = spotifyUri ?: return null
    if (!spotifyTrackUri.matches(uri) || matchFlagged || matchDismissed || matchPickedAt != null ||
        (youtubeId != null && youtubeId != candidate.videoId)) return null
    val target = recordingTarget()
    if (!RecordingEquivalence.accepts(target, candidate)) return null
    return bindingJson.encodeToString(StoredRecording(
        format = FORMAT_VERSION,
        video = candidate.videoId,
        manual = false,
        rule = RecordingEquivalence.RULE_VERSION,
        target = target.fingerprint(),
        evidence = candidate.evidence,
        audioAlbum = candidate.album?.take(512),
        audioDurationMs = candidate.durationMs,
        audioExplicit = candidate.explicit,
        year = candidate.year,
        isrc = normalizedRecordingIsrc(candidate.isrc),
    ))
}

internal fun manualRecordingBinding(videoId: String) =
    bindingJson.encodeToString(StoredRecording(format = FORMAT_VERSION, video = videoId, manual = true))

private fun RecordingTarget.fingerprint(): String {
    val input = listOf(spotifyUri, title.trim(), artist.trim(), album?.trim(), durationMs?.toString(),
        explicit?.toString(), normalizedRecordingIsrc(isrc)).joinToString("") { value ->
        value?.let { "${it.length}:$it" } ?: "-1:"
    }
    return MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
