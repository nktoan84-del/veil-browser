package io.veilbrowser.app.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpsAndIntentGuardTest {

    @Test
    fun httpsOnlyUpgradesPublicHttpAndExemptsLocalAndAllowedHosts() {
        val upgrade = HttpsOnlyGuard.evaluate(
            url = "http://example.com/path?a=1",
            httpsOnlyEnabled = true,
            sessionAllowedHttpHosts = emptySet()
        )
        assertTrue(upgrade is HttpsDecision.Upgrade)
        assertEquals("https://example.com/path?a=1", (upgrade as HttpsDecision.Upgrade).upgradedUrl)

        assertEquals(HttpsDecision.Allow, HttpsOnlyGuard.evaluate("http://localhost:3000", true, emptySet()))
        assertEquals(HttpsDecision.Allow, HttpsOnlyGuard.evaluate("http://192.168.1.50/admin", true, emptySet()))
        assertEquals(HttpsDecision.Allow, HttpsOnlyGuard.evaluate("http://10.0.0.5/", true, emptySet()))
        assertEquals(HttpsDecision.Allow, HttpsOnlyGuard.evaluate("http://172.16.0.10/", true, emptySet()))
        assertEquals(
            HttpsDecision.Allow,
            HttpsOnlyGuard.evaluate("http://duckduckgogg42xjoc72x3sjasowoarfbgcmvfimaftt6twagswzczad.onion/", true, emptySet())
        )
        assertEquals(
            HttpsDecision.Allow,
            HttpsOnlyGuard.evaluate("http://legacy.example.com/", true, setOf("legacy.example.com"))
        )
        assertEquals(
            HttpsDecision.Allow,
            HttpsOnlyGuard.evaluate("http://example.com/", false, emptySet())
        )
    }

    @Test
    fun externalIntentGuardBlocksUnsafeSchemesAndPromptsOnExternalApps() {
        assertEquals(IntentGuardDecision.AllowInWebView, ExternalIntentGuard.inspect("https://example.com"))
        assertEquals(IntentGuardDecision.AllowInWebView, ExternalIntentGuard.inspect("about:blank"))
        assertTrue(ExternalIntentGuard.inspect("file:///etc/hosts") is IntentGuardDecision.BlockSilently)
        assertTrue(ExternalIntentGuard.inspect("content://com.android.contacts/data") is IntentGuardDecision.BlockSilently)
        assertTrue(ExternalIntentGuard.inspect("javascript:alert(1)") is IntentGuardDecision.BlockSilently)

        assertTrue(ExternalIntentGuard.inspect("mailto:security@example.com") is IntentGuardDecision.AskUser)
        assertTrue(ExternalIntentGuard.inspect("tel:+123456789") is IntentGuardDecision.AskUser)

        val intentUri =
            "intent://open#Intent;scheme=https;package=com.example.shop;S.browser_fallback_url=https%3A%2F%2Fexample.com%2Fshop;end"
        val intentDecision = ExternalIntentGuard.inspect(intentUri)
        assertTrue(intentDecision is IntentGuardDecision.AskUser)
        val pending = (intentDecision as IntentGuardDecision.AskUser).pendingIntent
        assertEquals("https://example.com/shop", pending.fallbackWebUrl)
        assertTrue(pending.displayTarget.contains("com.example.shop"))
    }
}
