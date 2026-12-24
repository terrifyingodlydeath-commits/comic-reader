import CoreGraphics
import Foundation
import PDFKit
import SwiftUI

// MARK: - Design Tokens (OLED AMOLED)

enum FoldTheme {
    static let oledBg = Color.black
    static let surface = Color(red: 17 / 255, green: 18 / 255, blue: 22 / 255)
    static let surfaceElevated = Color(red: 24 / 255, green: 26 / 255, blue: 32 / 255)
    static let surfaceBorder = Color.white.opacity(0.09)
    static let textPrimary = Color(red: 245 / 255, green: 245 / 255, blue: 247 / 255)
    static let textMuted = Color(red: 147 / 255, green: 149 / 255, blue: 161 / 255)
    static let textDim = Color(red: 92 / 255, green: 94 / 255, blue: 106 / 255)
    static let defaultAccent = Color(red: 232 / 255, green: 106 / 255, blue: 72 / 255)
    static let statusDone = Color(red: 46 / 255, green: 178 / 255, blue: 108 / 255)
    static let danger = Color(red: 235 / 255, green: 94 / 255, blue: 85 / 255)
}

// MARK: - Unified Comic Handle

enum OpenedComicSource {
    case rust(FoldComicArchive)
    case pdf(PDFDocument)
}

final class OpenedComic: Identifiable {
    let id: String
    let title: String
    let format: FfiComicFormat
    let sourcePath: String?
    let accent: FfiRgb
    let pages: [FfiPageMeta]
    let source: OpenedComicSource

    var pageCount: Int { pages.count }

    init(rustArchive: FoldComicArchive) {
        self.id = rustArchive.id()
        self.title = rustArchive.title()
        self.format = rustArchive.format()
        self.sourcePath = rustArchive.sourcePath()
        self.accent = rustArchive.accent()
        self.pages = rustArchive.pages()
        self.source = .rust(rustArchive)
    }

    init(pdfDocument: PDFDocument, id: String, title: String, sourcePath: String) {
        self.id = id
        self.title = title
        self.format = .images
        self.sourcePath = sourcePath
        self.accent = FfiRgb(r: 232, g: 106, b: 72)
        var metas: [FfiPageMeta] = []
        for idx in 0..<pdfDocument.pageCount {
            let rect = pdfDocument.page(at: idx)?.bounds(for: .mediaBox) ?? CGRect(x: 0, y: 0, width: 800, height: 1200)
            let w = max(UInt32(rect.width.rounded()), 1)
            let h = max(UInt32(rect.height.rounded()), 1)
            metas.append(FfiPageMeta(index: UInt32(idx), width: w, height: h, isWide: Float(w) > Float(h) * 1.12))
        }
        self.pages = metas
        self.source = .pdf(pdfDocument)
    }
}

struct CropBounds: Equatable {
    let x: CGFloat
    let y: CGFloat
    let w: CGFloat
    let h: CGFloat

    static let full = CropBounds(x: 0, y: 0, w: 1, h: 1)

    init(x: CGFloat, y: CGFloat, w: CGFloat, h: CGFloat) {
        self.x = x
        self.y = y
        self.w = w
        self.h = h
    }

    init(rect: FfiNormRect) {
        self.x = CGFloat(rect.x)
        self.y = CGFloat(rect.y)
        self.w = CGFloat(rect.w)
        self.h = CGFloat(rect.h)
    }
}

struct PageRenderAsset {
    let image: CGImage
    let crop: CropBounds
}

// MARK: - Conversion Helpers

extension FfiRgb {
    var swiftUIColor: Color {
        Color(
            red: Double(r) / 255.0,
            green: Double(g) / 255.0,
            blue: Double(b) / 255.0
        )
    }
}

extension FfiRgbaPage {
    func toCGImage() -> CGImage? {
        let w = Int(width)
        let h = Int(height)
        guard w > 0, h > 0 else { return nil }
        let bytesPerRow = w * 4
        let data = Data(pixels) as CFData
        guard let provider = CGDataProvider(data: data) else { return nil }
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo(rawValue: CGImageAlphaInfo.last.rawValue)
        return CGImage(
            width: w,
            height: h,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: bytesPerRow,
            space: colorSpace,
            bitmapInfo: bitmapInfo,
            provider: provider,
            decode: nil,
            shouldInterpolate: true,
            intent: .defaultIntent
        )
    }
}
