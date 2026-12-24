// Port of web/src/lib/cuts.ts: hard-cut detection from a 32x18 thumbnail that changes a lot and a
// brightness histogram that no longer correlates. A cut after which the shapes are the same (stage
// lights, a fast zoom, or a real cut within one set) is also "soft": it splits the tracks like any
// cut, and Core/HoleCover.swift may carry coverage over it. The caller supplies the frame already
// drawn (stretched, upright) at 64x36 px as BGRA bytes.
import Foundation

final class CutDetector {
    static let thumbWidth = 64
    static let thumbHeight = 36

    private var prevThumb: [Float]? = nil
    private var prevHist: [Float]? = nil
    private let diffLimit = decimalDouble(DetectConst.CUT_DIFF)
    private let corrLimit = decimalDouble(DetectConst.CUT_CORR)
    private let diffHard = decimalDouble(DetectConst.CUT_DIFF_HARD)
    private let structLimit = decimalDouble(DetectConst.CUT_STRUCT)

    /// Whether the cut `isCut` last reported is soft.
    private(set) var soft = false

    init() {}

    /// `bgra`: 64 x 36 pixels, 4 bytes each (B, G, R, A), rows of 256 bytes. True when this frame is the first of a new shot.
    func isCut(bgra px: UnsafePointer<UInt8>) -> Bool {
        let n = CutDetector.thumbWidth * CutDetector.thumbHeight
        var gray = [Float](repeating: 0, count: n)
        for i in 0..<n {
            let b = Double(px[i * 4]), g = Double(px[i * 4 + 1]), r = Double(px[i * 4 + 2])
            gray[i] = Float(0.299 * r + 0.587 * g + 0.114 * b)
        }
        var thumb = [Float](repeating: 0, count: 32 * 18)
        for y in 0..<18 {
            for x in 0..<32 {
                let a = (2 * y) * 64 + 2 * x
                let s = Double(gray[a]) + Double(gray[a + 1]) + Double(gray[a + 64]) + Double(gray[a + 65])
                thumb[y * 32 + x] = Float(s / 4)
            }
        }
        var hist = [Float](repeating: 0, count: 32)
        let unit = 1.0 / Double(n)
        for g in gray {
            // JS: g >> 3 (the float truncated to an int first).
            let bin = min(31, Int(g) >> 3)
            hist[bin] = Float(Double(hist[bin]) + unit)
        }
        let pt = prevThumb, ph = prevHist
        prevThumb = thumb
        prevHist = hist
        soft = false
        guard let pthumb = pt, let phist = ph else { return false }
        var diff = 0.0
        for i in 0..<thumb.count { diff += abs(Double(thumb[i]) - Double(pthumb[i])) }
        diff /= Double(thumb.count)
        let corr = CutDetector.correlation(hist, phist)
        let cut = (diff > diffLimit && corr < corrLimit) || diff > diffHard
        soft = cut && CutDetector.structure(thumb, pthumb) >= structLimit
        return cut
    }

    /// How alike two thumbnails' shapes are, whatever their brightness and contrast (-1..1); 0 when one of them is flat.
    private static func structure(_ a: [Float], _ b: [Float]) -> Double {
        var sa = 0.0, sb = 0.0
        for v in a { sa += Double(v) }
        for v in b { sb += Double(v) }
        let ma = sa / Double(a.count), mb = sb / Double(b.count)
        var num = 0.0, da = 0.0, db = 0.0
        for i in 0..<a.count {
            let x = Double(a[i]) - ma, y = Double(b[i]) - mb
            num += x * y
            da += x * x
            db += y * y
        }
        let den = (da * db).squareRoot()
        return den < 1e-6 ? 0 : num / den
    }

    private static func correlation(_ a: [Float], _ b: [Float]) -> Double {
        var sa = 0.0, sb = 0.0
        for v in a { sa += Double(v) }
        for v in b { sb += Double(v) }
        let ma = sa / Double(a.count), mb = sb / Double(b.count)
        var num = 0.0, da = 0.0, db = 0.0
        for i in 0..<a.count {
            let x = Double(a[i]) - ma, y = Double(b[i]) - mb
            num += x * y
            da += x * x
            db += y * y
        }
        let den = (da * db).squareRoot()
        return den < 1e-12 ? 1 : num / den
    }
}
