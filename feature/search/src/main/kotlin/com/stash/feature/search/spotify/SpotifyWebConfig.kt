package com.stash.feature.search.spotify

import android.content.Context
import android.net.Uri
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.stash.feature.search.contract.SearchResultType

/** Separate profile: browsing/playback must not overwrite the personal sync account. */
internal object SpotifyWebConfig {
    const val ORIGIN = "https://open.spotify.com"
    const val PROFILE = "sonora-spotify-playback"
    private val idPattern = Regex("[A-Za-z0-9]{22}")

    fun isSpotifyId(id: String): Boolean = idPattern.matches(id)

    fun page(kind: SearchResultType, id: String): String? {
        if (!isSpotifyId(id)) return null
        val path = when (kind) {
            SearchResultType.TRACK -> "track"
            SearchResultType.ARTIST -> "artist"
            SearchResultType.ALBUM -> "album"
            SearchResultType.VIDEO -> return null
        }
        return "$ORIGIN/$path/$id"
    }

    fun isAllowedPage(uri: Uri, allowLogin: Boolean): Boolean =
        uri.scheme == "https" && (uri.port == -1 || uri.port == 443) &&
            (uri.host == "open.spotify.com" || (allowLogin && uri.host == "accounts.spotify.com")) &&
            uri.userInfo == null

    fun isPlayerOrigin(uri: Uri): Boolean = uri.scheme == "https" &&
        uri.host == "open.spotify.com" && (uri.port == -1 || uri.port == 443) && uri.userInfo == null

    fun supported(): Boolean = listOf(
        WebViewFeature.MULTI_PROFILE,
        WebViewFeature.DOCUMENT_START_SCRIPT,
        WebViewFeature.WEB_MESSAGE_LISTENER,
    ).all(WebViewFeature::isFeatureSupported)

    /** Call on main, before loading any page. No shared-cookie fallback. */
    fun create(context: Context): WebView {
        check(supported()) { "Isolated Spotify WebView unavailable" }
        val view = WebView(context)
        try {
            WebViewCompat.setProfile(view, PROFILE)
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                javaScriptCanOpenWindowsAutomatically = false
            }
            WebViewCompat.getProfile(view).cookieManager.apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(view, false)
            }
            return view
        } catch (e: Exception) {
            view.destroy()
            throw e
        }
    }
}
