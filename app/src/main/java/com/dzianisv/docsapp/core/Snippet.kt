package com.dzianisv.docsapp.core

/**
 * Search-result snippets (wireframe screen 10): the matched OCR text in
 * context, so the user sees WHY a document hit. Pure string logic —
 * unit-testable on the JVM.
 */
object Snippet {
    /** Query terms, split on whitespace, blanks dropped. */
    fun terms(query: String): List<String> =
        query.split(Regex("\\s+")).map { it.trim() }.filter { it.isNotEmpty() }

    /** True when every term appears (case-insensitive) in at least one haystack. */
    fun matchesAll(query: String, vararg haystacks: String?): Boolean {
        val ts = terms(query)
        if (ts.isEmpty()) return true
        val joined = haystacks.filterNotNull().joinToString("\n")
        return ts.all { joined.contains(it, ignoreCase = true) }
    }

    /**
     * A window of [text] around the first occurrence of any query term,
     * with ellipses where text was cut. Returns null when no term occurs
     * in [text] (the hit came from a field, not the OCR text).
     */
    fun around(text: String, query: String, radius: Int = 42): String? {
        if (text.isBlank()) return null
        val flat = text.replace(Regex("\\s+"), " ").trim()
        var bestIndex = -1
        var bestTermLength = 0
        for (term in terms(query)) {
            val idx = flat.indexOf(term, ignoreCase = true)
            if (idx >= 0 && (bestIndex < 0 || idx < bestIndex)) {
                bestIndex = idx
                bestTermLength = term.length
            }
        }
        if (bestIndex < 0) return null
        val start = (bestIndex - radius).coerceAtLeast(0)
        val end = (bestIndex + bestTermLength + radius).coerceAtMost(flat.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < flat.length) "…" else ""
        return prefix + flat.substring(start, end).trim() + suffix
    }
}
