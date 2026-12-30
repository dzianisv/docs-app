import SwiftUI

/// One Needs review proposal card (wireframe frame 2): proposed
/// name, Category ▾, confidence, ONE Accept button; everything else
/// (Edit name · Sign · Dismiss) in the card's ⋯ menu. A document
/// whose OCR failed shows "Could not read" + Name manually.
struct NeedsReviewCard: View {
    @EnvironmentObject var store: LibraryStore
    let item: DocItem
    var selectionMode: Bool = false
    var isSelected: Bool = false
    var onSelect: () -> Void = {}

    @State private var showEditName = false
    @State private var showSign = false
    @State private var category: String

    init(item: DocItem, selectionMode: Bool = false, isSelected: Bool = false, onSelect: @escaping () -> Void = {}) {
        self.item = item
        self.selectionMode = selectionMode
        self.isSelected = isSelected
        self.onSelect = onSelect
        _category = State(initialValue: item.category)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 8) {
                if selectionMode {
                    Button(action: onSelect) {
                        Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                            .foregroundStyle(.black)
                    }
                }
                if item.couldNotRead {
                    Label("Could not read this document", systemImage: "exclamationmark.triangle")
                        .font(Hand.font(16))
                } else {
                    Text(item.filename)
                        .font(.system(size: 12.5, design: .monospaced))
                        .lineLimit(3)
                }
                Spacer()
                menu
            }
            if !item.couldNotRead {
                HStack(spacing: 12) {
                    Menu {
                        Picker("Category", selection: $category) {
                            ForEach(Categories.all, id: \.self) { Text($0).tag($0) }
                        }
                    } label: {
                        Text("\(category) ▾")
                            .font(Hand.font(15)).foregroundStyle(.black)
                            .lineLimit(1).fixedSize(horizontal: true, vertical: false)
                    }
                    .onChange(of: category) { newValue in
                        var updated = item
                        updated.category = newValue
                        updated.filename = FilenameBuilder.build(
                            category: newValue, isoDate: updated.isoDate,
                            issuer: updated.issuer, amount: updated.amount,
                            desc: updated.desc,
                            ext: (item.filename as NSString).pathExtension,
                            seed: updated.sha256)
                        store.update(updated)
                    }
                    Text("\(item.confidencePercent)% sure")
                        .font(Hand.font(14))
                        .foregroundStyle(Hand.faint)
                        .padding(.horizontal, 8).padding(.vertical, 2)
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(Color.black, lineWidth: 1.2))
                    Spacer()
                    Button("Accept") { store.accept(item) }
                        .buttonStyle(MarkerButtonStyle())
                        .accessibilityIdentifier("accept-\(item.id)")
                }
            } else {
                HStack {
                    Spacer()
                    Button("Name manually") { showEditName = true }
                        .buttonStyle(MarkerButtonStyle())
                }
            }
        }
        .padding(10)
        .sketchCard()
        .sheet(isPresented: $showEditName) {
            EditNameView(itemID: item.id)
        }
        .sheet(isPresented: $showSign) {
            SignFlowView(itemID: item.id)
        }
    }

    private var menu: some View {
        Menu {
            Button { showEditName = true } label: { Label("Edit name", systemImage: "pencil") }
            Button { showSign = true } label: { Label("Sign", systemImage: "signature") }
            Button(role: .destructive) { store.dismiss(item) } label: {
                Label("Dismiss", systemImage: "trash")
            }
        } label: {
            Image(systemName: "ellipsis")
                .font(.system(size: 16, weight: .bold))
                .foregroundStyle(.black)
                .frame(width: 30, height: 22)
        }
        .accessibilityIdentifier("card-menu-\(item.id)")
    }
}
