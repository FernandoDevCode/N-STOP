package com.stash.core.media.streaming

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Media3 seeks in bytes. A SABR request starts with the container header, so never
 * treat a byte position as a timestamp or concatenate arbitrary time segments. */
@OptIn(UnstableApi::class)
internal class SabrDataSource(
    private val size: Long?,
    private val source: () -> Flow<ByteArray>,
) : BaseDataSource(true) {
    private var reader: SabrReader? = null
    private var address: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        check(reader == null)
        transferInitializing(dataSpec)
        val available = size?.minus(dataSpec.position)
        if (available != null && available < 0) throw EOFException("SABR offset past end")
        val length = when {
            dataSpec.length == C.LENGTH_UNSET.toLong() -> available
            else -> minOf(available ?: Long.MAX_VALUE, dataSpec.length)
        }
        reader = SabrReader(source, dataSpec.position, length)
        address = dataSpec.uri
        transferStarted(dataSpec)
        return length ?: C.LENGTH_UNSET.toLong()
    }

    override fun getUri(): Uri? = address

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = (reader ?: throw IOException("SABR stream closed")).read(buffer, offset, length)
        if (count > 0) bytesTransferred(count)
        return count
    }

    override fun close() {
        val active = reader ?: return
        reader = null
        address = null
        active.close()
        transferEnded()
    }
}

/** One bounded producer per open. The loader thread may interrupt a blocked read. */
internal class SabrReader(
    source: () -> Flow<ByteArray>,
    private var skip: Long,
    private var remaining: Long?,
    private val timeoutMs: Long = 25_000,
) : java.io.Closeable {
    private val queue = Channel<ByteArray>(2)
    private val job = CoroutineScope(Dispatchers.IO).launch {
        try {
            if (remaining != 0L) source().collect { if (it.isNotEmpty()) queue.send(it) }
            queue.close()
        } catch (failure: Exception) {
            queue.close(failure)
        }
    }
    private var chunk = byteArrayOf()
    private var index = 0

    private fun next(): ByteArray? = try {
        runBlocking {
            withTimeout(timeoutMs) {
                val item = queue.receiveCatching()
                item.exceptionOrNull()?.let { throw IOException("SABR transport failed", it) }
                item.getOrNull()
            }
        }
    } catch (_: TimeoutCancellationException) {
        close()
        throw SocketTimeoutException("SABR read timed out")
    } catch (_: InterruptedException) {
        close()
        Thread.currentThread().interrupt()
        throw InterruptedIOException("SABR read interrupted")
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return -1
        while (index == chunk.size) {
            val bytes = next()
            if (bytes == null) {
                if (skip > 0 || (remaining ?: 0) > 0) throw EOFException("Truncated SABR stream")
                return -1
            }
            chunk = bytes
            index = minOf(skip, bytes.size.toLong()).toInt()
            skip -= index
        }
        val count = minOf(length.toLong(), (chunk.size - index).toLong(), remaining ?: Long.MAX_VALUE).toInt()
        chunk.copyInto(buffer, offset, index, index + count)
        index += count
        remaining = remaining?.minus(count)
        if (remaining == 0L) job.cancel()
        return count
    }

    override fun close() {
        job.cancel()
        queue.cancel()
    }
}
