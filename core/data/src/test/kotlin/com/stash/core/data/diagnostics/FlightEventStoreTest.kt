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

    private fun line(body: String) = "11-30 12:34:56.789 1234 1234 I SonoraFlight: $body"

    @Test fun persistsAllowedEventsAndRejectsUnexpectedFields() {
        val dir = temp.newFolder()
        val now = Instant.parse("2026-11-30T12:00:00Z").toEpochMilli()
        val store = FlightEventStore(dir, clock = { now })
        store.appendLogcat(line("app state=background"))
        store.appendLogcat(line("search source=SPOTIFY outcome=success count=4 elapsedMs=82"))
        store.appendLogcat(line("media3 state=2 trackId=7 positionMs=123 bufferedMs=456 playWhenReady=true"))
        store.appendLogcat(line("search source=SPOTIFY outcome=success count=4 elapsedMs=82 token=secret"))
        store.appendLogcat("11-30 12:34:56.789 1234 1234 I OtherTag: app state=foreground")
        val reopened = FlightEventStore(dir, clock = { now })
        val text = reopened.recent()
        assertEquals(3, text.lines().size)
        assertTrue(text.contains("$now app state=background"))
        assertFalse(text.contains("secret"))
    }

    @Test fun prunesDaysOutsideRetentionWindow() {
        val dir = temp.newFolder()
        var now = Instant.parse("2026-11-23T12:00:00Z").toEpochMilli()
        val store = FlightEventStore(dir, clock = { now })
        store.appendLogcat(line("app state=foreground"))
        now = Instant.parse("2026-11-30T12:00:00Z").toEpochMilli()
        store.appendLogcat(line("app state=background"))
        assertEquals(listOf("flight-2026-11-30.txt"), store.files().map { it.name })
        assertFalse(store.recent().contains("foreground"))
    }

    @Test fun staysWithinStorageQuota() {
        val dir = temp.newFolder()
        val now = Instant.parse("2026-11-30T12:00:00Z").toEpochMilli()
        val store = FlightEventStore(dir, clock = { now }, maxBytes = 100)
        repeat(20) { store.appendLogcat(line("app state=background")) }
        assertTrue(store.files().sumOf { it.length() } <= 100)
        assertTrue(store.recent().isNotBlank())
    }
}
