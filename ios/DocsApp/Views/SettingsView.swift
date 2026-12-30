import SwiftUI
import PhotosUI

/// Settings (wireframe frame 8): counts · Rescan · Signature ·
/// AI service switch · Library folder. NO API-key field — the
/// proxy architecture made it obsolete (§13).
struct SettingsView: View {
    @EnvironmentObject var store: LibraryStore
    @State private var aiEnabled = AppSettings.aiServiceEnabled
    @State private var showPad = false
    @State private var photoItem: PhotosPickerItem?
    @State private var hasSignature = SignatureStore.hasSignature
    @State private var rescanned = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    documentsSection
                    signatureSection
                    aiSection
                    librarySection
                    Text("DocsApp for iOS · version 0.1.21")
                        .font(Hand.font(13))
                        .foregroundStyle(Hand.faint)
                }
                .padding(16)
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .sheet(isPresented: $showPad) {
                SignaturePadView { hasSignature = SignatureStore.hasSignature }
            }
            .onChange(of: photoItem) { item in
                guard let item else { return }
                Task {
                    if let data = try? await item.loadTransferable(type: Data.self),
                       let image = UIImage(data: data) {
                        SignatureStore.save(SignatureStore.trimmed(image))
                        hasSignature = true
                    }
                }
            }
        }
    }

    private var documentsSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Documents").font(Hand.font(21))
            Text("In library: \(store.acceptedItems.count) · Couldn't read: \(store.unreadableItems.count)")
                .font(Hand.font(16))
            HStack(spacing: 10) {
                Button("Rescan library") {
                    store.rescanLibrary()
                    rescanned = true
                }
                .buttonStyle(PenButtonStyle())
                .accessibilityIdentifier("rescan-button")
                if rescanned {
                    Text("Done — new files are named and filed automatically.")
                        .font(Hand.font(14)).foregroundStyle(Hand.faint)
                }
            }
        }
    }

    private var signatureSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Signature").font(Hand.font(21))
            if hasSignature, let image = SignatureStore.load() {
                Image(uiImage: image)
                    .resizable().scaledToFit()
                    .frame(height: 70)
                    .frame(maxWidth: .infinity)
                    .penBox(lineWidth: 1.4)
            } else {
                Text("No signature saved yet.").font(Hand.font(15)).foregroundStyle(Hand.faint)
            }
            HStack(spacing: 10) {
                Button("Draw") { showPad = true }
                    .buttonStyle(PenButtonStyle())
                    .accessibilityIdentifier("signature-draw")
                PhotosPicker(selection: $photoItem, matching: .images) {
                    Text("Pick from photos")
                }
                .buttonStyle(PenButtonStyle())
                if hasSignature {
                    Button("Clear") {
                        SignatureStore.clear()
                        hasSignature = false
                    }
                    .buttonStyle(PenButtonStyle())
                }
            }
        }
    }

    private var aiSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("AI service").font(Hand.font(21))
            Toggle(isOn: $aiEnabled) {
                Text("DocsApp AI service")
                    .font(Hand.font(16))
            }
            .tint(.black)
            .accessibilityIdentifier("ai-switch")
            .onChange(of: aiEnabled) { AppSettings.aiServiceEnabled = $0 }
            Text("When on, document text is sent to the DocsApp service to improve names. When off, naming happens on this iPhone only.")
                .font(Hand.font(14)).foregroundStyle(Hand.faint)
        }
    }

    private var librarySection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Library folder").font(Hand.font(21))
            Text(store.libraryFolderDescription).font(Hand.font(16))
            Text("Your documents live in the DocsApp folder\(store.usesICloud ? " in iCloud Drive" : " on this iPhone") — open the Files app to see them. Files you drop into that folder are picked up by Rescan.")
                .font(Hand.font(14)).foregroundStyle(Hand.faint)
        }
    }
}
