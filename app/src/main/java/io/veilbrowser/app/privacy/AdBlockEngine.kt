package io.veilbrowser.app.privacy

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.URI
import java.util.concurrent.atomic.AtomicReference

data class BlockDecision(
    val blocked: Boolean,
    val matchedRule: String? = null,
    val category: BlockCategory = BlockCategory.NONE
)

enum class BlockCategory {
    NONE,
    DOMAIN,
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
 * - URL substring pattern rules (/ads/banner$third-party, /cdn-cgi/rum)
 * - Cosmetic CSS rules (##.ad-slot, youtube.com##ytd-ad-slot-renderer)
 */
class AdBlockEngine {

    private data class UrlPatternRule(
        val pattern: String,
        val partyRestriction: PartyRestriction
    )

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

        // 3. URL path/pattern rules
        val lowerUrl = requestUrl.lowercase()
        for (rule in snapshot.urlRules) {
            val partyOk = when (rule.partyRestriction) {
                PartyRestriction.ANY -> true
                PartyRestriction.THIRD_PARTY_ONLY -> isThirdParty
                PartyRestriction.FIRST_PARTY_ONLY -> !isThirdParty
            }
            if (partyOk && lowerUrl.contains(rule.pattern)) {
                return BlockDecision(
                    blocked = true,
                    matchedRule = rule.pattern,
                    category = BlockCategory.URL_RULE
                )
            }
        }

        return BlockDecision(blocked = false)
    }

    /**
     * Generates a compact CSS stylesheet that hides generic and site-specific ad elements
     * for [pageHost].
     */
    fun buildCosmeticCss(pageHost: String?): String {
        val snapshot = snapshotRef.get()
        val selectors = LinkedHashSet<String>(snapshot.genericCosmeticSelectors.size + 16)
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
        return selectors.joinToString(separator = ",") +
            "{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;max-height:0!important;overflow:hidden!important;pointer-events:none!important;}"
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
            if (line.contains("#@#") || line.contains("#?#") || line.contains("##+js")) {
                return
            }

            // Cosmetic rules: ##selector or domain1,domain2##selector
            val cosmeticIdx = line.indexOf("##")
            if (cosmeticIdx >= 0) {
                val domainsPart = line.substring(0, cosmeticIdx).trim()
                val selector = line.substring(cosmeticIdx + 2).trim()
                if (selector.isEmpty() || selector.length > 200 || selector.contains('{') || selector.contains('}')) {
                    return
                }
                if (domainsPart.isEmpty()) {
                    genericCosmetic.add(selector)
                } else {
                    domainsPart.split(',').forEach { rawDomain ->
                        if (!rawDomain.startsWith("~")) {
                            val d = DomainTrie.normalizeDomain(rawDomain)
                            if (d != null) {
                                domainCosmetic.getOrPut(d) { LinkedHashSet() }.add(selector)
                            }
                        }
                    }
                }
                return
            }

            // Exception rules: @@||domain.com^
            if (line.startsWith("@@||")) {
                val body = line.removePrefix("@@||").substringBefore('$').trimEnd('^', '/')
                if (DomainTrie.normalizeDomain(body) != null) {
                    exceptionDomains.insert(body)
                }
                return
            }
            if (line.startsWith("@@")) return

            // Hosts file format: 0.0.0.0 example.com or 127.0.0.1 example.com
            if (line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ") ||
                line.startsWith("0.0.0.0\t") || line.startsWith("127.0.0.1\t")
            ) {
                val domain = line.substringAfter(' ').substringAfter('\t')
                    .trim().substringBefore(' ').substringBefore('#').trim()
                if (domain != "localhost" && domain != "localhost.localdomain" && domain != "0.0.0.0") {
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

            // Skip rules with domain= scoping or complex regex to keep runtime fast and false-positive free
            if (optionsPart.contains("domain=") || optionsPart.contains("csp=") || optionsPart.contains("redirect")) {
                return
            }

            // ABP domain anchor: ||example.com^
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
                // Domain + path rule (e.g. ||example.com/ads/)
                val urlSub = stripped.replace("^", "/").lowercase()
                if (!urlSub.contains('*') && urlSub.length >= 6) {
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

            // URL path/substring rule (e.g. /pagead/$third-party)
            if (patternPart.startsWith("/") && !patternPart.contains('*') && patternPart.length >= 5) {
                addUrlRule(patternPart.lowercase(), restriction)
            }
        }

        private fun addUrlRule(pattern: String, restriction: PartyRestriction) {
            val key = "$pattern|${restriction.name}"
            if (seenUrlRules.add(key)) {
                urlRules.add(UrlPatternRule(pattern, restriction))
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
        private val MULTI_PART_TLDS = setOf(
            "co.uk", "org.uk", "ac.uk", "gov.uk",
            "com.au", "net.au", "org.au",
            "co.jp", "ne.jp", "or.jp",
            "com.vn", "net.vn", "org.vn", "edu.vn", "gov.vn",
            "com.br", "com.mx", "com.sg", "com.hk", "com.tw", "com.cn",
            "co.in", "co.nz", "co.za", "co.kr", "com.tr", "com.ua"
        )

        fun extractHost(url: String): String? {
            return try {
                URI(url).host?.lowercase()?.trimEnd('.')
            } catch (_: Exception) {
                null
            }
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
