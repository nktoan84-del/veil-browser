package io.veilbrowser.app.storage

import io.veilbrowser.app.model.BrowserSettings
import io.veilbrowser.app.model.ProxyConfig
import io.veilbrowser.app.model.ProxyMode
import io.veilbrowser.app.model.SearchEngine
import io.veilbrowser.app.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * Persists non-sensitive user preferences locally in app-private storage (excluded from cloud backup).
 * Uses atomic writes and zero external serialization dependencies.
 */
class SettingsRepository(private val file: File) {

    private val _settings = MutableStateFlow(loadFromDisk())
    val settings: StateFlow<BrowserSettings> = _settings.asStateFlow()

    @Synchronized
    fun update(transform: (BrowserSettings) -> BrowserSettings): BrowserSettings {
        val next = transform(_settings.value)
        _settings.value = next
        saveToDisk(next)
        return next
    }

    private fun loadFromDisk(): BrowserSettings {
        if (!file.exists()) return BrowserSettings()
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val searchEngine = SearchEngine.entries.firstOrNull {
                it.name == obj.optString("searchEngine")
            } ?: SearchEngine.DUCKDUCKGO
            val themeMode = ThemeMode.entries.firstOrNull {
                it.name == obj.optString("themeMode")
            } ?: ThemeMode.DARK
            val proxyMode = ProxyMode.entries.firstOrNull {
                it.name == obj.optString("proxyMode")
            } ?: ProxyMode.DIRECT

            BrowserSettings(
                searchEngine = searchEngine,
                customSearchTemplate = obj.optString("customSearchTemplate", "https://duckduckgo.com/?q=%s"),
                themeMode = themeMode,
                forceWebDark = obj.optBoolean("forceWebDark", true),
                flagSecureEnabled = obj.optBoolean("flagSecureEnabled", true),
                httpsOnlyEnabled = obj.optBoolean("httpsOnlyEnabled", true),
                adBlockEnabledByDefault = obj.optBoolean("adBlockEnabledByDefault", true),
                jsEnabledByDefault = obj.optBoolean("jsEnabledByDefault", true),
                antiFingerprintEnabled = obj.optBoolean("antiFingerprintEnabled", true),
                autoUpdateFiltersWifi = obj.optBoolean("autoUpdateFiltersWifi", false),
                lastFilterUpdateEpochMs = obj.optLong("lastFilterUpdateEpochMs", 0L),
                proxyConfig = ProxyConfig(
                    mode = proxyMode,
                    customScheme = obj.optString("proxyCustomScheme", "socks5"),
                    customHost = obj.optString("proxyCustomHost", "127.0.0.1"),
                    customPort = obj.optInt("proxyCustomPort", 9050)
                )
            )
        } catch (_: Exception) {
            BrowserSettings()
        }
    }

    private fun saveToDisk(s: BrowserSettings) {
        runCatching {
            file.parentFile?.mkdirs()
            val obj = JSONObject().apply {
                put("searchEngine", s.searchEngine.name)
                put("customSearchTemplate", s.customSearchTemplate)
                put("themeMode", s.themeMode.name)
                put("forceWebDark", s.forceWebDark)
                put("flagSecureEnabled", s.flagSecureEnabled)
                put("httpsOnlyEnabled", s.httpsOnlyEnabled)
                put("adBlockEnabledByDefault", s.adBlockEnabledByDefault)
                put("jsEnabledByDefault", s.jsEnabledByDefault)
                put("antiFingerprintEnabled", s.antiFingerprintEnabled)
                put("autoUpdateFiltersWifi", s.autoUpdateFiltersWifi)
                put("lastFilterUpdateEpochMs", s.lastFilterUpdateEpochMs)
                put("proxyMode", s.proxyConfig.mode.name)
                put("proxyCustomScheme", s.proxyConfig.customScheme)
                put("proxyCustomHost", s.proxyConfig.customHost)
                put("proxyCustomPort", s.proxyConfig.customPort)
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(obj.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(obj.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
