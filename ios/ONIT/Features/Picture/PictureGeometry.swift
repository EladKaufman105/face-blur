// The picture group's pure functions, ported from the web (the reference): the frame format's crop and the virtual
// camera operator that follows the faces (web/src/lib/camera.ts), the exported size (web/src/lib/exportopts.ts
// outputSize), the people background's export gate (A/edit/MaskPolicy.kt) and the safe zones (web/src/lib/safezone.ts).
// Nothing here touches the device: the tests compare it with the web's output (ios/scripts/make_fixtures_picture.mjs).
import Foundation
import CoreGraphics

enum PictureGeometry {
    /// Crop size as fractions of the frame (width, height) for `ratio` (w / h) on a `w` x `h` frame.
    static func cropFraction(w: Double, h: Double, ratio: Double) -> (Double, Double) {
        if ratio <= 0 || w <= 0 || h <= 0 { return (1, 1) }
        let frame = w / h
        return frame > ratio ? (ratio / frame, 1) : (1, frame / ratio)
    }

    /// JavaScript's Math.round for the positive numbers used here (half rounds up).
    static func jsRound(_ v: Double) -> Double { (v + 0.5).rounded(.down) }

    /// web exportopts.ts `even`.
    static func even(_ v: Double) -> Double { max(2, jsRound(v / 2) * 2) }

    /// The exported picture's size (even), before the export's resolution choice (web `outputSize(w, h, 0, aspect)`).
    static func outputSize(w: Double, h: Double, aspect: PictureAspect) -> (Double, Double) {
        let (cw, ch) = cropFraction(w: w, h: h, ratio: aspect.ratio)
        return (even(w * cw), even(h * ch))
    }

    /// A virtual camera operator for vertical and square frames: per frame the crop's center (fractions of the frame)
    /// follows the main face (the biggest, kept while it's still nearly as big), stays still while it's near the
    /// middle, pans smoothly when it leaves, and jumps only at cuts (web camera.ts `reframePath`).
    static func reframePath(n: Int, tracks: [Track], cuts: [Int], fps: Double, cropW: Double, cropH: Double) -> (x: [Float], y: [Float]) {
        var tx = [Float](repeating: .nan, count: n)
        var ty = [Float](repeating: .nan, count: n)
        var followed = -1
        for i in 0..<max(0, n) {
            var biggest = -1
            var bigArea = 0.0
            var keptArea = 0.0
            var keptK = -1
            var here: [(id: Int, x: Double, y: Double, area: Double)] = []
            for t in tracks {
                let k = i - t.first
                if k < 0 || k * 4 >= t.boxes.count { continue }
                let area = Double(t.boxes[k * 4 + 2]) * Double(t.boxes[k * 4 + 3])
                here.append((t.id, Double(t.boxes[k * 4]), Double(t.boxes[k * 4 + 1]), area))
                if area > bigArea { bigArea = area; biggest = here.count - 1 }
                if t.id == followed { keptArea = area; keptK = here.count - 1 }
            }
            if biggest < 0 { continue }
            // Keep the face being followed while it's at least 60% as big as the biggest.
            let k = keptK >= 0 && keptArea >= 0.6 * bigArea ? keptK : biggest
            followed = here[k].id
            tx[i] = Float(here[k].x)
            ty[i] = Float(here[k].y)
        }
        var starts = Set<Int>([0])
        for c in cuts where c > 0 && c < n { starts.insert(c) }
        var bounds = starts.sorted()
        bounds.append(n)
        var x = [Float](repeating: 0, count: n)
        var y = [Float](repeating: 0, count: n)
        if bounds.count >= 2 {
            for s in 0..<(bounds.count - 1) {
                follow(tx, bounds[s], bounds[s + 1], fps, cropW, &x)
                follow(ty, bounds[s], bounds[s + 1], fps, cropH, &y)
            }
        }
        return (x, y)
    }

    /// One axis of one shot [a, b): targets `t` (NaN: none) to crop centers in `out`.
    private static func follow(_ t: [Float], _ a: Int, _ b: Int, _ fps: Double, _ crop: Double, _ out: inout [Float]) {
        if b <= a { return }
        if crop >= 0.999 {
            for i in a..<b { out[i] = 0.5 }
            return
        }
        let lo = crop / 2, hi = 1 - crop / 2
        func clamp(_ v: Double) -> Double { min(hi, max(lo, v)) }
        var first = -1
        for i in a..<b where !t[i].isNaN { first = i; break }
        // No face in the shot: the middle.
        if first < 0 {
            for i in a..<b { out[i] = Float(clamp(0.5)) }
            return
        }
        // No face on a frame: hold the last one.
        var target = [Float](repeating: 0, count: b - a)
        var last = t[first]
        for i in a..<b {
            if !t[i].isNaN { last = t[i] }
            target[i - a] = last
        }
        // A dead zone in the middle of the window; outside it the window pans at a limited speed.
        let dead = crop * 0.18
        let maxStep = (crop * 1.4) / max(1, fps)
        var pos = clamp(Double(target[0]))
        var raw = [Float](repeating: 0, count: b - a)
        for i in 0..<target.count {
            let d = Double(target[i]) - pos
            if abs(d) > dead {
                pos += (d < 0 ? -1.0 : 1.0) * min(abs(d) - dead, maxStep)
            }
            pos = clamp(pos)
            raw[i] = Float(pos)
        }
        // The starts and stops smoothed (a centered average over ~0.4 s).
        let r = max(1, Int(jsRound(fps * 0.2)))
        for i in 0..<raw.count {
            var s = 0.0
            var c = 0
            var j = max(0, i - r)
            let end = min(raw.count - 1, i + r)
            while j <= end { s += Double(raw[j]); c += 1; j += 1 }
            out[a + i] = Float(clamp(s / Double(c)))
        }
    }

    /// What part of the frame becomes the exported picture, in source pixels (x, y, w, h; the top-left origin): the crop
    /// window that follows the faces, inside the steadied view (moved by sx, sy and zoomed). The Cut feature's steady
    /// stage is not here: sx, sy and zoom stay 0, 0, 1 for the frame format alone.
    static func viewRect(w: Double, h: Double, crop: (Double, Double), center: (Double, Double),
                         sx: Double = 0, sy: Double = 0, zoom: Double = 1) -> (x: Double, y: Double, w: Double, h: Double) {
        let z = max(1, zoom)
        let cw = crop.0 / z, ch = crop.1 / z
        let cx = 0.5 - sx + (center.0 - 0.5) / z
        let cy = 0.5 - sy + (center.1 - 0.5) / z
        return ((cx - cw / 2) * w, (cy - ch / 2) * h, cw * w, ch * h)
    }

    /// The crop window as a whole-pixel rectangle inside a `w` x `h` frame, `outW` x `outH` big (the stage's output),
    /// top-left origin.
    static func pixelRect(w: Double, h: Double, outW: Double, outH: Double, crop: (Double, Double), center: (Double, Double)) -> CGRect {
        let v = viewRect(w: w, h: h, crop: crop, center: center)
        let cx = v.x + v.w / 2, cy = v.y + v.h / 2
        var x = jsRound(cx - outW / 2)
        var y = jsRound(cy - outH / 2)
        x = min(max(0, x), max(0, w - outW))
        y = min(max(0, y), max(0, h - outH))
        return CGRect(x: x, y: y, width: outW, height: outH)
    }
}

/// The people background's export gate (A/edit/MaskPolicy.kt), exactly.
enum PictureMaskPolicy {
    /// A background that cuts out the people needs masks to be drawn at all.
    static func needsMasks(_ bg: PictureBackground) -> Bool { bg.active && bg.key == .person }

    /// An export would silently leave out the background (privacy): refuse it.
    static func exportBlocked(_ bg: PictureBackground, masksReady: Bool) -> Bool { needsMasks(bg) && !masksReady }

    /// Masks are per frame: they stay valid when the new detection has exactly the same frame times.
    static func keepMasks(oldTimes: [Int64], newTimes: [Int64]) -> Bool { oldTimes == newTimes }

    /// The masks were lost to new frame times while the background needs them: they must be found again.
    static func rerunPeople(_ bg: PictureBackground, masksKept: Bool) -> Bool { !masksKept && needsMasks(bg) }
}

/// The platform safe zones (web/src/lib/safezone.ts; the numbers are shared/catalog/safezones.json).
struct PictureZone: Equatable {
    var top: Double
    var bottom: Double
    var left: Double
    var right: Double
}

enum PictureSafeZones {
    static func zone(_ p: PictureSafePlatform) -> PictureZone {
        switch p {
        case .tiktok: return PictureZone(top: 0.125, bottom: 0.34375, left: 0.1111111111111111, right: 0.2777777777777778)
        case .reels: return PictureZone(top: 0.14, bottom: 0.35, left: 0.06, right: 0.21)
        case .shorts: return PictureZone(top: 0.15, bottom: 0.35, left: 0.044444444444444446, right: 0.17777777777777778)
        }
    }

    /// The aid is for a vertical (9:16) frame: the export's shape, or, with the shape as shot, the video's own when it
    /// is a 9:16 portrait one (width / height between 0.53 and 0.60). Landscape, square and 4:5 have none.
    static func appliesTo(_ aspect: PictureAspect, sourceWidth: Double, sourceHeight: Double) -> Bool {
        if aspect == .vertical { return true }
        if aspect == .original {
            let r = sourceHeight > 0 ? sourceWidth / sourceHeight : 0
            return sourceHeight > 0 && r >= 0.53 && r <= 0.60
        }
        return false
    }
}
