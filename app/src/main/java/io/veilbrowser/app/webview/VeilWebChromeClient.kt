package io.veilbrowser.app.webview

import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

interface VeilChromeCallbacks {
    fun onProgressChanged(tabId: String, progress: Int)
    fun onTitleChanged(tabId: String, title: String)
    fun onShowFileChooser(
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: WebChromeClient.FileChooserParams
    ): Boolean
}

/**
 * Privacy-hardened WebChromeClient.
 * Denies geolocation, camera, microphone, MIDI, and protected media permissions by default.
 */
class VeilWebChromeClient(
    private val tabId: String,
    private val callbacks: VeilChromeCallbacks
) : WebChromeClient() {

    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        callbacks.onProgressChanged(tabId, newProgress)
    }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        if (!title.isNullOrBlank()) {
            callbacks.onTitleChanged(tabId, title)
        }
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback?
    ) {
        // Deny geolocation by default to prevent location tracking
        callback?.invoke(origin, false, false)
    }

    override fun onPermissionRequest(request: PermissionRequest?) {
        // Deny camera, microphone, protected media ID, and sensor access by default
        request?.deny()
    }

    override fun onShowFileChooser(
        webView: WebView?,
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: FileChooserParams?
    ): Boolean {
        if (filePathCallback == null || fileChooserParams == null) return false
        return callbacks.onShowFileChooser(filePathCallback, fileChooserParams)
    }
}
