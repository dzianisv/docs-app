// DocsApp LLM proxy — Firebase Cloud Function, 2nd gen (app-builder §13).
//
// Supersedes the Cloudflare Worker (proxy/worker.js) on Den's order
// 2026-12-29: "Use firebase on vibeteaichnologies@gmail.com". Same
// contract, same behavior — only the host changed.
//
// Holds the Gemini API key server-side (Secret Manager secret
// GEMINI_API_KEY, exposed to the function as an env var) so the shipped
// app never carries a permanent raw key. The app calls
//   POST {base}/refine with {ocrText, fileName} + X-App-Token header
// and this function calls Gemini Flash-Lite and returns the refinement
// JSON the app's GeminiClient already parses:
//   {category, date, issuer, amount, desc, confidence}
//
// Stateless: request/response bodies are never logged or stored.
//
// Runtime configuration (set in the Cloud Console at deploy time,
// never in this file or the repo):
//   GEMINI_API_KEY — Secret Manager secret, mounted as env var
//   APP_TOKEN      — plain env var; shared speed-bump token baked
//                    (obfuscated) into the app
//
// Error contract the app relies on:
//   401 {error:"bad_app_token"}   — X-App-Token missing/wrong
//   403 {error:"key_dead"}        — Gemini rejected the server key
//                                   (revoked/invalid) -> app shows the
//                                   "update DocsApp" prompt, rules fallback
//   429 {error:"rate_limited"|"quota_exceeded"} — temporary, rules fallback
//   503 {error:"not_configured"}  — GEMINI_API_KEY not set yet
//   502 {error:"bad_upstream"}    — Gemini answered unparseably

const functions = require("@google-cloud/functions-framework");

const MODEL = "gemini-3.5-flash-lite"; // aligned with proxy/worker.js (2026-12-29: Google retired 2.5-flash-lite for new users). NOTE: this Firebase port is an UNUSED alternative - the Cloudflare Worker is the live proxy.
const CATEGORIES = [
  "Receipt", "Invoice", "Contract", "Fine", "Gift-Certificate", "Ticket",
  "Insurance", "Tax", "Medical", "Warranty", "ID", "Letter",
  "Statement", "Certificate", "Other",
];
const MAX_OCR_CHARS = 6000;
const MAX_BODY_BYTES = 32768;
// Best-effort per-IP rate limit (per-instance memory; a speed bump next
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

function tokenOk(got, want) {
  if (!got || !want || got.length !== want.length) return false;
  let diff = 0;
  for (let i = 0; i < got.length; i++) diff |= got.charCodeAt(i) ^ want.charCodeAt(i);
  return diff === 0;
}

// One function, path-routed: the app base URL is
//   https://<region>-<project>.cloudfunctions.net/docsapp
// and it appends /health and /refine, exactly like the Worker root.
functions.http("docsapp", async (req, res) => {
  const send = (status, obj) => res.status(status).json(obj);
  const path = (req.path || "/").replace(/\/+$/, "") || "/";

  if (req.method === "GET" && path === "/health") {
    return send(200, { ok: true, service: "docsapp-llm-proxy", version: 2, host: "firebase" });
  }
  if (req.method !== "POST" || path !== "/refine") {
    return send(404, { error: "not_found" });
  }
  if (!tokenOk(req.get("X-App-Token"), process.env.APP_TOKEN)) {
    return send(401, { error: "bad_app_token" });
  }
  const ip = (req.get("x-forwarded-for") || req.ip || "unknown").split(",")[0].trim();
  if (rateLimited(ip)) return send(429, { error: "rate_limited" });
  const apiKey = process.env.GEMINI_API_KEY;
  if (!apiKey) return send(503, { error: "not_configured" });

  const raw = req.rawBody ? req.rawBody.toString("utf8") : "";
  if (raw.length > MAX_BODY_BYTES) return send(413, { error: "too_large" });
  let payload = req.body;
  if (!payload || typeof payload !== "object") {
    try {
      payload = JSON.parse(raw);
    } catch {
      return send(400, { error: "bad_json" });
    }
  }
  const ocrText = String(payload.ocrText || "").slice(0, MAX_OCR_CHARS);
  const fileName = String(payload.fileName || "").slice(0, 200);
  if (!ocrText.trim()) return send(400, { error: "empty_text" });

  const prompt = [
    "You name scanned documents. From the OCR text below return ONLY a JSON object:",
    '{"category": "...", "date": "YYYY-MM-DD or null", "issuer": "... or null",',
    ' "amount": "123.45 or null", "desc": "1-3 words or null", "confidence": 0.0-1.0}',
    `category must be one of: ${CATEGORIES.join(", ")}.`,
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
          "x-goog-api-key": apiKey,
        },
        body: JSON.stringify({
          contents: [{ parts: [{ text: prompt }] }],
          generationConfig: { responseMimeType: "application/json" },
        }),
      }
    );
  } catch {
    return send(502, { error: "upstream_unreachable" });
  }

  if (!gem.ok) {
    const bodyText = await gem.text().catch(() => "");
    const keyDead =
      gem.status === 401 || gem.status === 403 ||
      bodyText.includes("API_KEY_INVALID") ||
      bodyText.includes("API key not valid") ||
      bodyText.includes("PERMISSION_DENIED");
    if (keyDead) return send(403, { error: "key_dead" });
    if (gem.status === 429) return send(429, { error: "quota_exceeded" });
    return send(502, { error: "upstream_error", upstreamStatus: gem.status });
  }

  try {
    const data = await gem.json();
    const text = data.candidates[0].content.parts[0].text;
    const clean = text.trim().replace(/^```json/, "").replace(/^```/, "").replace(/```$/, "").trim();
    const parsed = JSON.parse(clean);
    if (!CATEGORIES.includes(parsed.category)) {
      return send(502, { error: "bad_upstream" });
    }
    const nullable = (v) =>
      v === null || v === undefined || String(v).trim() === "" || v === "null"
        ? null
        : String(v);
    return send(200, {
      category: parsed.category,
      date: nullable(parsed.date),
      issuer: nullable(parsed.issuer),
      amount: nullable(parsed.amount),
      desc: nullable(parsed.desc),
      confidence:
        typeof parsed.confidence === "number" ? parsed.confidence : 0.5,
    });
  } catch {
    return send(502, { error: "bad_upstream" });
  }
});
