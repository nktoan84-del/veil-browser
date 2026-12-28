package io.veilbrowser.app.privacy

import org.junit.Assert.assertEquals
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
                "/videoplayback*&ctier=l",
                "##.ad-slot",
                "##div:-abp-has(.sponsored)",
                "##div:has-text(Sponsored)",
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

        // URL path & wildcard rules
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
        assertTrue(
            engine.shouldBlock(
                requestUrl = "https://rr1---sn.googlevideo.com/videoplayback?expire=1&ctier=L&id=1",
                pageUrl = "https://m.youtube.com/watch?v=abc",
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

        // Cosmetic CSS includes standard selectors and strips unsupported ABP/uBO pseudo-classes
        val ytCss = engine.buildCosmeticCss("m.youtube.com")
        assertTrue(ytCss.contains(".ad-slot"))
        assertTrue(ytCss.contains("ytd-ad-slot-renderer"))
        assertFalse(ytCss.contains(":-abp-has"))
        assertFalse(ytCss.contains(":has-text"))

        val otherCss = engine.buildCosmeticCss("wikipedia.org")
        assertTrue(otherCss.contains(".ad-slot"))
        assertFalse(otherCss.contains("ytd-ad-slot-renderer"))
    }

    @Test
    fun extractsHostAndBlocksRealAdUrlsWithUnescapedQueryCharacters() {
        val trickyGoogleAdUrl =
            "https://googleads.g.doubleclick.net/pagead/ads?client=ca-pub-123&format=320x100&u_tz=420&url=https://site.vn/a|b&extra={foo:[1,2]}^bar"
        assertEquals("googleads.g.doubleclick.net", AdBlockEngine.extractHost(trickyGoogleAdUrl))

        val engine = AdBlockEngine()
        engine.loadRuleLines(sequenceOf("doubleclick.net"))
        assertTrue(
            engine.shouldBlock(
                requestUrl = trickyGoogleAdUrl,
                pageUrl = "https://vnexpress.net/",
                isMainFrame = false
            ).blocked
        )
    }

    @Test
    fun subdomainHeuristicsCatchUnlistedAdAndTelemetryHostsSafely() {
        val engine = AdBlockEngine()
        assertTrue(
            engine.shouldBlock(
                requestUrl = "https://ads.random-vietnam-news.vn/banner.js",
                pageUrl = "https://random-vietnam-news.vn/",
                isMainFrame = false
            ).blocked
        )
        assertTrue(
            engine.shouldBlock(
                requestUrl = "https://telemetry.someapp.io/v1/send",
                pageUrl = "https://someapp.io/",
                isMainFrame = false
            ).blocked
        )
        // Must NOT false-positive on normal subdomains like login.example.com
        assertFalse(
            engine.shouldBlock(
                requestUrl = "https://login.example.com/auth.js",
                pageUrl = "https://example.com/",
                isMainFrame = false
            ).blocked
        )
    }

    @Test
    fun sameSiteRecognizesMultiPartPublicSuffixes() {
        assertTrue(AdBlockEngine.isSameSite("cdn.example.co.uk", "www.example.co.uk"))
        assertFalse(AdBlockEngine.isSameSite("ads.other.co.uk", "www.example.co.uk"))
        assertTrue(AdBlockEngine.isSameSite("static.vnexpress.com.vn", "vnexpress.com.vn"))
    }

    @Test
    fun bundledCoreAssetsLoadCleanlyAndBlockGlobalAndVietnameseTrackers() {
        val assetsDir = File("src/main/assets/filters")
        if (!assetsDir.exists()) return
        val engine = AdBlockEngine()
        val streams = listOf("core_domains.txt", "core_url_rules.txt", "core_cosmetic.txt")
            .map { File(assetsDir, it).inputStream() }
        val stats = engine.loadRules(streams)
        streams.forEach { it.close() }

        assertTrue("Expected > 400 core rules, got ${stats.totalRules}", stats.totalRules > 400)

        val mustBlock = listOf(
            "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
            "https://googleads.g.doubleclick.net/pagead/ads?adk=1&u=a|b{c}",
            "https://www.google-analytics.com/g/collect?v=2",
            "https://admicro1.vcmedia.vn/core/admcore.js",
            "https://st.eclick.vn/v1/banner.js",
            "https://api.adtima.vn/v2/ad?slot=1",
            "https://jsc.mgid.com/t/e/test.js",
            "https://imasdk.googleapis.com/js/sdkloader/ima3.js",
            "https://cdn.ampproject.org/v0/amp-ad-0.1.js"
        )
        for (url in mustBlock) {
            assertTrue(
                "Expected bundled rules to block $url",
                engine.shouldBlock(url, "https://vnexpress.net/", isMainFrame = false).blocked
            )
        }
    }
}
