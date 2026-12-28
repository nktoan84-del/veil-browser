package io.veilbrowser.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.DownloadListener
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.veilbrowser.app.model.PendingExternalIntent
import io.veilbrowser.app.model.TabState
import io.veilbrowser.app.privacy.AdBlockEngine
import io.veilbrowser.app.service.SessionLifecycleService
import io.veilbrowser.app.ui.components.BookmarksBottomSheet
import io.veilbrowser.app.ui.components.DownloadConfirmDialog
import io.veilbrowser.app.ui.components.DownloadsBottomSheet
import io.veilbrowser.app.ui.components.ExternalIntentConfirmDialog
import io.veilbrowser.app.ui.components.HomeLandingView
import io.veilbrowser.app.ui.components.HttpOnlyWarningOverlay
import io.veilbrowser.app.ui.components.IncognitoUrlInput
import io.veilbrowser.app.ui.components.QuickMenuBottomSheet
import io.veilbrowser.app.ui.components.SettingsScreen
import io.veilbrowser.app.ui.components.ShieldBottomSheet
import io.veilbrowser.app.ui.components.TabsBottomSheet
import io.veilbrowser.app.ui.components.VeilIcons
import io.veilbrowser.app.ui.theme.VeilAmber
import io.veilbrowser.app.ui.theme.VeilEmerald
import io.veilbrowser.app.ui.theme.VeilRose
import io.veilbrowser.app.ui.theme.VeilTheme
import io.veilbrowser.app.webview.VeilChromeCallbacks

class MainActivity : ComponentActivity() {

    private val viewModel: BrowserViewModel by viewModels()

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var fullscreenContainer: FrameLayout? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback
        filePathCallback = null
        if (callback == null) return@registerForActivityResult
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        callback.onReceiveValue(uris)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            SessionLifecycleService.startWatching(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        applyFlagSecure(viewModel.settings.value.flagSecureEnabled)
        handleIncomingIntent(intent)
        ensureSessionWatcherStarted()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (fullscreenContainer != null) {
                    exitFullscreen()
                    return
                }
                val state = viewModel.uiState.value
                when {
                    state.showSettings -> viewModel.closeSettings()
                    state.activeSheet != ActiveSheet.NONE -> viewModel.closeSheet()
                    state.showFindInPage -> viewModel.setFindInPageVisible(false)
                    viewModel.goBack() -> Unit
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        setContent {
            val settings by viewModel.settings.collectAsState()
            val uiState by viewModel.uiState.collectAsState()
            val bookmarks by viewModel.bookmarks.collectAsState()
            val downloads by viewModel.downloads.collectAsState()

            LaunchedEffect(settings.flagSecureEnabled) {
                applyFlagSecure(settings.flagSecureEnabled)
            }

            VeilTheme(themeMode = settings.themeMode) {
                if (uiState.showSettings) {
                    SettingsScreen(
                        settings = settings,
                        filterStats = uiState.filterStats,
                        isUpdatingFilters = uiState.isUpdatingFilters,
                        proxyStatusMessage = uiState.proxyStatusMessage,
                        onBack = { viewModel.closeSettings() },
                        onSelectSearchEngine = viewModel::updateSearchEngine,
                        onCustomSearchTemplateChange = viewModel::updateCustomSearchTemplate,
                        onSelectThemeMode = viewModel::updateThemeMode,
                        onForceWebDarkChange = viewModel::updateForceWebDark,
                        onFlagSecureChange = viewModel::updateFlagSecure,
                        onHttpsOnlyChange = viewModel::updateHttpsOnly,
                        onAntiFingerprintChange = viewModel::updateAntiFingerprint,
                        onAutoUpdateWifiChange = viewModel::updateAutoUpdateFiltersWifi,
                        onUpdateFiltersNow = viewModel::updateFiltersNow,
                        onUpdateProxyConfig = viewModel::updateProxyConfig
                    )
                } else {
                    BrowserRootScreen(
                        uiState = uiState,
                        settings = settings,
                        bookmarks = bookmarks,
                        downloads = downloads,
                        viewModel = viewModel,
                        chromeCallbacks = chromeCallbacks,
                        downloadListener = downloadListener,
                        onLaunchExternalIntent = ::launchExternalIntentSafely
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val url = intent.dataString
                if (!url.isNullOrBlank()) {
                    viewModel.openExternalUrlInNewTab(url)
                }
            }
            Intent.ACTION_WEB_SEARCH -> {
                val query = intent.getStringExtra("query")
                if (!query.isNullOrBlank()) {
                    viewModel.submitOmniboxInput(query)
                }
            }
        }
    }

    private fun ensureSessionWatcherStarted() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                SessionLifecycleService.startWatching(this)
            } else {
                // Start service anyway for onTaskRemoved auto-wipe; request optional notification permission once
                SessionLifecycleService.startWatching(this)
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            SessionLifecycleService.startWatching(this)
        }
    }

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun launchExternalIntentSafely(pending: PendingExternalIntent) {
        runCatching {
            val intent = if (pending.scheme == "intent") {
                Intent.parseUri(pending.rawUrl, Intent.URI_INTENT_SCHEME).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                }
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(pending.rawUrl))
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }
    }

    override fun onDestroy() {
        exitFullscreen()
        super.onDestroy()
    }

    private fun enterFullscreen(customView: View, callback: WebChromeClient.CustomViewCallback) {
        if (fullscreenContainer != null) {
            exitFullscreen()
        }

        fullscreenCallback = callback
        (customView.parent as? ViewGroup)?.removeView(customView)

        val container = FrameLayout(this).apply {
            setBackgroundColor(AndroidColor.BLACK)
            keepScreenOn = true
            addView(
                customView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }

        val decor = window.decorView as ViewGroup
        decor.addView(
            container,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        fullscreenContainer = container

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, decor).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun exitFullscreen() {
        val container = fullscreenContainer
        val callback = fullscreenCallback
        fullscreenContainer = null
        fullscreenCallback = null

        if (container != null) {
            runCatching {
                container.removeAllViews()
                (window.decorView as? ViewGroup)?.removeView(container)
            }
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            WindowInsetsControllerCompat(window, window.decorView).show(
                WindowInsetsCompat.Type.systemBars()
            )
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }

        runCatching { callback?.onCustomViewHidden() }
    }

    private val chromeCallbacks = object : VeilChromeCallbacks {
        override fun onProgressChanged(tabId: String, progress: Int) {
            viewModel.onChromeProgressChanged(tabId, progress)
        }

        override fun onTitleChanged(tabId: String, title: String) {
            viewModel.onChromeTitleChanged(tabId, title)
        }

        override fun onShowFileChooser(
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: WebChromeClient.FileChooserParams
        ): Boolean {
            this@MainActivity.filePathCallback?.onReceiveValue(null)
            this@MainActivity.filePathCallback = filePathCallback
            return try {
                fileChooserLauncher.launch(fileChooserParams.createIntent())
                true
            } catch (_: Exception) {
                this@MainActivity.filePathCallback = null
                false
            }
        }

        override fun onEnterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
            runOnUiThread { enterFullscreen(view, callback) }
        }

        override fun onExitFullscreen() {
            runOnUiThread { exitFullscreen() }
        }
    }

    private val downloadListener = DownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
        viewModel.onDownloadRequested(
            url = url,
            userAgent = userAgent,
            contentDisposition = contentDisposition,
            mimeType = mimetype,
            contentLength = contentLength
        )
    }
}

@Composable
private fun BrowserRootScreen(
    uiState: BrowserUiState,
    settings: io.veilbrowser.app.model.BrowserSettings,
    bookmarks: List<io.veilbrowser.app.model.Bookmark>,
    downloads: List<io.veilbrowser.app.model.DownloadItem>,
    viewModel: BrowserViewModel,
    chromeCallbacks: VeilChromeCallbacks,
    downloadListener: DownloadListener,
    onLaunchExternalIntent: (PendingExternalIntent) -> Unit
) {
    val activeTab = uiState.activeTab
    val snackbarHostState = remember { SnackbarHostState() }
    var isEditingUrl by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Close omnibox editor when switching tabs
    LaunchedEffect(activeTab.id) {
        isEditingUrl = false
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (activeTab.isLoading && activeTab.progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { activeTab.progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                }
                if (uiState.showFindInPage) {
                    FindInPageStrip(
                        query = uiState.findQuery,
                        onQueryChange = viewModel::updateFindQuery,
                        onPrev = { viewModel.findNext(false) },
                        onNext = { viewModel.findNext(true) },
                        onClose = { viewModel.setFindInPageVisible(false) }
                    )
                }
                OneHandedBottomBar(
                    tab = activeTab,
                    tabCount = uiState.tabs.size,
                    searchEngineName = settings.searchEngine.displayName,
                    isEditingUrl = isEditingUrl,
                    onStartEditingUrl = { isEditingUrl = true },
                    onCancelEditingUrl = { isEditingUrl = false },
                    onSubmitUrl = { input ->
                        isEditingUrl = false
                        viewModel.submitOmniboxInput(input)
                    },
                    onOpenShield = { viewModel.openSheet(ActiveSheet.SHIELD) },
                    onOpenTabs = { viewModel.openSheet(ActiveSheet.TABS) },
                    onWipeSession = { viewModel.wipeSession() },
                    onOpenMenu = { viewModel.openSheet(ActiveSheet.MENU) }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                activeTab.pendingHttpWarningUrl != null -> {
                    HttpOnlyWarningOverlay(
                        httpUrl = activeTab.pendingHttpWarningUrl,
                        onGoBack = { viewModel.dismissHttpWarning(activeTab.id) },
                        onProceedForSession = {
                            viewModel.proceedToHttpForSession(activeTab.id, activeTab.pendingHttpWarningUrl)
                        }
                    )
                }
                activeTab.isHome -> {
                    HomeLandingView(
                        settings = settings,
                        filterStats = uiState.filterStats,
                        bookmarks = bookmarks,
                        onSearchBarClick = { isEditingUrl = true },
                        onBookmarkClick = { bookmark ->
                            viewModel.navigateInTab(activeTab.id, bookmark.url)
                        }
                    )
                }
                else -> {
                    key(activeTab.id) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { context ->
                                viewModel.webViewPool.getOrCreate(
                                    tabId = activeTab.id,
                                    context = context,
                                    settings = settings,
                                    shield = activeTab.shield,
                                    webViewCallbacks = viewModel,
                                    chromeCallbacks = chromeCallbacks,
                                    downloadListener = downloadListener
                                ).also { webView ->
                                    viewModel.loadIntoWebViewIfNeeded(activeTab.id, webView)
                                }
                            },
                            update = { webView ->
                                viewModel.loadIntoWebViewIfNeeded(activeTab.id, webView)
                            }
                        )
                    }
                }
            }
        }
    }

    // Bottom sheets
    when (uiState.activeSheet) {
        ActiveSheet.SHIELD -> ShieldBottomSheet(
            tab = activeTab,
            onDismiss = viewModel::closeSheet,
            onToggleAdBlock = viewModel::toggleTabAdBlock,
            onToggleJavaScript = viewModel::toggleTabJavaScript
        )
        ActiveSheet.TABS -> TabsBottomSheet(
            tabs = uiState.tabs,
            activeTabId = activeTab.id,
            onDismiss = viewModel::closeSheet,
            onSelectTab = viewModel::selectTab,
            onCloseTab = viewModel::closeTab,
            onNewTab = { viewModel.newTab() },
            onWipeAll = viewModel::wipeSession
        )
        ActiveSheet.BOOKMARKS -> BookmarksBottomSheet(
            bookmarks = bookmarks,
            onDismiss = viewModel::closeSheet,
            onOpenBookmark = { bookmark ->
                viewModel.closeSheet()
                viewModel.navigateInTab(activeTab.id, bookmark.url)
            },
            onDeleteBookmark = viewModel::removeBookmark
        )
        ActiveSheet.DOWNLOADS -> DownloadsBottomSheet(
            downloads = downloads,
            onDismiss = viewModel::closeSheet
        )
        ActiveSheet.MENU -> QuickMenuBottomSheet(
            tab = activeTab,
            isBookmarked = viewModel.isCurrentUrlBookmarked(),
            onDismiss = viewModel::closeSheet,
            onBack = { viewModel.goBack() },
            onForward = viewModel::goForward,
            onReload = viewModel::reloadOrStop,
            onToggleBookmark = viewModel::toggleCurrentBookmark,
            onOpenBookmarks = { viewModel.openSheet(ActiveSheet.BOOKMARKS) },
            onOpenDownloads = { viewModel.openSheet(ActiveSheet.DOWNLOADS) },
            onFindInPage = { viewModel.setFindInPageVisible(true) },
            onToggleDesktop = viewModel::toggleDesktopMode,
            onOpenSettings = viewModel::openSettings,
            onWipeSession = viewModel::wipeSession
        )
        ActiveSheet.NONE -> Unit
    }

    // Security confirmation dialogs
    uiState.pendingExternalIntent?.let { pending ->
        ExternalIntentConfirmDialog(
            pending = pending,
            onOpenExternalApp = {
                viewModel.dismissExternalIntent()
                onLaunchExternalIntent(pending)
            },
            onOpenFallbackWeb = if (!pending.fallbackWebUrl.isNullOrBlank()) {
                { viewModel.openExternalIntentFallbackUrl() }
            } else {
                null
            },
            onDismiss = viewModel::dismissExternalIntent
        )
    }

    uiState.pendingDownloadConfirm?.let { pending ->
        DownloadConfirmDialog(
            pending = pending,
            onConfirm = viewModel::confirmPendingDownload,
            onDismiss = viewModel::dismissPendingDownload
        )
    }
}

@Composable
private fun OneHandedBottomBar(
    tab: TabState,
    tabCount: Int,
    searchEngineName: String,
    isEditingUrl: Boolean,
    onStartEditingUrl: () -> Unit,
    onCancelEditingUrl: () -> Unit,
    onSubmitUrl: (String) -> Unit,
    onOpenShield: () -> Unit,
    onOpenTabs: () -> Unit,
    onWipeSession: () -> Unit,
    onOpenMenu: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isEditingUrl) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp)
                    ) {
                        IncognitoUrlInput(
                            text = if (tab.isHome) "" else tab.url,
                            hint = "Search $searchEngineName or enter URL",
                            autoFocus = true,
                            onSubmit = onSubmitUrl,
                            onCancel = onCancelEditingUrl,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onCancelEditingUrl, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            } else {
                // Shield button with live blocked tracker count
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenShield)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = VeilIcons.Shield,
                            contentDescription = "Privacy Shield",
                            tint = if (tab.shield.adBlockEnabled) VeilEmerald else VeilAmber,
                            modifier = Modifier.size(20.dp)
                        )
                        if (tab.blockedCount > 0) {
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = if (tab.blockedCount > 99) "99+" else tab.blockedCount.toString(),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = VeilEmerald
                            )
                        }
                    }
                }

                // URL / Search pill
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .padding(horizontal = 4.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .clickable(onClick = onStartEditingUrl)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!tab.isHome) {
                            Icon(
                                imageVector = if (tab.isSecureConnection) VeilIcons.Lock else VeilIcons.Warning,
                                contentDescription = null,
                                tint = if (tab.isSecureConnection) VeilEmerald else VeilAmber,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        val displayUrl = if (tab.isHome) {
                            "Search $searchEngineName…"
                        } else {
                            AdBlockEngine.extractHost(tab.url) ?: tab.url
                        }
                        Text(
                            text = displayUrl,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (tab.isHome) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 1-tap Wipe button
                IconButton(onClick = onWipeSession, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = VeilIcons.Flame,
                        contentDescription = "Wipe session",
                        tint = VeilRose,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Tab count button
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenTabs),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .border(
                                width = 1.6.dp,
                                color = MaterialTheme.colorScheme.onSurface,
                                shape = RoundedCornerShape(5.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (tabCount > 99) "99" else tabCount.toString(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // Menu button
                IconButton(onClick = onOpenMenu, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Menu", modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun FindInPageStrip(
    query: String,
    onQueryChange: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("Find in page") },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onPrev) {
            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous")
        }
        IconButton(onClick = onNext) {
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next")
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Default.Close, contentDescription = "Close find")
        }
    }
}
