package io.veilbrowser.app.network

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.URLUtil
import io.veilbrowser.app.model.DownloadItem
import io.veilbrowser.app.model.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Ephemeral-history download manager using Android 10+ MediaStore (Scoped Storage).
 *
 * - Requires ZERO storage permissions.
 * - Flags sensitive/executable files (.apk, .sh, .dex, .exe, etc.) so UI can warn the user.
 * - Keeps downloaded files in the user's Downloads folder when a session is wiped, while
 *   erasing all in-memory download history records.
 */
class SafeDownloadManager(private val context: Context) {

    private val _downloads = MutableStateFlow<List<DownloadItem>>(emptyList())
    val downloads: StateFlow<List<DownloadItem>> = _downloads.asStateFlow()

    suspend fun startDownload(
        url: String,
        fileName: String,
        mimeType: String,
        userAgent: String
    ): DownloadItem = withContext(Dispatchers.IO) {
        val safeName = sanitizeFileName(fileName)
        val item = DownloadItem(
            fileName = safeName,
            url = url,
            mimeType = mimeType.ifBlank { "application/octet-stream" },
            status = DownloadStatus.IN_PROGRESS
        )
        _downloads.update { listOf(item) + it }

        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Sec-GPC", "1")
                setRequestProperty("DNT", "1")
                val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
                if (!cookie.isNullOrBlank()) {
                    setRequestProperty("Cookie", cookie)
                }
            }

            val code = connection.responseCode
            if (code !in 200..299) {
                return@withContext markFailed(item.id, "HTTP $code")
            }

            val totalBytes = connection.contentLengthLong
            val resolvedMime = connection.contentType
                ?.substringBefore(';')
                ?.takeIf { it.isNotBlank() }
                ?: item.mimeType

            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Veil")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val targetUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext markFailed(item.id, "Could not create MediaStore entry")

            var downloaded = 0L
            try {
                resolver.openOutputStream(targetUri)?.use { out ->
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(16 * 1024)
                        var read = input.read(buffer)
                        var lastEmit = 0L
                        while (read != -1) {
                            out.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 250) {
                                lastEmit = now
                                updateProgress(item.id, downloaded, totalBytes)
                            }
                            read = input.read(buffer)
                        }
                    }
                } ?: return@withContext markFailed(item.id, "Could not open output stream")

                val publishValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(targetUri, publishValues, null, null)

                val completed = item.copy(
                    bytesDownloaded = downloaded,
                    totalBytes = if (totalBytes > 0) totalBytes else downloaded,
                    status = DownloadStatus.COMPLETED,
                    contentUri = targetUri.toString()
                )
                replaceItem(completed)
                completed
            } catch (e: Exception) {
                runCatching { resolver.delete(targetUri, null, null) }
                markFailed(item.id, e.message ?: "Download failed")
            }
        } catch (e: Exception) {
            markFailed(item.id, e.message ?: "Network error")
        } finally {
            connection?.disconnect()
        }
    }

    /** Clears ephemeral download history without deleting already-saved user files. */
    fun clearSessionHistory() {
        _downloads.value = emptyList()
    }

    private fun updateProgress(id: String, downloaded: Long, total: Long) {
        _downloads.update { list ->
            list.map { if (it.id == id) it.copy(bytesDownloaded = downloaded, totalBytes = total) else it }
        }
    }

    private fun markFailed(id: String, reason: String): DownloadItem {
        var result: DownloadItem? = null
        _downloads.update { list ->
            list.map {
                if (it.id == id) {
                    it.copy(status = DownloadStatus.FAILED, errorMessage = reason).also { r -> result = r }
                } else it
            }
        }
        return result ?: DownloadItem(
            id = id,
            fileName = "",
            url = "",
            mimeType = "",
            status = DownloadStatus.FAILED,
            errorMessage = reason
        )
    }

    private fun replaceItem(updated: DownloadItem) {
        _downloads.update { list -> list.map { if (it.id == updated.id) updated else it } }
    }

    companion object {
        private val SENSITIVE_EXTENSIONS = setOf(
            "apk", "apks", "xapk", "apkm", "aab",
            "sh", "bash", "dex", "jar", "so",
            "exe", "msi", "bat", "cmd", "ps1", "scr", "vbs", "dmg", "pkg"
        )

        private val SENSITIVE_MIME_TYPES = setOf(
            "application/vnd.android.package-archive",
            "application/x-sh",
            "application/x-shellscript",
            "application/x-msdownload",
            "application/java-archive"
        )

        fun isSensitiveDownload(fileName: String, mimeType: String?): Boolean {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            if (ext in SENSITIVE_EXTENSIONS) return true
            val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase()
            if (normalizedMime != null && normalizedMime in SENSITIVE_MIME_TYPES) return true
            return false
        }

        fun guessFileName(url: String, contentDisposition: String?, mimeType: String?): String {
            return sanitizeFileName(URLUtil.guessFileName(url, contentDisposition, mimeType))
        }

        fun sanitizeFileName(raw: String): String {
            val cleaned = raw.trim()
                .replace(Regex("[/\\\\:*?\"<>|\\u0000-\\u001F]"), "_")
                .trim('.')
            return if (cleaned.isBlank()) "download_${System.currentTimeMillis()}" else cleaned.take(140)
        }
    }
}
