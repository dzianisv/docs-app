# DocsApp

Scan paper documents on Android, get a filename you can understand, and search
the whole library by the text inside the documents.

**Filename format:** `Category_YYYY-MM-DD_Issuer_Amount_Short-desc.ext`
(e.g. `Receipt_2026-12-23_Costco_124-50_Groceries.pdf`) — ASCII slug, max 80
chars, hash suffix on collision. Categories: Receipt, Invoice, Contract, Fine,
Gift-Certificate, Ticket, Insurance, Tax, Medical, Warranty, ID, Letter,
Statement, Certificate, Other.

## How it works

1. **Scan** with the ML Kit Document Scanner, or import/share an image or PDF
   into the app ("Rename document" in the share sheet).
2. **OCR on-device** with the bundled ML Kit Latin text-recognition model —
   no network, no cost.
3. **Naming agent:** rule-based extraction first (dates, amounts, issuer,
   category). If you paste a free Google AI Studio key in Settings, one
   Gemini Flash-Lite call refines the name; any failure falls back to rules.
4. **Triage inbox:** review the proposed name, fix the category with chips,
   accept — the file is copied into your chosen folder (or the app library)
   under the new name and indexed.
5. **Explorer:** full-text search over OCR text and fields, category filters.

## Build

CI builds everything (no local Android SDK needed): push to `main` runs unit
tests + debug APK; a `v*` tag builds the release APK and runs the emulator
smoke tests (fresh-install acceptance + the v0.1.6 -> current upgrade path).

Signing: since v0.1.13 every build uses ONE stable keystore, restored in
CI from the `KEYSTORE_P12_BASE64` Actions secret to `docsapp.keystore`
(alias `androiddebugkey`). Versions up to v0.1.11 were each signed with a
fresh per-run keystore, so they cannot be updated in place — v0.1.13
needs a one-time reinstall over them; from v0.1.13 on, upgrades install
normally.
