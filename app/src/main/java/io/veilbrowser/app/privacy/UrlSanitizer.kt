package io.veilbrowser.app.privacy

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

data class SanitizedUrlResult(
    val url: String,
    val removedParamsCount: Int,
    val unwrappedRedirect: Boolean
)

/**
 * Strips tracking query parameters, unwraps known click-tracking redirectors,
 * and safely converts omnibox input into a valid URL or private search query.
 */
object UrlSanitizer {

    private val EXACT_TRACKING_PARAMS = setOf(
        // Cross-platform ad click IDs
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid",
        "twclid", "yclid", "li_fat_id", "ttclid", "epik", "s_cid",
        "wickedid", "rb_clickid", "irclickid", "irgwc", "clickid",
        "ad_id", "adset_id", "campaign_id", "fb_action_ids", "fb_action_types",
        "fb_source", "fb_ref",
        // Email & marketing attribution
        "mc_cid", "mc_eid", "mkt_tok", "vero_id", "vero_conv",
        "oly_enc_id", "oly_anon_id", "_hsenc", "_hsmi", "hsctatracking",
        "hsa_acc", "hsa_cam", "hsa_grp", "hsa_ad", "hsa_src", "hsa_tgt",
        "hsa_kw", "hsa_mt", "hsa_net", "hsa_ver",
        // Social & sharing trackers
        "igshid", "igsh", "si", "feature", "pp", "ref_src", "ref_url",
        "share_id", "rdt_cid", "spm", "scm", "from_source", "vd_source",
        "tt_medium", "tt_content", "s", "t",
        // Analytics & Adobe/Oracle/Matomo
        "scid", "_ga", "_gl", "_gac", "mtm_campaign", "mtm_kwd", "mtm_source",
        "mtm_medium", "mtm_content", "mtm_cid", "mtm_group", "mtm_placement",
        "pk_campaign", "pk_kwd", "pk_source", "pk_medium", "pk_content",
        "icid", "ncid", "sr_share", "guccounter", "guce_referrer", "guce_referrer_sig",
        // E-commerce attribution
        "pd_rd_r", "pd_rd_w", "pd_rd_wg", "pf_rd_r", "pf_rd_p", "pf_rd_i",
        "pf_rd_m", "pf_rd_s", "pf_rd_t", "qid", "dib", "dib_tag", "ref_"
    )

    private val PREFIX_TRACKING_PARAMS = listOf(
        "utm_",
        "mtm_",
        "pk_",
        "hsa_",
        "ga_",
        "icid_",
        "pd_rd_",
        "pf_rd_"
    )

    // Parameters like "s" and "t" are only safe to strip on known social domains (e.g., x.com / twitter.com)
    private val CONTEXTUAL_ONLY_PARAMS = setOf("s", "t", "feature", "pp", "qid")

    private val REDIRECTOR_PARAM_BY_HOST = mapOf(
        "l.facebook.com" to "u",
        "lm.facebook.com" to "u",
        "m.facebook.com" to "u",
        "l.instagram.com" to "u",
        "out.reddit.com" to "url",
        "www.google.com" to "q",
        "google.com" to "q"
    )

    fun sanitize(rawUrl: String): SanitizedUrlResult {
        var currentUrl = rawUrl.trim()
        var unwrapped = false

        // 1. Unwrap known click-tracker redirectors (max 2 hops to avoid loops)
        repeat(2) {
            val unwrappedCandidate = tryUnwrapRedirector(currentUrl)
            if (unwrappedCandidate != null && unwrappedCandidate != currentUrl) {
                currentUrl = unwrappedCandidate
                unwrapped = true
            }
        }

        // 2. Strip tracking query parameters
        val parsed = try {
            URI(currentUrl)
        } catch (_: Exception) {
            return SanitizedUrlResult(currentUrl, 0, unwrapped)
        }

        val rawQuery = parsed.rawQuery
        if (rawQuery.isNullOrEmpty()) {
            return SanitizedUrlResult(currentUrl, 0, unwrapped)
        }

        val host = parsed.host?.lowercase() ?: ""
        val pairs = rawQuery.split('&')
        val kept = ArrayList<String>(pairs.size)
        var removedCount = 0

        for (pair in pairs) {
            if (pair.isEmpty()) continue
            val key = pair.substringBefore('=').lowercase()
            if (isTrackingParam(key, host)) {
                removedCount++
            } else {
                kept.add(pair)
            }
        }

        if (removedCount == 0) {
            return SanitizedUrlResult(currentUrl, 0, unwrapped)
        }

        val base = currentUrl.substringBefore('?')
        val fragment = currentUrl.substringAfter('#', "")
        val newUrl = buildString {
            append(base)
            if (kept.isNotEmpty()) {
                append('?')
                append(kept.joinToString("&"))
            }
            if (fragment.isNotEmpty() && currentUrl.contains('#')) {
                append('#')
                append(fragment)
            }
        }

        return SanitizedUrlResult(newUrl, removedCount, unwrapped)
    }

    private fun isTrackingParam(key: String, host: String): Boolean {
        if (PREFIX_TRACKING_PARAMS.any { key.startsWith(it) }) return true

        if (key in CONTEXTUAL_ONLY_PARAMS) {
            return when (key) {
                "s", "t" -> host.endsWith("x.com") || host.endsWith("twitter.com")
                "feature", "pp" -> host.endsWith("youtube.com") || host == "youtu.be"
                "qid" -> host.contains("amazon.")
                else -> false
            }
        }

        return key in EXACT_TRACKING_PARAMS
    }

    private fun tryUnwrapRedirector(url: String): String? {
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return null
        }
        val host = uri.host?.lowercase() ?: return null
        val path = uri.path?.lowercase() ?: ""
        val paramName = REDIRECTOR_PARAM_BY_HOST[host] ?: return null

        // Only unwrap explicit redirect endpoints
        val isRedirectPath = when {
            host.endsWith("google.com") -> path == "/url"
            host.endsWith("facebook.com") -> path == "/l.php"
            host.endsWith("instagram.com") -> path == "/" || path == "/l.php"
            host == "out.reddit.com" -> true
            else -> false
        }
        if (!isRedirectPath) return null

        val query = uri.rawQuery ?: return null
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val k = pair.substring(0, eq)
            if (k == paramName) {
                val decoded = try {
                    URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                } catch (_: Exception) {
                    return null
                }
                if (decoded.startsWith("http://", ignoreCase = true) ||
                    decoded.startsWith("https://", ignoreCase = true)
                ) {
                    return decoded
                }
            }
        }
        return null
    }

    /**
     * Converts raw omnibox input into a navigable URL (defaulting to HTTPS for bare domains)
     * or a search URL using [searchTemplate] (where `%s` is replaced by the URL-encoded query).
     */
    fun resolveOmniboxInput(rawInput: String, searchTemplate: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""

        // Explicit schemes
        if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("about:", ignoreCase = true)
        ) {
            return sanitize(trimmed).url
        }

        // Looks like a domain / IP / localhost (no spaces, contains dot or localhost)
        val hasSpace = trimmed.any { it.isWhitespace() }
        val looksLikeLocalhost = trimmed.equals("localhost", ignoreCase = true) ||
            trimmed.startsWith("localhost:", ignoreCase = true) ||
            trimmed.startsWith("localhost/", ignoreCase = true)
        val looksLikeIp = IP_REGEX.matches(trimmed.substringBefore('/').substringBefore(':'))
        val looksLikeDomain = !hasSpace && trimmed.contains('.') &&
            !trimmed.startsWith('.') && !trimmed.endsWith('.') &&
            DOMAIN_TLD_REGEX.matches(trimmed.substringBefore('/').substringBefore(':'))

        if (looksLikeLocalhost || looksLikeIp) {
            return "http://$trimmed"
        }
        if (looksLikeDomain) {
            return sanitize("https://$trimmed").url
        }

        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        return if (searchTemplate.contains("%s")) {
            searchTemplate.replace("%s", encoded)
        } else {
            "$searchTemplate$encoded"
        }
    }

    private val IP_REGEX = Regex("^(\\d{1,3}\\.){3}\\d{1,3}$")
    private val DOMAIN_TLD_REGEX = Regex("^[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)+$")
}
