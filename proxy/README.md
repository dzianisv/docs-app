# DocsApp LLM proxy (app-builder §13) - Cloudflare Worker (LIVE)

> **2026-12-29 (final decision): this Worker is the live proxy.**
> A Firebase port was built the same day and v0.1.18 pointed the app
> at it, but Firebase requires a billing account that was never
> approved, so the function never deployed. Den's final call: "Use
> cloudflare if it is better / whatever works best" - v0.1.19
> restored this Worker's endpoint and app token. The Firebase source
> stays in `proxy/firebase/` as an unused alternative (superseded by
> this decision, not deleted).

Cloudflare Worker that holds the Gemini API key server-side so the
shipped DocsApp binary never carries a permanent provider key.

- **Worker name:** `docsapp-llm-proxy`
- **URL:** https://docsapp-llm-proxy.vibetech-webagent.workers.dev
- **Cloudflare account:** c52033a95d560a9a183b016ceb1c107a
- **Routes:** `GET /health` → `{"ok":true,...}`;
  `POST /refine` `{ocrText, fileName}` + header `X-App-Token` →
  the refinement JSON the app parses
  (`{category, date, issuer, amount, desc, confidence}`).
- **Stateless:** request/response bodies are never logged or stored.

## Secrets (never in this repo, chat, or logs)

| Secret | What | Where it lives |
|---|---|---|
| `GEMINI_API_KEY` | The Gemini key (AI Studio key named "DocsApp", "Default Gemini Project", account vibeteaichnologies@gmail.com) | Worker secret only |
| `APP_TOKEN` | Shared app token the app sends as `X-App-Token` (speed bump, not the provider key) | Worker secret; source copy in Bitwarden SM `shared_infra` as `DOCSAPP_PROXY_APP_TOKEN`; obfuscated copy baked into the app |

## Setting / rotating GEMINI_API_KEY

Dashboard: https://dash.cloudflare.com/c52033a95d560a9a183b016ceb1c107a/workers/services/view/docsapp-llm-proxy/production/settings
→ Variables and Secrets → the secret is named exactly `GEMINI_API_KEY`.

Or with wrangler: `wrangler secret put GEMINI_API_KEY --name docsapp-llm-proxy`.

Rotation/revocation is server-side only and reaches every install
instantly. While the key is dead the proxy answers `403
{"error":"key_dead"}` and the app falls back to on-device naming and
shows the "AI naming is unavailable — update DocsApp" prompt.

## Redeploy

`worker.js` was deployed via the Cloudflare API (script upload with
`APP_TOKEN` as a `secret_text` binding). If you redeploy with
wrangler, keep the secrets out of `wrangler.toml` — secrets set via
the dashboard / `wrangler secret put` persist across deploys as long
as the config does not redeclare them as plain-text vars.
