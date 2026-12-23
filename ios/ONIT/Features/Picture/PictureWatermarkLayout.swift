// Where the watermark goes and how big it is: the pure part of web/src/lib/watermark.ts `drawWatermark`
// (the measurements of the text come from CoreText in PictureWatermarkRender). Top-left coordinates, pixels.
import Foundation
import CoreGraphics

enum PictureWatermarkLayout {
    static let positions: [PictureWmPosition] = [.tl, .tc, .tr, .cl, .c, .cr, .bl, .bc, .br]

    /// Left (or top) edge of something `len` long along a side of `total`, in grid cell `cell` (0, 1, 2).
    static func place(cell: Int, len: Double, total: Double, margin: Double) -> Double {
        cell == 0 ? margin : (cell == 1 ? (total - len) / 2 : total - margin - len)
    }

    static func cell(_ p: PictureWmPosition) -> (col: Int, row: Int) {
        let i = positions.firstIndex(of: p) ?? 8
        return (i % 3, i / 3)
    }

    /// The logo's rectangle: 10% of the short side high times `size`, at most 60% of the width wide.
    static func logoRect(width: Double, height: Double, position: PictureWmPosition, size: Double,
                         logoWidth: Double, logoHeight: Double) -> CGRect {
        let short = min(width, height)
        let margin = short * 0.035
        let (col, row) = cell(position)
        var lh = short * 0.1 * size
        var lw = lh * logoWidth / logoHeight
        if lw > width * 0.6 {
            lw = width * 0.6
            lh = lw * logoHeight / logoWidth
        }
        return CGRect(x: place(cell: col, len: lw, total: width, margin: margin),
                      y: place(cell: row, len: lh, total: height, margin: margin), width: lw, height: lh)
    }

    struct Text {
        var fontSize: Double
        /// The text's left edge and its baseline.
        var x: Double
        var baseline: Double
        var pad: Double
        /// The box's rectangle and corner radius (look .box only).
        var box: CGRect?
        var radius: Double
    }

    /// The text's place: `tw` its width, `asc` / `desc` the font's ascent and descent at `fontSize`.
    static func text(width: Double, height: Double, position: PictureWmPosition, size: Double, look: PictureWmLook,
                     tw: Double, asc: Double, desc: Double) -> Text {
        let short = min(width, height)
        let margin = short * 0.035
        let (col, row) = cell(position)
        let fontSize = short * 0.04 * size
        let th = asc + desc
        let pad = look == .box ? fontSize * 0.35 : 0
        let x = place(cell: col, len: tw + 2 * pad, total: width, margin: margin) + pad
        let top = place(cell: row, len: th + 2 * pad, total: height, margin: margin) + pad
        let baseline = top + asc
        var box: CGRect?
        var r = 0.0
        if look == .box {
            box = CGRect(x: x - pad, y: top - pad, width: tw + 2 * pad, height: th + 2 * pad)
            r = (th + 2 * pad) * 0.3
        }
        return Text(fontSize: fontSize, x: x, baseline: baseline, pad: pad, box: box, radius: r)
    }

    /// WCAG relative luminance of #rrggbb (watermark.ts `luminance`).
    static func luminance(_ hex: String) -> Double {
        let (r, g, b) = rgb(hex)
        func f(_ c: Double) -> Double { c <= 0.03928 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4) }
        return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b)
    }

    /// #rrggbb as 0...1 components (anything unreadable is white).
    static func rgb(_ hex: String) -> (Double, Double, Double) {
        var s = hex.trimmingCharacters(in: .whitespaces)
        if s.hasPrefix("#") { s.removeFirst() }
        guard s.count == 6, let n = UInt32(s, radix: 16) else { return (1, 1, 1) }
        return (Double((n >> 16) & 255) / 255, Double((n >> 8) & 255) / 255, Double(n & 255) / 255)
    }

    /// The outline's and the box's color: black on a light text color, white on a dark one.
    static func contrastIsBlack(_ hex: String) -> Bool { luminance(hex) > 0.45 }
}
