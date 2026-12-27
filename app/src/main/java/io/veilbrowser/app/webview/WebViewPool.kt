package io.veilbrowser.app.webview

import android.content.Context
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.WebView
import io.veilbrowser.app.model.BrowserSettings
import io.veilbrowser.app.model.ShieldState
import io.veilbrowser.app.privacy.AdBlockEngine
import java.util.concurrent.ConcurrentHashMap

/**
 * Maintains live hardened WebView instances keyed by tab ID.
 * Ensures clean detachment from Compose AndroidView and complete memory/cache teardown on close/wipe.
 */
class WebViewPool(
    private val adBlockEngine: AdBlockEngine
) {
    private data class Entry(
        val webView: WebView,
        val client: VeilWebViewClient
    )

    private val entries = ConcurrentHashMap<String, Entry>()

    fun getOrCreate(
        tabId: String,
        context: Context,
        settings: BrowserSettings,
        shield: ShieldState,
        webViewCallbacks: VeilWebViewCallbacks,
        chromeCallbacks: VeilChromeCallbacks,
        downloadListener: DownloadListener
    ): WebView {
        entries[tabId]?.let { existing ->
            detachFromParent(existing.webView)
            return existing.webView
        }

        val webView = WebViewFactory.create(context, settings, shield)
        val client = VeilWebViewClient(tabId, adBlockEngine, webViewCallbacks)
        webView.webViewClient = client
        webView.webChromeClient = VeilWebChromeClient(tabId, chromeCallbacks)
        webView.setDownloadListener(downloadListener)

        entries[tabId] = Entry(webView, client)
        return webView
    }

    fun get(tabId: String): WebView? = entries[tabId]?.webView

    fun getClient(tabId: String): VeilWebViewClient? = entries[tabId]?.client

    fun updateShield(tabId: String, settings: BrowserSettings, shield: ShieldState) {
        entries[tabId]?.webView?.let { WebViewFactory.applyHardening(it, settings, shield) }
    }

    fun updateAllSettings(settings: BrowserSettings, shieldProvider: (String) -> ShieldState) {
        entries.forEach { (tabId, entry) ->
            WebViewFactory.applyHardening(entry.webView, settings, shieldProvider(tabId))
        }
    }

    fun destroyTab(tabId: String) {
        entries.remove(tabId)?.webView?.let { teardownWebView(it) }
    }

    fun destroyAll() {
        val all = entries.values.toList()
        entries.clear()
        all.forEach { teardownWebView(it.webView) }
    }

    fun detachFromParent(webView: WebView) {
        (webView.parent as? ViewGroup)?.removeView(webView)
    }

    private fun teardownWebView(webView: WebView) {
        runCatching {
            detachFromParent(webView)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.clearHistory()
            webView.clearCache(true)
            webView.clearFormData()
            webView.removeAllViews()
            webView.destroy()
        }
    }
}
