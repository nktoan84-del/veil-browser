package io.veilbrowser.app.model

import java.util.UUID

enum class SearchEngine(
    val displayName: String,
    val queryTemplate: String
) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    STARTPAGE("Startpage", "https://www.startpage.com/sp/search?query=%s"),
    BRAVE("Brave Search", "https://search.brave.com/search?q=%s"),
    SEARXNG("SearXNG (Public)", "https://searx.be/search?q=%s"),
    CUSTOM("Custom", "https://duckduckgo.com/?q=%s")
}

enum class ThemeMode(val displayName: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light")
}

enum class ProxyMode(val displayName: String) {
    DIRECT("Direct (System)"),
    ORBOT_SOCKS("Orbot / Tor (SOCKS5 127.0.0.1:9050)"),
    ORBOT_HTTP("Orbot / Tor (HTTP 127.0.0.1:8118)"),
    CUSTOM("Custom Proxy")
}

data class ProxyConfig(
    val mode: ProxyMode = ProxyMode.DIRECT,
    val customScheme: String = "socks5",
    val customHost: String = "127.0.0.1",
    val customPort: Int = 9050
) {
    fun toProxyRuleUrl(): String? = when (mode) {
        ProxyMode.DIRECT -> null
        ProxyMode.ORBOT_SOCKS -> "socks5://127.0.0.1:9050"
        ProxyMode.ORBOT_HTTP -> "http://127.0.0.1:8118"
        ProxyMode.CUSTOM -> {
            val host = customHost.trim()
            if (host.isEmpty() || customPort !in 1..65535) null
            else "${customScheme.lowercase()}://$host:$customPort"
        }
    }
}

data class BrowserSettings(
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val customSearchTemplate: String = "https://duckduckgo.com/?q=%s",
    val themeMode: ThemeMode = ThemeMode.DARK,
    val forceWebDark: Boolean = true,
    val flagSecureEnabled: Boolean = true,
    val httpsOnlyEnabled: Boolean = true,
    val adBlockEnabledByDefault: Boolean = true,
    val jsEnabledByDefault: Boolean = true,
    val antiFingerprintEnabled: Boolean = true,
    val autoUpdateFiltersWifi: Boolean = false,
    val lastFilterUpdateEpochMs: Long = 0L,
    val proxyConfig: ProxyConfig = ProxyConfig()
) {
    fun activeSearchTemplate(): String =
        if (searchEngine == SearchEngine.CUSTOM && customSearchTemplate.isNotBlank()) {
            customSearchTemplate.trim()
        } else {
            searchEngine.queryTemplate
        }
}

/**
 * Per-tab, per-session privacy shield overrides. Reset completely on app wipe/exit.
 */
data class ShieldState(
    val adBlockEnabled: Boolean = true,
    val javascriptEnabled: Boolean = true,
    val desktopMode: Boolean = false,
    val allowedHttpHosts: Set<String> = emptySet()
)

data class BlockedEvent(
    val host: String,
    val rule: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class TabState(
    val id: String = UUID.randomUUID().toString(),
    val url: String = "",
    val title: String = "New Private Tab",
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isSecureConnection: Boolean = true,
    val blockedCount: Int = 0,
    val recentBlocked: List<BlockedEvent> = emptyList(),
    val shield: ShieldState = ShieldState(),
    val pendingHttpWarningUrl: String? = null
) {
    val isHome: Boolean
        get() = url.isBlank() || url == "about:blank"
}

data class Bookmark(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val url: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

enum class DownloadStatus {
    IN_PROGRESS,
    COMPLETED,
    FAILED
}

data class DownloadItem(
    val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    val url: String,
    val mimeType: String,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val status: DownloadStatus = DownloadStatus.IN_PROGRESS,
    val contentUri: String? = null,
    val errorMessage: String? = null
)

data class PendingExternalIntent(
    val rawUrl: String,
    val scheme: String,
    val displayTarget: String,
    val fallbackWebUrl: String? = null
)

data class PendingDownloadConfirm(
    val url: String,
    val fileName: String,
    val mimeType: String,
    val contentLength: Long,
    val userAgent: String,
    val isSensitiveFile: Boolean
)
