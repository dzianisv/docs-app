# DocsApp for iOS — PRD

Native Swift/SwiftUI port of DocsApp (Android, `com.dzianisv.docsapp`),
built per app-builder §16. Same product, same naming pipeline, same
backend proxy. Bundle ID `com.dzianisv.docsapp` (kept identical to the
Android package for brand consistency; the §2 `cc.agentlabs.*` rule
binds new apps, and this is a port of a published one).

## Platform delta — read first (app-builder §16)

**iOS is sandboxed. There is no all-files access and no equivalent of
Android's "auto-list every document on the phone" home screen.** The
iOS library is exactly:

1. documents scanned with the in-app scanner,
2. documents imported by the user (document picker, Share Extension),
3. files sitting in the app's iCloud Drive folder (visible in the
   Files app under DocsApp) or the app's local container, picked up by
   Rescan.

The home screen lists the app library — never an empty grid pretending
to be the phone's documents. This delta is stated here, in the app
(Settings → Library folder), and nowhere contradicted.

## Requirements (checkable)

Navigation / UX — mirrors the approved v5 wireframes
(`~/workspace/docsapp-wireframes/frames/`, one image per frame):

- [ ] Bottom bar has exactly 3 slots: **Documents · Scan (raised
      center button) · Settings**. No Inbox tab, no Explorer tab.
- [ ] Tapping Scan opens the **VisionKit document camera**
      (`VNDocumentCameraViewController`) directly — its own camera UI,
      edge detection and gallery import included. No in-app scan
      screen, no scan-review screen, nothing in between.
- [ ] Scanned pages are saved as one PDF and enter the processing
      queue; finished proposals appear under **Needs review** on the
      Documents tab.

Documents tab:

- [ ] Search field searches the whole index (filename, OCR text,
      issuer, category) and shows matching documents with snippets.
- [ ] One controls line: document count · **Sort ▾** (Date / Name /
      Amount) · **Category ▾** (All + the 15 categories) · grid/list
      toggle · **Import** button (system document picker).
- [ ] **Needs review** section on top (when non-empty): header with
      count + **Accept all 95%+**; each card shows the proposed name,
      a Category ▾ drop-down, the confidence %, one **Accept** button
      and a ⋯ menu (Edit name · Sign · Dismiss). A card whose OCR
      failed shows "Could not read" + **Name manually**.
- [ ] Library grid/list below: thumbnail, filename (monospaced),
      category + date line. Delete lives in the document view's ⋯
      menu and always asks for confirmation; delete removes the index
      entry and the library file.
- [ ] Processing progress is visible on the Documents tab while the
      queue runs; a failed document is badged, not silently dropped.

Naming pipeline — identical rules to Android:

- [ ] Filename format `Category_YYYY-MM-DD_Issuer_Amount_Short-desc.ext`,
      ASCII slug, max 80 chars, token cap 16 chars, `_` + 4-hex hash
      suffix on collision, `_Signed` suffix for signed copies.
- [ ] Closed category list (15): Receipt, Invoice, Contract, Fine,
      Gift-Certificate, Ticket, Insurance, Tax, Medical, Warranty, ID,
      Letter, Statement, Certificate, Other.
- [ ] OCR on-device via **Vision** (`VNRecognizeTextRequest`);
      PDFs: embedded text layer first, else OCR of rendered pages
      (first 10 pages — same cap as Android).
- [ ] Rule extractor first (date / amount / issuer / category /
      description + confidence), with the Android name-quality and
      gibberish gates (meaningful-word test, vowel-ratio / consonant-
      run / keyboard-row / hash-like token rejection, clean fallback
      name when a part fails the gate).
- [ ] AI refinement via the **same Cloudflare Worker proxy** as
      Android (`POST /refine`, `X-App-Token` header; §13: no provider
      key in the app; 401/403 → on-device fallback + non-blocking
      "AI naming unavailable — update DocsApp" notice). The AI service
      can be switched off in Settings; the app then names on-device
      only.

Document view:

- [ ] Preview (PDF pages / image) with an **Original / Grayscale /
      B&W** segmented control (the v5 replacement for the deleted
      scan-review screen).
- [ ] One primary button: **Sign document**. Everything else in the
      ⋯ menu: Share · Open in… · Rename (Edit name screen) · View
      text (OCR) · Delete (red, with confirmation).

Signing (PDFKit + PencilKit):

- [ ] Signature from drawing on the pad or from a photo; saved once,
      reusable (Settings → Signature).
- [ ] Place & resize the signature on the document's first page;
      Apply writes a `_Signed` copy into the library. The original is
      never modified.

Settings:

- [ ] Documents counts (library / needs review), **Rescan library**
      (index files in the library folder that are not indexed yet),
      Signature (draw / pick / clear), **DocsApp AI service** switch,
      Library folder line (iCloud Drive or On My iPhone — wherever
      the library actually lives). **No API-key field anywhere.**

Style:

- [ ] Hand-drawn look mirroring Android: Patrick Hand type, pure
      white paper, no color, no shadows, pen-outline controls, black
      marker-fill for primary/selected, monospaced filenames.

## Distribution (app-builder §16)

- Built entirely on GitHub Actions macOS runners (XcodeGen project,
  `ios/project.yml` is the project definition).
- CI (`ios-ci.yml`): build + UI-test in the iOS Simulator, full
  per-screen screenshot inventory committed to
  `docs/smoke-screenshots-ios/` (one image per screen, labeled).
- TestFlight (`ios-testflight.yml`, dispatch-only): archive with the
  App Store Connect API key from repo secrets
  (`APPSTORE_CONNECT_API_KEY_ID`, `APPSTORE_CONNECT_ISSUER_ID`,
  `APPSTORE_CONNECT_API_KEY_P8`, `APPLE_TEAM_ID`), upload, assign to
  the internal testers group. Activates when the Apple Developer
  enrolment + ASC API key exist; until then the job stays gated and
  says so. The scanner camera is device-only — Simulator captures
  show its unavailable state, TestFlight on a real phone is the
  camera proof.
