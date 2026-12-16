package com.stash.data.ytmusic

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RecordingEvidenceMergeTest {
    private val id = "abcdefghijk"
    private val target = RecordingTarget("A song", "Artist, Guest", "Album", 200_000L)
    private val album = RecordingCandidate(id, target.title, target.artist, target.album, 200_000L,
        null, RecordingEvidence.ALBUM_TRACK, audioProvenance = AudioProvenance.UNSPECIFIED)
    private val search = album.copy(album = null, durationMs = null, evidence = RecordingEvidence.MUSIC_TRACK,
        audioProvenance = AudioProvenance.ART_TRACK)

    @Test fun corroborationNeedsTheSameVideoTitleAndFullCredits() {
        assertThat(RecordingEquivalence.select(target, listOf(album))).isNull()
        for (unrelated in listOf(search.copy(videoId = "zzzzzzzzzzz"), search.copy(title = "A song (Live)"),
            search.copy(artist = "Artist"), search.copy(audioProvenance = AudioProvenance.UNSPECIFIED))) {
            assertThat(RecordingEquivalence.select(target, combineRecordingEvidence(listOf(album, unrelated), emptySet())))
                .isNull()
        }
        val selected = RecordingEquivalence.select(target, combineRecordingEvidence(listOf(album, search), emptySet()))
        assertThat(selected?.videoId).isEqualTo(id)
        assertThat(selected?.evidence).isEqualTo(RecordingEvidence.ALBUM_TRACK)
    }

    @Test fun clipeAndContradictionsStillPreventAlbumSubstitution() {
        assertThat(combineRecordingEvidence(listOf(album, search), setOf(id))).isEmpty()
        val incompatibleDuration = search.copy(durationMs = 206_000L)
        assertThat(combineRecordingEvidence(listOf(album, incompatibleDuration), emptySet()))
            .doesNotContain(album.copy(audioProvenance = AudioProvenance.ART_TRACK))
    }

    @Test fun matchingIsrcRisesAboveTextButCannotOverrideAContradiction() {
        val tagged = target.copy(isrc = "GB-ABC-24-00001")
        val verified = album.copy(audioProvenance = AudioProvenance.ART_TRACK)
        val same = verified.copy(isrc = "gbabc2400001")
        assertThat(RecordingEquivalence.assess(tagged, same).reason).isEqualTo("same_isrc")
        assertThat(RecordingEquivalence.accepts(tagged, verified)).isTrue()
        assertThat(RecordingEquivalence.accepts(tagged, same.copy(isrc = "GBABC2400002"))).isFalse()
        assertThat(RecordingEquivalence.accepts(tagged, same.copy(title = "A song (Live)"))).isFalse()
        assertThat(RecordingEquivalence.accepts(tagged, same.copy(audioProvenance = AudioProvenance.CONFLICTING_CONTENT)))
            .isFalse()
    }
}
