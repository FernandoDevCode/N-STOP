package com.stash.feature.search.spotify

import android.util.Log

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import com.stash.feature.search.contract.CatalogFailure
import com.stash.feature.search.contract.UniversalSearchResult
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class SpotifyCatalogFailure(val kind: CatalogFailure) : IOException()

/**
 * One lazy search WebView per Search back-stack entry. The page creates its own session;
 * the origin-restricted bridge returns catalog metadata, not credentials or audio URLs.
 * Main-thread owned. Cancel superseded requests and release on source changes/route exit.
 */
internal class SpotifyWebCatalog(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var ready = false
    private var loadingSince = 0L
    private var retryAt = 0L
    private var serial = 0
    private var pending: Pending? = null
    private var visible = true

    private data class Pending(
        val token: Int,
        val term: String,
        val continuation: CancellableContinuation<JSONObject>,
        var dispatched: Boolean = false,
        var refreshed: Boolean = false,
    )

    suspend fun search(query: String): List<UniversalSearchResult> {
        if (query.isBlank()) return emptyList()
        val payload = withContext(Dispatchers.Main.immediate) {
            if (query.length > 200) throw IOException("Spotify query too long")
            if (SystemClock.elapsedRealtime() < retryAt) throw SpotifyCatalogFailure(CatalogFailure.BUSY)
            if (!SpotifyWebConfig.supported()) throw IOException("Spotify isolated WebView unavailable")
            try {
                awaitPayload(query)
            } finally {
                releaseIfHiddenAndIdle()
            }
        }
        // Mapping bounded JSON to catalog results need not block Compose or the WebView.
        return withContext(Dispatchers.Default) {
            try {
                SpotifyWebCatalogParser.parse(payload)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Log.d("SpotifyCatalog", "spotify catalog failure=response")
                throw SpotifyCatalogFailure(CatalogFailure.INVALID_RESPONSE)
            }
        }
    }

    private suspend fun awaitPayload(query: String): JSONObject =
        suspendCancellableCoroutine { continuation ->
            pending?.let { previous ->
                cancel(previous)
                previous.continuation.cancel()
            }
            val request = Pending(++serial, query.trim(), continuation)
            pending = request
            continuation.invokeOnCancellation {
                main.post {
                    if (pending === request) {
                        cancel(request)
                        releaseIfHiddenAndIdle()
                    }
                }
            }
            try {
                if (web == null) {
                    val view = createWeb()
                    web = view
                    load(request)
                } else if (ready) {
                    dispatch(request)
                } else if (loadingSince == 0L || SystemClock.elapsedRealtime() - loadingSince > 15_000L) {
                    load(request)
                }
                // During cold startup retain the in-flight page load; the latest query
                // is dispatched when the page is ready instead of recreating a WebView per keystroke.
            } catch (_: Exception) {
                fail(request, "bootstrap")
                disposeWeb()
            }
        }

    /** Retain an active query, but not the renderer behind a stopped Search route. */
    fun setVisible(value: Boolean) {
        visible = value
        releaseIfHiddenAndIdle()
    }

    private fun releaseIfHiddenAndIdle() {
        if (!visible && pending == null) disposeWeb()
    }

    private fun createWeb(): WebView {
        val view = SpotifyWebConfig.create(context)
        try {
            // Desktop catalog viewport used in the prior metadata PoC.
            view.settings.apply {
                userAgentString = userAgentString.replaceFirst(
                    Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)",
                ).replace(" Mobile Safari/", " Safari/")
                useWideViewPort = true
                loadWithOverviewMode = true
            }
            val metrics = context.resources.displayMetrics
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            WebViewCompat.addWebMessageListener(view, "SonoraCatalogSink", setOf(SpotifyWebConfig.ORIGIN)) {
                    sender, message, origin, mainFrame, _ ->
                if (sender === web && mainFrame && SpotifyWebConfig.isPlayerOrigin(origin)) {
                    val data = message.data
                    if (data != null && data.length <= 150_000) receive(data)
                }
            }
            val script = context.assets.open("sonora_spotify_catalog.js").bufferedReader().use { it.readText() }
            WebViewCompat.addDocumentStartJavaScript(view, script, setOf(SpotifyWebConfig.ORIGIN))
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.isForMainFrame && !SpotifyWebConfig.isAllowedPage(request.url)

                override fun onPageFinished(view: WebView, url: String) {
                    if (view !== web || !SpotifyWebConfig.isPlayerOrigin(Uri.parse(url))) return
                    ready = true
                    loadingSince = 0L
                    pending?.let(::dispatch)
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                    if (view === web && request.isForMainFrame) {
                        Log.d("SpotifyCatalog", "spotify catalog http=${errorResponse.statusCode}")
                        pending?.let { fail(it, "http") }
                        ready = false
                        loadingSince = 0L
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (view === web && request.isForMainFrame) {
                        Log.d("SpotifyCatalog", "spotify catalog network=${error.errorCode}")
                        pending?.let { fail(it, "network") }
                        ready = false
                        loadingSince = 0L
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (view === web) {
                        web = null
                        ready = false
                        loadingSince = 0L
                        pending?.let { fail(it, "renderer") }
                    }
                    view.destroy()
                    return true
                }
            }
            return view
        } catch (e: Exception) {
            view.destroy()
            throw e
        }
    }

    private fun load(request: Pending) {
        ready = false
        loadingSince = SystemClock.elapsedRealtime()
        request.dispatched = false
        web?.loadUrl(
            "${SpotifyWebConfig.ORIGIN}/search/${Uri.encode(request.term)}",
            mapOf("Accept-Language" to "pt-BR,pt;q=0.9"),
        )
    }

    private fun dispatch(request: Pending) {
        if (pending !== request || request.dispatched || !request.continuation.isActive) return
        request.dispatched = true
        val term = JSONObject.quote(request.term)
        web?.evaluateJavascript(
            "(() => { if (!window.SonoraCatalog) return false; window.SonoraCatalog.begin($term,${request.token}); return true; })()",
        ) { value ->
            if (value != "true" && pending === request) fail(request, "bridge")
        }
    }

    private fun receive(raw: String) {
        val request = pending ?: return
        if (!request.continuation.isActive) return
        try {
            val payload = JSONObject(raw)
            if (payload.optInt("token", -1) != request.token) return
            val groups = payload.optJSONArray("results")
            val unauthorized = groups != null && (0 until groups.length()).any {
                groups.getJSONObject(it).optInt("status") == 401
            }
            var busy = false
            if (groups != null) for (i in 0 until groups.length()) {
                val group = groups.getJSONObject(i)
                val status = group.optInt("status")
                if (status == 429 && group.optString("kind") != "top") busy = true
                val retryMs = group.optLong("retryAfterMs", 0).coerceIn(0L, 7L * 24 * 60 * 60 * 1000)
                if (retryMs > 0) retryAt = maxOf(retryAt, SystemClock.elapsedRealtime() + retryMs)
                if (status in 100..599 && status != 200) Log.d("SpotifyCatalog", "spotify catalog http=$status")
            }
            if (unauthorized && !request.refreshed && SystemClock.elapsedRealtime() >= retryAt) {
                request.refreshed = true
                load(request)
                return
            }
            pending = null
            if (busy) {
                request.continuation.resumeWithException(SpotifyCatalogFailure(CatalogFailure.BUSY))
            } else {
                request.continuation.resume(payload)
            }
        } catch (_: Exception) {
            fail(request, "response")
        }
    }

    private fun fail(request: Pending, reason: String) {
        if (pending !== request) return
        pending = null
        Log.d("SpotifyCatalog", "spotify catalog failure=$reason")
        if (request.continuation.isActive) request.continuation.resumeWithException(IOException("Spotify search $reason"))
    }

    private fun cancel(request: Pending) {
        if (pending !== request) return
        pending = null
        if (ready) {
            web?.evaluateJavascript("window.SonoraCatalog?.cancel(${request.token})", null)
        }
    }

    private fun disposeWeb() {
        val previous = web
        web = null
        ready = false
        loadingSince = 0L
        runCatching { previous?.stopLoading() }
        runCatching { previous?.destroy() }
    }

    /** May be called from a cancelled coroutine or a back-stack disposal callback. */
    fun close() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { close() }
            return
        }
        pending?.let {
            pending = null
            it.continuation.cancel()
        }
        disposeWeb()
    }
}
