package io.veilbrowser.app.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlSanitizerTest {

    @Test
    fun stripsTrackingParamsWhilePreservingLegitimateQueryAndFragment() {
        val dirty = "https://example.com/article?id=42&utm_source=twitter&utm_medium=social&fbclid=abc123&lang=en#comments"
        val res = UrlSanitizer.sanitize(dirty)
        assertEquals("https://example.com/article?id=42&lang=en#comments", res.url)
        assertEquals(3, res.removedParamsCount)
        assertFalse(res.unwrappedRedirect)
    }

    @Test
    fun stripsContextualParamsOnlyOnTargetDomains() {
        val xUrl = "https://x.com/user/status/12345?s=20&t=xyz999"
        assertEquals("https://x.com/user/status/12345", UrlSanitizer.sanitize(xUrl).url)

        // On an unrelated site, ?s= is often the search query and must NOT be stripped
        val blogSearch = "https://myblog.org/?s=android+privacy"
        assertEquals(blogSearch, UrlSanitizer.sanitize(blogSearch).url)
    }

    @Test
    fun unwrapsFacebookAndGoogleRedirectorsAndStripsParams() {
        val fb = "https://l.facebook.com/l.php?u=https%3A%2F%2Fnews.example.org%2Fstory%3Futm_campaign%3Dshare%26page%3D2&h=AT0xxx"
        val res = UrlSanitizer.sanitize(fb)
        assertTrue(res.unwrappedRedirect)
        assertEquals("https://news.example.org/story?page=2", res.url)

        val google = "https://www.google.com/url?q=https%3A%2F%2Ffsf.org%2F%3Fgclid%3D999&sa=U"
        val gRes = UrlSanitizer.sanitize(google)
        assertTrue(gRes.unwrappedRedirect)
        assertEquals("https://fsf.org/", gRes.url)
    }

    @Test
    fun resolvesOmniboxInputToHttpsDomainLocalhostOrSearch() {
        val ddg = "https://duckduckgo.com/?q=%s"
        assertEquals("https://wikipedia.org", UrlSanitizer.resolveOmniboxInput("wikipedia.org", ddg))
        assertEquals("http://localhost:8080/test", UrlSanitizer.resolveOmniboxInput("localhost:8080/test", ddg))
        assertEquals("http://192.168.1.1", UrlSanitizer.resolveOmniboxInput("192.168.1.1", ddg))
        assertEquals(
            "https://duckduckgo.com/?q=privacy+android+browser",
            UrlSanitizer.resolveOmniboxInput("privacy android browser", ddg)
        )
    }
}
