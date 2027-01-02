# Docs — Google Play listing (source of truth)

RENAME 2027-01-01 (Den's order): product display name DocsApp → **Docs**. Title and descriptions below updated in this file the same session. The live Play listing changes only when the SA store-presence commit lands (still blocked, see STATUS below — the heartbeat retry commits from this file).

Per app-builder §10: listing text lives here; every change lands in this
file and is applied to Play the same session via the Publisher API
(edit → `listings.update` en-US → commit), verified by reading the live
listing back in a fresh edit. The older `fastlane/metadata/android/en-US/`
files are superseded by this file (ASO pass of 2026-12-24 consolidated
here 2026-12-29 after a `growth-aso` pass, then the `aso` skill pass).

STATUS 2026-12-29 (21:36 PT, verified by Publisher API):
SA "Manage store presence" grant made in Play Console ~21:20 PT
(account-level, includes DocsApp) — but NOT yet API-active. Three
atomic restage+commit attempts (21:27 / 21:29 / 21:36 PT), each:
edits.insert 200, listings.update en-US 200, all 8 image uploads 200
(icon, feature graphic, phone screenshots 1-6 in bundle order),
edits.commit -> 403 PERMISSION_DENIED "The caller does not have
permission". Isolation: an empty edit commits 200 with the same SA,
and a text-only listing edit also 403s — the block is specifically
store-presence-via-API, i.e. grant propagation (WeatherApp precedent:
the same grant took >24h to become API-active). Note: a 403-failed
commit DELETES the edit, so every retry must restage from this file
first (script does insert -> update -> 8 uploads -> commit in one
pass; ~25 s). Last staged edit 08592563254000081340 was consumed by
its failed commit. Live listing still: title only (set at record
creation, byte-matches this file); short/full descriptions EMPTY; no
images. Retry the restage+commit after the grant propagates; verify
by fresh-edit readback.
## Title (30 chars max)

Docs

(4 chars — product name only, per the 2027-01-01 rename order.)

## Short description (80 chars max)

Scan documents, auto-name & search them — on-device OCR, private and offline.

(77 chars. Leads with the primary action keyword "Scan documents".)

## Full description (4000 chars max)

Docs is a document scanner that files your paperwork for you. Scan a receipt, contract, fine or certificate and this document scanner reads it on your phone, gives it a name you can actually find later — Receipt_2026-12-03_Costco_124-50 — and indexes the full text so any document is one search away.

No account, nothing to sign up for. OCR runs on-device and your documents stay on your phone.

WHAT IT DOES
• Document scanner with auto-crop, grayscale and B&W filters, multi-page PDFs
• Automatic naming: category, date, issuer and amount extracted from the page — Receipt, Invoice, Contract, Fine, Ticket, Insurance, Tax, Gift Certificate and more
• Your existing documents, listed automatically: Docs shows the document files already on your phone (PDFs, Office files) in one grid, reads them in the background, classifies and indexes them — photos and screenshots are never mixed in
• Full-text search across every scanned page, with the matching snippet shown for each result
• Sign documents: draw your signature or use a photo of it, place it on the page, save a signed copy — the original stays untouched
• AI naming built in — no key to paste, no setup; or turn AI off and let on-device rules do the naming

PERFECT FOR
• Receipts and expenses you need at tax time
• Contracts, warranties and insurance papers
• Tickets, fines and certificates that get lost in Downloads
• Anyone whose "documents" folder is a pile of IMG_4832.jpg

DESIGNED LIKE PAPER
The whole app looks hand-drawn on paper — black ink on white, no ads, no feeds, nothing competing with your documents.

PRIVATE BY DESIGN
Scanning, OCR and the search index never leave your device, and there is nothing to sign up for. AI naming sends a document's text through our stateless naming relay to Google's Gemini API — the relay stores and logs nothing — and you can turn it off in Settings to keep every byte on your phone.

Scan it, name it, find it again. Download Docs and clear the paper pile today.

## Keyword set (growth-aso step 4 — scored, re-score monthly)

Primary: document scanner (title), scan documents (short description).
Secondary, woven into the full description: document scanner app, pdf
scanner, receipt scanner, ocr scanner, scan to pdf, document search,
sign documents, document organizer, paper scanner, scan receipts.
Competition note: the generic scanner space is crowded (Adobe Scan,
Microsoft Lens, CamScanner); Docs' defensible angle is the
auto-naming + on-device privacy combination — the differentiators the
title/short/full all carry.

## Apply checklist (on the publish go)

1. Create the Play edit via the Publisher API (SA secret
   PLAY_STORE_SERVICE_ACCOUNT_JSON).
2. `listings.update` en-US with title / shortDescription /
   fullDescription exactly as above.
3. Commit the edit's non-release parts; the release itself rides the
   publish workflow (internal track).
4. Read the listing back in a fresh edit and diff against this file.
