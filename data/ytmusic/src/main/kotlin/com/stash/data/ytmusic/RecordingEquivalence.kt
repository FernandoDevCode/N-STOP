package com.stash.data.ytmusic

import com.stash.core.model.YouTubeVideoId
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Metadata equality is evidence of a recording match, not proof of identical PCM/master. */
data class RecordingTarget(
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val explicit: Boolean? = null,
    val year: String? = null,
    val spotifyUri: String? = null,
    val isrc: String? = null,
)

enum class RecordingEvidence { ALBUM_TRACK, MUSIC_TRACK, WEB_TOPIC, WEB_OFFICIAL_AUDIO }

enum class AudioProvenance { ART_TRACK, UNSPECIFIED, CONFLICTING_CONTENT }

private val isrcPattern = Regex("^[A-Z]{2}[A-Z0-9]{3}[0-9]{7}$")

fun normalizedRecordingIsrc(value: String?): String? =
    value?.trim()?.replace("-", "")?.uppercase(Locale.ROOT)?.takeIf(isrcPattern::matches)

data class RecordingCandidate(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val explicit: Boolean?,
    val evidence: RecordingEvidence,
    val year: String? = null,
    val isrc: String? = null,
    val audioProvenance: AudioProvenance = AudioProvenance.ART_TRACK,
)

object RecordingEquivalence {
    const val RULE_VERSION = 6
    private val spaces = Regex("\\s+")
    private val terminal = Regex("[!?！？]+$")
    private val presentation = Regex("\\s*[\\[(](?:official audio|audio oficial|audio)[\\])]\\s*$", RegexOption.IGNORE_CASE)
    private val cleanLabel = Regex("(?:\\(|\\[|\\s-\\s)(clean|explicit|radio edit)(?:\\)|\\]|$)", RegexOption.IGNORE_CASE)

    fun key(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace('’', '\'').replace('–', '-').replace('—', '-')
        .trim().replace(spaces, " ")

    // Normalize only recognized edition delimiters. Keep the qualifier itself,
    // including venue, year and remix names. "Ao vivo" must never become studio.
    private val editionSuffix = Regex(
        """(?:\s+-\s+([^-\n]+)|\s*\(([^()]*)\)|\s*\[([^\[\]]*)\])$""",
    )
    private val editionWords = Regex(
        """^(?:ao vivo|live|ac[uú]stic[oa]|acoustic|remaster(?:ed|izad[oa])?|remix|radio edit|single edit|album version|instrumental|clean|explicit|mono|stereo)(?:\b|$)""",
    )

    private fun editionKey(value: String): String {
        val normalized = key(value)
        val match = editionSuffix.find(normalized) ?: return normalized
        val suffix = match.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim()
            ?: return normalized
        if (!editionWords.containsMatchIn(suffix)) return normalized
        val base = normalized.substring(0, match.range.first).trimEnd()
        // A leading "Ao vivo" can be the album's actual name; never erase it.
        if (base.isBlank()) return normalized
        return "$base - $suffix"
    }

    private fun titleKey(value: String) = editionKey(value).replace(terminal, "").trim()

    fun albumKey(value: String): String = editionKey(value)

    // A score is a decision heuristic, not a calibrated probability.
    internal data class Assessment(val score: Int, val reason: String)
    private const val AUTO_THRESHOLD = 84
    private const val MIN_MARGIN = 5
    private val marks = Regex("(?<=\\p{sc=Latin})\\p{M}+")
    // Latin accent variation only; do not erase kana voicing or other scripts.
    private fun folded(value: String): String = Normalizer.normalize(
        Normalizer.normalize(key(value), Normalizer.Form.NFD).replace(marks, ""), Normalizer.Form.NFC,
    )
    private fun foldedTitle(value: String): String = folded(titleKey(value))
        .replace(Regex("""\s*-\s*(?:ao vivo|live)$"""), " - live")
        .replace(Regex("""\s*-\s*(?:acustico|acustica|acoustic)$"""), " - acoustic")
    internal fun foldedAlbum(value: String): String = folded(albumKey(value))
    internal fun sameTitle(left: String, right: String): Boolean = foldedTitle(left) == foldedTitle(right)
    internal fun artistKey(value: String): String = folded(value)
        .replace(Regex("""\s*(?:,|;|&|\bfeat\.?\s+|\bft\.?\s+)\s*"""), " / ")
        .replace(spaces, " ").trim()
    private val recordingVersion = Regex("""\b(?:live|ao vivo|acustic[oa]|acoustic|remaster(?:ed|izado|izada)?|remix|edit|instrumental|karaoke|cover|sped up|slowed|nightcore|demo|re-recorded|rerecorded|mono|stereo|clean|explicit|version|versao|session|sessions)\b""")
    private val riskyRelease = Regex("""\b(?:live|ao vivo|acustic[oa]|acoustic|remaster(?:ed|izado|izada)?|remix|edit|instrumental|karaoke|cover|demo|re-recorded|rerecorded|mono|stereo|session|sessions|deluxe|anniversary|expanded|edition|version|versao|spotify singles|unplugged)\b""")

    internal fun assess(target: RecordingTarget, candidate: RecordingCandidate): Assessment {
        fun reject(reason: String) = Assessment(0, reason)
        if (!YouTubeVideoId.isValid(candidate.videoId)) return reject("invalid_id")
        if (target.title.isBlank() || target.artist.isBlank()) return reject("missing_identity")
        // Exact title (after conservative orthographic normalization), full credits
        // and version are still required. No fuzzy words or popularity compensation.
        if (foldedTitle(target.title) != foldedTitle(candidate.title)) return reject("title_or_version")
        if (artistKey(target.artist) != artistKey(candidate.artist)) return reject("artist")
        if (candidate.audioProvenance == AudioProvenance.CONFLICTING_CONTENT) return reject("audio_conflict")
        val targetCode = normalizedRecordingIsrc(target.isrc)
        val candidateCode = normalizedRecordingIsrc(candidate.isrc)
        val sameIsrc = targetCode != null && targetCode == candidateCode
        if (targetCode != null && candidateCode != null && !sameIsrc) return reject("isrc_conflict")
        if (target.explicit != null && candidate.explicit != null && target.explicit != candidate.explicit)
            return reject("explicit_conflict")
        val label = cleanLabel.find(candidate.title)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        if (label == "clean" && target.explicit == true || label == "explicit" && target.explicit == false)
            return reject("explicit_conflict")

        val album = target.album?.takeIf { it.isNotBlank() }?.let(::foldedAlbum)
        val otherAlbum = candidate.album?.takeIf { it.isNotBlank() }?.let(::foldedAlbum)
        val sameAlbum = album != null && album == otherAlbum
        val sensitive = recordingVersion.containsMatchIn(foldedTitle(target.title)) ||
            listOfNotNull(album, otherAlbum).any { riskyRelease.containsMatchIn(it) }
        val musical = candidate.evidence == RecordingEvidence.ALBUM_TRACK ||
            candidate.evidence == RecordingEvidence.MUSIC_TRACK
        // Different live albums, remasters, editions or sessions cannot be
        // inferred identical from a similar duration. Keep the album evidence.
        if (sensitive && !sameAlbum) return reject("edition_album")
        if (sensitive && target.year != null && candidate.year != null && target.year != candidate.year)
            return reject("edition_year")
        // WEB metadata alone has no verified album identity or parental badge.
        if (!musical && (target.explicit == true && candidate.explicit != true))
            return reject("web_explicit_unknown")
        if (target.explicit == true && candidate.explicit == null && !sameAlbum)
            return reject("explicit_unknown")

        if (musical && candidate.audioProvenance != AudioProvenance.ART_TRACK) return reject("audio_unconfirmed")
        val originalDuration = target.durationMs?.takeIf { it > 0 } ?: return reject("missing_duration")
        val actualDuration = candidate.durationMs?.takeIf { it > 0 } ?: return reject("missing_duration")
        val difference = abs(originalDuration - actualDuration)
        val tight = difference <= 3_000L
        // Allow a short release-dependent variation only with matching album,
        // official YTM evidence, and unqualified recordings. Never for WEB/live.
        val adaptive = (originalDuration / 50).coerceIn(3_000L, 6_000L)
        if (!tight && !(sameAlbum && musical && !sensitive && difference <= adaptive))
            return reject("duration")
        // Cross-release matches are allowed only on YTM Art Tracks with very
        // close duration and no contradictory edition or explicit evidence.
        if (musical && !sameAlbum && (difference > 1_500L || target.explicit == true && candidate.explicit != true))
            return reject("weak_cross_release")
        if (!musical && difference > 3_000L) return reject("weak_web_duration")

        val source = when (candidate.evidence) {
            RecordingEvidence.ALBUM_TRACK -> 14
            RecordingEvidence.MUSIC_TRACK -> 10
            RecordingEvidence.WEB_TOPIC -> 9
            RecordingEvidence.WEB_OFFICIAL_AUDIO -> 7
        }
        val duration = when {
            difference <= 1_500L -> 20
            tight -> 16
            else -> 12
        }
        val albumEvidence = if (sameAlbum) 12 else if (musical) 4 else 3
        val advisory = if (target.explicit != null && target.explicit == candidate.explicit) 2 else 0
        val yearEvidence = if (target.year != null && target.year == candidate.year) 3 else 0
        val isrcEvidence = if (sameIsrc) 30 else 0
        return Assessment(54 + source + duration + albumEvidence + advisory + yearEvidence + isrcEvidence,
            when {
                sameIsrc -> "same_isrc"
                sameAlbum -> "same_release"
                musical -> "cross_release"
                else -> "web_audio"
            })
    }

    fun accepts(target: RecordingTarget, candidate: RecordingCandidate): Boolean =
        assess(target, candidate).score >= AUTO_THRESHOLD

    /** Require a lead over competing identities, not a lead in view counts. */
    fun select(target: RecordingTarget, candidates: List<RecordingCandidate>): RecordingCandidate? {
        val ranked = candidates.map { it to assess(target, it).score }
            .filter { it.second >= AUTO_THRESHOLD }
            .sortedByDescending { it.second }.distinctBy { it.first.videoId }
        val best = ranked.firstOrNull() ?: return null
        val runnerUp = ranked.getOrNull(1)
        // A verified album track has stronger provenance than a search hit.
        if (runnerUp != null && best.second - runnerUp.second < MIN_MARGIN &&
            !(best.first.evidence == RecordingEvidence.ALBUM_TRACK &&
              runnerUp.first.evidence != RecordingEvidence.ALBUM_TRACK)) return null
        return best.first
    }

    /** Convert only clear audio-labelled uploads or Topic tracks; no generic videos. */
    fun webCandidate(target: RecordingTarget, video: YouTubeWebVideo): RecordingCandidate? {
        val channel = video.channel ?: return null
        val topic = folded(channel) == "${folded(target.artist)} - topic"
        val exactArtistChannel = folded(channel) == folded(target.artist)
        var title = video.title.trim()
        val labelledAudio = presentation.containsMatchIn(title)
        if (!topic && !(exactArtistChannel && labelledAudio)) return null
        title = title.replace(presentation, "").trim()
        val prefix = target.artist + " - "
        if (title.startsWith(prefix, ignoreCase = true)) title = title.substring(prefix.length)
        val explicit = when (cleanLabel.find(title)?.groupValues?.get(1)?.lowercase(Locale.ROOT)) {
            "explicit" -> true
            "clean" -> false
            else -> null
        }
        return RecordingCandidate(video.videoId, title, target.artist, null, video.durationMs, explicit,
            if (topic) RecordingEvidence.WEB_TOPIC else RecordingEvidence.WEB_OFFICIAL_AUDIO)
    }
}
