package com.stash.core.data.diagnostics

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LogcatCaptureTest {
    private lateinit var context: Context
    private lateinit var dir: File

    // Small-cap subclass so rotation triggers quickly in the test.
    private class SmallCap(context: Context) : LogcatCapture(context) {
        override val maxBytes: Long = 8L * 1024
    }

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "diagnostics")
        dir.deleteRecursively()
    }
    @After fun tearDown() { dir.deleteRecursively() }

    @Test fun `recentLogs returns the last N lines across rotation`() {
        val capture = SmallCap(context)
        repeat(50) { capture.append("SonoraHttp: http=200 elapsedMs=$it") }
        val lines = capture.recentLogs(maxLines = 10).trim().lines()
        assertEquals(10, lines.size)
        assertEquals("SonoraHttp: http=200 elapsedMs=49", lines.last())
    }


    @Test fun unstructuredLogcatIsNeverWritten() {
        val capture = SmallCap(context)
        capture.append("09-27 21:43:24.314 8493 8493 I View: private window")
        capture.append("09-27 21:43:13.714 8493 25560 D StashDL : download: SUCCESS file=secret.webm size=4398753")
        capture.append("09-27 21:43:26.059 8493 8493 D SonoraHttp : http=403 elapsedMs=22")
        assertEquals("SonoraHttp: http=403 elapsedMs=22", capture.recentLogs())
        assertEquals("SonoraHttp: http=403 elapsedMs=22\n", File(dir, "applog.txt").readText())
    }

    @Test fun appendRotatesWhenTheActiveFileExceedsTheCap() {
        val capture = SmallCap(context)
        repeat(400) { capture.append("SonoraHttp: http=200 elapsedMs=$it") }
        assertTrue(File(dir, "applog.1.txt").exists())
        capture.append("SonoraHttp: http=200 elapsedMs=425")
        assertTrue(capture.recentLogs(5).contains("elapsedMs=425"))
    }
}
