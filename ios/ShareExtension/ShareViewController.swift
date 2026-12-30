import UIKit
import Social
import UniformTypeIdentifiers

/// Share Extension: copies shared files/images into the app-group
/// Inbox. DocsApp imports them on next launch and the processing
/// queue names + files them automatically
/// (LibraryStore.importSharedInbox). No naming happens here — the
/// extension is a dumb pipe into the app's processing queue.
final class ShareViewController: SLComposeServiceViewController {

    override func isContentValid() -> Bool { true }

    override func didSelectPost() {
        let group = DispatchGroup()
        var saved = 0
        let fm = FileManager.default
        let inbox = fm.containerURL(forSecurityApplicationGroupIdentifier: "group.com.dzianisv.docsapp")?
            .appendingPathComponent("SharedInbox", isDirectory: true)
        if let inbox {
            try? fm.createDirectory(at: inbox, withIntermediateDirectories: true)
        }
        for item in extensionContext?.inputItems as? [NSExtensionItem] ?? [] {
            for provider in item.attachments ?? [] {
                let types = [UTType.pdf.identifier, UTType.image.identifier,
                             UTType.fileURL.identifier, UTType.plainText.identifier]
                guard let type = types.first(where: { provider.hasItemConformingToTypeIdentifier($0) }) else { continue }
                group.enter()
                provider.loadItem(forTypeIdentifier: type, options: nil) { value, _ in
                    defer { group.leave() }
                    guard let inbox else { return }
                    let stamp = Int(Date().timeIntervalSince1970 * 1000)
                    if let url = value as? URL {
                        let dest = inbox.appendingPathComponent("shared-\(stamp)-\(url.lastPathComponent)")
                        if (try? fm.copyItem(at: url, to: dest)) != nil { saved += 1 }
                    } else if let image = value as? UIImage, let data = image.jpegData(compressionQuality: 0.9) {
                        let dest = inbox.appendingPathComponent("shared-\(stamp).jpg")
                        if (try? data.write(to: dest)) != nil { saved += 1 }
                    } else if let data = value as? Data {
                        let dest = inbox.appendingPathComponent("shared-\(stamp).pdf")
                        if (try? data.write(to: dest)) != nil { saved += 1 }
                    }
                }
            }
        }
        group.notify(queue: .main) { [weak self] in
            self?.extensionContext?.completeRequest(returningItems: [], completionHandler: nil)
        }
    }

    override func configurationItems() -> [Any]! { [] }
}
