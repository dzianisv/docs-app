import SwiftUI

/// Document view (wireframe frame 5): preview with the
/// Original/Grayscale/B&W segmented filter, fields, ONE primary
/// action (Sign document); Share · Open in… · Rename · View text ·
/// Delete in the ⋯ menu. Delete asks first, always.
struct DocDetailView: View {
    @EnvironmentObject var store: LibraryStore
    @Environment(\.dismiss) private var dismiss
    let itemID: UUID

    @State private var filter: PageFilter = .original
    @State private var showEditName = false
    @State private var showSign = false
    @State private var showText = false
    @State private var confirmDelete = false
    @State private var shareURL: URL?

    private var item: DocItem? { store.items.first { $0.id == itemID } }

    var body: some View {
        Group {
            if let item {
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        preview(item)
                        Picker("Filter", selection: $filter) {
                            ForEach(PageFilter.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                        }
                        .pickerStyle(.segmented)
                        .accessibilityIdentifier("filter-picker")
                        fields(item)
                        Button { showSign = true } label: {
                            Text("Sign document")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(MarkerButtonStyle())
                        .accessibilityIdentifier("sign-button")
                    }
                    .padding(14)
                }
                .navigationTitle(item.filename)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarTrailing) {
                        Menu {
                            if let url = shareURL {
                                ShareLink(item: url) { Label("Share", systemImage: "square.and.arrow.up") }
                                ShareLink(item: url) { Label("Open in…", systemImage: "arrow.up.forward.app") }
                            }
                            Button { showEditName = true } label: { Label("Rename", systemImage: "pencil") }
                            Button { showText = true } label: { Label("View text", systemImage: "text.viewfinder") }
                            Button(role: .destructive) { confirmDelete = true } label: {
                                Label("Delete", systemImage: "trash")
                            }
                        } label: {
                            Image(systemName: "ellipsis")
                                .font(.system(size: 18, weight: .bold))
                                .foregroundStyle(.black)
                        }
                        .accessibilityIdentifier("doc-menu")
                    }
                }
                .onAppear {
                    shareURL = store.fileURL(for: item)
                    filter = PageFilter(rawValue: item.pageFilter) ?? .original
                }
                .onChange(of: filter) { newValue in
                    var updated = item
                    updated.pageFilter = newValue.rawValue
                    store.update(updated)
                }
                .sheet(isPresented: $showEditName) { EditNameView(itemID: item.id) }
                .sheet(isPresented: $showSign) { SignFlowView(itemID: item.id) }
                .sheet(isPresented: $showText) {
                    NavigationStack {
                        ScrollView {
                            Text(item.ocrText.isEmpty ? "No text could be read from this document." : item.ocrText)
                                .font(.system(size: 13, design: .monospaced))
                                .padding(14)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .navigationTitle("Document text")
                        .navigationBarTitleDisplayMode(.inline)
                    }
                }
                .confirmationDialog("Delete “\(item.filename)”? The file is removed from the library.",
                                    isPresented: $confirmDelete, titleVisibility: .visible) {
                    Button("Delete", role: .destructive) {
                        store.deleteAccepted(item)
                        dismiss()
                    }
                    Button("Cancel", role: .cancel) {}
                }
            } else {
                Text("Document deleted").font(Hand.font(17)).foregroundStyle(Hand.faint)
            }
        }
    }

    @ViewBuilder
    private func preview(_ item: DocItem) -> some View {
        let url = store.fileURL(for: item)
        let pages = PDFTools.pageImages(for: url, maxPages: 10)
        if pages.isEmpty {
            VStack(spacing: 8) {
                Image(systemName: "doc.text").font(.system(size: 40))
                Text("No preview for this file type").font(Hand.font(15)).foregroundStyle(Hand.faint)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 30)
            .sketchCard()
        } else {
            TabView {
                ForEach(Array(pages.enumerated()), id: \.offset) { _, page in
                    Image(uiImage: PDFTools.filtered(page, filter: filter))
                        .resizable()
                        .scaledToFit()
                        .padding(6)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: pages.count > 1 ? .automatic : .never))
            .frame(height: 430)
            .sketchCard()
        }
    }

    private func fields(_ item: DocItem) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            fieldRow("Category", item.category)
            fieldRow("Date", item.isoDate ?? "Undated")
            fieldRow("Issuer", item.issuer ?? "—")
            fieldRow("Amount", item.amount.map { "$\($0)" } ?? "—")
            fieldRow("Pages", "\(PDFTools.pageCount(for: store.fileURL(for: item)))")
            if item.signed { fieldRow("Signed", "Yes — signed copy") }
        }
    }

    private func fieldRow(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label).font(Hand.font(15)).foregroundStyle(Hand.faint).frame(width: 84, alignment: .leading)
            Text(value).font(Hand.font(16))
        }
    }
}
