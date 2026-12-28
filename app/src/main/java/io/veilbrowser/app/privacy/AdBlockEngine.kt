package io.veilbrowser.app.privacy

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicReference

data class BlockDecision(
    val blocked: Boolean,
    val matchedRule: String? = null,
    val category: BlockCategory = BlockCategory.NONE
)

enum class BlockCategory {
    NONE,
    DOMAIN,
    HEURISTIC,
    URL_RULE
}

data class FilterStats(
    val domainCount: Int,
    val thirdPartyDomainCount: Int,
    val exceptionCount: Int,
    val urlRuleCount: Int,
    val cosmeticRuleCount: Int
) {
    val totalRules: Int
        get() = domainCount + thirdPartyDomainCount + exceptionCount + urlRuleCount + cosmeticRuleCount
}

/**
 * Lock-free multi-layer ad, tracker, and cosmetic filter engine written in pure Kotlin.
 *
 * Supports:
 * - Plain domain lists and hosts files (0.0.0.0 tracker.com)
 * - ABP/uBO domain rules (||tracker.com^, ||tracker.com^$third-party)
 * - Exception rules (@@||allowed.com^)
 * - URL substring & wildcard pattern rules (/ads/banner$third-party, /cdn-cgi/rum)
 * - Smart ad/tracker subdomain heuristics (ads.*, adserver.*, telemetry.*, etc.)
 * - Chunked, fault-isolated cosmetic CSS rules (##.ad-slot, youtube.com##ytd-ad-slot-renderer)
 */
class AdBlockEngine {

    private data class UrlPatternRule(
        val parts: List<String>,
        val rawPattern: String,
        val partyRestriction: PartyRestriction
    ) {
        fun matches(lowerUrl: String): Boolean {
            var searchFrom = 0
            for (part in parts) {
                val idx = lowerUrl.indexOf(part, searchFrom)
                if (idx < 0) return false
                searchFrom = idx + part.length
            }
            return true
        }
    }

    private enum class PartyRestriction {
        ANY,
        THIRD_PARTY_ONLY,
        FIRST_PARTY_ONLY
    }

    private class FilterSnapshot(
        val blockedDomains: DomainTrie = DomainTrie(),
        val blockedThirdPartyDomains: DomainTrie = DomainTrie(),
        val exceptionDomains: DomainTrie = DomainTrie(),
        val urlRules: List<UrlPatternRule> = emptyList(),
        val genericCosmeticSelectors: List<String> = emptyList(),
        val domainCosmeticSelectors: Map<String, List<String>> = emptyMap()
    ) {
        val stats: FilterStats = FilterStats(
            domainCount = blockedDomains.size,
            thirdPartyDomainCount = blockedThirdPartyDomains.size,
            exceptionCount = exceptionDomains.size,
            urlRuleCount = urlRules.size,
            cosmeticRuleCount = genericCosmeticSelectors.size +
                domainCosmeticSelectors.values.sumOf { it.size }
        )
    }

    private val snapshotRef = AtomicReference(FilterSnapshot())

    val stats: FilterStats
        get() = snapshotRef.get().stats

    /**
     * Parses one or more rule text streams and atomically swaps the active filter snapshot.
     */
    fun loadRules(streams: List<InputStream>): FilterStats {
        val builder = SnapshotBuilder()
        streams.forEach { stream ->
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    builder.parseLine(line)
                    line = reader.readLine()
                }
            }
        }
        val snapshot = builder.build()
        snapshotRef.set(snapshot)
        return snapshot.stats
    }

    fun loadRuleLines(lines: Sequence<String>): FilterStats {
        val builder = SnapshotBuilder()
        lines.forEach { builder.parseLine(it) }
        val snapshot = builder.build()
        snapshotRef.set(snapshot)
        return snapshot.stats
    }

    /**
     * Evaluates whether [requestUrl] should be blocked in the context of [pageUrl].
     * Main-frame navigations are not blocked by subresource rules so users can deliberately
     * open links without false-positive lockouts.
     */
    fun shouldBlock(
        requestUrl: String,
        pageUrl: String?,
        isMainFrame: Boolean
    ): BlockDecision {
        if (isMainFrame) return BlockDecision(blocked = false)
        if (!requestUrl.startsWith("http://", ignoreCase = true) &&
            !requestUrl.startsWith("https://", ignoreCase = true)
        ) {
            return BlockDecision(blocked = false)
        }

        val snapshot = snapshotRef.get()
        val reqHost = extractHost(requestUrl) ?: return BlockDecision(blocked = false)
        val pageHost = pageUrl?.let { extractHost(it) }

        // Check explicit exceptions first
        if (snapshot.exceptionDomains.matches(reqHost)) {
            return BlockDecision(blocked = false)
        }

        val isThirdParty = pageHost != null && !isSameSite(reqHost, pageHost)

        // 1. Always-blocked domain check (O(labels))
        snapshot.blockedDomains.findMatch(reqHost)?.let { matched ->
            return BlockDecision(
                blocked = true,
                matchedRule = "||$matched^",
                category = BlockCategory.DOMAIN
            )
        }

        // 2. Third-party-only domain check
        if (isThirdParty) {
            snapshot.blockedThirdPartyDomains.findMatch(reqHost)?.let { matched ->
                return BlockDecision(
                    blocked = true,
                    matchedRule = "||$matched^\$third-party",
                    category = BlockCategory.DOMAIN
                )
            }
        }

        // 3. Dedicated ad/tracker subdomain heuristics (safe: only applies to >= 3-label subdomains)
        matchAdSubdomainHeuristic(reqHost, isThirdParty)?.let { matchedLabel ->
            return BlockDecision(
                blocked = true,
                matchedRule = "subdomain:$matchedLabel.*",
                category = BlockCategory.HEURISTIC
            )
        }

        // 4. URL path/pattern rules
        val lowerUrl = requestUrl.lowercase()
        for (rule in snapshot.urlRules) {
            val partyOk = when (rule.partyRestriction) {
                PartyRestriction.ANY -> true
                PartyRestriction.THIRD_PARTY_ONLY -> isThirdParty
                PartyRestriction.FIRST_PARTY_ONLY -> !isThirdParty
            }
            if (partyOk && rule.matches(lowerUrl)) {
                return BlockDecision(
                    blocked = true,
                    matchedRule = rule.rawPattern,
                    category = BlockCategory.URL_RULE
                )
            }
        }

        return BlockDecision(blocked = false)
    }

    private fun matchAdSubdomainHeuristic(reqHost: String, isThirdParty: Boolean): String? {
        val labels = reqHost.split('.')
        val registrable = registrableDomain(reqHost)
        val regLabels = registrable.split('.').size
        // Must have at least one subdomain label above the registrable domain
        if (labels.size <= regLabels) return null

        val firstLabel = labels[0]
        if (firstLabel in ALWAYS_AD_SUBDOMAIN_LABELS) {
            return firstLabel
        }
        if (firstLabel.startsWith("admicro") || firstLabel.startsWith("pagead") ||
            firstLabel.startsWith("adserver") || firstLabel.startsWith("adservice")
        ) {
            return firstLabel
        }
        if (isThirdParty && firstLabel in THIRD_PARTY_AD_SUBDOMAIN_LABELS) {
            return firstLabel
        }
        return null
    }

    /**
     * Generates a fault-isolated, chunked CSS stylesheet that hides generic and site-specific
     * ad elements for [pageHost].
     *
     * Selectors are chunked so a single unsupported selector can never invalidate the entire
     * stylesheet in Chromium WebView.
     */
    fun buildCosmeticCss(pageHost: String?): String {
        val snapshot = snapshotRef.get()
        val selectors = LinkedHashSet<String>(snapshot.genericCosmeticSelectors.size + 32)
        selectors.addAll(snapshot.genericCosmeticSelectors)

        if (!pageHost.isNullOrBlank()) {
            val normalized = DomainTrie.normalizeDomain(pageHost)
            if (normalized != null) {
                // Match exact host and parent suffixes (e.g. m.youtube.com -> youtube.com)
                val labels = normalized.split('.')
                for (i in labels.indices) {
                    val suffix = labels.subList(i, labels.size).joinToString(".")
                    snapshot.domainCosmeticSelectors[suffix]?.let { selectors.addAll(it) }
                }
            }
        }

        if (selectors.isEmpty()) return ""

        val declaration =
            "{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;max-height:0!important;overflow:hidden!important;pointer-events:none!important;}"
        val sb = StringBuilder(selectors.size * 28)
        val list = selectors.toList()
        var idx = 0
        while (idx < list.size) {
            val end = minOf(idx + COSMETIC_CHUNK_SIZE, list.size)
            for (j in idx until end) {
                if (j > idx) sb.append(',')
                sb.append(list[j])
            }
            sb.append(declaration)
            idx = end
        }
        return sb.toString()
    }

    private class SnapshotBuilder {
        private val blockedDomains = DomainTrie()
        private val blockedThirdPartyDomains = DomainTrie()
        private val exceptionDomains = DomainTrie()
        private val urlRules = ArrayList<UrlPatternRule>()
        private val seenUrlRules = HashSet<String>()
        private val genericCosmetic = LinkedHashSet<String>()
        private val domainCosmetic = HashMap<String, LinkedHashSet<String>>()

        fun parseLine(rawLine: String) {
            val line = rawLine.trim()
            if (line.isEmpty() || (line.startsWith("#") && !line.startsWith("##")) ||
                line.startsWith("!") || line.startsWith("[")
            ) {
                return
            }

            // Skip unsupported extended cosmetic/scriptlet rules
            if (line.contains("#@#") || line.contains("#?#") || line.contains("##+js") ||
                line.contains("#$#") || line.contains("#@?#")
            ) {
                return
            }

            // Cosmetic rules: ##selector or domain1,domain2##selector
            val cosmeticIdx = line.indexOf("##")
            if (cosmeticIdx >= 0) {
                val domainsPart = line.substring(0, cosmeticIdx).trim()
                val selector = line.substring(cosmeticIdx + 2).trim()
                if (!isSafeStandardCssSelector(selector)) {
                    return
                }
                if (domainsPart.isEmpty()) {
                    // Cap generic cosmetic rules to keep CSS injection fast even with EasyList
                    if (genericCosmetic.size < MAX_GENERIC_COSMETIC_RULES) {
                        genericCosmetic.add(selector)
                    }
                } else {
                    domainsPart.split(',').forEach { rawDomain ->
                        if (!rawDomain.startsWith("~")) {
                            val d = DomainTrie.normalizeDomain(rawDomain)
                            if (d != null) {
                                val set = domainCosmetic.getOrPut(d) { LinkedHashSet() }
                                if (set.size < MAX_PER_DOMAIN_COSMETIC_RULES) {
                                    set.add(selector)
                                }
                            }
                        }
                    }
                }
                return
            }

            // Exception rules: @@||domain.com^
            if (line.startsWith("@@||")) {
                val optionsPart = if (line.contains('$')) line.substringAfter('$').lowercase() else ""
                // Only add pure domain exceptions (skip path/script-scoped exceptions)
                val body = line.removePrefix("@@||").substringBefore('$').trimEnd('^')
                if (!body.contains('/') && !body.contains('*') && !optionsPart.contains("domain=")) {
                    if (DomainTrie.normalizeDomain(body) != null) {
                        exceptionDomains.insert(body)
                    }
                }
                return
            }
            if (line.startsWith("@@")) return

            // Hosts file format: 0.0.0.0 example.com or 127.0.0.1 example.com
            if (line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ") ||
                line.startsWith("0.0.0.0\t") || line.startsWith("127.0.0.1\t")
            ) {
                val afterIp = line.dropWhile { !it.isWhitespace() }.trimStart()
                val domain = afterIp.substringBefore(' ').substringBefore('\t').substringBefore('#').trim()
                if (domain != "localhost" && domain != "localhost.localdomain" &&
                    domain != "0.0.0.0" && domain != "broadcasthost"
                ) {
                    blockedDomains.insert(domain)
                }
                return
            }

            // Split options ($third-party, $script, etc.)
            val dollarIdx = line.indexOf('$')
            val patternPart = if (dollarIdx >= 0) line.substring(0, dollarIdx).trim() else line
            val optionsPart = if (dollarIdx >= 0) line.substring(dollarIdx + 1).lowercase() else ""

            val restriction = when {
                optionsPart.contains("~third-party") || optionsPart.contains("first-party") || optionsPart.contains("1p") ->
                    PartyRestriction.FIRST_PARTY_ONLY
                optionsPart.contains("third-party") || optionsPart.contains("3p") ->
                    PartyRestriction.THIRD_PARTY_ONLY
                else -> PartyRestriction.ANY
            }

            // Skip complex scoped/CSP/redirect/popup-only options to keep runtime fast and false-positive free
            if (optionsPart.contains("domain=") || optionsPart.contains("csp=") ||
                optionsPart.contains("redirect") || optionsPart.contains("removeparam") ||
                optionsPart.contains("badfilter")
            ) {
                return
            }

            // Skip regex rules /.../ (only when containing regex metacharacters, not normal /path/ rules)
            if (patternPart.startsWith("/") && patternPart.endsWith("/") && patternPart.length > 2 &&
                patternPart.any { it == '\\' || it == '(' || it == ')' || it == '[' || it == ']' || it == '+' || it == '|' || it == '^' }
            ) {
                return
            }

            // ABP domain anchor: ||example.com^ or ||example.com/ads/
            if (patternPart.startsWith("||")) {
                val stripped = patternPart.removePrefix("||")
                val cleanDomain = stripped.trimEnd('^')
                if (!cleanDomain.contains('/') && !cleanDomain.contains('*') && !cleanDomain.contains('^')) {
                    if (restriction == PartyRestriction.THIRD_PARTY_ONLY) {
                        blockedThirdPartyDomains.insert(cleanDomain)
                    } else if (restriction == PartyRestriction.ANY) {
                        blockedDomains.insert(cleanDomain)
                    }
                    return
                }
                val urlSub = stripped.replace("^", "/").lowercase()
                if (urlSub.length >= 6) {
                    addUrlRule(urlSub, restriction)
                }
                return
            }

            // Plain domain line (e.g. doubleclick.net)
            if (!patternPart.contains('/') && !patternPart.contains('*') && patternPart.contains('.')) {
                val candidate = DomainTrie.normalizeDomain(patternPart)
                if (candidate != null) {
                    if (restriction == PartyRestriction.THIRD_PARTY_ONLY) {
                        blockedThirdPartyDomains.insert(candidate)
                    } else {
                        blockedDomains.insert(candidate)
                    }
                }
                return
            }

            // URL path/substring rule (e.g. /pagead/$third-party or /ads/*.js)
            if (patternPart.startsWith("/") && patternPart.length >= 5) {
                addUrlRule(patternPart.lowercase().replace("^", "/"), restriction)
            }
        }

        private fun isSafeStandardCssSelector(selector: String): Boolean {
            if (selector.isEmpty() || selector.length > 180) return false
            if (selector.contains('{') || selector.contains('}') || selector.contains(';')) return false
            val lower = selector.lowercase()
            for (bad in UNSUPPORTED_COSMETIC_TOKENS) {
                if (lower.contains(bad)) return false
            }
            return true
        }

        private fun addUrlRule(pattern: String, restriction: PartyRestriction) {
            if (urlRules.size >= MAX_URL_PATTERN_RULES) return
            val parts = pattern.split('*').filter { it.isNotEmpty() }
            if (parts.isEmpty() || parts.size > 3) return
            if (parts.sumOf { it.length } < 5) return
            val key = "$pattern|${restriction.name}"
            if (seenUrlRules.add(key)) {
                urlRules.add(UrlPatternRule(parts = parts, rawPattern = pattern, partyRestriction = restriction))
            }
        }

        fun build(): FilterSnapshot {
            return FilterSnapshot(
                blockedDomains = blockedDomains,
                blockedThirdPartyDomains = blockedThirdPartyDomains,
                exceptionDomains = exceptionDomains,
                urlRules = urlRules,
                genericCosmeticSelectors = genericCosmetic.toList(),
                domainCosmeticSelectors = domainCosmetic.mapValues { it.value.toList() }
            )
        }
    }

    companion object {
        private const val COSMETIC_CHUNK_SIZE = 12
        private const val MAX_GENERIC_COSMETIC_RULES = 350
        private const val MAX_PER_DOMAIN_COSMETIC_RULES = 80
        private const val MAX_URL_PATTERN_RULES = 6000

        private val UNSUPPORTED_COSMETIC_TOKENS = listOf(
            ":-abp-",
            ":has-text(",
            ":matches-css(",
            ":matches-attr(",
            ":matches-path(",
            ":xpath(",
            ":upward(",
            ":style(",
            ":remove(",
            ":remove-attr(",
            ":remove-class(",
            ":others(",
            ":watch-attr(",
            ":min-text-length(",
            "##+js"
        )

        private val ALWAYS_AD_SUBDOMAIN_LABELS = setOf(
            "ads", "adserver", "adservice", "adsystem", "adtrack", "adtracker",
            "adclick", "adclicks", "adnetwork", "adnxs", "adx", "pagead", "pagead2",
            "popads", "popunder", "telemetry", "metrics", "metric", "tracker", "tracking",
            "pixel", "pixels", "beacon", "beacons", "prebid", "adstats", "adlog", "adlogs",
            "adbanner", "adbanners", "sponsored", "adimg", "admedia", "advert", "adverts",
            "advertising", "googleads", "afs", "tpc"
        )

        private val THIRD_PARTY_AD_SUBDOMAIN_LABELS = setOf(
            "ad", "analytics", "stats", "stat", "log", "logs", "logging",
            "collect", "events", "event", "ping", "clicks", "banner", "banners",
            "rtb", "ssp", "dsp", "bid", "bidder", "bidding", "px", "trk", "tr", "hb"
        )

        private val MULTI_PART_TLDS = setOf(
            "co.uk", "org.uk", "ac.uk", "gov.uk",
            "com.au", "net.au", "org.au",
            "co.jp", "ne.jp", "or.jp",
            "com.vn", "net.vn", "org.vn", "edu.vn", "gov.vn",
            "com.br", "com.mx", "com.sg", "com.hk", "com.tw", "com.cn",
            "co.in", "co.nz", "co.za", "co.kr", "com.tr", "com.ua"
        )

        /**
         * Fast, exception-free host extractor.
         *
         * Unlike java.net.URI(url), this NEVER fails on unescaped characters (|, {, }, [, ], ^, spaces)
         * that ad networks frequently embed in query strings.
         */
        fun extractHost(url: String): String? {
            val trimmed = url.trim()
            val schemeEnd = trimmed.indexOf("://")
            val hostStart = if (schemeEnd >= 0) schemeEnd + 3 else 0
            if (hostStart >= trimmed.length) return null

            var authorityEnd = trimmed.length
            for (i in hostStart until trimmed.length) {
                val ch = trimmed[i]
                if (ch == '/' || ch == '?' || ch == '#') {
                    authorityEnd = i
                    break
                }
            }
            if (authorityEnd <= hostStart) return null

            var authority = trimmed.substring(hostStart, authorityEnd)
            val atIdx = authority.lastIndexOf('@')
            if (atIdx >= 0) {
                authority = authority.substring(atIdx + 1)
            }
            if (authority.isEmpty()) return null

            val host = if (authority.startsWith("[")) {
                val closing = authority.indexOf(']')
                if (closing <= 1) return null
                authority.substring(0, closing + 1)
            } else {
                val colon = authority.indexOf(':')
                if (colon >= 0) authority.substring(0, colon) else authority
            }

            return host.lowercase().trimEnd('.').takeIf { it.isNotEmpty() }
        }

        fun registrableDomain(host: String): String {
            val normalized = host.lowercase().trimEnd('.')
            val parts = normalized.split('.')
            if (parts.size <= 2) return normalized
            val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
            return if (lastTwo in MULTI_PART_TLDS && parts.size >= 3) {
                "${parts[parts.size - 3]}.$lastTwo"
            } else {
                lastTwo
            }
        }

        fun isSameSite(hostA: String, hostB: String): Boolean {
            return registrableDomain(hostA) == registrableDomain(hostB)
        }
    }
}
