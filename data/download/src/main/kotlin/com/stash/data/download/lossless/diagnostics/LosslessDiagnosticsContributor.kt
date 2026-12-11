package com.stash.data.download.lossless.diagnostics

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.stash.core.data.diagnostics.DiagnosticsContributor
import com.stash.core.data.prefs.StreamingPreference
import com.stash.data.download.prefs.StreamingQualityPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/** Local-only diagnostics. Retired provider accounts, relays and reachability
 * probes are not part of Sonora. Generating a report must not contact them. */
@Singleton
class LosslessDiagnosticsContributor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val streamingQuality: StreamingQualityPreferences,
    private val streamingPreference: StreamingPreference,
) : DiagnosticsContributor {
    override val title: String = "Audio and network"

    override suspend fun section(): String = buildString {
        appendLine("Mode: " + if (streamingPreference.current()) "Stream only" else "Download")
        appendLine("Save Data: " + onOff(streamingQuality.saveDataNow()))
        appendLine("Stream on cellular: " + onOff(streamingPreference.streamOnCellular.first()))
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.let { manager -> manager.activeNetwork?.let { manager.getNetworkCapabilities(it) } }
        val transports = listOf(
            NetworkCapabilities.TRANSPORT_WIFI to "wifi",
            NetworkCapabilities.TRANSPORT_CELLULAR to "cellular",
            NetworkCapabilities.TRANSPORT_ETHERNET to "ethernet",
            NetworkCapabilities.TRANSPORT_VPN to "vpn",
        ).filter { caps?.hasTransport(it.first) == true }.map { it.second }
        val network = if (caps == null) "none (offline)" else {
            val validated = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "validated" else "not validated"
            val metered = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) "unmetered" else "metered"
            transports.ifEmpty { listOf("unknown") }.joinToString("+") + " · $metered · $validated"
        }
        appendLine("Network: $network")
        append("Network probes: disabled (local-only diagnostic)")
    }

    private fun onOff(v: Boolean) = if (v) "on" else "off"
}
