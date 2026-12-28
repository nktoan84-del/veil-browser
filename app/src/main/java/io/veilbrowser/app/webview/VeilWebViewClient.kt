package io.veilbrowser.app.webview

import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import io.veilbrowser.app.model.BrowserSettings
import io.veilbrowser.app.model.PendingExternalIntent
import io.veilbrowser.app.model.ShieldState
import io.veilbrowser.app.privacy.AdBlockEngine
import io.veilbrowser.app.privacy.AntiFingerprintScripts
import io.veilbrowser.app.privacy.ExternalIntentGuard
import io.veilbrowser.app.privacy.HttpsDecision
import io.veilbrowser.app.privacy.HttpsOnlyGuard
import io.veilbrowser.app.privacy.IntentGuardDecision
import io.veilbrowser.app.privacy.UrlSanitizer
import java.util.concurrent.ConcurrentHashMap

interface VeilWebViewCallbacks {
    fun getSettings(): BrowserSettings
    fun getShield(tabId: String): ShieldState
    fun onNavigationStarted(tabId: String, url: String, isSecure: Boolean, resetBlocked: Boolean)
    fun onNavigationFinished(tabId: String, url: String, title: String?, canGoBack: Boolean, canGoForward: Boolean)
    fun onResourceBlocked(tabId: String, host: String, rule: String)
    fun onHttpOnlyWarning(tabId: String, httpUrl: String)
    fun onExternalIntentRequested(tabId: String, pending: PendingExternalIntent)
    fun onSslBlocked(tabId: String, failingUrl: String)
}

/**
 * Security-first WebViewClient enforcing:
 * 1. Lock-free Ad/Tracker/Telemetry blocking in shouldInterceptRequest with true network abort
 * 2. Tracking URL parameter stripping & redirector unwrapping
 * 3. HTTPS-Only auto-upgrade with clear warning interstitial on upgrade failure
 * 4. External Intent confirmation guard & forced background ad-redirect blocking
 * 5. Strict TLS/SSL certificate rejection (never auto-proceeds)
 * 6. Anti-fingerprinting, dynamic ad-cleaner, and chunked cosmetic CSS injection
 */
class VeilWebViewClient(
    private val tabId: String,
    private val adBlockEngine: AdBlockEngine,
    private val callbacks: VeilWebViewCallbacks
) : WebViewClient() {

    @Volatile
    private var currentPageUrl: String? = null

    @Volatile
    private var lastStartedHost: String? = null

    // Tracks pending HTTPS-Only upgrade attempts: upgradedHttpsUrl -> originalHttpUrl
    private val pendingHttpsUpgrades = ConcurrentHashMap<String, String>()

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        val url = request.url?.toString() ?: return null

        // Track main-frame URL immediately on the IO thread BEFORE subresources fire
        if (request.isForMainFrame) {
            currentPageUrl = url
            return null
        }

        val shield = callbacks.getShield(tabId)
        if (!shield.adBlockEnabled) return null

        val effectivePageUrl = currentPageUrl
            ?: request.requestHeaders?.get("Referer")
            ?: request.requestHeaders?.get("referer")

        val decision = adBlockEngine.shouldBlock(
            requestUrl = url,
            pageUrl = effectivePageUrl,
            isMainFrame = false
        )
        if (decision.blocked) {
            val host = AdBlockEngine.extractHost(url) ?: url
            callbacks.onResourceBlocked(tabId, host, decision.matchedRule ?: "filter")
            return blockedNetworkResponse()
        }
        return null
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val rawUrl = request.url?.toString() ?: return true

        // 1. Inspect external / unsafe schemes first
        when (val intentDecision = ExternalIntentGuard.inspect(rawUrl)) {
            is IntentGuardDecision.BlockSilently -> return true
            is IntentGuardDecision.AskUser -> {
                callbacks.onExternalIntentRequested(tabId, intentDecision.pendingIntent)
                return true
            }
            IntentGuardDecision.AllowInWebView -> Unit
        }

        // 2. Block unprompted script-triggered redirects to ad/popunder domains
        val shield = callbacks.getShield(tabId)
        if (shield.adBlockEnabled && !request.hasGesture()) {
            val redirectDecision = adBlockEngine.shouldBlock(
                requestUrl = rawUrl,
                pageUrl = currentPageUrl,
                isMainFrame = false
            )
            if (redirectDecision.blocked) {
                val host = AdBlockEngine.extractHost(rawUrl) ?: rawUrl
                callbacks.onResourceBlocked(tabId, host, redirectDecision.matchedRule ?: "ad-redirect")
                return true
            }
        }

        // 3. Sanitize tracking parameters & unwrap click redirectors
        val sanitized = UrlSanitizer.sanitize(rawUrl)
        val cleanUrl = sanitized.url

        // 4. Enforce HTTPS-Only mode
        val settings = callbacks.getSettings()
        when (val httpsDecision = HttpsOnlyGuard.evaluate(cleanUrl, settings.httpsOnlyEnabled, shield.allowedHttpHosts)) {
            is HttpsDecision.Upgrade -> {
                pendingHttpsUpgrades[httpsDecision.upgradedUrl] = httpsDecision.originalHttpUrl
                WebViewFactory.loadUrlWithPrivacyHeaders(view, httpsDecision.upgradedUrl)
                return true
            }
            is HttpsDecision.WarnUser -> {
                callbacks.onHttpOnlyWarning(tabId, httpsDecision.httpUrl)
                return true
            }
            HttpsDecision.Allow -> Unit
        }

        // If tracking params were stripped or unwrapped, reload cleanly with privacy headers
        if (sanitized.removedParamsCount > 0 || sanitized.unwrappedRedirect) {
            WebViewFactory.loadUrlWithPrivacyHeaders(view, cleanUrl)
            return true
        }

        return false
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (url != null) {
            val newHost = AdBlockEngine.extractHost(url)
            val resetBlocked = lastStartedHost != null && newHost != lastStartedHost
            lastStartedHost = newHost
            currentPageUrl = url
            val isSecure = url.startsWith("https://", ignoreCase = true) ||
                url.startsWith("about:", ignoreCase = true)
            callbacks.onNavigationStarted(tabId, url, isSecure, resetBlocked)
        }
        injectHardeningAndCosmetics(view, url)
    }

    override fun onPageCommitVisible(view: WebView, url: String?) {
        super.onPageCommitVisible(view, url)
        injectHardeningAndCosmetics(view, url)
    }

    override fun onPageFinished(view: WebView, url: String?) {
        super.onPageFinished(view, url)
        if (url != null) {
            currentPageUrl = url
            pendingHttpsUpgrades.remove(url)
            callbacks.onNavigationFinished(
                tabId = tabId,
                url = url,
                title = view.title,
                canGoBack = view.canGoBack(),
                canGoForward = view.canGoForward()
            )
        }
        injectHardeningAndCosmetics(view, url)
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError
    ) {
        if (request.isForMainFrame) {
            val failingUrl = request.url?.toString()
            val originalHttp = failingUrl?.let { pendingHttpsUpgrades.remove(it) }
            if (originalHttp != null) {
                view.stopLoading()
                callbacks.onHttpOnlyWarning(tabId, originalHttp)
                return
            }
        }
        super.onReceivedError(view, request, error)
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        // Strict TLS: NEVER call handler.proceed() automatically.
        handler.cancel()
        val failingUrl = error.url
        val originalHttp = failingUrl?.let { pendingHttpsUpgrades.remove(it) }
        if (originalHttp != null) {
            callbacks.onHttpOnlyWarning(tabId, originalHttp)
        } else if (failingUrl != null) {
            callbacks.onSslBlocked(tabId, failingUrl)
        }
    }

    fun registerHttpsUpgradeAttempt(upgradedHttpsUrl: String, originalHttpUrl: String) {
        pendingHttpsUpgrades[upgradedHttpsUrl] = originalHttpUrl
    }

    private fun injectHardeningAndCosmetics(view: WebView, url: String?) {
        val settings = callbacks.getSettings()
        val shield = callbacks.getShield(tabId)
        if (!shield.javascriptEnabled) return

        if (settings.antiFingerprintEnabled) {
            view.evaluateJavascript(AntiFingerprintScripts.HARDENING_SCRIPT, null)
        }

        if (shield.adBlockEnabled) {
            view.evaluateJavascript(AntiFingerprintScripts.DYNAMIC_AD_CLEANER_SCRIPT, null)
            val host = url?.let { AdBlockEngine.extractHost(it) }
            val css = adBlockEngine.buildCosmeticCss(host)
            val script = AntiFingerprintScripts.buildCosmeticInjectionScript(css)
            if (script.isNotEmpty()) {
                view.evaluateJavascript(script, null)
            }
        }
    }

    companion object {
        /**
         * Returns a null-stream WebResourceResponse which causes Chromium Android WebView
         * to abort the request with a network error (net::ERR_FAILED).
         *
         * Unlike returning HTTP 200 OK, this properly triggers script/image onerror handlers,
         * rejects fetch()/XHR calls to ad/tracker servers, and prevents broken ad scripts
         * from reporting successful loads.
         */
        fun blockedNetworkResponse(): WebResourceResponse = WebResourceResponse(null, null, null)
    }
}
