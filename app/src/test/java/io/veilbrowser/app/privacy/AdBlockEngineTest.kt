package io.veilbrowser.app.privacy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AdBlockEngineTest {

    @Test
    fun blocksDomainsThirdPartyUrlRulesAndRespectsExceptions() {
        val engine = AdBlockEngine()
        engine.loadRuleLines(
            sequenceOf(
                "# Comment",
                "! ABP Comment",
                "0.0.0.0 tracker.example.net",
                "||ads.network.org^",
                "||thirdparty-only.io^\$third-party",
                "@@||safe.ads.network.org^",
                "/pagead/\$third-party",
                "/cdn-cgi/rum",
                "##.ad-slot",
                "youtube.com##ytd-ad-slot-renderer"
            )
        )

        // Hosts & domain anchor blocking
        assertTrue(
            engine.shouldBlock(
                requestUrl = "https://sub.tracker.example.net/pixel.gif",
                pageUrl = "https://news.site.com/",
                isMainFrame = false
            ).blocked
        )
        assertTrue(
            engine.shouldBlock(
                requestUrl = "https://ads.network.org/banner.js",
                pageUrl = "https://news.site.com/",
                isMainFrame = false
            ).blocked
        )

        // Exception overrides block
        assertFalse(
            engine.shouldBlock(
                requestUrl = "https://safe.ads.network.org/script.js",
                pageUrl = "https://news.site.com/",
                isMainFrame = false
            ).blocked
        )

        // Third-party only rule: blocked on foreign page, allowed on same-site
        assertTrue(
            engine.shouldBlock(
                requestUrl = "https://cdn.thirdparty-only.io/track.js",
                pageUrl = "https://example.org/",
                isMainFrame = false
            ).blocked
        )
        assertFalse(
            engine.shouldBlock(
                requestUrl = "https://cdn.thirdparty-only.io/app.js",
                pageUrl = "https://www.thirdparty-only.io/home",
                isMainFrame = false
            ).blocked
        )

        // URL path rules
        assertTrue(
            engine.shouldBlock(
                requestUrl = "https://other.com/pagead/show.js",
                pageUrl = "https://blog.example.com/",
                isMainFrame = false
            ).blocked
        )
        assertFalse(
            engine.shouldBlock(
                requestUrl = "https://blog.example.com/pagead/internal.js",
                pageUrl = "https://blog.example.com/",
                isMainFrame = false
            ).blocked
        )
        assertTrue(
            engine.shouldBlock(
                requestUrl = "https://blog.example.com/cdn-cgi/rum",
                pageUrl = "https://blog.example.com/",
                isMainFrame = false
            ).blocked
        )

        // Main frame is never blocked by subresource filter rules
        assertFalse(
            engine.shouldBlock(
                requestUrl = "https://ads.network.org/",
                pageUrl = "https://news.site.com/",
                isMainFrame = true
            ).blocked
        )

        // Cosmetic CSS generation includes generic + matching domain rules
        val ytCss = engine.buildCosmeticCss("m.youtube.com")
        assertTrue(ytCss.contains(".ad-slot"))
        assertTrue(ytCss.contains("ytd-ad-slot-renderer"))

        val otherCss = engine.buildCosmeticCss("wikipedia.org")
        assertTrue(otherCss.contains(".ad-slot"))
        assertFalse(otherCss.contains("ytd-ad-slot-renderer"))
    }

    @Test
    fun sameSiteRecognizesMultiPartPublicSuffixes() {
        assertTrue(AdBlockEngine.isSameSite("cdn.example.co.uk", "www.example.co.uk"))
        assertFalse(AdBlockEngine.isSameSite("ads.other.co.uk", "www.example.co.uk"))
        assertTrue(AdBlockEngine.isSameSite("static.vnexpress.com.vn", "vnexpress.com.vn"))
    }

    @Test
    fun bundledCoreAssetsLoadCleanlyAndBlockKnownTrackers() {
        val assetsDir = File("src/main/assets/filters")
        if (!assetsDir.exists()) return
        val engine = AdBlockEngine()
        val streams = listOf("core_domains.txt", "core_url_rules.txt", "core_cosmetic.txt")
            .map { File(assetsDir, it).inputStream() }
        val stats = engine.loadRules(streams)
        streams.forEach { it.close() }

        assertTrue("Expected > 200 core rules, got ${stats.totalRules}", stats.totalRules > 200)
        assertTrue(
            engine.shouldBlock(
                "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
                "https://example.com/",
                isMainFrame = false
            ).blocked
        )
        assertTrue(
            engine.shouldBlock(
                "https://www.google-analytics.com/g/collect?v=2",
                "https://example.com/",
                isMainFrame = false
            ).blocked
        )
    }
}
