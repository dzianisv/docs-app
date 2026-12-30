import SwiftUI

/// Edit name (wireframe frame 9): category drop-down (never a chip
/// grid), fields, and the filename with live validity + collision
/// feedback. This is the fast-modify path (2026-12-30): from the
/// grid, tap a document → ⋯ → Rename lands here (2 taps). For a
/// library document it renames the file; for a couldn't-read
/// document (Name manually) saving files it into the library under
/// the given name.
struct EditNameView: View {
    @EnvironmentObject var store: LibraryStore
    @Environment(\.dismiss) private var dismiss
    let itemID: UUID

    @State private var category = "Other"
    @State private var date = ""
    @State private var issuer = ""
    @State private var amount = ""
    @State private var desc = ""
    @State private var filename = ""
    @State private var loaded = false
    @State private var saveError: String?

    private var item: DocItem? { store.items.first { $0.id == itemID } }

    private var problem: String? {
        if let v = FilenameBuilder.validate(filename) { return v }
        if let item, item.status == .accepted, filename != item.filename,
           store.libraryFileExists(filename) {
            return "A document with this name already exists"
        }
        return nil
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("File name") {
                    TextField("File name", text: $filename)
                        .font(.system(size: 13, design: .monospaced))
                        .autocorrectionDisabled()
                        .textInputAutocapitalization(.never)
                        .accessibilityIdentifier("filename-field")
                    if let problem {
                        Text(problem).font(Hand.font(14)).foregroundStyle(.red)
                    } else {
                        Text("Name is valid").font(Hand.font(14)).foregroundStyle(Hand.faint)
                    }
                }
                Section("Fields") {
                    Picker("Category", selection: $category) {
                        ForEach(Categories.all, id: \.self) { Text($0).tag($0) }
                    }
                    .accessibilityIdentifier("category-picker")
                    HStack {
                        Text("Date").frame(width: 70, alignment: .leading)
                        TextField("YYYY-MM-DD", text: $date)
                            .autocorrectionDisabled()
                    }
                    HStack {
                        Text("Issuer").frame(width: 70, alignment: .leading)
                        TextField("Issuer", text: $issuer)
                    }
                    HStack {
                        Text("Amount").frame(width: 70, alignment: .leading)
                        TextField("0.00", text: $amount)
                            .keyboardType(.decimalPad)
                    }
                    HStack {
                        Text("About").frame(width: 70, alignment: .leading)
                        TextField("Short description", text: $desc)
                    }
                    Button("Rebuild name from fields") { rebuild() }
                }
                if let saveError {
                    Text(saveError).font(Hand.font(14)).foregroundStyle(.red)
                }
            }
            .font(Hand.font(16))
            .navigationTitle("Edit name")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { save() }
                        .disabled(problem != nil)
                        .accessibilityIdentifier("save-name")
                }
            }
            .onAppear {
                guard !loaded, let item else { return }
                loaded = true
                category = item.category
                date = item.isoDate ?? ""
                issuer = item.issuer ?? ""
                amount = item.amount ?? ""
                desc = item.desc ?? ""
                filename = item.filename
            }
        }
    }

    private func rebuild() {
        guard let item else { return }
        let ext = (filename as NSString).pathExtension
        filename = FilenameBuilder.build(
            category: category,
            isoDate: date.isEmpty ? nil : date,
            issuer: issuer.isEmpty ? nil : issuer,
            amount: amount.isEmpty ? nil : amount,
            desc: desc.isEmpty ? nil : desc,
            ext: ext.isEmpty ? "pdf" : ext,
            exists: { name in
                item.status == .accepted && name != item.filename && store.libraryFileExists(name)
            },
            seed: item.sha256)
    }

    private func save() {
        guard let item else { return }
        var updated = item
        updated.category = category
        updated.isoDate = date.isEmpty ? nil : date
        updated.issuer = issuer.isEmpty ? nil : issuer
        updated.amount = amount.isEmpty ? nil : amount
        updated.desc = desc.isEmpty ? nil : desc
        if item.status == .accepted {
            if filename != item.filename {
                if let error = store.rename(item, to: filename) {
                    saveError = error
                    return
                }
                updated.filename = filename
                updated.relativePath = filename
            }
            // rename() already persisted its own copy; re-apply the
            // field edits on top of the renamed row.
            if let renamed = store.items.first(where: { $0.id == itemID }) {
                updated.relativePath = renamed.relativePath
                updated.filename = renamed.filename
            }
        } else {
            // Couldn't-read document named by hand: file it into
            // the library under exactly this name.
            updated.filename = filename
            store.update(updated)
            if let filed = store.items.first(where: { $0.id == itemID }) {
                store.acceptAsNamed(filed)
            }
            dismiss()
            return
        }
        store.update(updated)
        dismiss()
    }
}
