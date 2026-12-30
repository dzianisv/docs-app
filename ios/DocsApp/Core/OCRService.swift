import Foundation
import Vision
import PDFKit
import UIKit

/// On-device OCR via Vision (`VNRecognizeTextRequest`) — the iOS
/// counterpart of ML Kit on Android. PDFs: embedded text layer first,
/// else OCR of rendered pages, first 10 pages (same cap as Android).
enum OCRService {
    static let maxPDFPages = 10

    static func ocrImage(_ image: UIImage) async -> String {
        guard let cg = image.cgImage else { return "" }
        return await Task.detached(priority: .userInitiated) {
            let request = VNRecognizeTextRequest()
            request.recognitionLevel = .accurate
            request.usesLanguageCorrection = true
            let handler = VNImageRequestHandler(cgImage: cg, options: [:])
            try? handler.perform([request])
            let lines = (request.results ?? [])
                .compactMap { $0.topCandidates(1).first?.string }
            return lines.joined(separator: "\n")
        }.value
    }

    /// OCR text for any supported file. Empty string = could not read.
    static func text(forFileAt url: URL) async -> String {
        let ext = url.pathExtension.lowercased()
        if ext == "pdf" { return pdfText(url) }
        if ["txt", "csv", "md"].contains(ext) {
            return (try? String(contentsOf: url, encoding: .utf8)) ?? ""
        }
        if let image = UIImage(contentsOfFile: url.path) {
            return await ocrImage(image)
        }
        return ""
    }

    private static func pdfText(_ url: URL) -> String {
        guard let doc = PDFDocument(url: url) else { return "" }
        // Embedded text layer first (Android Ocr.pdfText does the same).
        var embedded = ""
        for i in 0..<min(doc.pageCount, maxPDFPages) {
            if let page = doc.page(at: i), let s = page.string { embedded += s + "\n" }
        }
        if embedded.trimmingCharacters(in: .whitespacesAndNewlines).count > 40 {
            return embedded
        }
        // No usable text layer: render + OCR, page by page.
        return ""
    }

    /// OCR for PDFs without a text layer — rendered pages via Vision.
    /// Called by the processing queue when `text(forFileAt:)` came
    /// back empty for a PDF.
    static func ocrPDFPages(_ url: URL) async -> String {
        guard let doc = PDFDocument(url: url) else { return "" }
        var out = ""
        for i in 0..<min(doc.pageCount, maxPDFPages) {
            guard let page = doc.page(at: i) else { continue }
            let bounds = page.bounds(for: .mediaBox)
            let scale: CGFloat = 200.0 / 72.0
            let size = CGSize(width: bounds.width * scale, height: bounds.height * scale)
            let image = page.thumbnail(of: size, for: .mediaBox)
            out += await ocrImage(image) + "\n"
        }
        return out
    }
}
