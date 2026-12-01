package com.stash.core.data.diagnostics

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IncidentSnapshotStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `snapshot persists its timestamp category and redacted report`() {
        val dir = temp.newFolder()
        IncidentSnapshotStore(dir).record(
            IncidentKind.ADVERTISEMENT, 1700000000000L,
            "Authorization: Bearer secret-token\nPlayback interruption",
        )
        val reopened = IncidentSnapshotStore(dir)
        val text = reopened.files().single().readText()
        assertTrue(text.contains("ADVERTISEMENT"))
        assertTrue(text.contains("1700000000000"))
        assertTrue(text.contains("Playback interruption"))
        assertFalse(text.contains("secret-token"))
    }

    @Test fun `full storage rejects new incident without deleting previous evidence`() {
        val dir = temp.newFolder()
        val store = IncidentSnapshotStore(dir, maxBytes = 256)
        store.record(IncidentKind.SEARCH, 1000L, "first")
        val previous = store.files().single()
        try {
            store.record(IncidentKind.OTHER, 2000L, "x".repeat(512))
            fail("Expected quota rejection")
        } catch (_: IOException) {
            assertEquals(listOf(previous), store.files())
            assertTrue(previous.readText().contains("first"))
        }
    }

    @Test fun `clear only deletes incident snapshots`() {
        val dir = temp.newFolder()
        val unrelated = dir.resolve("unrelated.txt").apply { writeText("keep") }
        val store = IncidentSnapshotStore(dir)
        store.record(IncidentKind.WRONG_TRACK, 1000L, "report")
        store.clear()
        assertTrue(store.files().isEmpty())
        assertTrue(unrelated.exists())
    }
}
