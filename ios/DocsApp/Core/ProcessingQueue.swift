import Foundation

/// Sequential in-app processing queue (mirrors the Android v0.1.15
/// background queue): OCR → rule extraction → proxy refinement →
/// the proposed name + category are applied immediately (renamed
/// into the library, indexed, done — auto-accept, Den 2026-12-30;
/// there is no approval queue). The only documents left pending
/// are the ones with no OCR text and no usable filename — they
/// surface in the Couldn't read strip for manual naming. Runs one
/// document at a time; progress is mirrored onto the store so the
/// Documents tab can show it. Not a background daemon — it runs
/// while the app is alive, like Android's in-app coroutine queue.
@MainActor
final class ProcessingQueue {
    static let shared = ProcessingQueue()

    private weak var store: LibraryStore?
    private var pendingPaths: [String] = []
    private var running = false

    func attach(store: LibraryStore) { self.store = store }

    func enqueue(_ relativePath: String) {
        guard !pendingPaths.contains(relativePath) else { return }
        pendingPaths.append(relativePath)
        store?.processingCount = pendingPaths.count + (running ? 1 : 0)
        if !running {
            running = true
            Task { await drain() }
        }
    }

    private func drain() async {
        while let path = pendingPaths.first {
            pendingPaths.removeFirst()
            store?.processingCount = pendingPaths.count + 1
            if let item = store?.items.first(where: { $0.status == .pending && $0.relativePath == path }) {
                await process(item)
            }
        }
        running = false
        store?.processingCount = 0
    }

    private func process(_ item: DocItem) async {
        guard let store else { return }
        let url = store.fileURL(for: item)
        var text = await OCRService.text(forFileAt: url)
        if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && url.pathExtension.lowercased() == "pdf" {
            text = await OCRService.ocrPDFPages(url)
        }
        var extracted = RuleExtractor.extract(text)
        var updated = item
        updated.ocrText = text

        // AI refinement through the proxy (§13), only when the
        // service is on and OCR produced something to refine.
        if AppSettings.aiServiceEnabled && !text.isEmpty {
            switch await ProxyClient.refine(baseURL: AiProxy.defaultURL,
                                            ocrText: text, fileName: item.filename) {
            case .ok(let refined):
                // The proxy result replaces fields it knows; keep
                // rule values for anything it returned empty.
                extracted = ExtractedDoc(
                    category: refined.category,
                    isoDate: refined.isoDate ?? extracted.isoDate,
                    issuer: refined.issuer ?? extracted.issuer,
                    amount: refined.amount ?? extracted.amount,
                    desc: refined.desc ?? extracted.desc,
                    confidence: max(refined.confidence, extracted.confidence))
            case .keyRejected:
                store.aiKeyDead = true
            case .failed:
                break
            }
        }

        // Document-identity precedence (v0.1.27, parity with Android):
        // the refinement may improve name parts, but it must not
        // reclassify a document whose identity the text itself
        // proves — a tax return stays Tax even when the model keys
        // on the insurance words inside it (Den's FreeTaxUSA return
        // filed as Insurance, 2026-12-31).
        if let strong = RuleExtractor.strongCategory(text), extracted.category != strong {
            extracted = ExtractedDoc(
                category: strong,
                isoDate: extracted.isoDate,
                issuer: extracted.issuer,
                amount: extracted.amount,
                desc: extracted.desc,
                confidence: extracted.confidence)
        }

        // No readable text: fall back to the original file name
        // (mirrors Android) — its base becomes the description and a
        // date in the name is kept, but only when the base passes
        // the same word gate as OCR parts: "IMG_4821" is not a name.
        // No OCR text AND no usable filename = couldn't read: the
        // document stays pending (processed) for the strip.
        let originalBase = (item.filename as NSString).deletingPathExtension
        let nameFromFile = text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && NameQuality.isUsable(originalBase)
        if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !nameFromFile {
            updated.processed = true
            store.update(updated)
            return
        }
        if nameFromFile {
            extracted = ExtractedDoc(
                category: "Other",
                isoDate: RuleExtractor.extractDate(item.filename),
                issuer: nil, amount: nil, desc: originalBase,
                confidence: 0.3)
        }

        updated.category = extracted.category
        updated.isoDate = extracted.isoDate
        updated.issuer = extracted.issuer
        updated.amount = extracted.amount
        updated.desc = extracted.desc
        updated.confidence = extracted.confidence
        updated.processed = true
        let ext = (item.filename as NSString).pathExtension
        updated.filename = FilenameBuilder.build(
            category: extracted.category, isoDate: extracted.isoDate,
            issuer: extracted.issuer, amount: extracted.amount,
            desc: extracted.desc, ext: ext.isEmpty ? "pdf" : ext,
            seed: item.sha256)
        store.update(updated)
        // Auto-accept: apply the name now (rename into the library,
        // index, done). No approval step (Den, 2026-12-30).
        store.accept(updated)
    }
}

/// User settings (UserDefaults). Deliberately has NO API-key entry —
/// the proxy architecture (§13) made key configuration obsolete and
/// the field was deleted on Android in v0.1.20.
enum AppSettings {
    private static let aiKey = "aiServiceEnabled"
    static var aiServiceEnabled: Bool {
        get { UserDefaults.standard.object(forKey: aiKey) as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: aiKey) }
    }
}
