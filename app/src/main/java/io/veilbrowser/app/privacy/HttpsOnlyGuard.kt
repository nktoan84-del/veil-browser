package io.veilbrowser.app.privacy

import java.net.URI

sealed class HttpsDecision {
    /** Proceed directly with the URL as-is. */
    data object Allow : HttpsDecision()

    /** Silently upgrade http:// -> https:// and monitor for connection failure. */
    data class Upgrade(val upgradedUrl: String, val originalHttpUrl: String) : HttpsDecision()

    /** Block cleartext HTTP and require explicit user confirmation in the current session. */
    data class WarnUser(val httpUrl: String, val host: String) : HttpsDecision()
}

/**
 * Enforces HTTPS-Only mode while safely exempting localhost, private RFC1918 LAN addresses,
 * .local / .onion hosts, and hosts explicitly allowed for the current ephemeral session.
 */
object HttpsOnlyGuard {

    fun evaluate(
        url: String,
        httpsOnlyEnabled: Boolean,
        sessionAllowedHttpHosts: Set<String>
    ): HttpsDecision {
        if (!httpsOnlyEnabled) return HttpsDecision.Allow
        if (!url.startsWith("http://", ignoreCase = true)) return HttpsDecision.Allow

        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return HttpsDecision.Allow
        }

        val host = uri.host?.lowercase()?.trimEnd('.') ?: return HttpsDecision.Allow
        if (isLocalOrExemptHost(host)) {
            return HttpsDecision.Allow
        }
        if (host in sessionAllowedHttpHosts) {
            return HttpsDecision.Allow
        }

        val upgraded = "https://" + url.substring("http://".length)
        return HttpsDecision.Upgrade(upgradedUrl = upgraded, originalHttpUrl = url)
    }

    fun isLocalOrExemptHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().trimEnd('.')
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]") {
            return true
        }
        if (host.endsWith(".local") || host.endsWith(".localhost") || host.endsWith(".onion")) {
            return true
        }
        // RFC1918 private IPv4 ranges: 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16
        val octets = host.split('.')
        if (octets.size == 4) {
            val a = octets[0].toIntOrNull()
            val b = octets[1].toIntOrNull()
            val c = octets[2].toIntOrNull()
            val d = octets[3].toIntOrNull()
            if (a != null && b != null && c != null && d != null &&
                a in 0..255 && b in 0..255 && c in 0..255 && d in 0..255
            ) {
                if (a == 10) return true
                if (a == 192 && b == 168) return true
                if (a == 172 && b in 16..31) return true
                if (a == 127) return true
            }
        }
        return false
    }
}
