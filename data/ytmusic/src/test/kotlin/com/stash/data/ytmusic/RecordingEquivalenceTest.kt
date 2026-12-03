package com.stash.data.ytmusic

import org.junit.Assert.*
import org.junit.Test

class RecordingEquivalenceTest {
    private val target = RecordingTarget("Chop Suey!", "System Of A Down", "Toxicity", 210_000L, false)
    private val original = RecordingCandidate("ABCDEFGHIJK", "Chop Suey!", "System Of A Down",
        "Toxicity", 210_000L, false, RecordingEvidence.MUSIC_TRACK)

    @Test fun `reject wrong versions independently of popularity or order`() {
        val wrong = listOf(
            original.copy(videoId = "BBBBBBBBBBB", title = "Chop Suey! (Live)"),
            original.copy(videoId = "CCCCCCCCCCC", title = "Chop Suey! (Remastered 2026)"),
            original.copy(videoId = "DDDDDDDDDDD", artist = "First To Eleven"),
            original.copy(videoId = "EEEEEEEEEEE", durationMs = 218_000),
            original.copy(videoId = "FFFFFFFFFFF", album = "Other release"),
            original.copy(videoId = "GGGGGGGGGGG", explicit = true),
            original.copy(videoId = "HHHHHHHHHHH", durationMs = null),
        )
        wrong.forEach { assertFalse(RecordingEquivalence.accepts(target, it)) }
        assertEquals(original, RecordingEquivalence.select(target, wrong + original))
        assertNull(RecordingEquivalence.select(target, wrong))
    }

    @Test fun `terminal punctuation and harmless duration rounding are allowed`() {
        assertTrue(RecordingEquivalence.accepts(target, original.copy(title = "Chop Suey", durationMs = 212_000)))
        assertFalse(RecordingEquivalence.accepts(target, original.copy(durationMs = 213_001)))
    }

    @Test fun `album evidence wins but equal strength ambiguity stays unresolved`() {
        val stronger = original.copy(videoId = "LLLLLLLLLLL", evidence = RecordingEvidence.ALBUM_TRACK)
        assertEquals(stronger, RecordingEquivalence.select(target, listOf(original, stronger)))
        assertNull(RecordingEquivalence.select(target, listOf(original, original.copy(videoId = "MMMMMMMMMMM"))))
    }

    @Test fun `web fallback requires audio evidence and excludes music videos`() {
        val base = YouTubeWebVideo("NNNNNNNNNNN", "Chop Suey!", "System Of A Down - Topic", null, 210_000, 0)
        val topic = RecordingEquivalence.webCandidate(target, base)
        assertNotNull(topic)
        assertTrue(RecordingEquivalence.accepts(target, topic!!))
        assertNull(RecordingEquivalence.webCandidate(target, base.copy(channel = "Random uploader")))
        assertNull(RecordingEquivalence.webCandidate(target, base.copy(channel = "System Of A Down", title = "Chop Suey! (Official Video)")))
        val official = RecordingEquivalence.webCandidate(target, base.copy(channel = "System Of A Down", title = "Chop Suey! (Official Audio)"))
        assertNotNull(official)
        assertTrue(RecordingEquivalence.accepts(target, official!!))
        assertFalse(RecordingEquivalence.accepts(target.copy(album = "Toxicity (Deluxe Edition)"), topic))
        assertFalse(RecordingEquivalence.accepts(target.copy(explicit = true), topic))
    }

    @Test fun `no equivalent must not replace a Spotify exclusive with a different recording`() {
        val exclusive = RecordingTarget("I Love Music - Spotify Singles", "Shekhinah", "Spotify Singles", 200_000)
        val cover = original.copy(title = "I Love Music", artist = "Shekhinah", album = "Other album", durationMs = 200_000)
        assertNull(RecordingEquivalence.select(exclusive, listOf(cover)))
    }
}
