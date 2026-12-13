package com.stash.core.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.stash.core.data.recording.knownRecordingVideoId
import com.stash.core.data.recording.recordingTarget
import com.stash.data.ytmusic.RecordingCandidate
import com.stash.data.ytmusic.RecordingEvidence
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class MigrationV56V57Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), StashDatabase::class.java, emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test fun migrationPreservesLocalDataAndAllowsSharedAudioWithoutChangingCatalogRows() = runTest {
        val name = "migration-v56v57-test"
        val video = "abcdefghijk"
        val secondVideo = "ZZZZZZZZZZZ"
        helper.createDatabase(name, 56).use { db ->
            for (id in 1..3) {
                db.execSQL(
                    "INSERT INTO tracks (id, title, artist, album, duration_ms, file_format, quality_kbps, " +
                        "file_size_bytes, source, date_added, play_count, is_downloaded, canonical_title, " +
                        "canonical_artist, match_confidence, match_dismissed, match_flagged, file_path, " +
                        "spotify_uri, youtube_id, offline_requested) " +
                        "VALUES (?, 'Song', 'Artist', ?, 200000, 'opus', 160, 0, 'SPOTIFY', 0, 0, ?, " +
                        "'song', 'artist', 0, 0, 0, ?, ?, ?, ?)",
                    arrayOf<Any?>(id, if (id == 1) "Album" else "Compilation", if (id == 1) 1 else 0,
                        if (id == 1) "/music/legacy.opus" else null, "spotify:track:" + "$id".repeat(22),
                        if (id == 1) video else null, if (id == 1) 1 else 0),
                )
            }
            db.execSQL("INSERT INTO playlists (id, name, source, source_id, type, is_active, sync_enabled, track_count, date_added) VALUES (9, 'Local', 'SPOTIFY', 'fixture', 'CUSTOM', 1, 1, 1, 0)")
            db.execSQL("INSERT INTO playlist_tracks (playlist_id, track_id, position, added_at, repeat_positions) VALUES (9, 2, 0, 0, '[2,4]')")
            db.execSQL("INSERT INTO download_queue (id, track_id, status, search_query, retry_count, failure_type, user_requested, created_at, error_message) VALUES (10, 2, 'FAILED', '', 3, 'NO_MATCH', 1, 0, 'legacy failure')")
        }

        val room = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), StashDatabase::class.java, name,
        ).addMigrations(StashDatabase.MIGRATION_56_57).allowMainThreadQueries().build()
        try {
            val sql = room.openHelper.writableDatabase
            assertEquals(57, sql.version)
            sql.query("SELECT status, retry_count, error_message FROM download_queue WHERE id=10").use {
                assertTrue(it.moveToFirst())
                assertEquals("FAILED", it.getString(0))
                assertEquals(3, it.getInt(1))
                assertEquals("legacy failure", it.getString(2))
            }
            sql.query("SELECT repeat_positions FROM playlist_tracks WHERE track_id=2").use {
                assertTrue(it.moveToFirst())
                assertEquals("[2,4]", it.getString(0))
            }
            val tracks = room.trackDao()
            val original = requireNotNull(tracks.getById(1))
            val edition = requireNotNull(tracks.getById(2))
            val picked = requireNotNull(tracks.getById(3))
            assertEquals("/music/legacy.opus", original.filePath)
            assertTrue(original.offlineRequested)
            assertNull(original.recordingBinding)
            assertNull(original.knownRecordingVideoId())

            val evidence = RecordingCandidate(video, edition.title, edition.artist, edition.album,
                edition.durationMs, null, RecordingEvidence.ALBUM_TRACK)
            assertTrue(tracks.persistRecordingBinding(edition, evidence))
            val approved = requireNotNull(tracks.getById(2))
            assertEquals(video, approved.knownRecordingVideoId())
            assertNull(approved.youtubeId)
            assertNull(approved.copy(album = "Other edition").knownRecordingVideoId())
            assertNull(approved.knownRecordingVideoId(approved.recordingTarget().copy(durationMs = 90_000L)))
            assertFalse(tracks.persistRecordingBinding(edition, evidence.copy(videoId = secondVideo)))

            assertTrue(tracks.approveManualRecording(picked, video, 25L))
            val manual = requireNotNull(tracks.getById(3))
            assertNull(manual.youtubeId)
            assertEquals(video, manual.knownRecordingVideoId())
            assertFalse(tracks.persistRecordingBinding(manual, evidence.copy(videoId = secondVideo)))
            assertFalse(tracks.approveManualRecording(original, secondVideo, 26L))
            assertEquals(1L, tracks.findByYoutubeId(video)?.id)
            sql.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        } finally {
            room.close()
        }
    }
}
