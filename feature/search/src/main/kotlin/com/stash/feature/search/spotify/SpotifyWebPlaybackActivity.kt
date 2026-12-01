package com.stash.feature.search.spotify

import com.stash.core.data.diagnostics.SonoraFlight

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import com.stash.core.data.diagnostics.DiagnosticsBundleBuilder
import com.stash.core.data.diagnostics.IncidentKind
import com.stash.core.media.PlayerRepository
import com.stash.feature.search.R
import com.stash.feature.search.contract.SearchResultType
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Experimental, visible official Web Player. No audio extraction, no fake Media3
 * state, no automatic fallback. Close stops the WebView; Home/minimize leaves
 * browser playback intact, with an observable foreground-service lifecycle.
 */
@AndroidEntryPoint
class SpotifyWebPlaybackActivity : ComponentActivity() {
    @Inject lateinit var player: PlayerRepository
    @Inject lateinit var diagnostics: DiagnosticsBundleBuilder

    private var web: WebView? = null
    private var pageUrl: String? = null
    private var visible = false
    private var receiverRegistered = false
    private var networkRegistered = false
    private var networkManager: ConnectivityManager? = null
    private var pendingPermission: PermissionRequest? = null
    private var permissionDialog: AlertDialog? = null
    private val handler = Handler(Looper.getMainLooper())
    private val stopAfterPause = Runnable { SpotifyPlaybackForegroundService.stop(this) }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                SpotifyPlaybackForegroundService.ACTION_CLOSE_PLAYER -> finish()
                Intent.ACTION_SCREEN_OFF -> event("screen_off")
                Intent.ACTION_SCREEN_ON -> event("screen_on")
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        private var last = ""
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val value = "validated=${caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)} " +
                "wifi=${caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)} " +
                "cellular=${caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)}"
            if (value != last) {
                last = value
                SonoraFlight.record("spotify network $value")
            }
        }
        override fun onLost(network: Network) {
            last = ""
            event("network_lost")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pageUrl = route(intent)
        if (pageUrl == null) { finish(); return }
        if (!SpotifyWebConfig.supported()) {
            fail(R.string.sonora_spotify_web_unavailable)
            return
        }
        lifecycleScope.launch {
            try {
                // Explicit user selection transfers audio ownership. Never start a
                // second player while the current native engine intends to play.
                if (player.playerState.value.playWhenReady || player.playerState.value.isPlaying) {
                    val paused = withTimeoutOrNull(5_000) {
                        player.pause()
                        player.playerState.first { !it.playWhenReady && !it.isPlaying }
                    }
                    if (paused == null) { fail(R.string.sonora_spotify_native_busy); return@launch }
                }
                if (isFinishing || isDestroyed) return@launch
                createPlayer()
                player.playerState.collect { state ->
                    if (state.playWhenReady || state.isPlaying) {
                        event("native_takeover")
                        finish()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fail(R.string.sonora_spotify_web_unavailable)
            }
        }
    }

    private fun createPlayer() {
        val view = SpotifyWebConfig.create(this)
        web = view
        WebViewCompat.addWebMessageListener(view, "SonoraPlaybackSink", setOf(SpotifyWebConfig.ORIGIN)) {
                sender, message, origin, mainFrame, _ ->
            if (sender === web && mainFrame && SpotifyWebConfig.isPlayerOrigin(origin)) {
                message.data?.takeIf { it.length <= 1024 }?.let(::onMediaMessage)
            }
        }
        val script = assets.open("sonora_spotify_observer.js").bufferedReader().use { it.readText() }
        WebViewCompat.addDocumentStartJavaScript(view, script, setOf(SpotifyWebConfig.ORIGIN))
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && !SpotifyWebConfig.isAllowedPage(request.url, allowLogin = true)

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                event("page_started")
            }

            override fun onPageFinished(view: WebView, url: String) {
                event("page_finished")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                val scope = resourceScope(request) ?: return
                SonoraFlight.record("spotify web http=${errorResponse.statusCode} scope=$scope")
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                val scope = resourceScope(request) ?: return
                SonoraFlight.record("spotify web network=${error.errorCode} scope=$scope")
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                event("renderer_gone")
                if (web === view) web = null
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                SpotifyPlaybackForegroundService.stop(this@SpotifyWebPlaybackActivity)
                fail(R.string.sonora_spotify_web_unavailable)
                return true
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                if (!SpotifyWebConfig.isPlayerOrigin(request.origin) ||
                    !request.resources.contentEquals(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))) {
                    request.deny()
                    return
                }
                if (isFinishing || isDestroyed) { request.deny(); return }
                resolvePermission(false)
                pendingPermission = request
                event("permission_requested")
                permissionDialog = AlertDialog.Builder(this@SpotifyWebPlaybackActivity)
                    .setTitle(R.string.sonora_spotify_permission_title)
                    .setMessage(R.string.sonora_spotify_permission_message)
                    .setPositiveButton(R.string.sonora_spotify_allow) { _, _ -> resolvePermission(true) }
                    .setNegativeButton(R.string.sonora_spotify_deny) { _, _ -> resolvePermission(false) }
                    .setOnCancelListener { resolvePermission(false) }
                    .show()
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pendingPermission === request) {
                    pendingPermission = null
                    permissionDialog?.dismiss()
                    permissionDialog = null
                    event("permission_cancelled")
                }
            }
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(root) { target, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            target.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val controls = LinearLayout(this)
        fun button(label: Int, action: () -> Unit) {
            controls.addView(Button(this).apply {
                setText(label)
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        button(R.string.sonora_spotify_close) { finish() }
        button(R.string.sonora_spotify_login) {
            pageUrl?.let { view.loadUrl("https://accounts.spotify.com/login?continue=${Uri.encode(it)}") }
        }
        button(R.string.sonora_spotify_incident) { reportIncident() }
        root.addView(controls)
        root.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        ViewCompat.requestApplyInsets(root)

        ContextCompat.registerReceiver(this, receiver, IntentFilter().apply {
            addAction(SpotifyPlaybackForegroundService.ACTION_CLOSE_PLAYER)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        networkManager = getSystemService(ConnectivityManager::class.java)
        runCatching {
            networkManager?.registerDefaultNetworkCallback(networkCallback)
            networkRegistered = networkManager != null
        }
        logRoute(intent)
        pageUrl?.let { view.loadUrl(it) }
    }

    private fun resourceScope(request: WebResourceRequest): String? {
        if (request.isForMainFrame) return "main"
        val host = request.url.host ?: return null
        return if (host == "audio-ak.spotifycdn.com" || host.endsWith(".spotifycdn.com") ||
            host.endsWith(".scdn.co")) "media" else null
    }

    private fun resolvePermission(allow: Boolean) {
        val request = pendingPermission
        pendingPermission = null
        permissionDialog?.dismiss()
        permissionDialog = null
        if (request == null) return
        runCatching {
            if (allow) request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
            else request.deny()
        }
        event(if (allow) "permission_allowed" else "permission_denied")
    }

    private fun onMediaMessage(raw: String) {
        val data = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val signal = data.optString("event")
        if (signal !in MEDIA_EVENTS) return
        val position = data.optLong("positionMs", -1)
        val duration = data.optLong("durationMs", -1)
        if (position !in -1L..86_400_000L || duration !in -1L..86_400_000L) return
        SonoraFlight.record("spotify web media=$signal positionMs=$position durationMs=$duration")
        when (signal) {
            "playing", "progress" -> {
                handler.removeCallbacks(stopAfterPause)
                SpotifyPlaybackForegroundService.signal(this, intent, visible)
            }
            "pause", "ended", "error" -> {
                handler.removeCallbacks(stopAfterPause)
                // Short gap for real track transitions; do not keep an idle service indefinitely.
                handler.postDelayed(stopAfterPause, 10_000)
            }
        }
    }

    private fun reportIncident() {
        val timestamp = System.currentTimeMillis()
        val kinds = IncidentKind.entries
        val labels = arrayOf(
            getString(R.string.sonora_spotify_report_interruption),
            getString(R.string.sonora_spotify_report_ad),
            getString(R.string.sonora_spotify_report_wrong_track),
            getString(R.string.sonora_spotify_report_search),
            getString(R.string.sonora_spotify_report_performance),
            getString(R.string.sonora_spotify_report_other),
        )
        val input = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (16 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset, inset, inset)
        }
        val selector = Spinner(this).apply {
            adapter = ArrayAdapter(this@SpotifyWebPlaybackActivity, android.R.layout.simple_spinner_dropdown_item, labels)
        }
        val note = EditText(this).apply {
            setHint(R.string.sonora_spotify_report_note)
            maxLines = 3
            filters = arrayOf(android.text.InputFilter.LengthFilter(500))
        }
        input.addView(selector)
        input.addView(note)
        AlertDialog.Builder(this)
            .setTitle(R.string.sonora_spotify_incident)
            .setView(input)
            .setPositiveButton(R.string.sonora_spotify_report_confirm) { _, _ ->
                val kind = kinds[selector.selectedItemPosition.coerceIn(0, kinds.lastIndex)]
                val description = note.text.toString()
                lifecycleScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { diagnostics.recordIncident(kind, timestamp, description) }.isSuccess
                    }
                    Toast.makeText(this@SpotifyWebPlaybackActivity,
                        if (saved) R.string.sonora_spotify_report_saved else R.string.sonora_spotify_report_failed,
                        Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val next = route(intent) ?: return
        setIntent(intent)
        if (next != pageUrl) {
            pageUrl = next
            logRoute(intent)
            web?.loadUrl(next)
        }
    }

    override fun onResume() {
        super.onResume()
        visible = true
        web?.onResume()
        event("activity_foreground")
    }

    override fun onPause() {
        visible = false
        event("activity_background")
        // Do not pause the WebView or global timers merely because another app is visible.
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(stopAfterPause)
        resolvePermission(false)
        if (receiverRegistered) unregisterReceiver(receiver)
        if (networkRegistered) runCatching { networkManager?.unregisterNetworkCallback(networkCallback) }
        val previous = web
        web = null
        (previous?.parent as? ViewGroup)?.removeView(previous)
        previous?.stopLoading()
        previous?.destroy()
        SpotifyPlaybackForegroundService.stop(this)
        event("activity_closed")
        super.onDestroy()
    }

    private fun fail(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun logRoute(intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val type = intent.getStringExtra(EXTRA_TYPE) ?: return
        if (route(intent) != null) SonoraFlight.record("spotify requested type=$type id=$id")
    }

    private fun event(value: String) { SonoraFlight.record("spotify web state=$value") }

    companion object {
        private const val EXTRA_TYPE = "sonora_spotify_type"
        private const val EXTRA_ID = "sonora_spotify_id"
        private val MEDIA_EVENTS = setOf("playing","pause","waiting","stalled","ended","error","seeking","seeked","progress","online","offline","hidden","visible")

        private fun route(intent: Intent): String? {
            val id = intent.getStringExtra(EXTRA_ID) ?: return null
            val type = intent.getStringExtra(EXTRA_TYPE)?.let { value ->
                SearchResultType.entries.firstOrNull { it.name == value }
            } ?: return null
            return SpotifyWebConfig.page(type, id)
        }

        internal fun open(context: Context, type: SearchResultType, id: String) {
            if (SpotifyWebConfig.page(type, id) == null) return
            context.startActivity(Intent(context, SpotifyWebPlaybackActivity::class.java)
                .putExtra(EXTRA_TYPE, type.name).putExtra(EXTRA_ID, id))
        }
    }
}
