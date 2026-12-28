package io.veilbrowser.app.ui

import android.app.Application
import android.webkit.WebView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.veilbrowser.app.VeilApplication
import io.veilbrowser.app.model.BlockedEvent
import io.veilbrowser.app.model.Bookmark
import io.veilbrowser.app.model.BrowserSettings
import io.veilbrowser.app.model.DownloadItem
import io.veilbrowser.app.model.PendingDownloadConfirm
import io.veilbrowser.app.model.PendingExternalIntent
import io.veilbrowser.app.model.ProxyConfig
import io.veilbrowser.app.model.SearchEngine
import io.veilbrowser.app.model.ShieldState
import io.veilbrowser.app.model.TabState
import io.veilbrowser.app.model.ThemeMode
import io.veilbrowser.app.network.ProxyManager
import io.veilbrowser.app.network.SafeDownloadManager
import io.veilbrowser.app.privacy.AdBlockEngine
import io.veilbrowser.app.privacy.FilterStats
import io.veilbrowser.app.privacy.HttpsDecision
import io.veilbrowser.app.privacy.HttpsOnlyGuard
import io.veilbrowser.app.privacy.UrlSanitizer
import io.veilbrowser.app.webview.VeilWebViewCallbacks
import io.veilbrowser.app.webview.WebViewFactory
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ActiveSheet {
    NONE,
    SHIELD,
    TABS,
    BOOKMARKS,
    DOWNLOADS,
    MENU
}

data class BrowserUiState(
    val tabs: List<TabState> = emptyList(),
    val activeTabId: String = "",
    val activeSheet: ActiveSheet = ActiveSheet.NONE,
    val showSettings: Boolean = false,
    val showFindInPage: Boolean = false,
    val findQuery: String = "",
    val pendingExternalIntent: PendingExternalIntent? = null,
    val pendingDownloadConfirm: PendingDownloadConfirm? = null,
    val filterStats: FilterStats = FilterStats(0, 0, 0, 0, 0),
    val isUpdatingFilters: Boolean = false,
    val proxyStatusMessage: String? = null
) {
    val activeTab: TabState
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull() ?: TabState()
}

class BrowserViewModel(application: Application) : AndroidViewModel(application), VeilWebViewCallbacks {

    private val app = application as VeilApplication
    val adBlockEngine: AdBlockEngine get() = app.adBlockEngine
    val webViewPool get() = app.webViewPool

    val settings: StateFlow<BrowserSettings> = app.settingsRepository.settings
    val bookmarks: StateFlow<List<Bookmark>> = app.bookmarksRepository.bookmarks
    val downloads: StateFlow<List<DownloadItem>> = app.downloadManager.downloads

    private val _uiState = MutableStateFlow(createInitialUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    init {
        viewModelScope.launch {
            // Wait briefly for initial local filter load or trigger refresh stats
            val stats = app.filterUpdater.loadLocalFilters()
            _uiState.update { it.copy(filterStats = stats) }
        }
        viewModelScope.launch {
            app.externalWipeEvents.collect {
                resetInMemorySession(showBanner = false)
            }
        }
    }

    private fun createInitialUiState(): BrowserUiState {
        val s = settings.value
        val firstTab = TabState(
            shield = ShieldState(
                adBlockEnabled = s.adBlockEnabledByDefault,
                javascriptEnabled = s.jsEnabledByDefault
            )
        )
        return BrowserUiState(
            tabs = listOf(firstTab),
            activeTabId = firstTab.id,
            filterStats = adBlockEngine.stats
        )
    }

    fun newTab(initialUrl: String? = null, switchToTab: Boolean = true): String {
        val s = settings.value
        val tab = TabState(
            shield = ShieldState(
                adBlockEnabled = s.adBlockEnabledByDefault,
                javascriptEnabled = s.jsEnabledByDefault
            )
        )
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs + tab,
                activeTabId = if (switchToTab) tab.id else state.activeTabId,
                activeSheet = ActiveSheet.NONE,
                showSettings = false
            )
        }
        if (!initialUrl.isNullOrBlank()) {
            navigateInTab(tab.id, initialUrl)
        }
        return tab.id
    }

    fun selectTab(tabId: String) {
        _uiState.update { it.copy(activeTabId = tabId, activeSheet = ActiveSheet.NONE, showFindInPage = false) }
    }

    fun closeTab(tabId: String) {
        webViewPool.destroyTab(tabId)
        _uiState.update { state ->
            val remaining = state.tabs.filterNot { it.id == tabId }
            if (remaining.isEmpty()) {
                val fresh = TabState(
                    shield = ShieldState(
                        adBlockEnabled = settings.value.adBlockEnabledByDefault,
                        javascriptEnabled = settings.value.jsEnabledByDefault
                    )
                )
                state.copy(tabs = listOf(fresh), activeTabId = fresh.id)
            } else {
                val nextActive = if (state.activeTabId == tabId) remaining.last().id else state.activeTabId
                state.copy(tabs = remaining, activeTabId = nextActive)
            }
        }
    }

    fun submitOmniboxInput(rawInput: String) {
        val resolved = UrlSanitizer.resolveOmniboxInput(
            rawInput = rawInput,
            searchTemplate = settings.value.activeSearchTemplate()
        )
        if (resolved.isBlank()) return
        navigateInTab(_uiState.value.activeTab.id, resolved)
    }

    fun openExternalUrlInNewTab(rawUrl: String) {
        val sanitized = UrlSanitizer.sanitize(rawUrl)
        if (sanitized.removedParamsCount > 0 || sanitized.unwrappedRedirect) {
            emitMessage("Stripped ${sanitized.removedParamsCount} tracking parameters")
        }
        val active = _uiState.value.activeTab
        if (active.isHome) {
            navigateInTab(active.id, sanitized.url)
        } else {
            newTab(initialUrl = sanitized.url, switchToTab = true)
        }
    }

    fun navigateInTab(tabId: String, rawUrl: String) {
        val sanitized = UrlSanitizer.sanitize(rawUrl)
        val cleanUrl = sanitized.url
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        val s = settings.value

        var urlToLoad = cleanUrl
        when (val decision = HttpsOnlyGuard.evaluate(cleanUrl, s.httpsOnlyEnabled, tab.shield.allowedHttpHosts)) {
            is HttpsDecision.Upgrade -> {
                urlToLoad = decision.upgradedUrl
                webViewPool.getClient(tabId)?.registerHttpsUpgradeAttempt(
                    upgradedHttpsUrl = decision.upgradedUrl,
                    originalHttpUrl = decision.originalHttpUrl
                )
            }
            is HttpsDecision.WarnUser -> {
                onHttpOnlyWarning(tabId, decision.httpUrl)
                return
            }
            HttpsDecision.Allow -> Unit
        }

        updateTab(tabId) {
            it.copy(
                url = urlToLoad,
                isLoading = true,
                progress = 10,
                pendingHttpWarningUrl = null,
                blockedCount = 0,
                recentBlocked = emptyList(),
                isSecureConnection = urlToLoad.startsWith("https://", ignoreCase = true)
            )
        }

        webViewPool.get(tabId)?.let { webView ->
            WebViewFactory.loadUrlWithPrivacyHeaders(webView, urlToLoad)
        }
    }

    fun loadIntoWebViewIfNeeded(tabId: String, webView: WebView) {
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (!tab.isHome && webView.url.isNullOrBlank()) {
            val s = settings.value
            if (s.httpsOnlyEnabled && tab.url.startsWith("https://", ignoreCase = true)) {
                val originalHttp = "http://" + tab.url.removePrefix("https://")
                webViewPool.getClient(tabId)?.registerHttpsUpgradeAttempt(tab.url, originalHttp)
            }
            WebViewFactory.loadUrlWithPrivacyHeaders(webView, tab.url)
        }
    }

    fun goBack(): Boolean {
        val tab = _uiState.value.activeTab
        val webView = webViewPool.get(tab.id)
        if (webView != null && webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return false
    }

    fun goForward() {
        val tab = _uiState.value.activeTab
        webViewPool.get(tab.id)?.let { if (it.canGoForward()) it.goForward() }
    }

    fun reloadOrStop() {
        val tab = _uiState.value.activeTab
        val webView = webViewPool.get(tab.id) ?: return
        if (tab.isLoading) {
            webView.stopLoading()
            updateTab(tab.id) { it.copy(isLoading = false) }
        } else if (!tab.isHome) {
            updateTab(tab.id) { it.copy(blockedCount = 0, recentBlocked = emptyList()) }
            webView.reload()
        }
    }

    // --- Per-session Shield controls ---

    fun toggleTabAdBlock(enabled: Boolean) {
        val tab = _uiState.value.activeTab
        val updatedShield = tab.shield.copy(adBlockEnabled = enabled)
        updateTab(tab.id) { it.copy(shield = updatedShield, blockedCount = 0, recentBlocked = emptyList()) }
        webViewPool.updateShield(tab.id, settings.value, updatedShield)
        webViewPool.get(tab.id)?.reload()
    }

    fun toggleTabJavaScript(enabled: Boolean) {
        val tab = _uiState.value.activeTab
        val updatedShield = tab.shield.copy(javascriptEnabled = enabled)
        updateTab(tab.id) { it.copy(shield = updatedShield) }
        webViewPool.updateShield(tab.id, settings.value, updatedShield)
        webViewPool.get(tab.id)?.reload()
    }

    fun toggleDesktopMode() {
        val tab = _uiState.value.activeTab
        val next = !tab.shield.desktopMode
        val updatedShield = tab.shield.copy(desktopMode = next)
        updateTab(tab.id) { it.copy(shield = updatedShield) }
        webViewPool.updateShield(tab.id, settings.value, updatedShield)
        webViewPool.get(tab.id)?.reload()
        _uiState.update { it.copy(activeSheet = ActiveSheet.NONE) }
    }

    fun proceedToHttpForSession(tabId: String, httpUrl: String) {
        val host = AdBlockEngine.extractHost(httpUrl) ?: return
        updateTab(tabId) {
            it.copy(
                shield = it.shield.copy(allowedHttpHosts = it.shield.allowedHttpHosts + host),
                pendingHttpWarningUrl = null,
                url = httpUrl,
                isSecureConnection = false,
                isLoading = true
            )
        }
        webViewPool.get(tabId)?.let { WebViewFactory.loadUrlWithPrivacyHeaders(it, httpUrl) }
    }

    fun dismissHttpWarning(tabId: String) {
        updateTab(tabId) { it.copy(pendingHttpWarningUrl = null, isLoading = false) }
    }

    // --- Ephemeral Wipe ---

    fun wipeSession() {
        app.sessionWiper.wipeAll()
        resetInMemorySession(showBanner = true)
    }

    private fun resetInMemorySession(showBanner: Boolean) {
        val s = settings.value
        val freshTab = TabState(
            shield = ShieldState(
                adBlockEnabled = s.adBlockEnabledByDefault,
                javascriptEnabled = s.jsEnabledByDefault
            )
        )
        _uiState.update {
            it.copy(
                tabs = listOf(freshTab),
                activeTabId = freshTab.id,
                activeSheet = ActiveSheet.NONE,
                showSettings = false,
                showFindInPage = false,
                findQuery = "",
                pendingExternalIntent = null,
                pendingDownloadConfirm = null
            )
        }
        if (showBanner) {
            emitMessage("Session wiped: tabs, cookies, cache, and history erased")
        }
    }

    // --- Bookmarks ---

    fun toggleCurrentBookmark() {
        val tab = _uiState.value.activeTab
        if (tab.isHome) return
        val added = app.bookmarksRepository.toggle(tab.title, tab.url)
        emitMessage(if (added) "Bookmark saved locally" else "Bookmark removed")
    }

    fun removeBookmark(id: String) {
        app.bookmarksRepository.remove(id)
    }

    fun isCurrentUrlBookmarked(): Boolean {
        val tab = _uiState.value.activeTab
        return !tab.isHome && app.bookmarksRepository.isBookmarked(tab.url)
    }

    // --- Downloads ---

    fun onDownloadRequested(
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long
    ) {
        val fileName = SafeDownloadManager.guessFileName(url, contentDisposition, mimeType)
        val isSensitive = SafeDownloadManager.isSensitiveDownload(fileName, mimeType)
        _uiState.update {
            it.copy(
                pendingDownloadConfirm = PendingDownloadConfirm(
                    url = url,
                    fileName = fileName,
                    mimeType = mimeType ?: "application/octet-stream",
                    contentLength = contentLength,
                    userAgent = userAgent.ifBlank { WebViewFactory.NORMALIZED_MOBILE_UA },
                    isSensitiveFile = isSensitive
                )
            )
        }
    }

    fun confirmPendingDownload() {
        val pending = _uiState.value.pendingDownloadConfirm ?: return
        _uiState.update { it.copy(pendingDownloadConfirm = null) }
        emitMessage("Downloading ${pending.fileName} to Downloads/Veil…")
        viewModelScope.launch {
            val result = app.downloadManager.startDownload(
                url = pending.url,
                fileName = pending.fileName,
                mimeType = pending.mimeType,
                userAgent = pending.userAgent
            )
            if (result.errorMessage != null) {
                emitMessage("Download failed: ${result.errorMessage}")
            } else {
                emitMessage("Saved ${result.fileName} to Downloads/Veil")
            }
        }
    }

    fun dismissPendingDownload() {
        _uiState.update { it.copy(pendingDownloadConfirm = null) }
    }

    // --- External Intent Guard ---

    fun dismissExternalIntent() {
        _uiState.update { it.copy(pendingExternalIntent = null) }
    }

    fun openExternalIntentFallbackUrl() {
        val fallback = _uiState.value.pendingExternalIntent?.fallbackWebUrl
        _uiState.update { it.copy(pendingExternalIntent = null) }
        if (!fallback.isNullOrBlank()) {
            navigateInTab(_uiState.value.activeTab.id, fallback)
        }
    }

    // --- Find in Page ---

    fun setFindInPageVisible(visible: Boolean) {
        if (!visible) {
            webViewPool.get(_uiState.value.activeTab.id)?.clearMatches()
        }
        _uiState.update {
            it.copy(
                showFindInPage = visible,
                findQuery = if (visible) it.findQuery else "",
                activeSheet = ActiveSheet.NONE
            )
        }
    }

    fun updateFindQuery(query: String) {
        _uiState.update { it.copy(findQuery = query) }
        val webView = webViewPool.get(_uiState.value.activeTab.id) ?: return
        if (query.isEmpty()) {
            webView.clearMatches()
        } else {
            webView.findAllAsync(query)
        }
    }

    fun findNext(forward: Boolean) {
        webViewPool.get(_uiState.value.activeTab.id)?.findNext(forward)
    }

    // --- Sheets & Settings Navigation ---

    fun openSheet(sheet: ActiveSheet) {
        _uiState.update { it.copy(activeSheet = sheet) }
    }

    fun closeSheet() {
        _uiState.update { it.copy(activeSheet = ActiveSheet.NONE) }
    }

    fun openSettings() {
        _uiState.update { it.copy(showSettings = true, activeSheet = ActiveSheet.NONE) }
    }

    fun closeSettings() {
        _uiState.update { it.copy(showSettings = false) }
    }

    // --- Settings Updates ---

    fun updateSearchEngine(engine: SearchEngine) {
        app.settingsRepository.update { it.copy(searchEngine = engine) }
    }

    fun updateCustomSearchTemplate(template: String) {
        app.settingsRepository.update { it.copy(customSearchTemplate = template) }
    }

    fun updateThemeMode(mode: ThemeMode) {
        app.settingsRepository.update { it.copy(themeMode = mode) }
    }

    fun updateForceWebDark(enabled: Boolean) {
        val next = app.settingsRepository.update { it.copy(forceWebDark = enabled) }
        refreshAllWebViewSettings(next)
    }

    fun updateFlagSecure(enabled: Boolean) {
        app.settingsRepository.update { it.copy(flagSecureEnabled = enabled) }
    }

    fun updateHttpsOnly(enabled: Boolean) {
        app.settingsRepository.update { it.copy(httpsOnlyEnabled = enabled) }
    }

    fun updateAntiFingerprint(enabled: Boolean) {
        app.settingsRepository.update { it.copy(antiFingerprintEnabled = enabled) }
    }

    fun updateAutoUpdateFiltersWifi(enabled: Boolean) {
        app.settingsRepository.update { it.copy(autoUpdateFiltersWifi = enabled) }
    }

    fun updateProxyConfig(config: ProxyConfig) {
        app.settingsRepository.update { it.copy(proxyConfig = config) }
        ProxyManager.apply(config) { result ->
            _uiState.update { it.copy(proxyStatusMessage = result.message) }
            emitMessage(result.message)
        }
    }

    fun updateFiltersNow() {
        if (_uiState.value.isUpdatingFilters) return
        _uiState.update { it.copy(isUpdatingFilters = true) }
        viewModelScope.launch {
            val result = app.filterUpdater.updateFromCommunitySources(requireWifi = false)
            if (result.success) {
                app.settingsRepository.update { it.copy(lastFilterUpdateEpochMs = System.currentTimeMillis()) }
            }
            _uiState.update {
                it.copy(
                    isUpdatingFilters = false,
                    filterStats = adBlockEngine.stats
                )
            }
            emitMessage(result.message)
        }
    }

    private fun refreshAllWebViewSettings(s: BrowserSettings) {
        val shieldsById = _uiState.value.tabs.associate { it.id to it.shield }
        webViewPool.updateAllSettings(s) { tabId -> shieldsById[tabId] ?: ShieldState() }
    }

    // --- VeilWebViewCallbacks ---

    override fun getSettings(): BrowserSettings = settings.value

    override fun getShield(tabId: String): ShieldState {
        return _uiState.value.tabs.firstOrNull { it.id == tabId }?.shield
            ?: ShieldState(
                adBlockEnabled = settings.value.adBlockEnabledByDefault,
                javascriptEnabled = settings.value.jsEnabledByDefault
            )
    }

    override fun onNavigationStarted(tabId: String, url: String, isSecure: Boolean, resetBlocked: Boolean) {
        updateTab(tabId) {
            it.copy(
                url = url,
                isLoading = true,
                isSecureConnection = isSecure,
                pendingHttpWarningUrl = null,
                blockedCount = if (resetBlocked) 0 else it.blockedCount,
                recentBlocked = if (resetBlocked) emptyList() else it.recentBlocked
            )
        }
    }

    override fun onNavigationFinished(
        tabId: String,
        url: String,
        title: String?,
        canGoBack: Boolean,
        canGoForward: Boolean
    ) {
        updateTab(tabId) {
            it.copy(
                url = url,
                title = title?.takeIf { t -> t.isNotBlank() } ?: (AdBlockEngine.extractHost(url) ?: url),
                isLoading = false,
                progress = 100,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
                isSecureConnection = url.startsWith("https://", ignoreCase = true)
            )
        }
    }

    override fun onResourceBlocked(tabId: String, host: String, rule: String) {
        updateTab(tabId) { tab ->
            val updatedList = (listOf(BlockedEvent(host = host, rule = rule)) + tab.recentBlocked).take(40)
            tab.copy(
                blockedCount = tab.blockedCount + 1,
                recentBlocked = updatedList
            )
        }
    }

    override fun onHttpOnlyWarning(tabId: String, httpUrl: String) {
        updateTab(tabId) {
            it.copy(
                pendingHttpWarningUrl = httpUrl,
                isLoading = false,
                isSecureConnection = false
            )
        }
    }

    override fun onExternalIntentRequested(tabId: String, pending: PendingExternalIntent) {
        _uiState.update { it.copy(pendingExternalIntent = pending) }
    }

    override fun onSslBlocked(tabId: String, failingUrl: String) {
        emitMessage("Blocked untrusted TLS/SSL certificate for ${AdBlockEngine.extractHost(failingUrl) ?: failingUrl}")
    }

    fun onChromeProgressChanged(tabId: String, progress: Int) {
        updateTab(tabId) { it.copy(progress = progress, isLoading = progress < 100) }
    }

    fun onChromeTitleChanged(tabId: String, title: String) {
        updateTab(tabId) { it.copy(title = title) }
    }

    private fun updateTab(tabId: String, transform: (TabState) -> TabState) {
        _uiState.update { state ->
            state.copy(tabs = state.tabs.map { if (it.id == tabId) transform(it) else it })
        }
    }

    private fun emitMessage(message: String) {
        _snackbarMessages.tryEmit(message)
    }
}
