package com.stash.data.ytmusic

import kotlin.math.abs

/**
 * Supplement a missing album-row badge with independent provenance bound to the same video.
 * Title and all credits must agree. An explicitly classified video keeps its exclusion.
 */
internal fun combineRecordingEvidence(
    candidates: List<RecordingCandidate>,
    conflicts: Set<String>,
): List<RecordingCandidate> = candidates.groupBy { it.videoId }.flatMap { (video, rows) ->
    if (video in conflicts || rows.any { it.audioProvenance == AudioProvenance.CONFLICTING_CONTENT }) {
        return@flatMap emptyList()
    }
    rows.mapNotNull { candidate ->
        if (candidate.evidence != RecordingEvidence.ALBUM_TRACK) return@mapNotNull candidate
        val music = rows.asSequence().filter {
            it.evidence == RecordingEvidence.MUSIC_TRACK &&
                it.audioProvenance == AudioProvenance.ART_TRACK &&
                RecordingEquivalence.sameTitle(it.title, candidate.title) &&
                RecordingEquivalence.artistKey(it.artist) == RecordingEquivalence.artistKey(candidate.artist)
        }.toList()
        if (music.isEmpty()) return@mapNotNull candidate

        val durations = (music.mapNotNull { it.durationMs } + listOfNotNull(candidate.durationMs)).sorted()
        if (durations.size > 1 && abs(durations.last() - durations.first()) > 3_000L) return@mapNotNull null
        val codes = (music.mapNotNull { normalizedRecordingIsrc(it.isrc) } +
            listOfNotNull(normalizedRecordingIsrc(candidate.isrc))).distinct()
        if (codes.size > 1) return@mapNotNull null
        val explicit = (music.mapNotNull { it.explicit } + listOfNotNull(candidate.explicit)).distinct()
        if (explicit.size > 1) return@mapNotNull null

        candidate.copy(
            explicit = explicit.singleOrNull(),
            isrc = codes.singleOrNull(),
            audioProvenance = AudioProvenance.ART_TRACK,
        )
    }
}
