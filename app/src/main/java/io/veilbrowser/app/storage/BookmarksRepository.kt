package io.veilbrowser.app.storage

import io.veilbrowser.app.model.Bookmark
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Local-only Bookmark storage persisted in app-private storage (survives ephemeral session wipes,
 * never synced or backed up to cloud).
 */
class BookmarksRepository(private val file: File) {

    private val _bookmarks = MutableStateFlow(loadFromDisk())
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks.asStateFlow()

    fun isBookmarked(url: String): Boolean {
        val normalized = url.trim()
        return _bookmarks.value.any { it.url == normalized }
    }

    @Synchronized
    fun toggle(title: String, url: String): Boolean {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank() || cleanUrl == "about:blank") return false
        val existing = _bookmarks.value.firstOrNull { it.url == cleanUrl }
        return if (existing != null) {
            remove(existing.id)
            false
        } else {
            val cleanTitle = title.trim().ifBlank { cleanUrl }
            val next = listOf(Bookmark(title = cleanTitle, url = cleanUrl)) + _bookmarks.value
            _bookmarks.value = next
            saveToDisk(next)
            true
        }
    }

    @Synchronized
    fun add(title: String, url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank() || isBookmarked(cleanUrl)) return
        val next = listOf(Bookmark(title = title.trim().ifBlank { cleanUrl }, url = cleanUrl)) + _bookmarks.value
        _bookmarks.value = next
        saveToDisk(next)
    }

    @Synchronized
    fun remove(id: String) {
        val next = _bookmarks.value.filterNot { it.id == id }
        _bookmarks.value = next
        saveToDisk(next)
    }

    fun exportJson(): String {
        val array = JSONArray()
        _bookmarks.value.forEach { b ->
            array.put(
                JSONObject().apply {
                    put("id", b.id)
                    put("title", b.title)
                    put("url", b.url)
                    put("createdAtMs", b.createdAtMs)
                }
            )
        }
        return array.toString(2)
    }

    @Synchronized
    fun importJson(rawJson: String): Int {
        return try {
            val array = JSONArray(rawJson)
            val existingUrls = _bookmarks.value.map { it.url }.toMutableSet()
            val added = ArrayList<Bookmark>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val url = obj.optString("url").trim()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    if (existingUrls.add(url)) {
                        added.add(
                            Bookmark(
                                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                                title = obj.optString("title").ifBlank { url },
                                url = url,
                                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
            if (added.isNotEmpty()) {
                val merged = added + _bookmarks.value
                _bookmarks.value = merged
                saveToDisk(merged)
            }
            added.size
        } catch (_: Exception) {
            0
        }
    }

    private fun loadFromDisk(): List<Bookmark> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            val list = ArrayList<Bookmark>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val url = obj.optString("url")
                if (url.isNotBlank()) {
                    list.add(
                        Bookmark(
                            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                            title = obj.optString("title").ifBlank { url },
                            url = url,
                            createdAtMs = obj.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveToDisk(list: List<Bookmark>) {
        runCatching {
            file.parentFile?.mkdirs()
            val payload = exportJsonFrom(list)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun exportJsonFrom(list: List<Bookmark>): String {
        val array = JSONArray()
        list.forEach { b ->
            array.put(
                JSONObject().apply {
                    put("id", b.id)
                    put("title", b.title)
                    put("url", b.url)
                    put("createdAtMs", b.createdAtMs)
                }
            )
        }
        return array.toString(2)
    }
}
