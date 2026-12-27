package io.veilbrowser.app.privacy

/**
 * Memory-efficient reversed-label domain Trie.
 *
 * Inserting "doubleclick.net" stores path ["net", "doubleclick"] as terminal,
 * matching "doubleclick.net", "stats.g.doubleclick.net", etc. in O(labels) time
 * with zero regex overhead on WebView I/O threads.
 */
class DomainTrie {
    private class Node {
        var isTerminal: Boolean = false
        var children: HashMap<String, Node>? = null
    }

    private val root = Node()
    private var entryCount = 0

    val size: Int
        get() = entryCount

    fun insert(rawDomain: String): Boolean {
        val domain = normalizeDomain(rawDomain) ?: return false
        val labels = domain.split('.')
        var current = root
        for (i in labels.lastIndex downTo 0) {
            val label = labels[i]
            if (label.isEmpty()) return false
            if (current.isTerminal) {
                // Parent suffix is already covered (e.g., doubleclick.net covers a.doubleclick.net)
                return false
            }
            val children = current.children ?: HashMap<String, Node>(2).also { current.children = it }
            current = children.getOrPut(label) { Node() }
        }
        if (!current.isTerminal) {
            current.isTerminal = true
            // Prune redundant deeper subdomains already covered by this parent domain
            current.children = null
            entryCount++
            return true
        }
        return false
    }

    /**
     * Returns the matched rule domain (e.g. "doubleclick.net") if [rawHost] is equal to
     * or a subdomain of any domain in this trie, or null if not matched.
     */
    fun findMatch(rawHost: String): String? {
        val host = normalizeDomain(rawHost) ?: return null
        val labels = host.split('.')
        var current = root
        val matchedLabels = ArrayList<String>(labels.size)
        for (i in labels.lastIndex downTo 0) {
            val label = labels[i]
            val next = current.children?.get(label) ?: return null
            matchedLabels.add(label)
            current = next
            if (current.isTerminal) {
                matchedLabels.reverse()
                return matchedLabels.joinToString(".")
            }
        }
        return null
    }

    fun matches(rawHost: String): Boolean = findMatch(rawHost) != null

    companion object {
        fun normalizeDomain(input: String): String? {
            val trimmed = input.trim().lowercase().trimEnd('.')
            if (trimmed.isEmpty() || trimmed.length > 253) return null
            if (trimmed.contains('/') || trimmed.contains(' ') || trimmed.contains('*')) return null
            return trimmed
        }
    }
}
