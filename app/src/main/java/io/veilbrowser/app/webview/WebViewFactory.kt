package io.veilbrowser.app.webview

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import io.veilbrowser.app.model.BrowserSettings
import io.veilbrowser.app.model.ShieldState

/**
 * Creates privacy-hardened Android System WebView instances.
 */
object WebViewFactory {

    // Generic mobile Chrome UA without device model/build fingerprint entropy
    const val NORMALIZED_MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    const val NORMALIZED_DESKTOP_UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    val PRIVACY_HEADERS: Map<String, String> = mapOf(
        "Sec-GPC" to "1",
        "DNT" to "1"
    )

    @SuppressLint("SetJavaScriptEnabled")
    fun create(
        context: Context,
        settings: BrowserSettings,
        shield: ShieldState
    ): WebView {
        val webView = WebView(context)
        applyHardening(webView, settings, shield)
        return webView
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun applyHardening(
        webView: WebView,
        browserSettings: BrowserSettings,
        shield: ShieldState
    ) {
        val ws = webView.settings

        // Core security lockdown
        ws.allowFileAccess = false
        ws.allowContentAccess = false
        @Suppress("DEPRECATION")
        ws.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        ws.allowUniversalAccessFromFileURLs = false
        ws.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        ws.setGeolocationEnabled(false)
        ws.databaseEnabled = false
        ws.domStorageEnabled = true // Cleared thoroughly on session wipe
        ws.cacheMode = WebSettings.LOAD_DEFAULT // Cleared thoroughly on session wipe
        ws.javaScriptCanOpenWindowsAutomatically = false
        ws.setSupportMultipleWindows(false)
        ws.mediaPlaybackRequiresUserGesture = true
        @Suppress("DEPRECATION")
        ws.saveFormData = false

        // Disable Google Safe Browsing telemetry
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ws.safeBrowsingEnabled = false
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(ws, false)
        }

        // Disable predictive/autofill-style features & zoom ergonomics
        ws.builtInZoomControls = true
        ws.displayZoomControls = false
        ws.useWideViewPort = true
        ws.loadWithOverviewMode = true

        // Per-session shield controls
        ws.javaScriptEnabled = shield.javascriptEnabled
        ws.userAgentString = if (shield.desktopMode) NORMALIZED_DESKTOP_UA else NORMALIZED_MOBILE_UA

        // Block 3rd-party cookies strictly; allow 1st-party cookies in-session only (wiped on exit)
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, false)

        // Algorithmic dark mode for web content on Android 13+ / WebView feature
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(ws, browserSettings.forceWebDark)
        }

        // Disable WebView debugging in release builds
        WebView.setWebContentsDebuggingEnabled(false)
    }

    fun loadUrlWithPrivacyHeaders(webView: WebView, url: String) {
        webView.loadUrl(url, PRIVACY_HEADERS)
    }
}
