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
)

enum class RecordingEvidence { ALBUM_TRACK, MUSIC_TRACK, WEB_TOPIC, WEB_OFFICIAL_AUDIO }

data class RecordingCandidate(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val explicit: Boolean?,
    val evidence: RecordingEvidence,
)

object RecordingEquivalence {
    private val spaces = Regex("\\s+")
    private val terminal = Regex("[!?！？]+$")
    private val presentation = Regex("\\s*[\\[(](?:official audio|audio oficial|audio)[\\])]\\s*$", RegexOption.IGNORE_CASE)
    private val cleanLabel = Regex("(?:\\(|\\[|\\s-\\s)(clean|explicit|radio edit)(?:\\)|\\]|$)", RegexOption.IGNORE_CASE)
    private val editionAlbum = Regex("\\b(remaster(?:ed)?|deluxe|anniversary|expanded|live|mono|stereo|edition|version|ao vivo)\\b", RegexOption.IGNORE_CASE)

    fun key(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace('’', '\'').replace('–', '-').replace('—', '-')
        .trim().replace(spaces, " ")

    // Normalize only recognized edition delimiters. Keep the qualifier itself,
    // including venue, year and remix names. "Ao vivo" must never become studio.
    private val editionSuffix = Regex(
        """\s*(?:-\s*([^\n]+)|\(([^()]*)\)|\[([^\[\]]*)\])$""",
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

    fun accepts(target: RecordingTarget, candidate: RecordingCandidate): Boolean {
        if (!YouTubeVideoId.isValid(candidate.videoId)) return false
        if (target.title.isBlank() || target.artist.isBlank()) return false
        val originalDuration = target.durationMs ?: return false
        val actualDuration = candidate.durationMs ?: return false
        if (originalDuration <= 0 || actualDuration <= 0 || abs(originalDuration - actualDuration) > 3_000) return false
        if (titleKey(target.title) != titleKey(candidate.title) || key(target.artist) != key(candidate.artist)) return false
        if (target.explicit != null && candidate.explicit != null && target.explicit != candidate.explicit) return false
        if (target.explicit == true && candidate.explicit != true) return false
        val label = cleanLabel.find(candidate.title)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        if (label == "clean" && target.explicit == true || label == "explicit" && target.explicit == false) return false
        val album = target.album?.takeIf { it.isNotBlank() }
        return when (candidate.evidence) {
            RecordingEvidence.ALBUM_TRACK, RecordingEvidence.MUSIC_TRACK ->
                album != null && candidate.album?.let(::albumKey) == albumKey(album)
            RecordingEvidence.WEB_TOPIC, RecordingEvidence.WEB_OFFICIAL_AUDIO ->
                // The public WEB result has no reliable edition/album field.
                // Never guess a specific named album edition from WEB alone.
                album != null && !editionAlbum.containsMatchIn(album)
        }
    }

    /** Prefer stronger evidence, but never pick by popularity or arbitrarily break ambiguity. */
    fun select(target: RecordingTarget, candidates: List<RecordingCandidate>): RecordingCandidate? {
        val compatible = candidates.filter { accepts(target, it) }
            .sortedBy { it.evidence.ordinal }.distinctBy { it.videoId }
        val strongest = compatible.firstOrNull()?.evidence ?: return null
        return compatible.filter { it.evidence == strongest }.singleOrNull()
    }

    /** Convert only clear audio-labelled uploads or Topic tracks; no generic videos. */
    fun webCandidate(target: RecordingTarget, video: YouTubeWebVideo): RecordingCandidate? {
        val channel = video.channel ?: return null
        val artist = key(target.artist)
        val topic = key(channel) == "$artist - topic"
        val exactArtistChannel = key(channel) == artist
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
