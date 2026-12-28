package io.veilbrowser.app.privacy

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebViewDatabase
import io.veilbrowser.app.network.SafeDownloadManager
import io.veilbrowser.app.webview.WebViewPool
import java.io.File

/**
 * Performs a thorough ephemeral session wipe.
 *
 * Erases:
 * - All live WebViews, history, and in-memory tab states
 * - Cookies, WebStorage (localStorage, IndexedDB, Cache API, Service Workers)
 * - WebView form data & HTTP auth credentials
 * - App cache directories and WebView profile cache/storage files
 * - Ephemeral in-session download list (keeps saved user files in Downloads/)
 *
 * Preserves:
 * - Local Bookmarks (filesDir/bookmarks.json)
 * - Local Settings (filesDir/settings.json)
 * - Local Filter Lists (filesDir/filters/)
 */
class SessionWiper(
    private val context: Context,
    private val webViewPool: WebViewPool,
    private val downloadManager: SafeDownloadManager
) {
    fun wipeAll() {
        // 1. Destroy all live WebView instances first so locks on cookies/cache are released
        runCatching { webViewPool.destroyAll() }

        // 2. Clear Cookies
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeSessionCookies(null)
            cm.removeAllCookies(null)
            cm.flush()
        }

        // 3. Clear WebStorage (localStorage, IndexedDB, ServiceWorker caches)
        runCatching {
            WebStorage.getInstance().deleteAllData()
        }

        // 4. Clear WebView database (form data, HTTP auth)
        runCatching {
            val db = WebViewDatabase.getInstance(context)
            @Suppress("DEPRECATION")
            db.clearFormData()
            db.clearHttpAuthUsernamePassword()
        }

        // 5. Clear ephemeral download list (user files in MediaStore Downloads remain intact)
        downloadManager.clearSessionHistory()

        // 6. Delete caches and WebView profile browsing artifacts without touching filesDir
        deleteDirectoryContents(context.cacheDir)
        deleteDirectoryContents(context.codeCacheDir)
        context.externalCacheDir?.let { deleteDirectoryContents(it) }
        purgeWebViewProfileArtifacts(context.dataDir)
    }

    private fun purgeWebViewProfileArtifacts(dataDir: File) {
        val webViewDir = File(dataDir, "app_webview")
        if (!webViewDir.exists()) return

        val targets = listOf(
            "Cache",
            "Code Cache",
            "GPUCache",
            "Default/Cache",
            "Default/Code Cache",
            "Default/GPUCache",
            "Default/Local Storage",
            "Default/Session Storage",
            "Default/IndexedDB",
            "Default/Service Worker",
            "Default/Shared Dictionary",
            "Default/Cookies",
            "Default/Cookies-journal",
            "Default/Web Data",
            "Default/Web Data-journal",
            "Default/Network Persistent State",
            "Default/TransportSecurity"
        )
        targets.forEach { rel ->
            val target = File(webViewDir, rel)
            if (target.exists()) {
                runCatching { target.deleteRecursively() }
            }
        }
    }

    private fun deleteDirectoryContents(dir: File?) {
        if (dir == null || !dir.exists() || !dir.isDirectory) return
        dir.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
    }
}
