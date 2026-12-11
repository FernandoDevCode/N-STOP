package com.stash.data.download.lossless.diagnostics

import android.content.Context
import android.net.ConnectivityManager
import com.google.common.truth.Truth.assertThat
import com.stash.core.data.prefs.StreamingPreference
import com.stash.data.download.prefs.StreamingQualityPreferences
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class LosslessDiagnosticsContributorTest {
    @Test fun `report uses only local settings and has no legacy provider probes`() = runTest {
        val cm = mockk<ConnectivityManager> { every { activeNetwork } returns null }
        val context = mockk<Context> {
            every { getSystemService(ConnectivityManager::class.java) } returns cm
        }
        val quality = mockk<StreamingQualityPreferences> { coEvery { saveDataNow() } returns false }
        val preference = mockk<StreamingPreference> {
            coEvery { current() } returns true
            every { streamOnCellular } returns flowOf(true)
        }
        val text = LosslessDiagnosticsContributor(context, quality, preference).section()
        assertThat(text).contains("Mode: Stream only")
        assertThat(text).contains("Save Data: off")
        assertThat(text).contains("Stream on cellular: on")
        assertThat(text).contains("Network: none (offline)")
        assertThat(text).contains("Network probes: disabled")
        assertThat(text).doesNotContain("Qobuz")
        assertThat(text).doesNotContain("Stash")
    }
}
