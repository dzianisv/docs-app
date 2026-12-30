package com.dzianisv.docsapp.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Optional Gemini refinement of the rule-based extraction.
 * One REST call to Gemini Flash-Lite with the OCR text; strict JSON out.
 *
 * Two routes reach Gemini (app-builder §13 — a shipped app never carries
 * a permanent raw key):
 *  - direct: the user's own AI Studio key from Settings ([refineDetailed]);
 *  - proxy: the DocsApp LLM proxy holds the key server-side (ProxyClient).
 *
 * [refineDetailed] distinguishes an auth rejection (the key is dead —
 * the caller must surface it) from an ordinary failure (the caller
 * silently falls back to the rule extractor).
 */
object GeminiClient {
    private const val MODEL = "gemini-2.5-flash-lite"

    sealed interface RefineResult {
        data class Ok(val doc: ExtractedDoc) : RefineResult

        /** Provider rejected the credential (401/403, API_KEY_INVALID). */
        object KeyRejected : RefineResult

        /** Network error, 429, 5xx, unparseable answer — not the key. */
        object Failed : RefineResult
    }

    /** Back-compat wrapper: the refined doc, or null on any failure. */
    suspend fun refine(apiKey: String, ocrText: String): ExtractedDoc? =
        (refineDetailed(apiKey, ocrText) as? RefineResult.Ok)?.doc

    suspend fun refineDetailed(apiKey: String, ocrText: String): RefineResult =
        withContext(Dispatchers.IO) {
            try {
                val prompt = """
                    You name scanned documents. From the OCR text below return ONLY a JSON object:
                    {"category": "...", "date": "YYYY-MM-DD or null", "issuer": "... or null",
                     "amount": "123.45 or null", "desc": "1-3 words or null", "confidence": 0.0-1.0}
                    category must be one of: ${Categories.ALL.joinToString(", ")}.
                    OCR text:
                    ${ocrText.take(6000)}
                """.trimIndent()
                val body = JSONObject().apply {
                    put("contents", JSONArray().put(JSONObject().apply {
                        put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    }))
                    put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
                }
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("x-goog-api-key", apiKey)
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = try {
                        conn.errorStream?.bufferedReader()?.readText() ?: ""
                    } catch (e: Exception) {
                        ""
                    }
                    val rejected = code == 401 || code == 403 ||
                        err.contains("API_KEY_INVALID") || err.contains("API key not valid")
                    return@withContext if (rejected) RefineResult.KeyRejected else RefineResult.Failed
                }
                val response = conn.inputStream.bufferedReader().readText()
                val text = JSONObject(response)
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                    .getString("text")
                val doc = parseRefinement(text)
                if (doc != null) RefineResult.Ok(doc) else RefineResult.Failed
            } catch (e: Exception) {
                RefineResult.Failed
            }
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
