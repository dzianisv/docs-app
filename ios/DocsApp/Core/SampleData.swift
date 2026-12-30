#if DEBUG
import Foundation
import UIKit

/// DEBUG-only sample data for the CI screenshot inventory — the iOS
/// counterpart of Android's `SampleEntry`/`SampleReceipt`. Seeded
/// only when the app is launched with `-seedSample`; wiped with
/// `-resetStore`. Never compiled into release builds.
@MainActor
enum SampleData {

    static func wipe(store: LibraryStore) {
        for item in store.items {
            if item.status == .accepted { store.deleteAccepted(item) }
            else { store.dismiss(item) }
        }
    }

    static func seed(store: LibraryStore) {
        guard store.items.isEmpty else { return }
        let fm = FileManager.default

        // --- Accepted: Costco receipt (real text layer) ---
        let receiptText = """
        COSTCO WHOLESALE
        Store 123 Seattle WA
        12/23/2026  10:42 AM
        Groceries
        Milk 2gal   6.99
        Eggs 24ct   8.49
        Bread   4.25
        TOTAL   $124.50
        Cash   $130.00
        Change   $5.50
        THANK YOU
        """
        let receiptName = "Receipt_2026-12-23_Costco-Wholesale_124-50_Purchase.pdf"
        if writeTextPDF(lines: receiptText.components(separatedBy: "\n"),
                        to: store.libraryRoot.appendingPathComponent(receiptName)) {
            store.registerLibraryFile(name: receiptName, basedOn: DocItem(
                id: UUID(), filename: receiptName, category: "Receipt",
                isoDate: "2026-12-23", issuer: "Costco Wholesale", amount: "124.50",
                desc: "Purchase", ocrText: receiptText, status: .accepted,
                relativePath: receiptName, sha256: "sample-receipt",
                confidence: 0.95, source: "sample"), signed: false)
            fixUp(store: store, name: receiptName, sha: "sample-receipt",
                  category: "Receipt", date: "2026-12-23", issuer: "Costco Wholesale",
                  amount: "124.50", desc: "Purchase", ocr: receiptText, confidence: 0.95)
        }

        // --- Accepted: Acme invoice ---
        let invoiceText = """
        ACME CONSULTING LLC
        INVOICE #1042
        Date: 2026-12-01
        Consulting services
        TOTAL $99.00
        """
        let invoiceName = "Invoice_2026-12-01_Acme-Consulting_99_Billing.pdf"
        if writeTextPDF(lines: invoiceText.components(separatedBy: "\n"),
                        to: store.libraryRoot.appendingPathComponent(invoiceName)) {
            store.registerLibraryFile(name: invoiceName, basedOn: DocItem(
                id: UUID(), filename: invoiceName, category: "Invoice",
                isoDate: "2026-12-01", issuer: "Acme Consulting", amount: "99",
                desc: "Billing", ocrText: invoiceText, status: .accepted,
                relativePath: invoiceName, sha256: "sample-invoice",
                confidence: 0.9, source: "sample"), signed: false)
            fixUp(store: store, name: invoiceName, sha: "sample-invoice",
                  category: "Invoice", date: "2026-12-01", issuer: "Acme Consulting",
                  amount: "99", desc: "Billing", ocr: invoiceText, confidence: 0.9)
        }

        // --- Accepted: Safeway receipt (auto-accepted on processing,
        // like every readable document since 2026-12-30 — seeded
        // directly in its filed state) ---
        let safewayText = """
        SAFEWAY STORE 1446
        12/28/2026
        Coffee Beans  13.99
        TOTAL   $42.17
        """
        let safewayName = "Receipt_2026-12-28_Safeway_42-17_Coffee.pdf"
        if writeTextPDF(lines: safewayText.components(separatedBy: "\n"),
                        to: store.libraryRoot.appendingPathComponent(safewayName)) {
            store.registerLibraryFile(name: safewayName, basedOn: DocItem(
                id: UUID(), filename: safewayName, category: "Receipt",
                isoDate: "2026-12-28", issuer: "Safeway", amount: "42.17",
                desc: "Coffee", ocrText: safewayText, status: .accepted,
                relativePath: safewayName, sha256: "sample-pending",
                confidence: 0.96, source: "sample"), signed: false)
            fixUp(store: store, name: safewayName, sha: "sample-pending",
                  category: "Receipt", date: "2026-12-28", issuer: "Safeway",
                  amount: "42.17", desc: "Coffee", ocr: safewayText, confidence: 0.96)
        }

        // --- Pending: could-not-read (shapes only, no text) — the
        // one leftover state: processed, unnameable, waits in the
        // Couldn't read strip for Name manually ---
        let blankFile = store.pendingDir.appendingPathComponent("sample-pending-2.pdf")
        if writeShapesPDF(to: blankFile) {
            var item = DocItem(id: UUID(), filename: "scan-pending-2.pdf",
                               category: "Other", isoDate: nil, issuer: nil,
                               amount: nil, desc: nil, ocrText: "", status: .pending,
                               relativePath: "sample-pending-2.pdf",
                               sha256: "sample-blank", confidence: 0, source: "sample")
            item.processed = true
            store.items.insert(item, at: 0)
            // Persist: later tests relaunch the app, and an
            // in-memory-only seed vanishes on relaunch (this is
            // exactly what the first auto-accept CI run caught —
            // test07 found no Couldn't read strip after relaunch).
            store.update(item)
        }
        _ = fm
    }

    /// registerLibraryFile derives fields from the base item but
    /// recomputes the hash from file bytes; restore the intended
    /// sample fields afterwards so the inventory is deterministic.
    private static func fixUp(store: LibraryStore, name: String, sha: String,
                              category: String, date: String?, issuer: String?,
                              amount: String?, desc: String?, ocr: String,
                              confidence: Double) {
        guard var item = store.items.first(where: { $0.filename == name }) else { return }
        item.sha256 = sha
        item.category = category
        item.isoDate = date
        item.issuer = issuer
        item.amount = amount
        item.desc = desc
        item.ocrText = ocr
        item.confidence = confidence
        item.source = "sample"
        store.update(item)
    }

    private static func writeTextPDF(lines: [String], to url: URL) -> Bool {
        let pageRect = CGRect(x: 0, y: 0, width: 612, height: 792)
        let renderer = UIGraphicsPDFRenderer(bounds: pageRect)
        let data = renderer.pdfData { context in
            context.beginPage()
            var y: CGFloat = 60
            for (i, line) in lines.enumerated() {
                let font = UIFont.monospacedSystemFont(ofSize: i == 0 ? 22 : 14, weight: .regular)
                (line as NSString).draw(at: CGPoint(x: 48, y: y),
                                        withAttributes: [.font: font, .foregroundColor: UIColor.black])
                y += i == 0 ? 40 : 26
            }
        }
        return (try? data.write(to: url)) != nil
    }

    private static func writeShapesPDF(to url: URL) -> Bool {
        let pageRect = CGRect(x: 0, y: 0, width: 612, height: 792)
        let renderer = UIGraphicsPDFRenderer(bounds: pageRect)
        let data = renderer.pdfData { context in
            context.beginPage()
            let ctx = context.cgContext
            ctx.setStrokeColor(UIColor.black.cgColor)
            ctx.setLineWidth(2)
            for i in 0..<6 {
                ctx.stroke(CGRect(x: 60, y: 80 + i * 100, width: 480, height: 60))
            }
        }
        return (try? data.write(to: url)) != nil
    }
}
#endif
