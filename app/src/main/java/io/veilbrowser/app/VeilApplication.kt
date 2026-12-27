package io.veilbrowser.app

import android.app.Application
import io.veilbrowser.app.network.ProxyManager
import io.veilbrowser.app.network.SafeDownloadManager
import io.veilbrowser.app.privacy.AdBlockEngine
import io.veilbrowser.app.privacy.FilterUpdater
import io.veilbrowser.app.privacy.SessionWiper
import io.veilbrowser.app.service.SessionLifecycleService
import io.veilbrowser.app.storage.BookmarksRepository
import io.veilbrowser.app.storage.SettingsRepository
import io.veilbrowser.app.webview.WebViewPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Zero-telemetry Application entrypoint initializing offline-first privacy components.
 */
class VeilApplication : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var bookmarksRepository: BookmarksRepository
        private set
    lateinit var adBlockEngine: AdBlockEngine
        private set
    lateinit var filterUpdater: FilterUpdater
        private set
    lateinit var downloadManager: SafeDownloadManager
        private set
    lateinit var webViewPool: WebViewPool
        private set
    lateinit var sessionWiper: SessionWiper
        private set

    private val _externalWipeEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val externalWipeEvents: SharedFlow<Unit> = _externalWipeEvents.asSharedFlow()

    override fun onCreate() {
        super.onCreate()

        settingsRepository = SettingsRepository(File(filesDir, "settings.json"))
        bookmarksRepository = BookmarksRepository(File(filesDir, "bookmarks.json"))
        adBlockEngine = AdBlockEngine()
        filterUpdater = FilterUpdater(this, adBlockEngine)
        downloadManager = SafeDownloadManager(this)
        webViewPool = WebViewPool(adBlockEngine)
        sessionWiper = SessionWiper(this, webViewPool, downloadManager)

        SessionLifecycleService.createNotificationChannel(this)

        // Apply configured proxy (if any) without making network calls
        ProxyManager.apply(settingsRepository.settings.value.proxyConfig)

        // Load bundled offline filters immediately on background thread (0 network calls)
        appScope.launch {
            filterUpdater.loadLocalFilters()

            // Optional Wi-Fi-only filter update only if user explicitly enabled it & >24h elapsed
            val s = settingsRepository.settings.value
            val dayMs = 24L * 60L * 60L * 1000L
            if (s.autoUpdateFiltersWifi &&
                System.currentTimeMillis() - s.lastFilterUpdateEpochMs > dayMs &&
                filterUpdater.isOnUnmeteredWifi()
            ) {
                val res = filterUpdater.updateFromCommunitySources(requireWifi = true)
                if (res.success) {
                    settingsRepository.update { it.copy(lastFilterUpdateEpochMs = System.currentTimeMillis()) }
                }
            }
        }
    }

    fun performImmediateWipe() {
        sessionWiper.wipeAll()
        _externalWipeEvents.tryEmit(Unit)
    }
}
