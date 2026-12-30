import Foundation
import UIKit
import CryptoKit

/// One indexed document. Mirrors Android `DocEntity`.
struct DocItem: Identifiable, Codable, Equatable {
    enum Status: String, Codable { case pending, accepted }
    var id: UUID
    /// While pending: the proposed name. Once accepted: the real
    /// file name inside the library folder.
    var filename: String
    var category: String
    var isoDate: String?
    var issuer: String?
    var amount: String?
    var desc: String?
    var ocrText: String
    var status: Status
    /// File location relative to the pending dir (pending) or the
    /// library root (accepted).
    var relativePath: String
    var sha256: String
    var confidence: Double
    var signed: Bool = false
    var createdAt: Date = Date()
    /// scan / import / share / sample / library (found by Rescan)
    var source: String = "import"
    var pageFilter: String = PageFilter.original.rawValue

    var couldNotRead: Bool { ocrText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    var confidencePercent: Int { Int((confidence * 100).rounded()) }
}

/// The document library + index.
///
/// iOS platform delta (PRD, §16): the library is the app's own
/// container — its iCloud Drive folder when iCloud is available
/// (visible in Files), else the local Documents folder. There is no
/// all-phone-documents listing on iOS; Rescan indexes files that
/// appear in the library folder by any route.
@MainActor
final class LibraryStore: ObservableObject {
    @Published var items: [DocItem] = []
    @Published var processingCount: Int = 0
    @Published var aiKeyDead: Bool = false

    private let fm = FileManager.default
    private var indexURL: URL
    private(set) var libraryRoot: URL
    private(set) var pendingDir: URL
    private(set) var usesICloud: Bool

    var pendingItems: [DocItem] { items.filter { $0.status == .pending } }
    var acceptedItems: [DocItem] { items.filter { $0.status == .accepted } }

    var libraryFolderDescription: String {
        usesICloud ? "iCloud Drive › DocsApp" : "On My iPhone › DocsApp"
    }

    init() {
        let docs = fm.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let support = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        indexURL = support.appendingPathComponent("index.json")
        pendingDir = docs.appendingPathComponent("Pending", isDirectory: true)
        if let cloud = fm.url(forUbiquityContainerIdentifier: "iCloud.com.dzianisv.docsapp") {
            libraryRoot = cloud.appendingPathComponent("Documents", isDirectory: true)
            usesICloud = true
        } else {
            libraryRoot = docs.appendingPathComponent("Library", isDirectory: true)
            usesICloud = false
        }
        for dir in [pendingDir, libraryRoot, support] {
            try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        }
        load()
    }

    // MARK: - Persistence

    private func load() {
        guard let data = try? Data(contentsOf: indexURL),
              let decoded = try? JSONDecoder().decode([DocItem].self, from: data)
        else { return }
        items = decoded.sorted { $0.createdAt > $1.createdAt }
    }

    private func save() {
        if let data = try? JSONEncoder().encode(items) {
            try? data.write(to: indexURL, options: .atomic)
        }
    }

    // MARK: - File URLs

    func fileURL(for item: DocItem) -> URL {
        let base = item.status == .pending ? pendingDir : libraryRoot
        return base.appendingPathComponent(item.relativePath)
    }

    func libraryFileExists(_ name: String) -> Bool {
        fm.fileExists(atPath: libraryRoot.appendingPathComponent(name).path)
    }

    // MARK: - Ingest

    /// Copy a file into the pending area and index it as a raw
    /// proposal (the queue fills in the name). Returns the item.
    @discardableResult
    func addPending(fileAt source: URL, sourceKind: String) -> DocItem? {
        guard let data = try? Data(contentsOf: source) else { return nil }
        let sha = String.sha256(of: data)
        if items.contains(where: { $0.sha256 == sha }) { return nil } // duplicate
        let ext = source.pathExtension.isEmpty ? "pdf" : source.pathExtension.lowercased()
        let storedName = UUID().uuidString + "." + ext
        let dest = pendingDir.appendingPathComponent(storedName)
        guard (try? data.write(to: dest)) != nil else { return nil }
        let item = DocItem(id: UUID(), filename: source.lastPathComponent,
                           category: "Other", isoDate: nil, issuer: nil, amount: nil,
                           desc: nil, ocrText: "", status: .pending,
                           relativePath: storedName, sha256: sha, confidence: 0,
                           source: sourceKind)
        items.insert(item, at: 0)
        save()
        return item
    }

    /// Import everything the Share Extension dropped into the
    /// app-group Inbox. Called on launch and on foreground.
    func importSharedInbox() {
        guard let inbox = fm.containerURL(forSecurityApplicationGroupIdentifier: "group.com.dzianisv.docsapp")?
            .appendingPathComponent("SharedInbox", isDirectory: true),
              let files = try? fm.contentsOfDirectory(at: inbox, includingPropertiesForKeys: nil)
        else { return }
        for file in files {
            if addPending(fileAt: file, sourceKind: "share") != nil {
                ProcessingQueue.shared.enqueue(file.lastPathComponent)
            }
            try? fm.removeItem(at: file)
        }
    }

    /// Rescan: index files sitting in the library folder that the
    /// index does not know yet (e.g. dropped into the iCloud folder
    /// from another device). They enter as Needs review proposals.
    func rescanLibrary() {
        guard let files = try? fm.contentsOfDirectory(at: libraryRoot, includingPropertiesForKeys: nil) else { return }
        let known = Set(items.map { $0.relativePath })
        let knownHashes = Set(items.map { $0.sha256 })
        for file in files where !known.contains(file.lastPathComponent) {
            guard let data = try? Data(contentsOf: file) else { continue }
            let sha = String.sha256(of: data)
            if knownHashes.contains(sha) { continue }
            if addPending(fileAt: file, sourceKind: "library") != nil {
                ProcessingQueue.shared.enqueue(file.lastPathComponent)
            }
        }
    }

    // MARK: - Triage actions

    func update(_ item: DocItem) {
        guard let i = items.firstIndex(where: { $0.id == item.id }) else { return }
        items[i] = item
        save()
    }

    /// Accept a proposal: move the file into the library under the
    /// (collision-safe) proposed name.
    func accept(_ item: DocItem) {
        guard item.status == .pending else { return }
        var final = item
        let ext = (item.filename as NSString).pathExtension
        let exists: (String) -> Bool = { [weak self] name in
            guard let self else { return false }
            return self.libraryFileExists(name) || self.items.contains {
                $0.status == .accepted && $0.filename == name && $0.id != item.id
            }
        }
        let built = FilenameBuilder.build(category: final.category, isoDate: final.isoDate,
                                          issuer: final.issuer, amount: final.amount,
                                          desc: final.desc, ext: ext.isEmpty ? "pdf" : ext,
                                          exists: exists, seed: final.sha256)
        let src = fileURL(for: item)
        let dst = libraryRoot.appendingPathComponent(built)
        do {
            try fm.moveItem(at: src, to: dst)
            final.filename = built
            final.relativePath = built
            final.status = .accepted
            update(final)
        } catch {
            // Move failed (e.g. iCloud not downloaded): keep the
            // proposal rather than losing the document.
        }
    }

    func acceptAllHighConfidence() {
        for item in pendingItems where item.confidence >= 0.95 && !item.couldNotRead {
            accept(item)
        }
    }

    /// Dismiss a proposal: delete the pending file and its row.
    func dismiss(_ item: DocItem) {
        try? fm.removeItem(at: fileURL(for: item))
        items.removeAll { $0.id == item.id }
        save()
    }

    /// Delete an accepted document: index entry + library file.
    func deleteAccepted(_ item: DocItem) {
        try? fm.removeItem(at: fileURL(for: item))
        items.removeAll { $0.id == item.id }
        save()
    }

    /// Rename an accepted document (Edit name screen). Returns an
    /// error string, or nil on success.
    func rename(_ item: DocItem, to newName: String) -> String? {
        if let problem = FilenameBuilder.validate(newName) { return problem }
        if newName != item.filename && libraryFileExists(newName) {
            return "A document with this name already exists"
        }
        let src = fileURL(for: item)
        let dst = libraryRoot.appendingPathComponent(newName)
        do {
            try fm.moveItem(at: src, to: dst)
        } catch { return "Could not rename the file" }
        var updated = item
        updated.filename = newName
        updated.relativePath = newName
        update(updated)
        return nil
    }

    /// Register a freshly written file (e.g. a signed copy) that
    /// already sits in the library folder.
    func registerLibraryFile(name: String, basedOn item: DocItem, signed: Bool) {
        guard let data = try? Data(contentsOf: libraryRoot.appendingPathComponent(name)) else { return }
        let copy = DocItem(id: UUID(), filename: name, category: item.category,
                           isoDate: item.isoDate, issuer: item.issuer, amount: item.amount,
                           desc: item.desc, ocrText: item.ocrText, status: .accepted,
                           relativePath: name, sha256: String.sha256(of: data),
                           confidence: item.confidence, signed: signed,
                           source: item.source, pageFilter: item.pageFilter)
        items.insert(copy, at: 0)
        save()
    }
}

extension String {
    /// SHA-256 hex of raw file bytes (dedupe key, mirrors Android).
    static func sha256(of data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }
}
