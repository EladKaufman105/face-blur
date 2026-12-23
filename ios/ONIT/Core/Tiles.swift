// Port of web/src/lib/tiles.ts: extended detection's tiled fine pass for small, distant faces. The tiles are cut from the
// frame at its own size (never shrunk), each at most TILE_SIDE, with some overlap so a face on a seam is whole in one of them.
import Foundation

enum Tiles {
    /// A tile: its top left and size in the frame (px). `w` and `h` are multiples of 32 (the model's); a tile at an edge may reach past it (black there).
    struct Tile: Equatable {
        var x: Int
        var y: Int
        var w: Int
        var h: Int
    }

    static let side = DetectConst.TILE_SIDE
    static let overlap = decimalDouble(DetectConst.TILE_OVERLAP)
    static let decodeSide = DetectConst.TILE_DECODE_SIDE
    static let maxChecks = DetectConst.MAX_TILE_CHECKS
    static let flatRange = DetectConst.FLAT_RANGE

    private static func up32(_ v: Double) -> Int { return Int((v / 32).rounded(.up)) * 32 }
    private static func jsRound(_ v: Double) -> Int { return Int((v + 0.5).rounded(.down)) }

    /// One axis `len` px long in tiles of at most `side` px: (from, size); one tile if the axis already fits.
    static func axis(_ len: Int, _ side: Int, _ overlap: Double) -> [(Int, Int)] {
        if len <= side { return [(0, len)] }
        var n = 2
        while true {
            let size = Int((Double(len) / (Double(n) - Double(n - 1) * overlap)).rounded(.up))
            if up32(Double(size)) <= side || n >= 16 {
                let t = min(size, len)
                return (0..<n).map { i in (jsRound(Double(i) * Double(len - t) / Double(n - 1)), t) }
            }
            n += 1
        }
    }

    /// The tiles of a `w` x `h` frame for a fine pass of `fine` px, or none when the frame fits the fine pass. Row by row.
    static func plan(_ w: Int, _ h: Int, fine: Int, side: Int = Tiles.side, overlap: Double = Tiles.overlap) -> [Tile] {
        if Double(max(w, h)) <= Double(fine) * 1.05 { return [] }
        let xs = axis(w, side, overlap), ys = axis(h, side, overlap)
        var out: [Tile] = []
        for (y, th) in ys {
            for (x, tw) in xs { out.append(Tile(x: x, y: y, w: up32(Double(tw)), h: up32(Double(th)))) }
        }
        return out
    }

    /// Whether a tile's luma `lo`...`hi` (0 to 255) says the tile is flat (over all its pixels).
    static func isFlat(lo: Double, hi: Double) -> Bool { return hi - lo < Double(flatRange) }

    /// A tile's faces (fractions of the tile's canvas) as fractions of the frame (`fw` x `fh` px). A box that touches a seam is dropped. `real`: the tile's own size inside the frame.
    static func tileDets(_ dets: [Det], _ t: Tile, real: (w: Int, h: Int), fw: Int, fh: Int) -> [Det] {
        let m = 3.0
        var out: [Det] = []
        let tw = Double(t.w), th = Double(t.h)
        for d in dets {
            let cx = Double(d.cx), cy = Double(d.cy), w = Double(d.w), h = Double(d.h)
            let x0 = (cx - w / 2) * tw, x1 = (cx + w / 2) * tw, y0 = (cy - h / 2) * th, y1 = (cy + h / 2) * th
            let seam = (t.x > 0 && x0 < m) || (t.x + real.w < fw && x1 > Double(real.w) - m)
                || (t.y > 0 && y0 < m) || (t.y + real.h < fh && y1 > Double(real.h) - m)
            if seam { continue }
            out.append(Det(cx: Float((Double(t.x) + cx * tw) / Double(fw)), cy: Float((Double(t.y) + cy * th) / Double(fh)),
                           w: Float(w * tw / Double(fw)), h: Float(h * th / Double(fh)), score: d.score, verify: d.verify))
        }
        return out
    }

    /// The tiles' faces that are extra: from `cut` up, and not a face the default detection has (`kept`) or an earlier extra (`seen`) that is as sure of it (web `tileExtras`).
    static func extras(kept: [Det], seen: [Det], found: [Det], cut: Double, same: Double) -> [Det] {
        var out: [Det] = []
        let order = found.indices.sorted { (a, b) -> Bool in
            if found[a].score != found[b].score { return found[a].score > found[b].score }
            return a < b
        }
        for i in order {
            let d = found[i]
            if Double(d.score) < cut { continue }
            var hidden = false
            for k in kept where k.score >= d.score && Fusion.iou(k, d) > same { hidden = true; break }
            if !hidden { for k in seen where k.score >= d.score && Fusion.iou(k, d) > same { hidden = true; break } }
            if !hidden { for k in out where Fusion.iou(k, d) > same { hidden = true; break } }
            if hidden { continue }
            out.append(d)
        }
        return out
    }
}
