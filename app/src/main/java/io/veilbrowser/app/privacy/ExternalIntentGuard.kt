package io.veilbrowser.app.privacy

import io.veilbrowser.app.model.PendingExternalIntent
import java.net.URI
import java.net.URLDecoder

sealed class IntentGuardDecision {
    /** Safe in-browser navigation (http/https/about). */
    data object AllowInWebView : IntentGuardDecision()

    /** Dangerous or disallowed scheme blocked outright (e.g. file://, content://, javascript: from top). */
    data class BlockSilently(val reason: String) : IntentGuardDecision()

    /** External app scheme that requires explicit user confirmation before leaving Veil. */
    data class AskUser(val pendingIntent: PendingExternalIntent) : IntentGuardDecision()
}

/**
 * Prevents websites from silently launching external apps, dialers, app stores,
 * or probing local device files via file:// / content:// URIs.
 */
object ExternalIntentGuard {

    private val SAFE_WEB_SCHEMES = setOf("http", "https", "about")
    private val BLOCKED_SCHEMES = setOf("file", "content", "javascript", "blob", "data")

    fun inspect(rawUrl: String): IntentGuardDecision {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return IntentGuardDecision.BlockSilently("Empty URL")

        val scheme = extractScheme(trimmed) ?: return IntentGuardDecision.BlockSilently("Missing scheme")

        if (scheme in SAFE_WEB_SCHEMES) {
            return IntentGuardDecision.AllowInWebView
        }

        if (scheme in BLOCKED_SCHEMES) {
            return IntentGuardDecision.BlockSilently("Disallowed scheme: $scheme")
        }

        if (scheme == "intent") {
            val fallback = extractIntentFallbackUrl(trimmed)
            val pkg = extractIntentPackage(trimmed)
            val displayTarget = pkg?.let { "External app ($it)" } ?: trimmed.take(120)
            return IntentGuardDecision.AskUser(
                PendingExternalIntent(
                    rawUrl = trimmed,
                    scheme = "intent",
                    displayTarget = displayTarget,
                    fallbackWebUrl = fallback
                )
            )
        }

        val display = when (scheme) {
            "mailto" -> "Email: ${trimmed.removePrefix("mailto:").substringBefore('?')}"
            "tel" -> "Phone call: ${trimmed.removePrefix("tel:")}"
            "sms", "smsto" -> "SMS: ${trimmed.substringAfter(':').substringBefore('?')}"
            "market" -> "App Store link"
            else -> "$scheme:// external app"
        }

        return IntentGuardDecision.AskUser(
            PendingExternalIntent(
                rawUrl = trimmed,
                scheme = scheme,
                displayTarget = display
            )
        )
    }

    private fun extractScheme(url: String): String? {
        val colonIdx = url.indexOf(':')
        if (colonIdx <= 0) return null
        val candidate = url.substring(0, colonIdx).lowercase()
        return if (candidate.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) {
            candidate
        } else {
            null
        }
    }

    fun extractIntentPackage(intentUri: String): String? {
        val marker = ";package="
        val idx = intentUri.indexOf(marker)
        if (idx < 0) return null
        return intentUri.substring(idx + marker.length)
            .substringBefore(';')
            .takeIf { it.isNotBlank() }
    }

    fun extractIntentFallbackUrl(intentUri: String): String? {
        val marker = ";S.browser_fallback_url="
        val idx = intentUri.indexOf(marker)
        if (idx < 0) return null
        val encoded = intentUri.substring(idx + marker.length).substringBefore(';')
        val decoded = try {
            URLDecoder.decode(encoded, "UTF-8")
        } catch (_: Exception) {
            return null
        }
        return try {
            val scheme = URI(decoded).scheme?.lowercase()
            if (scheme == "http" || scheme == "https") decoded else null
        } catch (_: Exception) {
            null
        }
    }
}
