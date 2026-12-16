package com.stash.core.data.files

import android.content.Context
import android.net.Uri
import com.stash.core.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Write-ahead record for the gap between final rename and the Room transaction.
 * This private file holds a local destination, target digest and content digest.
 * A stale or incomplete record never authorizes a transfer, deletion or ID change.
 */
@Singleton
class PendingDownloadFiles @Inject constructor(@ApplicationContext private val context: Context) {
    data class Saved(val path: String, val size: Long)
    private data class Receipt(val path: String, val size: Long, val target: ByteArray, val content: ByteArray)

    private fun record(id: Long) = File(File(context.noBackupFilesDir, "pending-audio"), id.toString())

    private fun fingerprint(track: Track, videoId: String): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        for (field in listOf(track.id.toString(), track.spotifyUri, track.matchPickedAt?.toString(),
            videoId, track.filePath, track.title, track.artist, track.album, track.durationMs.toString())
        ) {
            digest.update((field?.length ?: -1).toString().toByteArray())
            digest.update(0)
            if (field != null) digest.update(field.toByteArray())
        }
        return digest.digest()
    }

    private fun hash(input: InputStream): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        input.use {
            while (true) {
                val n = it.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest()
    }

    /** Capture the tagged temp file before FileOrganizer makes the new file visible. */
    fun prepare(track: Track, videoId: String, source: File, destination: String) {
        val pending = record(track.id)
        val folder = checkNotNull(pending.parentFile)
        folder.mkdirs()
        val staging = File.createTempFile("writing-", ".tmp", folder)
        try {
            FileOutputStream(staging).use { stream ->
                val output = DataOutputStream(stream)
                output.writeUTF(destination)
                output.writeLong(source.length())
                output.write(fingerprint(track, videoId))
                output.write(hash(source.inputStream()))
                output.flush()
                stream.fd.sync()
            }
            Files.move(staging.toPath(), pending.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            staging.delete()
        }
    }

    private fun read(id: Long): Receipt? {
        val file = record(id)
        if (!file.isFile) return null
        return try {
            DataInputStream(file.inputStream()).use { input ->
                Receipt(input.readUTF(), input.readLong(), ByteArray(32).also(input::readFully),
                    ByteArray(32).also(input::readFully))
            }
        } catch (_: IOException) {
            null
        }
    }

    /** Probe only the requested target. A revoked document grant is a storage error. */
    fun recover(track: Track, videoId: String): Saved? {
        val receipt = read(track.id) ?: return null
        if (!receipt.target.contentEquals(fingerprint(track, videoId))) return null
        val input = if (receipt.path.startsWith("content://")) {
            context.contentResolver.openInputStream(Uri.parse(receipt.path))
                ?: throw IOException("SAF permission unavailable")
        } else {
            val file = File(receipt.path)
            if (!file.isFile || file.length() != receipt.size) return null
            file.inputStream()
        }
        if (!hash(input).contentEquals(receipt.content)) return null
        return Saved(receipt.path, receipt.size)
    }

    fun published(trackId: Long, path: String) {
        if (read(trackId)?.path == path) record(trackId).delete()
    }
}
