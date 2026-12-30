package com.dzianisv.docsapp.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The DocsApp LLM proxy (app-builder §13): a Cloudflare Worker that
 * holds the Gemini API key server-side. The app ships NO Gemini key —
 * only the proxy URL and a shared app token (a speed bump that keeps
 * casual callers off the endpoint; it is not the provider key and
 * leaking it costs nothing but a token rotation).
 *
 * Revocation contract: if the server-side key is revoked, the proxy
 * answers 401/403 and the app falls back to on-device rules and shows
 * the "AI naming is unavailable — update DocsApp" prompt
 * (GeminiClient.RefineResult.KeyRejected on this route).
 *
 * History: v0.1.18 briefly pointed at a Firebase Cloud Function
 * (Den's order), but Firebase needs a billing account that was never
 * approved, so it never deployed. Den's final call (2026-12-29):
 * "Use cloudflare if it is better / whatever works best" - v0.1.19
 * restored this Worker endpoint and its app token. The Firebase
 * source stays in proxy/firebase/ as an unused alternative.
 */
object AiProxy {
    const val DEFAULT_URL = "https://docsapp-llm-proxy.vibetech-webagent.workers.dev"
    const val PLAY_URL = "https://play.google.com/store/apps/details?id=com.dzianisv.docsapp"

    // App token, XOR-masked so it does not sit in the dex as a plain
    // string. Generated per release line; the matching value is the
    // Worker's APP_TOKEN secret (source copy: Bitwarden SM shared_infra
    // DOCSAPP_PROXY_APP_TOKEN).
    private val MASK = byteArrayOf(
        -81, -86, -51, 58, -20, -8, 92, 48, -86, 122, 49, -81, -26, -93, -111, -3
    )
    private val DATA = byteArrayOf(
        -101, -100, -82, 3, -38, -103, 61, 83, -99, 24, 3, -103, -128, -102, -93, -50, -53, -99, -2, 8, -119, -99, 63, 8, -109, 31, 83, -54, -44, -63, -90, -104, -50, -52, -5, 12, -43, -64, 105, 86, -102, 78, 4, -105, -47, -111, -93, -53, -105, -99, -82, 12, -120, -99, 61, 7, -104, 67, 87, -102, -45, -112, -95, -56
    )

    fun appToken(): String {
        val out = ByteArray(DATA.size)
        for (i in DATA.indices) {
            out[i] = (DATA[i].toInt() xor MASK[i % MASK.size].toInt()).toByte()
        }
        return String(out, Charsets.UTF_8)
    }
}

object ProxyClient {
    suspend fun refine(
        baseUrl: String,
        ocrText: String,
        fileName: String?
    ): GeminiClient.RefineResult = withContext(Dispatchers.IO) {
        try {
            val base = baseUrl.trim().trimEnd('/')
            val body = JSONObject().apply {
                put("ocrText", ocrText.take(6000))
                put("fileName", fileName ?: "")
            }
            val conn = URL("$base/refine").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("X-App-Token", AiProxy.appToken())
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            when (val code = conn.responseCode) {
                in 200..299 -> {
                    val response = conn.inputStream.bufferedReader().readText()
                    val doc = GeminiClient.parseRefinement(response)
                    if (doc != null) GeminiClient.RefineResult.Ok(doc)
                    else GeminiClient.RefineResult.Failed
                }
                // 401 = our app token was rotated/rejected, 403 = the
                // proxy's key_dead signal. Both mean the built-in AI
                // route is dead until the app is updated.
                401, 403 -> GeminiClient.RefineResult.KeyRejected
                else -> {
                    android.util.Log.i(
                        "DocsAppPipeline",
                        "proxy refine failed http=$code — rules fallback"
                    )
                    GeminiClient.RefineResult.Failed
                }
            }
        } catch (e: Exception) {
            GeminiClient.RefineResult.Failed
        }
    }
}
