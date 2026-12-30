import SwiftUI

/// Signing flow: needs a saved signature first (pad), then place &
/// apply (wireframe frame 7). Apply writes a `_Signed` copy into the
/// library; the original is never modified.
struct SignFlowView: View {
    @EnvironmentObject var store: LibraryStore
    @Environment(\.dismiss) private var dismiss
    let itemID: UUID
    @State private var hasSignature = SignatureStore.hasSignature
    @State private var showPad = false

    private var item: DocItem? { store.items.first { $0.id == itemID } }

    var body: some View {
        Group {
            if hasSignature, let item {
                PlaceSignatureView(item: item) { dismiss() }
            } else {
                NavigationStack {
                    VStack(spacing: 16) {
                        Image(systemName: "signature").font(.system(size: 44, weight: .light))
                        Text("You need a signature first — draw it once and reuse it for every document.")
                            .font(Hand.font(17))
                            .foregroundStyle(Hand.faint)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 30)
                        Button("Draw signature") { showPad = true }
                            .buttonStyle(MarkerButtonStyle())
                        Spacer()
                    }
                    .padding(.top, 40)
                    .navigationTitle("Sign document")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Cancel") { dismiss() }
                        }
                    }
                    .sheet(isPresented: $showPad) {
                        SignaturePadView { hasSignature = true }
                    }
                }
            }
        }
    }
}

/// Place & resize the signature on page 1, then Apply.
struct PlaceSignatureView: View {
    @EnvironmentObject var store: LibraryStore
    let item: DocItem
    var onDone: () -> Void

    @State private var signature: UIImage? = SignatureStore.load()
    @State private var offset: CGSize = .zero
    @State private var dragStart: CGSize = .zero
    @State private var widthFraction: CGFloat = 0.38
    @State private var failed = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                pageWithSignature
                HStack {
                    Text("Size").font(Hand.font(15))
                    Slider(value: $widthFraction, in: 0.15...0.8)
                        .accessibilityIdentifier("signature-size")
                }
                .padding(.horizontal, 16)
                Text("Drag the signature into place, then Apply.")
                    .font(Hand.font(14)).foregroundStyle(Hand.faint)
                if failed {
                    Text("Could not write the signed copy.").font(Hand.font(14)).foregroundStyle(.red)
                }
                Spacer()
            }
            .padding(.top, 10)
            .navigationTitle("Place signature")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { onDone() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Apply") { apply() }
                        .accessibilityIdentifier("apply-signature")
                }
            }
        }
    }

    private var pageWithSignature: some View {
        GeometryReader { geo in
            let page = PDFTools.pageImages(for: store.fileURL(for: item), maxPages: 1).first
            ZStack {
                if let page {
                    Image(uiImage: page)
                        .resizable()
                        .scaledToFit()
                } else {
                    Image(systemName: "doc.text").font(.system(size: 44))
                }
                if let signature {
                    Image(uiImage: signature)
                        .resizable()
                        .scaledToFit()
                        .frame(width: geo.size.width * widthFraction)
                        .offset(offset)
                        .gesture(
                            DragGesture()
                                .onChanged { value in
                                    offset = CGSize(width: dragStart.width + value.translation.width,
                                                    height: dragStart.height + value.translation.height)
                                }
                                .onEnded { _ in dragStart = offset }
                        )
                        .accessibilityIdentifier("signature-overlay")
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .frame(height: 460)
        .padding(.horizontal, 12)
        .sketchCard()
        .padding(.horizontal, 12)
    }

    /// Convert the on-screen placement into the relative page rect
    /// PDFTools expects (0...1, origin bottom-left). The preview is
    /// aspect-fit, so the math runs against the fitted page rect.
    private func apply() {
        guard let signature,
              let page = PDFTools.pageImages(for: store.fileURL(for: item), maxPages: 1).first
        else { failed = true; return }
        // The sketchCard view is 460 tall and full width minus
        // padding; the page is aspect-fit inside it. Recompute the
        // fitted size from the page aspect.
        let container = CGSize(width: UIScreen.main.bounds.width - 24, height: 460)
        let scale = min(container.width / page.size.width, container.height / page.size.height)
        let fitted = CGSize(width: page.size.width * scale, height: page.size.height * scale)
        let origin = CGPoint(x: (container.width - fitted.width) / 2,
                             y: (container.height - fitted.height) / 2)
        let sigWidth = container.width * widthFraction
        let sigHeight = signature.size.width > 0
            ? sigWidth * signature.size.height / signature.size.width : sigWidth * 0.4
        let center = CGPoint(x: container.width / 2 + offset.width,
                             y: container.height / 2 + offset.height)
        let rel = CGRect(
            x: (center.x - sigWidth / 2 - origin.x) / fitted.width,
            y: 1 - ((center.y + sigHeight / 2 - origin.y) / fitted.height),
            width: sigWidth / fitted.width,
            height: sigHeight / fitted.height)
        let filter = PageFilter(rawValue: item.pageFilter) ?? .original
        let name = FilenameBuilder.signedName(item.filename,
                                              exists: { store.libraryFileExists($0) },
                                              seed: item.sha256)
        let destination = store.libraryRoot.appendingPathComponent(name)
        if PDFTools.signedCopy(source: store.fileURL(for: item), signature: signature,
                               placement: rel, filter: filter, destination: destination) {
            store.registerLibraryFile(name: name, basedOn: item, signed: true)
            onDone()
        } else {
            failed = true
        }
    }
}
