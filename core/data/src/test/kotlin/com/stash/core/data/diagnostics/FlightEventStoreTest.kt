package com.stash.core.data.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class FlightEventStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private fun line(body: String, at: Long) = "11-30 12:34:56.789 1234 1234 I SonoraFlight: atMs=$at $body"

    @Test fun persistsAllowedEventsAndRejectsUnexpectedFields() {
        val dir = temp.newFolder()
        val now = Instant.parse("2026-11-30T12:00:00Z").toEpochMilli()
        val store = FlightEventStore(dir, clock = { now })
        store.appendLogcat(line("app state=background", now))
        store.appendLogcat(line("search source=SPOTIFY outcome=success count=4 elapsedMs=82", now))
        store.appendLogcat(line("media3 state=2 trackId=7 positionMs=123 bufferedMs=456 playWhenReady=true", now))
        store.appendLogcat(line("search source=SPOTIFY outcome=success count=4 elapsedMs=82 token=secret", now))
        store.appendLogcat("11-30 12:34:56.789 1234 1234 I OtherTag: app state=foreground")
        val reopened = FlightEventStore(dir, clock = { now })
        val text = reopened.recent()
        assertEquals(3, text.lines().size)
        assertTrue(text.contains("$now app state=background"))
        assertFalse(text.contains("secret"))
    }

    @Test fun retainsOriginalEventTimeAndSpotifyEvents() {
        val dir = temp.newFolder()
        val now = Instant.parse("2026-11-30T12:00:00Z").toEpochMilli()
        val store = FlightEventStore(dir, clock = { now })
        store.appendLogcat(line("spotify web media=waiting positionMs=10000 durationMs=294493", now - 2_000))
        store.appendLogcat(line("spotify network validated=true wifi=true cellular=false", now - 1_000))
        store.appendLogcat(line("spotify requested type=TRACK id=7rU6Iebxzlvqy5t857bKFq", now))
        store.appendLogcat(line("spotify web media=waiting positionMs=10 durationMs=20 cookie=secret", now))
        val text = store.recent()
        assertEquals(3, text.lines().size)
        assertTrue(text.startsWith("${now - 2_000} spotify web media=waiting"))
        assertFalse(text.contains("secret"))
    }

    @Test fun prunesDaysOutsideRetentionWindow() {
        val dir = temp.newFolder()
        var now = Instant.parse("2026-11-23T12:00:00Z").toEpochMilli()
        val store = FlightEventStore(dir, clock = { now })
        store.appendLogcat(line("app state=foreground", now))
        now = Instant.parse("2026-11-30T12:00:00Z").toEpochMilli()
        store.appendLogcat(line("app state=background", now))
        assertEquals(listOf("flight-2026-11-30.txt"), store.files().map { it.name })
        assertFalse(store.recent().contains("foreground"))
    }

    @Test fun staysWithinStorageQuota() {
        val dir = temp.newFolder()
        val now = Instant.parse("2026-11-30T12:00:00Z").toEpochMilli()
        val store = FlightEventStore(dir, clock = { now }, maxBytes = 100)
        repeat(20) { store.appendLogcat(line("app state=background", now)) }
        assertTrue(store.files().sumOf { it.length() } <= 100)
        assertTrue(store.recent().isNotBlank())
    }
}
