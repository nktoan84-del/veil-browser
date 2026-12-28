package io.veilbrowser.app.privacy

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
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
 * - On startup, loads bundled offline assets synchronously (<30ms, ZERO network calls)
 *   so the very first page load is already protected.
 * - Optionally merges previously downloaded community lists from app-private storage.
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
     * Synchronously loads the bundled offline core lists so AdBlockEngine is never empty
     * when the first WebView request fires.
     */
    fun loadBundledFiltersSync(): FilterStats {
        val streams = ArrayList<InputStream>(BUNDLED_ASSETS.size)
        return try {
            BUNDLED_ASSETS.forEach { assetPath ->
                streams.add(context.assets.open(assetPath))
            }
            engine.loadRules(streams)
        } finally {
            streams.forEach { runCatching { it.close() } }
        }
    }

    /**
     * Loads bundled core filters + any locally cached community list without touching the network.
     */
    suspend fun loadLocalFilters(): FilterStats = withContext(Dispatchers.IO) {
        val streams = ArrayList<InputStream>(BUNDLED_ASSETS.size + 1)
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
     * Fetches up-to-date FOSS filter lists directly from public community sources, streams them
     * safely to disk to keep memory usage low, atomically swaps the cache, and hot-reloads the engine.
     */
    suspend fun updateFromCommunitySources(requireWifi: Boolean = false): FilterUpdateResult =
        withContext(Dispatchers.IO) {
            if (requireWifi && !isOnUnmeteredWifi()) {
                return@withContext FilterUpdateResult(
                    success = false,
                    message = "Skipped update: Wi-Fi required."
                )
            }

            val tempFile = File(filterDir, "community_filters.tmp")
            var fetchedSources = 0

            BufferedWriter(FileWriter(tempFile, Charsets.UTF_8)).use { writer ->
                for (source in COMMUNITY_SOURCES) {
                    val written = streamSourceToWriter(source, writer)
                    if (written) {
                        fetchedSources++
                    }
                }
            }

            if (fetchedSources == 0 || !tempFile.exists() || tempFile.length() < 256L) {
                runCatching { tempFile.delete() }
                return@withContext FilterUpdateResult(
                    success = false,
                    message = "Could not reach filter sources. Using offline core filters."
                )
            }

            if (!tempFile.renameTo(cachedListFile)) {
                tempFile.copyTo(cachedListFile, overwrite = true)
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

    private fun streamSourceToWriter(source: FilterSource, writer: BufferedWriter): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(source.url)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", "VeilBrowser-FilterUpdater/1.0")
            }
            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                writer.write("# Source: ${source.name}\n")
                var totalChars = 0
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    var line = reader.readLine()
                    while (line != null && totalChars < MAX_CHARS_PER_LIST) {
                        writer.write(line)
                        writer.write('\n'.code)
                        totalChars += line.length + 1
                        line = reader.readLine()
                    }
                }
                totalChars > 256
            } else {
                false
            }
        } catch (_: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }

    private data class FilterSource(val name: String, val url: String)

    companion object {
        private const val MAX_CHARS_PER_LIST = 5_000_000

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
                name = "EasyList",
                url = "https://easylist.to/easylist/easylist.txt"
            ),
            FilterSource(
                name = "EasyPrivacy",
                url = "https://easylist.to/easylist/easyprivacy.txt"
            ),
            FilterSource(
                name = "ABPVN (Vietnamese Filter List)",
                url = "https://raw.githubusercontent.com/abpvn/abpvn/master/filter/abpvn.txt"
            )
        )
    }
}
