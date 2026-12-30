package com.dzianisv.docsapp.core

import org.json.JSONObject

/**
 * AI refinement of the rule-based extraction: the result type and the
 * parser for a refinement object ({category, date, issuer, amount,
 * desc, confidence}).
 *
 * One route reaches Gemini (app-builder §13 — a shipped app never
 * carries a permanent raw key): the DocsApp LLM proxy holds the key
 * server-side and returns the refinement JSON (see ProxyClient). The
 * user's-own-key direct route was removed in v0.1.20 — it confused
 * users once the proxy existed ("Why we need API key configuration
 * now?").
 *
 * [RefineResult] distinguishes an auth rejection (the proxy reports
 * its server-side key dead — the caller surfaces the update prompt)
 * from an ordinary failure (the caller silently falls back to the
 * rule extractor).
 */
object GeminiClient {
    sealed interface RefineResult {
        data class Ok(val doc: ExtractedDoc) : RefineResult

        /** Provider rejected the credential (401/403, API_KEY_INVALID). */
        object KeyRejected : RefineResult

        /** Network error, 429, 5xx, unparseable answer — not the key. */
        object Failed : RefineResult
    }

    /**
     * Parse a refinement JSON object ({category, date, issuer, amount,
     * desc, confidence}) — the shape Gemini is prompted for and the
     * shape the LLM proxy returns. Null when the category is not in
     * the closed list or the JSON is malformed.
     */
    fun parseRefinement(raw: String): ExtractedDoc? = try {
        val json = JSONObject(
            raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        )
        parseRefinement(json)
    } catch (e: Exception) {
        null
    }

    fun parseRefinement(json: JSONObject): ExtractedDoc? {
        val category = json.optString("category", "Other")
        if (category !in Categories.ALL) return null
        fun nullable(key: String): String? {
            if (!json.has(key) || json.isNull(key)) return null
            return json.optString(key).takeIf { it.isNotBlank() && it != "null" }
        }
        return ExtractedDoc(
            category = category,
            isoDate = nullable("date"),
            issuer = nullable("issuer"),
            amount = nullable("amount"),
            desc = nullable("desc"),
            confidence = json.optDouble("confidence", 0.5)
        )
    }
}
