package io.veilbrowser.app.privacy

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class FilterUpdateResult(
    val success: Boolean,
    val message: String,
    val totalRules: Int = 0
)

/**
 * Zero-telemetry FOSS filter list manager & updater.
 *
 * - On startup, loads bundled offline assets + any previously downloaded local filter cache
 *   with ZERO network requests.
 * - Network updates run ONLY when explicitly invoked by the user (or when the user opts
 *   into Wi-Fi-only periodic updates).
 */
class FilterUpdater(
    private val context: Context,
    private val engine: AdBlockEngine
) {
    private val filterDir: File
        get() = File(context.filesDir, "filters").apply { mkdirs() }

    private val cachedListFile: File
        get() = File(filterDir, "community_filters.txt")

    /**
     * Loads bundled core filters + any locally cached community list without touching the network.
     */
    suspend fun loadLocalFilters(): FilterStats = withContext(Dispatchers.IO) {
        val streams = ArrayList<InputStream>()
        try {
            BUNDLED_ASSETS.forEach { assetPath ->
                streams.add(context.assets.open(assetPath))
            }
            if (cachedListFile.exists() && cachedListFile.length() > 0L) {
                streams.add(cachedListFile.inputStream())
            }
            engine.loadRules(streams)
        } finally {
            streams.forEach { runCatching { it.close() } }
        }
    }

    /**
     * Fetches up-to-date FOSS filter lists directly from public community sources, validates
     * non-empty content, atomically persists to app-private storage, and hot-reloads the engine.
     */
    suspend fun updateFromCommunitySources(requireWifi: Boolean = false): FilterUpdateResult =
        withContext(Dispatchers.IO) {
            if (requireWifi && !isOnUnmeteredWifi()) {
                return@withContext FilterUpdateResult(
                    success = false,
                    message = "Skipped update: Wi-Fi required."
                )
            }

            val combined = StringBuilder()
            var fetchedSources = 0

            for (source in COMMUNITY_SOURCES) {
                val content = fetchText(source.url)
                if (content != null && content.length > 256) {
                    combined.append("# Source: ").append(source.name).append('\n')
                    combined.append(content).append('\n')
                    fetchedSources++
                }
            }

            if (fetchedSources == 0) {
                return@withContext FilterUpdateResult(
                    success = false,
                    message = "Could not reach filter sources. Using offline core filters."
                )
            }

            // Atomic write to prevent corrupting filter cache on interruption
            val tempFile = File(filterDir, "community_filters.tmp")
            tempFile.writeText(combined.toString(), Charsets.UTF_8)
            if (!tempFile.renameTo(cachedListFile)) {
                cachedListFile.writeText(combined.toString(), Charsets.UTF_8)
                tempFile.delete()
            }

            val stats = loadLocalFilters()
            FilterUpdateResult(
                success = true,
                message = "Updated $fetchedSources filter lists (${stats.totalRules} rules active).",
                totalRules = stats.totalRules
            )
        }

    fun isOnUnmeteredWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun fetchText(urlString: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", "VeilBrowser-FilterUpdater/1.0")
            }
            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                // Guard against runaway downloads (> 8 MB per list)
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val sb = StringBuilder()
                    var totalChars = 0
                    var line = reader.readLine()
                    while (line != null && totalChars < MAX_LIST_CHARS) {
                        sb.append(line).append('\n')
                        totalChars += line.length + 1
                        line = reader.readLine()
                    }
                    sb.toString()
                }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private data class FilterSource(val name: String, val url: String)

    companion object {
        private const val MAX_LIST_CHARS = 4_000_000

        private val BUNDLED_ASSETS = listOf(
            "filters/core_domains.txt",
            "filters/core_url_rules.txt",
            "filters/core_cosmetic.txt"
        )

        // Public FOSS filter lists (no proprietary endpoints or analytics)
        private val COMMUNITY_SOURCES = listOf(
            FilterSource(
                name = "Peter Lowe Ad & Tracking List",
                url = "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=0&mimetype=plaintext"
            ),
            FilterSource(
                name = "HaGeZi Light (ABP)",
                url = "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/light.txt"
            ),
            FilterSource(
                name = "EasyPrivacy",
                url = "https://easylist.to/easylist/easyprivacy.txt"
            )
        )
    }
}
