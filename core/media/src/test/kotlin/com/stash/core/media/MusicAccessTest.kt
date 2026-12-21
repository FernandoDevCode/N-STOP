package com.stash.core.media

import com.stash.data.download.preview.StreamAccessException
import com.stash.data.download.preview.StreamAccessReason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicAccessTest {
    @Test
    fun transientFailureRecoversOnce() = runBlocking {
        var attempts = 0
        val result = retryMusicAccess({ true }) {
            if (++attempts == 1) throw StreamAccessException(StreamAccessReason.TECHNICAL)
            "same-id"
        }
        assertEquals("same-id", result)
        assertEquals(2, attempts)
    }

    @Test
    fun policyFailureIsFinalAndTimeoutIsBounded() = runBlocking {
        for (reason in StreamAccessReason.values()) {
            var calls = 0
            val error = runCatching {
                retryMusicAccess<Unit>({ true }) {
                    calls++
                    throw StreamAccessException(reason)
                }
            }.exceptionOrNull()
            assertEquals(reason, (error as StreamAccessException).reason)
            assertEquals(if (reason.terminal) 1 else 2, calls)
        }
    }
}
