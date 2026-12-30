import Foundation
import PDFKit
import UIKit
import CoreImage

/// Page filters from the v5 wireframes (Doc view segmented control —
/// the replacement for the deleted Android scan-review screen).
enum PageFilter: String, CaseIterable {
    case original = "Original"
    case grayscale = "Grayscale"
    case bw = "B&W"
}

/// PDF/image helpers: page rendering, thumbnails, filter application,
/// PDF assembly from scanned pages, and signature compositing
/// (PDFKit + CoreImage; signing draws with PencilKit upstream).
enum PDFTools {
    private static let ciContext = CIContext()

    /// First-page thumbnail for grid/list cells.
    static func thumbnail(for url: URL, size: CGSize = CGSize(width: 300, height: 400)) -> UIImage? {
        if url.pathExtension.lowercased() == "pdf" {
            guard let doc = PDFDocument(url: url), let page = doc.page(at: 0) else { return nil }
            return page.thumbnail(of: size, for: .mediaBox)
        }
        return UIImage(contentsOfFile: url.path)
    }

    /// Rendered pages of a document (PDF pages, or the image itself),
    /// capped for the preview strip.
    static func pageImages(for url: URL, maxPages: Int = 20) -> [UIImage] {
        if url.pathExtension.lowercased() == "pdf" {
            guard let doc = PDFDocument(url: url) else { return [] }
            return (0..<min(doc.pageCount, maxPages)).compactMap { i in
                doc.page(at: i).map { page in
                    let bounds = page.bounds(for: .mediaBox)
                    let scale: CGFloat = 150.0 / 72.0
                    return page.thumbnail(of: CGSize(width: bounds.width * scale,
                                                     height: bounds.height * scale), for: .mediaBox)
                }
            }
        }
        if let image = UIImage(contentsOfFile: url.path) { return [image] }
        return []
    }

    static func pageCount(for url: URL) -> Int {
        if url.pathExtension.lowercased() == "pdf" {
            return PDFDocument(url: url)?.pageCount ?? 0
        }
        return 1
    }

    /// Apply a page filter. Grayscale drops saturation; B&W posterizes
    /// the grayscale to 2 levels (Android thresholds luminance at
    /// ~55%; posterize is the CoreImage equivalent look).
    static func filtered(_ image: UIImage, filter: PageFilter) -> UIImage {
        guard filter != .original, let ci = CIImage(image: image) else { return image }
        var current: CIImage? = ci
        let gray = CIFilter(name: "CIPhotoEffectMono")
        gray?.setValue(current, forKey: kCIInputImageKey)
        current = gray?.outputImage
        if filter == .bw {
            let posterize = CIFilter(name: "CIColorPosterize")
            posterize?.setValue(current, forKey: kCIInputImageKey)
            posterize?.setValue(2.0, forKey: "inputLevels")
            current = posterize?.outputImage
        }
        guard let out = current,
              let cg = ciContext.createCGImage(out, from: out.extent) else { return image }
        return UIImage(cgImage: cg, scale: image.scale, orientation: image.imageOrientation)
    }

    /// Assemble scanned/photo pages into one PDF at `url`.
    static func makePDF(pages: [UIImage], at url: URL) -> Bool {
        let pdf = PDFDocument()
        for (i, image) in pages.enumerated() {
            if let page = PDFPage(image: image) {
                pdf.insert(page, at: i)
            }
        }
        return pdf.write(to: url)
    }

    /// Write a signed copy: the signature is composited onto page 1
    /// (at the relative rect the user placed, in 0...1 page
    /// coordinates, origin bottom-left as in the placement view) and
    /// every page is re-rendered through the chosen filter. The
    /// original file is never touched.
    static func signedCopy(source: URL, signature: UIImage, placement: CGRect,
                           filter: PageFilter, destination: URL) -> Bool {
        var pages = pageImages(for: source, maxPages: 100)
        guard !pages.isEmpty else { return false }
        pages = pages.map { filtered($0, filter: filter) }
        let first = pages[0]
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let renderer = UIGraphicsImageRenderer(size: first.size, format: format)
        let composited = renderer.image { _ in
            first.draw(at: .zero)
            let rect = CGRect(x: placement.minX * first.size.width,
                              y: (1 - placement.maxY) * first.size.height,
                              width: placement.width * first.size.width,
                              height: placement.height * first.size.height)
            signature.draw(in: rect)
        }
        pages[0] = composited
        return makePDF(pages: pages, at: destination)
    }
}
