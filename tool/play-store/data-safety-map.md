# DocsApp — Play data-safety map (§12.13) + form answers

Prepared 2026-12-29, BEFORE any submission, per app-builder §12.13:
every permission and every outbound request in the shipped build mapped
to its declaration rows. Source: `app/src/main/AndroidManifest.xml`,
`app/build.gradle.kts` dependencies, and the v0.1.13 release audit.
Re-verify against the shipped AAB's merged manifest before submitting
(the publish lane owns that check).

**Updated 2026-12-29 for v0.1.16 (app-builder §13):** the app no longer
needs the user to supply a Gemini key for AI naming. AI naming now runs
through the developer-operated LLM proxy (row 1 below) by default, with
the user's own key (row 2) as an opt-in bypass. The app ships NO
provider key; the proxy holds it server-side.

## Permissions in the app manifest

| Permission | Why | Data-safety consequence |
|---|---|---|
| `MANAGE_EXTERNAL_STORAGE` (All files access) | Core function: list document files across shared storage, mirroring the Android Files "Documents" category, including PDFs owned by other apps | Not a data-safety row itself, but triggers Play's All Files Access declaration (below). Restricted permission — expect scrutiny |
| `READ_MEDIA_IMAGES` | Show image documents the user scans/imports; signature image picking | No collection: images are read on-device only |
| `READ_EXTERNAL_STORAGE` (maxSdk 32) | Same reads on Android ≤ 12 | Same as above |
| `INTERNET` (merged in from the ML Kit / Play services libraries) | Used by the AI-naming routes (below) and by Google Play services' own model delivery | See outbound map |

No location, contacts, camera (scanner UI is the system GMS scanner),
microphone, or sensor permissions.

## Outbound requests — the complete list

| # | Destination | Trigger | Data sent | Declaration |
|---|---|---|---|---|
| 1 | DocsApp LLM proxy (`us-central1-gen-lang-client-0368579749.cloudfunctions.net/docsapp`, a Firebase Cloud Function (2nd gen) on Google Cloud operated by Vibe Technologies, LLC; moved from a Cloudflare Worker to Firebase on 2026-12-29) → forwarded by the proxy to Google Gemini API | A document is processed and AI naming is on (Settings "DocsApp AI service", default ON, user can turn OFF) and the user has NOT entered their own Gemini key | The document's OCR text (may contain names, amounts, issuers — whatever the document says) and the current file name | **Collected: Yes. Shared: No** (the proxy is the developer's own stateless relay — it stores and logs nothing; Google acts as a service provider processing on the developer's behalf, §12.13). Category: *Other info*. Purpose: *App functionality*. Optional: Yes — the user can turn the AI service off in Settings; on-device rules then do all naming |
| 2 | Google Gemini API (`generativelanguage.googleapis.com`) | ONLY when the user enters their own Gemini API key in Settings and a document is processed | The document's OCR text (same as above) | **Collected: Yes. Shared: No** (transfer to a service provider acting on the user's behalf, §12.13). Category: *Other info*. Purpose: *App functionality*. Optional: Yes — user-triggered, only with the user's own key |
| 3 | Google Play services (ML Kit document scanner + text recognition) | Scanning / OCR | No user data — models download to the device; recognition is on-device | Not collected (no app data leaves to us; GMS is a system component) |

Nothing else. No analytics, no ads, no crash SDKs, no accounts. The
only developer-operated endpoint is the stateless AI proxy in row 1
(source: `proxy/firebase/functions/index.js` in this repo — it forwards the request to
Gemini and returns the answer; request/response bodies are never
logged or stored). Dependency list: Compose, Room, DataStore,
DocumentFile, coroutines, ML Kit document scanner + text
recognition — nothing else in `app/build.gradle.kts`.

## Data safety form answers (draft, ready to enter)

- Does the app collect or share user data? **Yes — collects, does not share** (rows 1–2 only).
- Data types collected: **Other info** (document text, AI-naming routes only).
- Collected for: **App functionality**. Not used for tracking, advertising or analytics.
- Data encrypted in transit: **Yes** (HTTPS).
- Account creation: **None** — no account, so no account-deletion URL; in-app data is removed by uninstalling.
- Data deletion: all app data is on-device; uninstall deletes the index and settings. The AI proxy is stateless and retains nothing.

## All Files Access declaration (draft text for the Console form)

"DocsApp is a document manager. Its core functionality is to list the
document files already stored on the user's device — the same set the
Android Files app shows under its Documents category — then read,
classify, rename and index them so the user can search their text.
Listing PDFs and office documents owned by other apps across shared
storage is not possible with scoped storage APIs alone: MediaStore
queries do not expose every document file (e.g. files written by other
apps into app-specific and arbitrary folders), and the Storage Access
Framework requires the user to hand-pick every folder before a single
document can be listed, which defeats the app's core first-run
experience (the documents grid is the home screen). All access is
read-only against originals; recognition and indexing are on-device —
the only off-device transfer is the optional AI naming described in
the data safety section, which the user can turn off."

FALLBACK if Play rejects the declaration: ship a Play flavor without
MANAGE_EXTERNAL_STORAGE — MediaStore document query + the user's SAF
library folder only — and keep all-files access in the sideload build.
This is a real risk, flagged before submission, not after.

## Content rating (IARC questionnaire, draft answers)

No violence, sexual content, profanity, gambling, drugs, or
user-generated content shared with others. Users can share documents
out of the app via the system share sheet (standard file sharing, not
an in-app social feature). Expected rating: **Everyone**.

## Target audience

18 and over (general productivity utility; not designed for or
directed at children). Declaring 18+ keeps the app out of the
Designed-for-Families policy surface.

## Privacy policy

`docs/privacy-policy.md` in this repo.
Live URL once on main: https://github.com/dzianisv/docs-app/blob/main/docs/privacy-policy.md

## Owner gates (§12.12 — named up front, Den's one-time Console actions)

1. **Create the Play Console app record** for com.dzianisv.docsapp —
   the Publisher API cannot create app records. His click, once.
2. **Submit the FIRST production release for review** — a draft app's
   first production release can only be created as `status=draft` via
   the API (§9.6); Den submits it once in Console. After approval the
   workflow's PROD_STATUS flips to completed and later tags roll out
   automatically.
3. **Console declarations that have no API**: data safety form, content
   rating questionnaire, target audience, All Files Access declaration
   — Console-only forms today; the answers are all drafted above so
   the session is copy-paste, not composition. (The listing text,
   screenshots and track releases DO have API coverage.)

Internal-track upload needs none of the above beyond the app record
existing — but it stays parked until Den's publish go (fix-first
order, 2026-12-29).
