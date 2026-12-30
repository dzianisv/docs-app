import SwiftUI

/// The whole chrome of the app (wireframes v5): a bottom bar with
/// exactly three slots — Documents · Scan · Settings — where Scan is
/// a raised black center button that opens the scanner camera
/// directly. There is no Inbox tab and no Explorer tab, and no
/// review queue: processed documents are named and filed
/// automatically (2026-12-30); the Documents tab badge counts only
/// the documents that could not be read at all.
struct ContentView: View {
    @EnvironmentObject var store: LibraryStore
    @State private var tab: Tab = .documents
    @State private var showScanner = false
    @State private var scannerUnavailable = false

    enum Tab { case documents, settings }

    var body: some View {
        ZStack(alignment: .bottom) {
            Group {
                switch tab {
                case .documents: DocumentsView()
                case .settings: SettingsView()
                }
            }
            .padding(.bottom, 64)

            bottomBar
        }
        .fullScreenCover(isPresented: $showScanner) {
            ScannerPresenter(
                onScan: { images in
                    showScanner = false
                    ingestScan(images)
                },
                onCancel: { showScanner = false }
            )
            .ignoresSafeArea()
        }
        .alert("Scanner needs a camera", isPresented: $scannerUnavailable) {
            Button("OK", role: .cancel) {}
        } message: {
            Text("Document scanning uses the iPhone camera and is not available in the Simulator. Import a file instead, or run DocsApp on a real iPhone.")
        }
    }

    private var bottomBar: some View {
        HStack {
            barButton(tab: .documents, icon: "doc.text", label: "Documents",
                      badge: store.unreadableItems.count)
                .accessibilityIdentifier("tab-documents")
            Spacer()
            Button {
                if ScannerPresenter.isSupported { showScanner = true }
                else { scannerUnavailable = true }
            } label: {
                ZStack {
                    Circle()
                        .fill(Color.black)
                        .frame(width: 62, height: 62)
                        .overlay(Circle().stroke(Color.white, lineWidth: 3))
                    Image(systemName: "camera.viewfinder")
                        .font(.system(size: 26, weight: .medium))
                        .foregroundStyle(.white)
                }
            }
            .accessibilityLabel("Scan")
            .accessibilityIdentifier("scan-button")
            .offset(y: -14)
            Spacer()
            barButton(tab: .settings, icon: "gearshape", label: "Settings")
                .accessibilityIdentifier("tab-settings")
        }
        .padding(.horizontal, 36)
        .padding(.top, 10)
        .background(Color.white)
        .overlay(alignment: .top) {
            Rectangle().fill(Color.black).frame(height: 1.6)
        }
    }

    private func barButton(tab target: Tab, icon: String, label: String, badge: Int = 0) -> some View {
        Button {
            tab = target
        } label: {
            VStack(spacing: 2) {
                Image(systemName: icon)
                    .font(.system(size: 21, weight: tab == target ? .bold : .regular))
                    .overlay(alignment: .topTrailing) {
                        // Badge: couldn't-read count only, and no
                        // badge at all when it is zero (2026-12-30).
                        if badge > 0 {
                            Text("\(badge)")
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 4)
                                .padding(.vertical, 1)
                                .background(Capsule().fill(Color.black))
                                .offset(x: 10, y: -6)
                                .accessibilityIdentifier("tab-badge")
                        }
                    }
                Text(label)
                    .font(Hand.font(13))
            }
            .foregroundStyle(.black)
            .opacity(tab == target ? 1 : 0.55)
        }
    }

    /// Scanned pages → one PDF in the pending area → queue. No
    /// review screen (deleted by design, wireframes v5).
    private func ingestScan(_ images: [UIImage]) {
        guard !images.isEmpty else { return }
        let tmp = FileManager.default.temporaryDirectory
            .appendingPathComponent("scan-\(UUID().uuidString).pdf")
        if PDFTools.makePDF(pages: images, at: tmp) {
            if let item = store.addPending(fileAt: tmp, sourceKind: "scan") {
                ProcessingQueue.shared.enqueue(item.relativePath)
            }
            try? FileManager.default.removeItem(at: tmp)
        }
    }
}
