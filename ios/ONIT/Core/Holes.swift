// Port of web/src/lib/holes.ts (Android analysis/Holes.kt): suspected holes, places where a face may have gone unblurred, told
// to the person after the detection. A face track stops inside the picture and a like face starts near there a little later, in
// the same shot, with the way between not covered; or a stretch is covered only by guessed boxes (Core/HoleCover.swift) for long.
import Foundation

/// One suspected hole: its first frame, the face's place then (width units: x and w by the width, y and size by the aspect too)
/// and `key`, which names this hole alone (its first frame and spot): what has been seen is kept by it.
struct Hole: Equatable {
    var frame: Int
    var x: Double
    var y: Double
    var size: Double
    var key: Int
}

/// Holes told as one place: a frame to go to, and the keys that go with it (`Holes.places`, `Holes.unseen`).
struct HolePlace: Equatable {
    var frame: Int
    var keys: [Int]
}

enum Holes {
    /// The points of a box that are looked at, as fractions of its size from its centre.
    private static let points: [Double] = [-0.4, -0.2, 0, 0.2, 0.4]

    private struct Box { var x, y, w, h: Double }

    /// The suspected holes, in time order, each its own. `tracks`: the blurs that are on, as they are now (a blur by hand
    /// covers, but never starts or ends a hole). `cuts`: first frames of the shots (the hard cuts only). `aspect`: height /
    /// width. `padding`: the area the blur is drawn over, around its box (the look's).
    static func find(_ tracks: [Track], cuts: [Int], fps: Double, aspect: Double, padding: Float = 1.6) -> [Hole] {
        let edge = decimalDouble(DetectConst.TRACK_BRIDGE_EDGE)
        let coveredPart = decimalDouble(DetectConst.HOLE_COVERED)
        let dist = decimalDouble(DetectConst.HOLE_DIST)
        let guessS = decimalDouble(DetectConst.HOLE_GUESS_S)
        let longS = decimalDouble(DetectConst.HOLE_LONG_TRACK_S)
        let maxGapS = decimalDouble(DetectConst.HOLE_MAX_GAP_S)
        let minGapS = decimalDouble(DetectConst.HOLE_MIN_GAP_S)
        let minSize = decimalDouble(DetectConst.HOLE_MIN_SIZE)
        let minTrackS = decimalDouble(DetectConst.HOLE_MIN_TRACK_S)
        let sizeRatio = decimalDouble(DetectConst.HOLE_SIZE_RATIO)
        let pad = decimalDouble(padding)

        // A box in width units (x and w by the width, y and h scaled by the aspect), so both axes share the unit.
        func box(_ boxes: [Float], _ k: Int) -> Box {
            return Box(x: Double(boxes[k * 4]), y: Double(boxes[k * 4 + 1]) * aspect,
                       w: Double(boxes[k * 4 + 2]), h: Double(boxes[k * 4 + 3]) * aspect)
        }
        func inside(_ b: Box) -> Bool {
            return b.x - b.w / 2 >= edge && b.x + b.w / 2 <= 1 - edge && b.y - b.h / 2 >= edge && b.y + b.h / 2 <= aspect - edge
        }
        /// Whether what is drawn on frame `f` covers most of the box `e`: the blurs' own ellipses (as the renderer draws them)
        /// and, with `guessed`, their guessed boxes' too.
        func covered(_ f: Int, _ e: Box, _ guessed: Bool) -> Bool {
            var drawn: [(cx: Double, cy: Double, rx: Double, ry: Double)] = []
            for o in tracks {
                let s = pad * decimalDouble(o.scale)
                func drawRun(_ first: Int, _ boxes: [Float]) {
                    let k = f - first
                    if k < 0 || k >= boxes.count / 4 { return }
                    let d = box(boxes, k)
                    let cy = d.y - 0.06 * d.h, rx = (d.w / 2) * s, ry = (d.h / 2) * s * 1.18
                    if abs(d.x - e.x) < rx + e.w / 2 && abs(cy - e.y) < ry + e.h / 2 { drawn.append((d.x, cy, rx, ry)) }
                }
                drawRun(o.first, o.boxes)
                if guessed { for r in o.guess ?? [] { drawRun(r.first, r.boxes) } }
            }
            var on = 0
            for u in points {
                for v in points {
                    let x = e.x + u * e.w, y = e.y + v * e.h
                    if drawn.contains(where: { d in
                        let a = (x - d.cx) / d.rx, b = (y - d.cy) / d.ry
                        return a * a + b * b <= 1
                    }) { on += 1 }
                }
            }
            return Double(on) >= coveredPart * Double(points.count * points.count)
        }

        var found: [Hole] = []
        var keys = Set<Int>()
        func add(_ frame: Int, _ b: Box) {
            func spot(_ v: Double) -> Int { return Int((min(1, max(0, v)) * 63.999).rounded(.down)) }
            let key = frame * 4096 + spot(b.x) * 64 + spot(b.y / aspect)
            if keys.insert(key).inserted { found.append(Hole(frame: frame, x: b.x, y: b.y, size: max(b.w, b.h), key: key)) }
        }

        let long = tracks.indices.filter { !tracks[$0].manual && Double(tracks[$0].count) >= minTrackS * fps }
        for ia in long {
            let a = tracks[ia]
            let end = a.first + a.count - 1
            let la = box(a.boxes, a.count - 1)
            if !inside(la) { continue }
            let size = max(la.w, la.h)
            let back = long.contains { ib in
                let b = tracks[ib]
                let gap = b.first - end - 1
                if ib == ia || Double(gap) < minGapS * fps || Double(gap) > maxGapS * fps { return false }
                if cuts.contains(where: { $0 > end && $0 <= b.first }) { return false }
                let fb = box(b.boxes, 0)
                let r = fb.w / la.w
                // A face followed for long is one, however small: half the size is enough.
                let least = (Double(max(a.count, b.count)) >= longS * fps ? minSize / 2 : minSize) * max(1, aspect)
                if !inside(fb) || r <= 1 / sizeRatio || r >= sizeRatio || max(la.w, fb.w) < least { return false }
                if hypot(la.x - fb.x, la.y - fb.y) > size * dist { return false }
                // Covered on the way for half of the time or more: where the face is expected, by other blurs or guessed boxes.
                var on = 0
                var f = end + 1
                while f < b.first {
                    let u = Double(f - end) / Double(gap + 1)
                    let e = Box(x: la.x + (fb.x - la.x) * u, y: la.y + (fb.y - la.y) * u,
                                w: la.w + (fb.w - la.w) * u, h: la.h + (fb.h - la.h) * u)
                    if covered(f, e, true) { on += 1 }
                    f += 1
                }
                return on * 2 < gap
            }
            if back { add(end + 1, la) }
        }
        // Long stretches that only guessed boxes cover.
        for t in tracks {
            for g in t.guess ?? [] {
                var from = -1
                for k in 0...g.count {
                    let f = g.first + k
                    let bare = k < g.count && !covered(f, box(g.boxes, k), false)
                    if bare && from < 0 { from = f }
                    if !bare && from >= 0 {
                        if Double(f - from) >= guessS * fps { add(from, box(g.boxes, from - g.first)) }
                        from = -1
                    }
                }
            }
        }
        return found.sorted { $0.frame != $1.frame ? $0.frame < $1.frame : $0.key < $1.key }
    }

    /// `holes` (in time order) grouped into places: a hole joins a place when it starts almost together with the place's first
    /// hole, or soon after it at the same spot. Measured from the first one only, so holes never chain into one place.
    private static func grouped(_ holes: [Hole], fps: Double) -> [[Hole]] {
        let together = decimalDouble(DetectConst.HOLE_TOGETHER_S)
        let merge = decimalDouble(DetectConst.HOLE_MERGE_S)
        let sameSpot = decimalDouble(DetectConst.HOLE_SAME_SPOT)
        var out: [[Hole]] = []
        for h in holes {
            let at = out.firstIndex { p in
                let first = p[0]
                let after = Double(h.frame - first.frame)
                if after <= together * fps { return true }
                return after <= merge * fps && hypot(h.x - first.x, h.y - first.y) < sameSpot * max(h.size, first.size)
            }
            if let i = at { out[i].append(h) } else { out.append([h]) }
        }
        return out
    }

    /// The places of `holes`: each one's first frame and every hole in it.
    static func places(_ holes: [Hole], fps: Double) -> [HolePlace] {
        return grouped(holes, fps: fps).map { p in HolePlace(frame: p[0].frame, keys: p.map { $0.key }) }
    }

    // What has been seen. One "check" goes to the first frame of a place where a hole is not seen yet, and marks only the holes
    // that start on that very frame: a place whose holes start at several frames takes several taps. What one tap marked is one
    // group of keys (closing the notice makes each hole there is a group of its own), and a group lasts while all its holes do:
    // when one of them is fixed, the others are said again.

    /// The places with a hole not seen yet, in time order; each with where "check" goes now and the holes it marks there.
    static func unseen(_ holes: [Hole], seen: [[Int]], fps: Double) -> [HolePlace] {
        let known = Set(seen.flatMap { $0 })
        var out: [(at: Int, place: HolePlace)] = []
        for p in grouped(holes, fps: fps) {
            let open = p.filter { !known.contains($0.key) }
            guard let first = open.first else { continue }
            out.append((out.count, HolePlace(frame: first.frame, keys: open.filter { $0.frame == first.frame }.map { $0.key })))
        }
        return out.sorted { $0.place.frame != $1.place.frame ? $0.place.frame < $1.place.frame : $0.at < $1.at }.map { $0.place }
    }

    /// `seen` without the groups of which a hole is no more.
    static func stillThere(_ seen: [[Int]], _ holes: [Hole]) -> [[Int]] {
        let there = Set(holes.map { $0.key })
        return seen.filter { $0.allSatisfy { there.contains($0) } }
    }

    /// The place to go to next: the first of `open` after the frame `last` (the one gone to before), else the first.
    static func nextPlace(_ open: [HolePlace], after last: Int) -> HolePlace? {
        return open.first(where: { $0.frame > last }) ?? open.first
    }
}
