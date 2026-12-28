package io.veilbrowser.app.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainTrieTest {

    @Test
    fun matchesExactAndSubdomainsOnly() {
        val trie = DomainTrie()
        trie.insert("doubleclick.net")
        trie.insert("analytics.google.com")

        assertTrue(trie.matches("doubleclick.net"))
        assertTrue(trie.matches("ad.doubleclick.net"))
        assertTrue(trie.matches("stats.g.doubleclick.net"))
        assertEquals("doubleclick.net", trie.findMatch("SUB.AD.DOUBLECLICK.NET."))

        // Must NOT match partial label suffix
        assertFalse(trie.matches("notdoubleclick.net"))
        assertNull(trie.findMatch("google.com"))
        assertTrue(trie.matches("analytics.google.com"))
        assertTrue(trie.matches("region1.analytics.google.com"))
    }

    @Test
    fun prunesRedundantSubdomains() {
        val trie = DomainTrie()
        assertTrue(trie.insert("a.b.tracker.com"))
        assertTrue(trie.insert("tracker.com"))
        assertFalse(trie.insert("sub.tracker.com"))
        assertEquals("tracker.com", trie.findMatch("a.b.tracker.com"))
    }
}
