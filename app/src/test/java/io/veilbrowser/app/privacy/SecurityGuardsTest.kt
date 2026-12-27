package io.veilbrowser.app.privacy

import io.veilbrowser.app.model.BrowserSettings
import io.veilbrowser.app.model.ProxyConfig
import io.veilbrowser.app.model.ProxyMode
import io.veilbrowser.app.model.SearchEngine
import io.veilbrowser.app.network.SafeDownloadManager
import io.veilbrowser.app.storage.BookmarksRepository
import io.veilbrowser.app.storage.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SecurityGuardsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun httpsOnlyUpgradesPublicHttpAndExemptsLocalAndAllowedHosts() {
        val upgrade = HttpsOnlyGuard.evaluate(
            url = "http://example.com/path?a=1",
            httpsOnlyEnabled = true,
            sessionAllowedHttpHosts = emptySet()
        )
        assertTrue(upgrade is HttpsDecision.Upgrade)
        assertEquals("https://example.com/path?a=1", (upgrade as HttpsDecision.Upgrade).upgradedUrl)

        // Exempt localhost, private LAN, and .onion
        assertEquals(
            HttpsDecision.Allow,
            HttpsOnlyGuard.evaluate("http://localhost:3000", true, emptySet())
        )
        assertEquals(
            HttpsDecision.Allow,
            HttpsOnlyGuard.evaluate("http://192.168.1.50/admin", true, emptySet())
        )
        assertEquals(
            HttpsDecision.Allow,
            HttpsOnlyGuard.evaluate("http://10.0.0.5/", true, emptySet())
        )
        assertEquals(
            HttpsDecision.Allow,
            HttpsOnlyGuard.evaluate("http://duckduckgogg42xjoc72x3sjasowoarfbgcmvfimaftt6twagswzczad.onion/", true, emptySet())
        )

        // Per-session allowed host bypasses upgrade
        assertEquals(
            HttpsDecision.Allow,
            HttpsOnlyGuard.evaluate("http://legacy.example.com/", true, setOf("legacy.example.com"))
        )
    }

    @Test
    fun externalIntentGuardBlocksUnsafeSchemesAndPromptsOnExternalApps() {
        assertEquals(IntentGuardDecision.AllowInWebView, ExternalIntentGuard.inspect("https://example.com"))
        assertTrue(ExternalIntentGuard.inspect("file:///etc/hosts") is IntentGuardDecision.BlockSilently)
        assertTrue(ExternalIntentGuard.inspect("content://com.android.contacts/data") is IntentGuardDecision.BlockSilently)
        assertTrue(ExternalIntentGuard.inspect("javascript:alert(1)") is IntentGuardDecision.BlockSilently)

        val mailDecision = ExternalIntentGuard.inspect("mailto:security@example.com")
        assertTrue(mailDecision is IntentGuardDecision.AskUser)

        val intentUri =
            "intent://open#Intent;scheme=https;package=com.example.shop;S.browser_fallback_url=https%3A%2F%2Fexample.com%2Fshop;end"
        val intentDecision = ExternalIntentGuard.inspect(intentUri)
        assertTrue(intentDecision is IntentGuardDecision.AskUser)
        val pending = (intentDecision as IntentGuardDecision.AskUser).pendingIntent
        assertEquals("https://example.com/shop", pending.fallbackWebUrl)
        assertTrue(pending.displayTarget.contains("com.example.shop"))
    }

    @Test
    fun sensitiveDownloadClassifierFlagsExecutablesAndApks() {
        assertTrue(SafeDownloadManager.isSensitiveDownload("update.apk", "application/octet-stream"))
        assertTrue(SafeDownloadManager.isSensitiveDownload("install.sh", "text/plain"))
        assertTrue(SafeDownloadManager.isSensitiveDownload("file.bin", "application/vnd.android.package-archive"))
        assertFalse(SafeDownloadManager.isSensitiveDownload("manual.pdf", "application/pdf"))
        assertFalse(SafeDownloadManager.isSensitiveDownload("photo.png", "image/png"))
    }

    @Test
    fun settingsAndBookmarksPersistLocallyAcrossRestarts() {
        val settingsFile = File(tempFolder.root, "settings.json")
        val repo1 = SettingsRepository(settingsFile)
        repo1.update {
            it.copy(
                searchEngine = SearchEngine.STARTPAGE,
                flagSecureEnabled = false,
                proxyConfig = ProxyConfig(mode = ProxyMode.ORBOT_SOCKS)
            )
        }
        val repo2 = SettingsRepository(settingsFile)
        assertEquals(SearchEngine.STARTPAGE, repo2.settings.value.searchEngine)
        assertFalse(repo2.settings.value.flagSecureEnabled)
        assertEquals(ProxyMode.ORBOT_SOCKS, repo2.settings.value.proxyConfig.mode)

        val bookmarksFile = File(tempFolder.root, "bookmarks.json")
        val bm1 = BookmarksRepository(bookmarksFile)
        assertTrue(bm1.toggle("Example", "https://example.com"))
        val bm2 = BookmarksRepository(bookmarksFile)
        assertEquals(1, bm2.bookmarks.value.size)
        assertEquals("https://example.com", bm2.bookmarks.value.first().url)

        val exported = bm2.exportJson()
        val bm3 = BookmarksRepository(File(tempFolder.root, "bookmarks_import.json"))
        assertEquals(1, bm3.importJson(exported))
    }
}
