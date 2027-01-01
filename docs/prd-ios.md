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
      queue; when processing finishes the proposed name + category
      are applied automatically (see the 2026-12-30 amendment —
      there is no review step).

Documents tab:

- [ ] Search field searches the whole index (filename, OCR text,
      issuer, category) and shows matching documents with snippets.
- [ ] One controls line: document count · **Sort ▾** (Date / Name /
      Amount) · **Category ▾** (All + the 15 categories) · grid/list
      toggle · **Import** button (system document picker).
- [ ] **Couldn't read (n)** strip (when non-empty): the only
      residue of the deleted review queue — documents with no OCR
      text and no usable filename, listed slim with **Name
      manually** as the only action (see the 2026-12-30 amendment).
- [ ] Library grid/list below: thumbnail, filename (monospaced),
      category + date line. Delete lives in the document view's ⋯
      menu and always asks for confirmation; delete removes the index
      entry and the library file.
- [ ] Processing progress is visible on the Documents tab while the
      queue runs; a document that could not be read is badged
      (Documents tab badge = couldn't-read count, hidden at zero)
      and listed in the Couldn't read strip, never silently dropped.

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

- [ ] Documents counts (library / couldn't read), **Rescan library**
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

## Amendment — 2026-12-30: auto-accept, no review queue

Den's order (2026-12-30, parity with Android v0.1.26): "auto accept
categories, I am not going to verify it, just make a fast way to
modify it if needed." The Needs review approval queue is deleted.
This amendment supersedes every Needs review / Accept / Dismiss
mention above.

- [ ] **Processing end state = applied.** When the queue finishes a
      document, the proposed name + category are applied immediately:
      the file is renamed into the library, indexed, done. There is
      no per-card Accept button, no "Accept all 95%+", no Dismiss.
- [ ] **Filename fallback stays:** no OCR text but a usable original
      filename (passes the name-quality gate) → the document is named
      from the filename and filed like any other.
- [ ] **Only residue:** a document with no OCR text AND no usable
      filename stays unfiled in a slim **"Couldn't read (n)"** strip
      on the Documents tab; each row's only action is **Name
      manually** (Edit name screen; saving files it into the library
      under the given name). The processing progress line stays
      while the queue runs.
- [ ] **Badge:** the Documents tab badge counts only couldn't-read
      documents; at zero there is no badge.
- [ ] **Search** covers the library only and shows no "In review"
      marker (that state no longer exists for the user).
- [ ] **Fast modify:** from the grid — tap a document (1) → ⋯ menu →
      **Rename** (2) — the Edit name screen opens with the category
      drop-down and filename fields. Two taps from the grid to
      fixing a name or category.

## Amendment — 2026-12-31 (v0.1.27): classification precedence invariant

Den's report, 2026-12-31: his 12-page FreeTaxUSA tax return was filed
as `Insurance_2026-12-28_…`. Root cause: the category rules were a
flat first-match list in which the topic keyword "insurance" was
tested before any tax marker, and the AI refinement could replace
the category unchecked — words a document merely mentions captured
its identity.

**Invariant:** document-identity evidence outranks topic keywords.
Tax forms and returns — federal and state schedules, any preparer
(FreeTaxUSA, TurboTax, H&R Block, IRS/state forms) — classify as
**Tax**, and insurance-related (or any other category's) words inside
them never capture the document. The precedence holds in the rule
extractor AND after AI refinement: the model may refine name parts
but must not reclassify a document whose identity the text proves.
Regression: `TaxClassificationTest` (Android unit tests) /
`TaxClassificationTests` (iOS unit tests) feed a multi-page tax
return containing insurance words and assert Tax, plus a real
insurance policy asserting Insurance.
