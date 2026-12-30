import Foundation
import CryptoKit

/// Closed category list for document filenames. Mirrors Android
/// `Categories` (FilenameBuilder.kt) exactly.
enum Categories {
    static let all = [
        "Receipt", "Invoice", "Contract", "Fine", "Gift-Certificate", "Ticket",
        "Insurance", "Tax", "Medical", "Warranty", "ID", "Letter",
        "Statement", "Certificate", "Other",
    ]
}

/// Builds FS-safe filenames: Category_YYYY-MM-DD_Issuer_Amount_Short-desc.ext
/// ASCII slug only, max 80 chars total (desc truncated first), a _<4hex>
/// suffix is appended on collision. Port of Android `FilenameBuilder`.
enum FilenameBuilder {
    static let maxLength = 80
    /// No single slug token may exceed this (Android v0.1.16).
    static let maxTokenLength = 16

    static func slug(_ raw: String?) -> String {
        guard let raw, !raw.trimmingCharacters(in: .whitespaces).isEmpty else { return "" }
        var cleaned = raw.trimmingCharacters(in: .whitespaces)
        cleaned = cleaned.replacingOccurrences(of: "[^A-Za-z0-9]+", with: "-", options: .regularExpression)
        cleaned = cleaned.replacingOccurrences(of: "-+", with: "-", options: .regularExpression)
        cleaned = cleaned.trimmingCharacters(in: CharacterSet(charactersIn: "-"))
        if cleaned.isEmpty { return "" }
        return cleaned.split(separator: "-").map { word in
            let capped = String(word.prefix(maxTokenLength))
            guard let first = capped.first else { return capped }
            return first.uppercased() + String(capped.dropFirst())
        }.joined(separator: "-")
    }

    static func amountSlug(_ amount: String?) -> String {
        guard let amount, !amount.isEmpty else { return "" }
        let numeric = amount.replacingOccurrences(of: "[^0-9.]", with: "", options: .regularExpression)
        if numeric.isEmpty { return "" }
        return numeric.replacingOccurrences(of: ".", with: "-")
            .trimmingCharacters(in: CharacterSet(charactersIn: "-"))
    }

    static func build(category: String,
                      isoDate: String?,
                      issuer: String?,
                      amount: String?,
                      desc: String?,
                      ext: String,
                      exists: (String) -> Bool = { _ in false },
                      seed: String = "") -> String {
        var cleanExt = ext.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        if cleanExt.isEmpty { cleanExt = "pdf" }
        let cat = Categories.all.contains(category) ? category : "Other"
        let datePart: String
        if let isoDate, !isoDate.isEmpty,
           isoDate.range(of: #"^\d{4}-\d{2}-\d{2}$"#, options: .regularExpression) != nil {
            datePart = isoDate
        } else { datePart = "Undated" }
        let issuerPart = slug(issuer)
        let amountPart = amountSlug(amount)
        var descPart = slug(desc)

        func assemble(_ desc: String, _ suffix: String) -> String {
            var parts = [cat, datePart]
            if !issuerPart.isEmpty { parts.append(issuerPart) }
            if !amountPart.isEmpty { parts.append(amountPart) }
            if !desc.isEmpty { parts.append(desc) }
            return parts.joined(separator: "_") + suffix + "." + cleanExt
        }

        var candidate = assemble(descPart, "")
        while candidate.count > maxLength && !descPart.isEmpty {
            descPart = String(descPart.dropLast()).trimmingCharacters(in: CharacterSet(charactersIn: "-"))
            candidate = assemble(descPart, "")
        }
        if candidate.count > maxLength {
            let over = candidate.count - maxLength
            let base = String(candidate.dropLast(cleanExt.count + 1))
            candidate = String(base.dropLast(over)).trimmingCharacters(in: CharacterSet(charactersIn: "_-")) + "." + cleanExt
        }
        if exists(candidate) {
            let hash = String(sha256Hex(seed + candidate).prefix(4))
            var withSuffix = assemble(descPart, "_\(hash)")
            while withSuffix.count > maxLength && !descPart.isEmpty {
                descPart = String(descPart.dropLast()).trimmingCharacters(in: CharacterSet(charactersIn: "-"))
                withSuffix = assemble(descPart, "_\(hash)")
            }
            var counter = 1
            var final = withSuffix
            while exists(final) {
                let h = String(sha256Hex(seed + candidate + String(counter)).prefix(4))
                final = assemble(descPart, "_\(h)")
                counter += 1
            }
            return final
        }
        return candidate
    }

    /// Live validity check for the edit-name screen (wireframe frame 9).
    static func validate(_ name: String) -> String? {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        if trimmed.isEmpty { return "Name is empty" }
        if trimmed.count > maxLength { return "Name is \(trimmed.count) characters — max is \(maxLength)" }
        if trimmed.hasPrefix(".") { return "Name must not start with a dot" }
        if trimmed.contains("/") || trimmed.contains("\\") { return "Name must not contain slashes" }
        if trimmed.range(of: #"^[A-Za-z0-9._-]+$"#, options: .regularExpression) == nil {
            return "Only letters, digits, dot, dash and underscore"
        }
        guard let dot = trimmed.lastIndex(of: "."), dot != trimmed.startIndex,
              dot != trimmed.index(before: trimmed.endIndex) else {
            return "Name needs a file extension, e.g. .pdf"
        }
        let ext = String(trimmed[trimmed.index(after: dot)...])
        if ext.range(of: #"^[A-Za-z0-9]{2,5}$"#, options: .regularExpression) == nil {
            return "Extension must be 2–5 letters or digits"
        }
        if trimmed.contains("..") { return "Name must not contain \"..\"" }
        return nil
    }

    static func sha256Hex(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    /// Signed copy name: same name + "_Signed" before the extension,
    /// still within the 80-char cap, hash suffix on collision.
    static func signedName(_ filename: String,
                           exists: (String) -> Bool = { _ in false },
                           seed: String = "") -> String {
        let dot = filename.lastIndex(of: ".")
        let base = dot.map { String(filename[..<$0]) } ?? filename
        let ext = dot.map { String(filename[filename.index(after: $0)...]) } ?? "pdf"
        var trimmed = base
        while trimmed.count + "_Signed".count + 1 + ext.count > maxLength && !trimmed.isEmpty {
            trimmed = String(trimmed.dropLast()).trimmingCharacters(in: CharacterSet(charactersIn: "_-"))
        }
        var candidate = trimmed + "_Signed." + ext
        if exists(candidate) {
            let hash = String(sha256Hex(seed + candidate).prefix(4))
            var withHash = trimmed + "_Signed_" + hash + "." + ext
            while withHash.count > maxLength && !trimmed.isEmpty {
                trimmed = String(trimmed.dropLast()).trimmingCharacters(in: CharacterSet(charactersIn: "_-"))
                withHash = trimmed + "_Signed_" + hash + "." + ext
            }
            candidate = withHash
            var counter = 1
            while exists(candidate) {
                let h = String(sha256Hex(seed + filename + String(counter)).prefix(4))
                candidate = trimmed + "_Signed_" + h + "." + ext
                counter += 1
            }
        }
        return candidate
    }
}
