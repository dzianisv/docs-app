# DocsApp — Google Play listing (source of truth)

Per app-builder §10: listing text lives here; every change lands in this
file and is applied to Play the same session via the Publisher API
(edit → `listings.update` en-US → commit), verified by reading the live
listing back in a fresh edit. The older `fastlane/metadata/android/en-US/`
files are superseded by this file (ASO pass of 2026-12-24 consolidated
here 2026-12-29 after a `growth-aso` pass, then the `aso` skill pass).

STATUS 2026-12-29 (21:1x PT, verified by fresh-edit API readback):
App record exists (created in Console, VIBE TECHNOLOGIES, LLC).
Publish workflow run 52682047253 landed versionCode 16: internal track
= 0.1.15 status completed; production track = 0.1.15 status draft —
both read back live. Listing APPLY attempted via Publisher API: title,
short and full description staged with `listings.update` and all 8
images (icon, feature graphic, 6 phone screenshots in bundle order)
uploaded into edit 01883385313639931031 — but `edits.commit` returns
403 PERMISSION_DENIED for any edit containing store-listing changes
(isolated: an empty edit and the workflow's release edits commit fine
with the same SA). The playstore-deploy SA lacks the "Manage store
presence" permission FOR THIS APP in Play Console. Live listing today:
title = "DocsApp – Document Scanner OCR" (set at record creation,
byte-matches this file); short/full descriptions EMPTY; no images.
Fix: in Play Console → Users and permissions → grant
playstore-deploy@ "Manage store presence" for DocsApp (or account-wide),
then re-run the apply — the staged edit 01883385313639931031 can be
committed as-is, or restage from this file.

## Title (30 chars max)

DocsApp – Document Scanner OCR

(30 chars. Brand + primary keyword "Document Scanner" + differentiator "OCR".)

## Short description (80 chars max)

Scan documents, auto-name & search them — on-device OCR, private and offline.

(77 chars. Leads with the primary action keyword "Scan documents".)

## Full description (4000 chars max)

DocsApp is a document scanner that files your paperwork for you. Scan a receipt, contract, fine or certificate and this document scanner reads it on your phone, gives it a name you can actually find later — Receipt_2026-12-03_Costco_124-50 — and indexes the full text so any document is one search away.

No account, nothing to sign up for. OCR runs on-device and your documents stay on your phone.

WHAT IT DOES
• Document scanner with auto-crop, grayscale and B&W filters, multi-page PDFs
• Automatic naming: category, date, issuer and amount extracted from the page — Receipt, Invoice, Contract, Fine, Ticket, Insurance, Tax, Gift Certificate and more
• Your existing documents, listed automatically: DocsApp shows the document files already on your phone (PDFs, Office files) in one grid, reads them in the background, classifies and indexes them — photos and screenshots are never mixed in
• Full-text search across every scanned page, with the matching snippet shown for each result
• Sign documents: draw your signature or use a photo of it, place it on the page, save a signed copy — the original stays untouched
• AI naming built in — no key to paste, no setup; or bring your own free Gemini key, or turn AI off and let on-device rules do the naming

PERFECT FOR
• Receipts and expenses you need at tax time
• Contracts, warranties and insurance papers
• Tickets, fines and certificates that get lost in Downloads
• Anyone whose "documents" folder is a pile of IMG_4832.jpg

DESIGNED LIKE PAPER
The whole app looks hand-drawn on paper — black ink on white, no ads, no feeds, nothing competing with your documents.

PRIVATE BY DESIGN
Scanning, OCR and the search index never leave your device, and there is nothing to sign up for. AI naming sends a document's text through our stateless naming relay to Google's Gemini API — the relay stores and logs nothing — and you can turn it off in Settings to keep every byte on your phone. Prefer your own Gemini key? Add it in Settings and the app talks to Google directly.

Scan it, name it, find it again. Download DocsApp and clear the paper pile today.

## Keyword set (growth-aso step 4 — scored, re-score monthly)

Primary: document scanner (title), scan documents (short description).
Secondary, woven into the full description: document scanner app, pdf
scanner, receipt scanner, ocr scanner, scan to pdf, document search,
sign documents, document organizer, paper scanner, scan receipts.
Competition note: the generic scanner space is crowded (Adobe Scan,
Microsoft Lens, CamScanner); DocsApp's defensible angle is the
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
