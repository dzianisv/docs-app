import Foundation
import UIKit

/// The saved signature image (drawn on the pad or picked from
/// photos), stored once in Application Support and reused for every
/// signing. Mirrors Android `SignatureStore`.
enum SignatureStore {
    private static var fileURL: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("signature.png")
    }

    static var hasSignature: Bool {
        FileManager.default.fileExists(atPath: fileURL.path)
    }

    static func load() -> UIImage? {
        UIImage(contentsOfFile: fileURL.path)
    }

    static func save(_ image: UIImage) {
        if let data = image.pngData() {
            try? data.write(to: fileURL, options: .atomic)
        }
    }

    static func clear() {
        try? FileManager.default.removeItem(at: fileURL)
    }

    /// Trim transparent/white margins so placement math works on the
    /// ink, not the canvas. Used for photo signatures.
    static func trimmed(_ image: UIImage) -> UIImage {
        guard let cg = image.cgImage else { return image }
        let width = cg.width, height = cg.height
        guard let data = cg.dataProvider?.data, let ptr = CFDataGetBytePtr(data) else { return image }
        let bytesPerRow = cg.bytesPerRow
        let bytesPerPixel = max(cg.bitsPerPixel / 8, 1)
        func isInk(x: Int, y: Int) -> Bool {
            let offset = y * bytesPerRow + x * bytesPerPixel
            guard offset + 2 < CFDataGetLength(data) else { return false }
            // Ink = dark pixel (drawn/photo signature on light paper)
            // or non-transparent pixel (PNG drawing).
            let r = ptr[offset], g = ptr[offset + 1], b = ptr[offset + 2]
            let a: UInt8 = bytesPerPixel >= 4 ? ptr[offset + 3] : 255
            return a > 20 && !(r > 245 && g > 245 && b > 245)
        }
        var minX = width, minY = height, maxX = -1, maxY = -1
        for y in 0..<height {
            for x in 0..<width where isInk(x: x, y: y) {
                if x < minX { minX = x }
                if x > maxX { maxX = x }
                if y < minY { minY = y }
                if y > maxY { maxY = y }
            }
        }
        guard maxX >= minX, maxY >= minY else { return image }
        let rect = CGRect(x: minX, y: minY, width: maxX - minX + 1, height: maxY - minY + 1)
        guard let cropped = cg.cropping(to: rect) else { return image }
        return UIImage(cgImage: cropped, scale: image.scale, orientation: image.imageOrientation)
    }
}
