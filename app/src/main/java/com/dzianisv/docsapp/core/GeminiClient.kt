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
 * Any failure returns null and the caller falls back to rules.
 */
object GeminiClient {
    private const val MODEL = "gemini-2.5-flash-lite"

    suspend fun refine(apiKey: String, ocrText: String): ExtractedDoc? = withContext(Dispatchers.IO) {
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
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent?key=$apiKey")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return@withContext null
            val response = conn.inputStream.bufferedReader().readText()
            val text = JSONObject(response)
                .getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                .getString("text")
            val json = JSONObject(text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
            val category = json.optString("category", "Other")
            if (category !in Categories.ALL) return@withContext null
            fun nullable(key: String): String? {
                if (!json.has(key) || json.isNull(key)) return null
                return json.optString(key).takeIf { it.isNotBlank() && it != "null" }
            }
            ExtractedDoc(
                category = category,
                isoDate = nullable("date"),
                issuer = nullable("issuer"),
                amount = nullable("amount"),
                desc = nullable("desc"),
                confidence = json.optDouble("confidence", 0.5)
            )
        } catch (e: Exception) {
            null
        }
    }
}
