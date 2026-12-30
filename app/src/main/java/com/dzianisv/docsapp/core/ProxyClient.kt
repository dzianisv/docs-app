package com.dzianisv.docsapp.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The DocsApp LLM proxy (app-builder §13): a Firebase Cloud Function
 * (2nd gen, project gen-lang-client-0368579749) that holds the Gemini
 * API key server-side in Secret Manager. The app ships NO Gemini key —
 * only the proxy URL and a shared app token (a speed bump that keeps
 * casual callers off the endpoint; it is not the provider key and
 * leaking it costs nothing but a token rotation).
 *
 * History: v0.1.17 called a Cloudflare Worker; Den ordered the move to
 * Firebase on 2026-12-29 and v0.1.18 switched the endpoint. The Worker
 * is abandoned, not deleted.
 *
 * Revocation contract: if the server-side key is revoked, the proxy
 * answers 401/403 and the app falls back to on-device rules and shows
 * the "AI naming is unavailable — update DocsApp" prompt
 * (GeminiClient.RefineResult.KeyRejected on this route).
 */
object AiProxy {
    const val DEFAULT_URL = "https://us-central1-gen-lang-client-0368579749.cloudfunctions.net/docsapp"
    const val PLAY_URL = "https://play.google.com/store/apps/details?id=com.dzianisv.docsapp"

    // App token, XOR-masked so it does not sit in the dex as a plain
    // string. Generated per release line; the matching value is the
    // function's APP_TOKEN env var (source copy: Bitwarden SM
    // shared_infra DOCSAPP_FIREBASE_APP_TOKEN).
    private val MASK = byteArrayOf(
        55, -66, 47, 31, 49, 94, 93, -46,
        -50, -5, 17, -60, 61, 64, -53, 31
    )
    private val DATA = byteArrayOf(
        99, -13, 68, 85, 99, 59, 9, -102,
        -121, -82, 100, -67, 88, 12, -103, 108,
        118, -13, 66, 74, 89, 21, 110, -85,
        -70, -70, 71, -122, 126, 46, -5, 91,
        117, -33, 118, 69, 69, 25, 48, -103,
        -65, -106, 107, -13, 121, 15, -84, 81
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
