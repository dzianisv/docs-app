import SwiftUI
import UniformTypeIdentifiers

/// Documents tab — home for everything (wireframe frame 2): search
/// over the whole index, one controls line (count · Sort ▾ ·
/// Category ▾ · grid/list · Import), the library, and — the only
/// residue of the deleted review queue (2026-12-30) — a slim
/// "Couldn't read (n)" strip for documents with no OCR text and no
/// usable filename. Processed documents are named and filed
/// automatically; there is nothing to approve here.
struct DocumentsView: View {
    @EnvironmentObject var store: LibraryStore
    @State private var query = ""
    @State private var sort: SortMode = .date
    @State private var categoryFilter = "All"
    @State private var gridMode = true
    @State private var showImporter = false
    @State private var selectionMode = false
    @State private var selectedIDs: Set<UUID> = []
    @State private var confirmBatchDelete = false
    @State private var namingItemID: UUID?

    enum SortMode: String, CaseIterable {
        case date = "Date", name = "Name", amount = "Amount"
    }

    var body: some View {
        NavigationStack {
            Group {
                if store.items.isEmpty {
                    FirstLaunchView()
                } else {
                    content
                }
            }
            .navigationTitle("Documents")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button { store.rescanLibrary() } label: {
                            Label("Rescan library", systemImage: "arrow.clockwise")
                        }
                        Button {
                            selectionMode.toggle()
                            selectedIDs = []
                        } label: {
                            Label(selectionMode ? "Done selecting" : "Select multiple",
                                  systemImage: "checkmark.circle")
                        }
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundStyle(.black)
                    }
                    .accessibilityIdentifier("documents-menu")
                }
            }
        }
    }

    private var content: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                searchField
                if store.processingCount > 0 {
                    HStack(spacing: 8) {
                        ProgressView()
                        Text("Reading \(store.processingCount) document\(store.processingCount == 1 ? "" : "s")…")
                            .font(Hand.font(15))
                    }
                }
                if store.aiKeyDead {
                    HStack {
                        Text("AI naming unavailable — update DocsApp. Naming continues on-device.")
                            .font(Hand.font(14))
                        Spacer()
                        Button("Dismiss") { store.aiKeyDead = false }
                            .font(Hand.font(14))
                    }
                    .padding(8)
                    .penBox(lineWidth: 1.4)
                }
                controlsLine
                if !store.unreadableItems.isEmpty && query.isEmpty {
                    couldNotReadStrip
                }
                librarySection
                if selectionMode && !selectedIDs.isEmpty {
                    Button(role: .destructive) { confirmBatchDelete = true } label: {
                        Text("Delete \(selectedIDs.count) selected")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(PenButtonStyle())
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 8)
        }
        .fileImporter(isPresented: $showImporter,
                      allowedContentTypes: [.pdf, .image, .plainText],
                      allowsMultipleSelection: true) { result in
            if case .success(let urls) = result {
                for url in urls {
                    let scoped = url.startAccessingSecurityScopedResource()
                    if let item = store.addPending(fileAt: url, sourceKind: "import") {
                        ProcessingQueue.shared.enqueue(item.relativePath)
                    }
                    if scoped { url.stopAccessingSecurityScopedResource() }
                }
            }
        }
        .confirmationDialog("Delete the selected documents? Files are removed from the library.",
                            isPresented: $confirmBatchDelete, titleVisibility: .visible) {
            Button("Delete", role: .destructive) {
                for id in selectedIDs {
                    if let item = store.items.first(where: { $0.id == id }) {
                        if item.status == .accepted { store.deleteAccepted(item) }
                        else { store.dismiss(item) }
                    }
                }
                selectedIDs = []
                selectionMode = false
            }
            Button("Cancel", role: .cancel) {}
        }
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
            TextField("Search documents, text, issuers…", text: $query)
                .font(Hand.font(17))
                .accessibilityIdentifier("search-field")
            if !query.isEmpty {
                Button { query = "" } label: { Image(systemName: "xmark.circle.fill") }
                    .foregroundStyle(.black)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 9)
        .penBox()
    }

    private var controlsLine: some View {
        HStack(spacing: 9) {
            Menu {
                Picker("Sort", selection: $sort) {
                    ForEach(SortMode.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
            } label: {
                Text("Sort: \(sort.rawValue) ▾")
                    .font(Hand.font(15)).foregroundStyle(.black)
                    .lineLimit(1).fixedSize(horizontal: true, vertical: false)
            }
            .accessibilityIdentifier("sort-menu")
            Menu {
                Picker("Category", selection: $categoryFilter) {
                    Text("All").tag("All")
                    ForEach(Categories.all, id: \.self) { Text($0).tag($0) }
                }
            } label: {
                Text("Category: \(categoryFilter) ▾")
                    .font(Hand.font(15)).foregroundStyle(.black)
                    .lineLimit(1).fixedSize(horizontal: true, vertical: false)
            }
            .accessibilityIdentifier("category-menu")
            Spacer()
            Button { gridMode.toggle() } label: {
                Image(systemName: gridMode ? "list.bullet" : "square.grid.2x2")
                    .foregroundStyle(.black)
            }
            .accessibilityIdentifier("layout-toggle")
        }
    }

    // MARK: - Couldn't read strip

    /// Slim strip (not cards): the documents processing could not
    /// name — no OCR text, no usable filename. Each row's only
    /// action is Name manually, which opens Edit name; saving there
    /// files the document into the library under the given name.
    private var couldNotReadStrip: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Couldn't read (\(store.unreadableItems.count))")
                .font(Hand.font(17))
            ForEach(store.unreadableItems) { item in
                HStack(spacing: 8) {
                    Image(systemName: "exclamationmark.triangle")
                        .font(.system(size: 14))
                    Text(item.filename)
                        .font(.system(size: 12, design: .monospaced))
                        .lineLimit(1)
                        .truncationMode(.middle)
                    Spacer()
                    Button("Name manually") { namingItemID = item.id }
                        .font(Hand.font(14))
                        .foregroundStyle(.black)
                        .accessibilityIdentifier("name-manually-\(item.id)")
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .penBox(lineWidth: 1.4)
            }
        }
        .sheet(item: Binding(
            get: { namingItemID.map { IdentifiedID(id: $0) } },
            set: { namingItemID = $0?.id }
        )) { identified in
            EditNameView(itemID: identified.id)
        }
    }

    // MARK: - Library

    private var filteredAccepted: [DocItem] {
        var docs = store.acceptedItems
        if categoryFilter != "All" { docs = docs.filter { $0.category == categoryFilter } }
        if !query.isEmpty {
            let q = query.lowercased()
            docs = docs.filter {
                $0.filename.lowercased().contains(q) || $0.ocrText.lowercased().contains(q)
                    || ($0.issuer ?? "").lowercased().contains(q) || $0.category.lowercased().contains(q)
            }
        }
        switch sort {
        case .date: docs.sort { $0.createdAt > $1.createdAt }
        case .name: docs.sort { $0.filename < $1.filename }
        case .amount: docs.sort { (Double($0.amount ?? "") ?? 0) > (Double($1.amount ?? "") ?? 0) }
        }
        return docs
    }

    @ViewBuilder
    private var librarySection: some View {
        HStack {
            Text("Library (\(filteredAccepted.count))")
                .font(Hand.font(20))
            Spacer()
            // Import lives on the Documents tab, labeled, one tap —
            // on the Library header row, because Sort + Category +
            // toggle + Import provably do not fit one controls line
            // at phone width (clipped in the first capture round).
            Button { showImporter = true } label: {
                HStack(spacing: 4) {
                    Image(systemName: "photo.on.rectangle.angled")
                    Text("Import")
                }
                .font(Hand.font(15))
                .lineLimit(1)
            }
            .buttonStyle(PenButtonStyle())
            .accessibilityIdentifier("import-button")
        }
        if gridMode {
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 14) {
                ForEach(filteredAccepted) { item in
                    docLink(item) { DocGridCell(item: item) }
                }
            }
        } else {
            LazyVStack(spacing: 10) {
                ForEach(filteredAccepted) { item in
                    docLink(item) { DocListRow(item: item, snippet: snippet(for: item)) }
                }
            }
        }
        if filteredAccepted.isEmpty {
            Text(query.isEmpty ? "No documents yet — scan or import one."
                               : "Nothing matches “\(query)” — neither in names nor in document text.")
                .font(Hand.font(16))
                .foregroundStyle(Hand.faint)
                .padding(.top, 12)
        }
    }

    private func docLink<Label: View>(_ item: DocItem, @ViewBuilder label: () -> Label) -> some View {
        Group {
            if selectionMode {
                Button { toggleSelection(item) } label: {
                    HStack(alignment: .top, spacing: 6) {
                        Image(systemName: selectedIDs.contains(item.id) ? "checkmark.circle.fill" : "circle")
                        label()
                    }
                }
                .buttonStyle(.plain)
            } else {
                NavigationLink {
                    DocDetailView(itemID: item.id)
                } label: { label() }
                    .buttonStyle(.plain)
            }
        }
    }

    private func toggleSelection(_ item: DocItem) {
        if selectedIDs.contains(item.id) { selectedIDs.remove(item.id) }
        else { selectedIDs.insert(item.id) }
    }

    /// First OCR line containing the query — the search snippet
    /// (wireframe frame 4).
    private func snippet(for item: DocItem) -> String? {
        guard !query.isEmpty else { return nil }
        let q = query.lowercased()
        return item.ocrText.components(separatedBy: .newlines)
            .first { $0.lowercased().contains(q) }
            .map { $0.trimmingCharacters(in: .whitespaces) }
    }
}

/// Wrapper so the Couldn't read strip can present Edit name via
/// `sheet(item:)` for the tapped document.
private struct IdentifiedID: Identifiable {
    let id: UUID
}

/// Frame 1: first launch / empty library. Explains where documents
/// come from on iOS (the §16 sandbox delta, in user words) and
/// points at the center Scan button.
struct FirstLaunchView: View {
    var body: some View {
        VStack(spacing: 18) {
            Spacer()
            Image(systemName: "doc.text.magnifyingglass")
                .font(.system(size: 54, weight: .light))
            Text("Your documents live here")
                .font(Hand.font(26))
            Text("Scan paper with the black button below, or Import files and photos. DocsApp reads them, names them properly, and keeps them searchable. Documents you scan or import are yours — iOS does not let any app browse the whole phone.")
                .font(Hand.font(17))
                .foregroundStyle(Hand.faint)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 28)
            Text("Tap Scan to start ↓")
                .font(Hand.font(19))
            Spacer()
            Spacer()
        }
    }
}

struct DocGridCell: View {
    @EnvironmentObject var store: LibraryStore
    let item: DocItem

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            thumb
                .frame(height: 130)
                .frame(maxWidth: .infinity)
                .clipped()
            Text(item.filename)
                .font(.system(size: 11, design: .monospaced))
                .lineLimit(3)
                .foregroundStyle(.black)
            Text("\(item.category) · \(item.isoDate ?? "Undated")")
                .font(Hand.font(13))
                .foregroundStyle(Hand.faint)
        }
        .padding(8)
        .sketchCard()
    }

    @ViewBuilder
    private var thumb: some View {
        if let image = PDFTools.thumbnail(for: store.fileURL(for: item)) {
            Image(uiImage: image).resizable().scaledToFit()
        } else {
            Image(systemName: "doc.text").font(.system(size: 34)).foregroundStyle(Hand.faint)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }
}

struct DocListRow: View {
    @EnvironmentObject var store: LibraryStore
    let item: DocItem
    let snippet: String?

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            if let image = PDFTools.thumbnail(for: store.fileURL(for: item)) {
                Image(uiImage: image).resizable().scaledToFit()
                    .frame(width: 44, height: 56)
            } else {
                Image(systemName: "doc.text").frame(width: 44, height: 56)
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(item.filename)
                    .font(.system(size: 12, design: .monospaced))
                    .lineLimit(2)
                    .foregroundStyle(.black)
                Text("\(item.category) · \(item.isoDate ?? "Undated")\(item.amount.map { " · $\($0)" } ?? "")")
                    .font(Hand.font(13))
                    .foregroundStyle(Hand.faint)
                if let snippet {
                    Text("…\(snippet)…")
                        .font(Hand.font(13))
                        .foregroundStyle(Hand.faint)
                        .lineLimit(2)
                }
            }
            Spacer()
        }
        .padding(8)
        .sketchCard()
    }
}
