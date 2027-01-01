import Foundation

/// Result of the naming pipeline for one document. Mirrors Android
/// `ExtractedDoc`.
struct ExtractedDoc: Equatable {
    var category: String
    var isoDate: String?
    var issuer: String?
    var amount: String?
    var desc: String?
    var confidence: Double
}

/// Name-quality + gibberish gates. Port of Android `NameQuality`
/// (v0.1.12 quality gate, v0.1.16 gibberish gate): a name part is
/// usable only when it contains a real word and is not a random
/// character string (zero/low vowels, 5+ consonant runs, keyboard-row
/// runs, hash-like uppercase+digit tokens).
enum NameQuality {
    static func isMeaningful(_ raw: String?) -> Bool {
        guard let raw, !raw.trimmingCharacters(in: .whitespaces).isEmpty else { return false }
        let letters = raw.filter { $0.isLetter }.count
        let alnum = raw.filter { $0.isLetter || $0.isNumber }.count
        if alnum == 0 || letters == 0 { return false }
        if letters * 2 < alnum { return false }
        return raw.components(separatedBy: CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789").inverted)
            .contains { token in token.prefix(while: { $0.isLetter }).count >= 3 }
    }

    static func isGibberish(_ raw: String?) -> Bool {
        guard let raw, !raw.isEmpty else { return false }
        return raw.components(separatedBy: CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789").inverted)
            .contains { tokenLooksRandom($0) }
    }

    private static let keyboardRows = [
        "qwertyuiop", "asdfghjkl", "zxcvbnm",
        "poiuytrewq", "lkjhgfdsa", "mnbvcxz",
    ]

    private static func tokenLooksRandom(_ token: String) -> Bool {
        let letters = token.filter { $0.isLetter }
        func vowelCount(_ s: String) -> Int {
            s.enumerated().filter { i, c in
                let lc = c.lowercased()
                return "aeiou".contains(lc) || (lc == "y" && i > 0)
            }.count
        }
        if letters.count >= 5 && vowelCount(letters) == 0 { return true }
        if letters.count >= 6 && vowelCount(letters) * 100 < letters.count * 15 { return true }
        if letters.count >= 7 {
            var run = 0
            for (i, c) in letters.enumerated() {
                let lc = c.lowercased()
                let isVowel = "aeiou".contains(lc) || (lc == "y" && i > 0)
                run = isVowel ? 0 : run + 1
                if run >= 5 { return true }
            }
            if run >= 5 { return true }
        }
        let lower = token.lowercased()
        if token.count >= 6 {
            for row in keyboardRows {
                let chars = Array(row)
                for i in 0...(chars.count - 4) where lower.contains(String(chars[i..<(i + 4)])) {
                    return true
                }
            }
        }
        let hasDigit = token.contains { $0.isNumber }
        if hasDigit && token.count >= 10 && letters.count >= 8 && letters.allSatisfy({ $0.isUppercase }) {
            return true
        }
        return false
    }

    static func isUsable(_ raw: String?) -> Bool { isMeaningful(raw) && !isGibberish(raw) }
}

/// Rule-based extractor: dates, amounts, issuer and category
/// heuristics over OCR text. No network, no ML — runs first, the
/// proxy only refines. Port of Android `RuleExtractor`.
enum RuleExtractor {
    private static func regex(_ pattern: String, options: NSRegularExpression.Options = []) -> NSRegularExpression {
        try! NSRegularExpression(pattern: pattern, options: options)
    }
    private static let isoDateRe = regex(#"(20\d{2})[-/.](\d{1,2})[-/.](\d{1,2})"#)
    private static let usDateRe = regex(#"(\d{1,2})\s*[/.-]\s*(\d{1,2})\s*[/.-]\s*(20\d{2})"#)
    private static let monthNameRe = regex(#"(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\.?\s+(\d{1,2}),?\s+(20\d{2})"#, options: [.caseInsensitive])
    private static let moneyRe = regex(#"\$\s?(\d{1,3}(?:,\d{3})*(?:\.\d{2})|\d+\.\d{2})"#)
    private static let totalRe = regex(#"(TOTAL|AMOUNT DUE|BALANCE DUE|GRAND TOTAL)[^\d$]*\$\s?(\d{1,3}(?:,\d{3})*(?:\.\d{2})|\d+\.\d{2})"#, options: [.caseInsensitive])

    private static let months = ["jan": 1, "feb": 2, "mar": 3, "apr": 4, "may": 5, "jun": 6,
                                 "jul": 7, "aug": 8, "sep": 9, "oct": 10, "nov": 11, "dec": 12]

    private static func firstMatch(_ re: NSRegularExpression, in text: String) -> [String]? {
        let range = NSRange(text.startIndex..., in: text)
        guard let m = re.firstMatch(in: text, range: range) else { return nil }
        return (0..<m.numberOfRanges).map { i in
            Range(m.range(at: i), in: text).map { String(text[$0]) } ?? ""
        }
    }
    private static func allMatches(_ re: NSRegularExpression, in text: String) -> [[String]] {
        let range = NSRange(text.startIndex..., in: text)
        return re.matches(in: text, range: range).map { m in
            (0..<m.numberOfRanges).map { i in Range(m.range(at: i), in: text).map { String(text[$0]) } ?? "" }
        }
    }

    static func extractDate(_ text: String) -> String? {
        if let m = firstMatch(isoDateRe, in: text) {
            return iso(Int(m[1]) ?? 0, Int(m[2]) ?? 0, Int(m[3]) ?? 0)
        }
        if let m = firstMatch(usDateRe, in: text) {
            return iso(Int(m[3]) ?? 0, Int(m[1]) ?? 0, Int(m[2]) ?? 0)
        }
        if let m = firstMatch(monthNameRe, in: text) {
            guard let month = months[String(m[1].lowercased().prefix(3))] else { return nil }
            return iso(Int(m[3]) ?? 0, month, Int(m[2]) ?? 0)
        }
        return nil
    }

    private static func iso(_ y: Int, _ mo: Int, _ d: Int) -> String? {
        (1...12).contains(mo) && (1...31).contains(d) ? String(format: "%04d-%02d-%02d", y, mo, d) : nil
    }

    static func extractAmount(_ text: String) -> String? {
        if let m = firstMatch(totalRe, in: text) { return m[2].replacingOccurrences(of: ",", with: "") }
        let all = allMatches(moneyRe, in: text).map { $0[1].replacingOccurrences(of: ",", with: "") }
        if all.isEmpty { return nil }
        // Receipt invariant (Android): total + change = cash tendered.
        let values = Array(Set(all.compactMap { Double($0) }))
        if text.localizedCaseInsensitiveContains("TOTAL") && values.count >= 3 {
            for cash in values {
                for change in values where change < cash {
                    let total = cash - change
                    if let match = values.first(where: { abs($0 - total) < 0.011 }),
                       match != change, match > change {
                        return match.truncatingRemainder(dividingBy: 1) == 0
                            ? String(Int(match)) + ".00"
                            : String(format: "%.2f", match)
                    }
                }
            }
        }
        return all.max(by: { (Double($0) ?? 0) < (Double($1) ?? 0) })
    }

    /// Document-identity evidence (v0.1.27, parity with Android):
    /// markers that say what a document IS, as opposed to topics it
    /// merely mentions. A tax return is full of other categories'
    /// vocabulary — health-insurance premiums on Schedule A, medical
    /// expenses, withholding — and the flat first-match order in
    /// extractCategory let the word "insurance" anywhere in a 12-page
    /// FreeTaxUSA return classify the whole return as Insurance
    /// (Den's phone, 2026-12-31). Identity evidence is evaluated
    /// BEFORE every topic keyword, and the same precedence is applied
    /// after AI refinement in ProcessingQueue.
    static func strongCategory(_ text: String) -> String? {
        hasTaxReturnEvidence(text.uppercased()) ? "Tax" : nil
    }

    /// Tax-preparation software produces tax documents and nothing else.
    private static let taxPreparers = [
        "FREETAXUSA", "TURBOTAX", "H&R BLOCK", "HR BLOCK", "TAXACT",
        "TAXSLAYER", "JACKSON HEWITT", "LIBERTY TAX", "CREDIT KARMA TAX",
        "CASH APP TAXES",
    ]

    private static func hasTaxReturnEvidence(_ t: String) -> Bool {
        if t.contains("TAX RETURN") || t.contains("TAX STATEMENT") { return true }
        if t.contains("1040") || t.contains("W-2") || t.contains("1099") { return true }
        if t.contains("ADJUSTED GROSS INCOME") || t.contains("TAXABLE INCOME") { return true }
        if t.contains("INTERNAL REVENUE SERVICE") { return true }
        if t.range(of: #"\bSCHEDULE\s+[A-Z]{1,2}\b"#, options: .regularExpression) != nil { return true }
        if taxPreparers.contains(where: { t.contains($0) }) { return true }
        return false
    }

    static func extractCategory(_ text: String) -> String {
        let t = text.uppercased()
        func has(_ s: String) -> Bool { t.contains(s) }
        if let strong = strongCategory(text) { return strong }
        switch true {
        case has("GIFT CERTIFICATE"), has("GIFT CARD"): return "Gift-Certificate"
        case has("PARKING TICKET"), has("CITATION"), has("FINE"), has("VIOLATION"): return "Fine"
        case has("INVOICE"): return "Invoice"
        case has("CONTRACT"), has("AGREEMENT"): return "Contract"
        case has("INSURANCE"), has("POLICY NO"), has("POLICY NUMBER"): return "Insurance"
        case has("W-2"), has("1040"), has("TAX RETURN"), has("TAX STATEMENT"): return "Tax"
        case has("PRESCRIPTION"), has("CLINIC"), has("MEDICAL"), has("PATIENT"): return "Medical"
        case has("WARRANTY"): return "Warranty"
        case has("PASSPORT"), has("DRIVER LICENSE"), has("DRIVER'S LICENSE"): return "ID"
        case has("BOARDING PASS"), has("ADMIT ONE"), has("TICKET"): return "Ticket"
        case has("STATEMENT"), has("ACCOUNT SUMMARY"): return "Statement"
        case has("CERTIFICATE OF"): return "Certificate"
        case has("RECEIPT"), has("TOTAL") && has("$"): return "Receipt"
        default: return "Other"
        }
    }

    static func extractIssuer(_ text: String) -> String? {
        let lines = text.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        for line in lines.prefix(4) {
            let letters = line.filter { $0.isLetter }.count
            if letters >= 3 && line.count <= 40 && !line.contains("$") {
                let cleaned = line.replacingOccurrences(of: "[^A-Za-z0-9 &.'-]", with: " ", options: .regularExpression)
                    .trimmingCharacters(in: .whitespaces)
                if !cleaned.isEmpty && NameQuality.isUsable(cleaned) {
                    return cleaned.components(separatedBy: .whitespaces).filter { !$0.isEmpty }
                        .map { w in
                            if w.count > 1 && w.allSatisfy({ $0.isUppercase || !$0.isLetter }) {
                                let lowered = w.lowercased()
                                return lowered.prefix(1).uppercased() + String(lowered.dropFirst())
                            }
                            return w
                        }.joined(separator: " ")
                }
            }
        }
        return nil
    }

    static func extractDesc(_ text: String, category: String) -> String? {
        let lines = text.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let skip = ["TOTAL", "SUBTOTAL", "TAX", "CHANGE", "CASH", "VISA", "MASTERCARD", "THANK YOU", "STORE", "TEL", "PHONE"]
        for line in lines.dropFirst() {
            let up = line.uppercased()
            if (3...30).contains(line.count) && line.contains(where: { $0.isLetter }) && !line.contains("$")
                && skip.allSatisfy({ !up.hasPrefix($0) }) && extractDate(line) == nil {
                let cleaned = line.replacingOccurrences(of: "[^A-Za-z0-9 ]", with: "", options: .regularExpression)
                    .trimmingCharacters(in: .whitespaces)
                if !cleaned.isEmpty && NameQuality.isUsable(cleaned) { return cleaned }
            }
        }
        switch category {
        case "Receipt": return "Purchase"
        case "Invoice": return "Billing"
        default: return nil
        }
    }

    static func extract(_ text: String) -> ExtractedDoc {
        if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return ExtractedDoc(category: "Other", isoDate: nil, issuer: nil, amount: nil, desc: nil, confidence: 0.1)
        }
        let category = extractCategory(text)
        let date = extractDate(text)
        let amount = extractAmount(text)
        let issuer = extractIssuer(text)
        let desc = extractDesc(text, category: category)
        var score = 0.0
        if category != "Other" { score += 0.3 }
        if date != nil { score += 0.25 }
        if amount != nil { score += 0.2 }
        if issuer != nil { score += 0.25 }
        return ExtractedDoc(category: category, isoDate: date, issuer: issuer,
                             amount: amount, desc: desc, confidence: min(score, 0.95))
    }
}
