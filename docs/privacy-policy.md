# DocsApp Privacy Policy

Last updated: 2026-12-29

DocsApp is published by Vibe Technologies, LLC ("we", "us"). This policy
explains what DocsApp does with your information. The short version:
**DocsApp has no account and no analytics, stores nothing on any
server, and processes your documents on your phone. The one exception
is AI naming (below), which you can turn off.**

## What the app accesses

- **Your document files.** To show the documents already on your phone,
  DocsApp asks for All files access (Android's
  `MANAGE_EXTERNAL_STORAGE`) and reads document files (PDFs, Office
  documents and similar formats) from shared storage. This access is
  the app's core function: a document manager that lists, reads and
  files your documents. DocsApp never deletes or modifies your original
  files except the renamed copies you explicitly accept into the
  library folder you choose.
- **Camera.** Only through the system document scanner when you tap
  Scan. Scanned pages are saved on your device.
- **Photos you pick.** If you choose a signature image or import a
  file, DocsApp reads only the file you selected.

## What the app does with it

- **On-device processing.** Text recognition (OCR), document
  classification, renaming and the search index all run on your device
  using on-device machine learning (Google ML Kit).
- **AI naming (the DocsApp AI service, on by default, can be turned
  off).** To suggest a better category and file name, DocsApp sends a
  document's recognized text to our naming service — a stateless
  relay operated by Vibe Technologies, LLC and hosted on Google
  Cloud (Firebase Cloud Functions) — which forwards it to
  Google's Gemini API and returns the suggestion. The relay keeps no
  copy: it does not store or log document text, and neither do we.
  The transfer to Google is governed by Google's API terms and
  privacy policy. **You can turn AI naming off** in Settings
  ("DocsApp AI service"): document text then never leaves your phone
  for naming, and on-device rules do all the naming instead.
- **Your own Gemini key (optional).** If you enter your own Google
  AI Studio (Gemini) API key in Settings, DocsApp sends the
  recognized text directly to Google's Gemini API with your key,
  bypassing our naming service. You can remove the key at any time
  in Settings.
- **No advertising, no tracking.** DocsApp contains no ads, no
  analytics SDKs, no crash-reporting SDKs and no third-party trackers.

## Data retention and deletion

All app data (the document index, thumbnails and settings) lives in
DocsApp's private storage on your device. Uninstalling DocsApp deletes
it. Renamed document copies live in the library folder you chose and
remain yours. Our naming service is stateless and retains nothing, so
there is no server-side data to delete.

## Children

DocsApp is a general-purpose document utility and is not directed
at children.

## Changes

Material changes to this policy will be posted at this URL with a new
"last updated" date.

## Contact

Questions: d@vibebrowser.app
