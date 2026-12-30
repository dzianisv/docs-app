# DocsApp LLM proxy — Firebase Cloud Function (unused alternative)

> **SUPERSEDED BY DECISION (2026-12-29) - UNUSED.** This function
> was never deployed: Firebase requires a billing account that was
> never approved. Den's final call kept the Cloudflare Worker, and
> v0.1.19 restored the Worker endpoint in the app. This code stays
> in the repo as an unused alternative. The text below is the
> original v0.1.18-era description.


Den's order 2026-12-29: "Use firebase on vibeteaichnologies@gmail.com".
`proxy/worker.js` (Cloudflare) is abandoned as the transport — kept in
the repo for history, no longer called by the app (v0.1.18+).

- **Platform:** Cloud Functions 2nd gen, Node.js 20, functions-framework
- **Project:** `gen-lang-client-0368579749` ("Default Gemini Project",
  owned by vibeteaichnologies@gmail.com — the same project the AI Studio
  "DocsApp" Gemini key belongs to)
- **Function name / entry point:** `docsapp`
- **Region:** us-central1
- **App base URL:** `https://us-central1-gen-lang-client-0368579749.cloudfunctions.net/docsapp`
  (the app appends `/refine`; `GET /health` answers on the same base)
- **Contract:** identical to the Worker — see `functions/index.js`
  header for the full error contract.

## Runtime configuration (Console only, never in the repo)

| Name | Kind | Value |
|---|---|---|
| `GEMINI_API_KEY` | Secret Manager secret, exposed as env var | The AI Studio key named "DocsApp" |
| `APP_TOKEN` | Plain env var | Shared app token the app sends as `X-App-Token` (speed bump, not the provider key); obfuscated copy baked into the app; source copy in Bitwarden SM `shared_infra` as `DOCSAPP_FIREBASE_APP_TOKEN` |

## Deploy routes

1. **Cloud Console UI (the route used for the first deploy):** create
   the secret in Secret Manager, then Cloud Functions → Create function
   (2nd gen) → upload `docsapp-firebase-function.zip` (index.js +
   package.json at the zip root), entry point `docsapp`, allow
   unauthenticated invocations, bind the secret + env var under
   Configuration → Variables & Secrets. Full click-by-click list lives
   in the v0.1.18 handoff / Notion Spec & Status.
2. **gcloud (equivalent):**
   `gcloud functions deploy docsapp --gen2 --runtime nodejs20 --region us-central1 --source functions --entry-point docsapp --trigger-http --allow-unauthenticated --set-env-vars APP_TOKEN=… --set-secrets GEMINI_API_KEY=GEMINI_API_KEY:latest`
