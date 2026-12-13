package com.stash.core.network.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LogRedactionTest {
    @Test
    fun responseLogsKeepOnlyStatusAndTiming() {
        assertEquals("http=200 elapsedMs=12", LogRedaction.summarize(
            "<-- 200 https://example.test/private/path?%71=title&signature=abc (12ms, 9-byte body)",
        ))
        assertEquals("outcome=transport_error", LogRedaction.summarize("<-- HTTP FAILED: https://example.test/SECRET"))
    }

    @Test
    fun requestsAndFreeTextAreDiscarded() {
        assertNull(LogRedaction.summarize("--> GET https://example.test/login?%6bey=SECRET"))
        assertNull(LogRedaction.summarize("Authorization: Bearer SECRET"))
    }
}
