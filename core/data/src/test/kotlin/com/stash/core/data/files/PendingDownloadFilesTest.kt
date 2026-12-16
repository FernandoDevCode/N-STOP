package com.stash.core.data.files

import android.content.Context
import com.stash.core.model.Track
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PendingDownloadFilesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `recover only the same request and the exact bytes after rename`() {
        val context = mockk<Context> { every { noBackupFilesDir } returns folder.root }
        val source = folder.newFile("source.tmp").apply { writeBytes(ByteArray(20_000) { 42 }) }
        val destination = java.io.File(folder.root, "saved.opus")
        val track = Track(id = 7L, title = "Synthetic", artist = "Test", matchPickedAt = 9L)
        val video = "pickedVideo"
        PendingDownloadFiles(context).prepare(track, video, source, destination.absolutePath)
        val reader = PendingDownloadFiles(context)
        assertNull(reader.recover(track, video))
        source.copyTo(destination)
        assertEquals(destination.absolutePath, reader.recover(track, video)?.path)
        assertNull(reader.recover(track.copy(spotifyUri = "spotify:track:other"), video))
        assertNull(reader.recover(track.copy(matchPickedAt = 10L), video))
        assertNull(reader.recover(track, "otherVideo1"))
        destination.writeBytes(ByteArray(20_000) { 21 })
        assertNull(reader.recover(track, video))
        source.copyTo(destination, overwrite = true)
        reader.published(track.id, destination.absolutePath)
        assertNull(reader.recover(track, video))
        assertEquals(20_000L, destination.length())
    }
}
