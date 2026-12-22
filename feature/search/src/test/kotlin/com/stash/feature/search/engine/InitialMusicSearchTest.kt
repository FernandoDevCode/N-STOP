package com.stash.feature.search.engine

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class InitialMusicSearchTest {
    @Test fun stalledRequestRetriesOnce() = runTest {
        var calls = 0
        val result = initialMusicSearch {
            if (++calls == 1) awaitCancellation()
            "song"
        }
        assertEquals("song", result)
        assertEquals(2, calls)
    }

    @Test fun cancellationDoesNotRetry() = runTest {
        var calls = 0
        withTimeoutOrNull(50L) { initialMusicSearch<String> { calls++; awaitCancellation() } }
        assertEquals(1, calls)
    }

    @Test fun denialDoesNotRetry() = runTest {
        var calls = 0
        val result = runCatching { initialMusicSearch<String> { calls++; throw SecurityException() } }
        assertEquals(SecurityException::class.java, result.exceptionOrNull()?.javaClass)
        assertEquals(1, calls)
    }
}
