// DocsApp LLM proxy — Cloudflare Worker (app-builder §13).
//
// Holds the Gemini API key server-side (secret GEMINI_API_KEY) so the
// shipped app never carries a permanent raw key. The app calls
// POST /refine with {ocrText, fileName} and the X-App-Token header;
// the Worker calls Gemini Flash-Lite and returns the refinement JSON
// the app's GeminiClient already parses:
//   {category, date, issuer, amount, desc, confidence}
//
// Stateless: request/response bodies are never logged or stored.
//
// Secrets (set AFTER deploy, never in this file or the repo):
//   GEMINI_API_KEY — via Cloudflare dashboard or `wrangler secret put`
//   APP_TOKEN      — shared speed-bump token baked (obfuscated) into the app
//
// Error contract the app relies on:
//   401 {error:"bad_app_token"}   — X-App-Token missing/wrong
//   403 {error:"key_dead"}        — Gemini rejected the server key
//                                   (revoked/invalid) -> app shows the
//                                   "update DocsApp" prompt, rules fallback
//   429 {error:"rate_limited"|"quota_exceeded"} — temporary, rules fallback
//   503 {error:"not_configured"}  — GEMINI_API_KEY not set yet
//   502 {error:"bad_upstream"}    — Gemini answered unparseably

const MODEL = "gemini-3.5-flash-lite";
const CATEGORIES = [
  "Receipt", "Invoice", "Contract", "Fine", "Gift-Certificate", "Ticket",
  "Insurance", "Tax", "Medical", "Warranty", "ID", "Letter",
  "Statement", "Certificate", "Other",
];
const MAX_OCR_CHARS = 6000;
const MAX_BODY_BYTES = 32768;
// Best-effort per-IP rate limit (per-isolate memory; a speed bump next
// to the app token, not a hard quota system).
const RL_WINDOW_MS = 60000;
const RL_MAX = 30;
const ipHits = new Map();

function rateLimited(ip) {
  const now = Date.now();
  const arr = (ipHits.get(ip) || []).filter((t) => now - t < RL_WINDOW_MS);
  arr.push(now);
  ipHits.set(ip, arr);
  if (ipHits.size > 10000) ipHits.clear();
  return arr.length > RL_MAX;
}

function json(status, obj) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

function tokenOk(got, want) {
  if (!got || !want || got.length !== want.length) return false;
  let diff = 0;
  for (let i = 0; i < got.length; i++) diff |= got.charCodeAt(i) ^ want.charCodeAt(i);
  return diff === 0;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/health") {
      return json(200, { ok: true, service: "docsapp-llm-proxy", version: 1 });
    }
    if (request.method !== "POST" || url.pathname !== "/refine") {
      return json(404, { error: "not_found" });
    }
    if (!tokenOk(request.headers.get("X-App-Token"), env.APP_TOKEN)) {
      return json(401, { error: "bad_app_token" });
    }
    const ip = request.headers.get("CF-Connecting-IP") || "unknown";
    if (rateLimited(ip)) return json(429, { error: "rate_limited" });
    if (!env.GEMINI_API_KEY) return json(503, { error: "not_configured" });

    const raw = await request.text();
    if (raw.length > MAX_BODY_BYTES) return json(413, { error: "too_large" });
    let payload;
    try {
      payload = JSON.parse(raw);
    } catch {
      return json(400, { error: "bad_json" });
    }
    const ocrText = String(payload.ocrText || "").slice(0, MAX_OCR_CHARS);
    const fileName = String(payload.fileName || "").slice(0, 200);
    if (!ocrText.trim()) return json(400, { error: "empty_text" });

    const prompt = [
      "You name scanned documents. From the OCR text below return ONLY a JSON object:",
      '{"category": "...", "date": "YYYY-MM-DD or null", "issuer": "... or null",',
      ' "amount": "123.45 or null", "desc": "1-3 words or null", "confidence": 0.0-1.0}',
      `category must be one of: ${CATEGORIES.join(", ")}.`,
      "Classify by what the document IS, not by words it mentions: a tax return or tax form (1040, W-2, 1099, any Schedule, any tax preparer) is Tax even when it contains insurance, medical or contract words.",
      fileName ? `Current file name: ${fileName}` : "",
      "OCR text:",
      ocrText,
    ].filter(Boolean).join("\n");

    let gem;
    try {
      gem = await fetch(
        `https://generativelanguage.googleapis.com/v1beta/models/${MODEL}:generateContent`,
        {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "x-goog-api-key": env.GEMINI_API_KEY,
          },
          body: JSON.stringify({
            contents: [{ parts: [{ text: prompt }] }],
            generationConfig: { responseMimeType: "application/json" },
          }),
        }
      );
    } catch {
      return json(502, { error: "upstream_unreachable" });
    }

    if (!gem.ok) {
      const bodyText = await gem.text().catch(() => "");
      const keyDead =
        gem.status === 401 || gem.status === 403 ||
        bodyText.includes("API_KEY_INVALID") ||
        bodyText.includes("API key not valid") ||
        bodyText.includes("PERMISSION_DENIED");
      if (keyDead) return json(403, { error: "key_dead" });
      if (gem.status === 429) return json(429, { error: "quota_exceeded" });
      return json(502, { error: "upstream_error", upstreamStatus: gem.status });
    }

    try {
      const data = await gem.json();
      const text = data.candidates[0].content.parts[0].text;
      const clean = text.trim().replace(/^```json/, "").replace(/^```/, "").replace(/```$/, "").trim();
      const parsed = JSON.parse(clean);
      if (!CATEGORIES.includes(parsed.category)) {
        return json(502, { error: "bad_upstream" });
      }
      const nullable = (v) =>
        v === null || v === undefined || String(v).trim() === "" || v === "null"
          ? null
          : String(v);
      return json(200, {
        category: parsed.category,
        date: nullable(parsed.date),
        issuer: nullable(parsed.issuer),
        amount: nullable(parsed.amount),
        desc: nullable(parsed.desc),
        confidence:
          typeof parsed.confidence === "number" ? parsed.confidence : 0.5,
      });
    } catch {
      return json(502, { error: "bad_upstream" });
    }
  },
};
