package com.stash.core.media.streaming

import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.*
import org.junit.Test

class SabrReaderTest {
    @Test fun repeatedOpenHonorsByteRangeAndOffset() {
        repeat(2) {
            SabrReader({ flowOf(byteArrayOf(1,2), byteArrayOf(), byteArrayOf(3,4), byteArrayOf(5,6)) }, 3, 2).use {
                val buf = ByteArray(4)
                assertEquals(0, it.read(buf, 0, 0))
                assertEquals(1, it.read(buf, 1, 3))
                assertEquals(1, it.read(buf, 2, 2))
                assertEquals(-1, it.read(buf, 0, 1))
                assertArrayEquals(byteArrayOf(0,4,5,0), buf)
            }
        }
    }

    @Test fun prematureEndIsNotSuccess() {
        SabrReader({ flowOf(byteArrayOf(1)) }, 2, 1).use {
            assertThrows(EOFException::class.java) { it.read(ByteArray(1), 0, 1) }
        }
    }

    @Test fun errorsReachTheLoader() {
        SabrReader({ flow { error("broken transport") } }, 0, null).use {
            assertThrows(IOException::class.java) { it.read(ByteArray(1), 0, 1) }
        }
    }

    @Test fun stalledProducerIsCancelled() {
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        SabrReader({ flow {
            try { started.countDown(); awaitCancellation() } finally { stopped.countDown() }
        } }, 0, null, timeoutMs = 100).use {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertThrows(SocketTimeoutException::class.java) { it.read(ByteArray(1), 0, 1) }
            assertTrue(stopped.await(5, TimeUnit.SECONDS))
        }
    }
}
