// Port of web/src/lib/cover.ts: extra coverage of the finished detection's tracks, made last, after the sensitivity steps and the
// tiles. It only ADDS: no box of a track is moved, shortened or taken away, and no two tracks are joined into one, so nothing
// here can blur a face less, or make two people one blur (turning one off never turns the other off).
//  1. A soft cut (the frames changed, their shapes did not) splits the tracks like any cut. What is found only when it is not a
//     cut (`loose`) is added: a piece the cut made too short to count becomes a blur of its own, and the hold or the fill over the
//     cut becomes guessed boxes.
//  2. A hole: one blur ends and a like one starts near there within a few seconds, in the same shot (soft cuts do not end a shot
//     here), with the way between clear. Both get guessed boxes over it: a slide from one to the other, larger than the face. With
//     several that fit, each of the few most likely gets one.
import Foundation

enum HoleCover {
    private typealias Box = (x: Double, y: Double, w: Double, h: Double)

    /// The same face on a frame: IoU over this.
    private static let same = 0.3

    private static func at(_ t: Track, _ i: Int) -> Box? {
        guard let b = t.box(at: i) else { return nil }
        return (Double(b.cx), Double(b.cy), Double(b.w), Double(b.h))
    }

    private static func overlap(_ a: Box, _ b: Box) -> Double {
        let w = min(a.x + a.w / 2, b.x + b.w / 2) - max(a.x - a.w / 2, b.x - b.w / 2)
        let h = min(a.y + a.h / 2, b.y + b.h / 2) - max(a.y - a.h / 2, b.y - b.h / 2)
        if w <= 0 || h <= 0 { return 0 }
        return (w * h) / (a.w * a.h + b.w * b.h - w * h)
    }

    /// The frames from...to of `t`'s own boxes as a run of their own.
    private static func slice(_ t: Track, _ from: Int, _ to: Int) -> BoxRun {
        return BoxRun(first: from, boxes: Array(t.boxes[((from - t.first) * 4)..<((to - t.first + 1) * 4)]))
    }

    private static func addGuess(_ t: inout Track, _ run: BoxRun) {
        t.guess = (t.guess ?? []) + [run]
    }

    /// Step 1: what `loose` (the tracks with the soft cuts taken out) covers that `out` does not. `soft`: ascending.
    private static func rescue(_ out: inout [Track], _ loose: [Track], _ dets: [Int: [Det]], _ soft: [Int]) {
        let base = out
        var id = base.reduce(-1) { max($0, $1.id) } + 1
        for l in loose {
            let end = l.last
            let bounds = [l.first] + soft.filter { $0 > l.first && $0 <= end } + [end + 1]
            var parts: [(from: Int, to: Int, owners: [Int], seen: Bool)] = []
            for k in 0..<(bounds.count - 1) {
                let from = bounds[k], to = bounds[k + 1] - 1
                let owners = base.indices.filter { n in
                    for i in from...to {
                        if let a = at(base[n], i), overlap(a, at(l, i)!) > same { return true }
                    }
                    return false
                }
                var seen = 0
                for i in from...to {
                    if seen >= 2 { break }
                    let b = at(l, i)!
                    if dets[i]?.contains(where: { overlap((Double($0.cx), Double($0.cy), Double($0.w), Double($0.h)), b) > same }) == true { seen += 1 }
                }
                parts.append((from, to, owners, seen >= 2))
            }
            for k in parts.indices {
                let p = parts[k]
                // Seen there and no blur of it: the piece the cut made too short, a blur of its own.
                if p.owners.isEmpty && p.seen {
                    let run = slice(l, p.from, p.to)
                    out.append(Track(id: id, first: run.first, boxes: run.boxes, best: p.from, piece: true))
                    id += 1
                    continue
                }
                var owners = p.owners
                if owners.isEmpty {
                    if k > 0 && !parts[k - 1].owners.isEmpty { owners = parts[k - 1].owners }
                    else if k + 1 < parts.count { owners = parts[k + 1].owners }
                }
                // The frames none of its blurs has.
                for o in owners {
                    var from = -1
                    for i in p.from...(p.to + 1) {
                        let bare = i <= p.to && !owners.contains { at(base[$0], i) != nil }
                        if bare && from < 0 { from = i }
                        if !bare && from >= 0 {
                            addGuess(&out[o], slice(l, from, i - 1))
                            from = -1
                        }
                    }
                }
            }
        }
    }

    private struct Pair {
        var a: Int, b: Int
        var cost: Double, grow: Double
        var from: Int, to: Int
        var la: Box, fb: Box
    }

    /// Step 2. `cuts`: the hard cuts' first frames. `aspect`: height / width.
    private static func bridge(_ out: inout [Track], _ cuts: [Int], _ fps: Double, _ aspect: Double) {
        let gapMax = Int((decimalDouble(DetectConst.TRACK_BRIDGE_S) * fps).rounded(.down))
        let ext = Int((decimalDouble(DetectConst.TRACK_EXTEND_S) * fps + 0.5).rounded(.down))
        let edge = decimalDouble(DetectConst.TRACK_BRIDGE_EDGE)
        let ratio = decimalDouble(DetectConst.TRACK_SIZE_RATIO)
        let distBase = decimalDouble(DetectConst.TRACK_BRIDGE_DIST)
        let distPerS = decimalDouble(DetectConst.TRACK_BRIDGE_DIST_PER_S)
        let distMax = decimalDouble(DetectConst.TRACK_BRIDGE_DIST_MAX)
        let near = decimalDouble(DetectConst.TRACK_BRIDGE_NEAR)
        let gapCost = decimalDouble(DetectConst.TRACK_BRIDGE_GAP_COST)
        let growMax = decimalDouble(DetectConst.TRACK_BRIDGE_GROW_MAX)
        let growDist = decimalDouble(DetectConst.TRACK_BRIDGE_GROW_DIST)
        let growPerS = decimalDouble(DetectConst.TRACK_BRIDGE_GROW_PER_S)
        let rampS = decimalDouble(DetectConst.TRACK_BRIDGE_RAMP_S)
        // Boxes in width units: y and h scaled by the aspect, so both axes share the unit.
        func unit(_ b: Box) -> Box { return (b.x, b.y * aspect, b.w, b.h * aspect) }
        func inside(_ b: Box) -> Bool {
            return b.x - b.w / 2 >= edge && b.x + b.w / 2 <= 1 - edge && b.y - b.h / 2 >= edge && b.y + b.h / 2 <= aspect - edge
        }
        let list = out.indices.filter { !out[$0].manual }
        var found: [Pair] = []
        for a in list {
            let end = out[a].last
            // The last and the first box before the holds: where the face was last seen.
            let from = max(out[a].first, end - ext)
            let la = unit(at(out[a], from)!)
            for b in list {
                let start = out[b].first
                if b == a || start - end - 1 < 0 || cuts.contains(where: { $0 > end && $0 <= start }) { continue }
                let to = min(out[b].last, start + ext)
                // The hole's length is between the two places the face was seen (the holds are not part of it).
                if to - from > gapMax { continue }
                let fb = unit(at(out[b], to)!)
                let size = max(la.w, la.h)
                let r = fb.w / la.w
                if r <= 1 / ratio || r >= ratio { continue }
                let gapS = Double(to - from) / fps
                let dist = hypot(la.x - fb.x, la.y - fb.y)
                if dist >= size * min(distMax, distBase + distPerS * gapS) { continue }
                if !inside(la) || !inside(fb) { continue }
                let explained = list.contains { o in
                    if o == a || o == b { return false }
                    var k = end + 1
                    while k < start {
                        if let box = at(out[o], k) {
                            let d = unit(box), f = Double(k - from) / Double(to - from)
                            if hypot(d.x - (la.x + (fb.x - la.x) * f), d.y - (la.y + (fb.y - la.y) * f)) < size * near { return true }
                        }
                        k += 1
                    }
                    return false
                }
                if explained { continue }
                let sizes = dist / max(size, 1e-6)
                found.append(Pair(a: a, b: b, cost: sizes + gapCost * gapS, grow: min(growMax, growDist * sizes + growPerS * gapS),
                                  from: from, to: to, la: la, fb: fb))
            }
        }
        // How many cheaper candidates an end (and a start) has: the likely ones are its few cheapest, for both.
        var tried: [Int: Int] = [:], starts: [Int: Int] = [:]
        // (A stable order for equal costs, as the web's sort.)
        let order = found.indices.sorted { found[$0].cost != found[$1].cost ? found[$0].cost < found[$1].cost : $0 < $1 }
        for n in order {
            let x = found[n]
            let rankA = tried[x.a] ?? 0, rankB = starts[x.b] ?? 0
            tried[x.a] = rankA + 1
            starts[x.b] = rankB + 1
            if rankA >= DetectConst.TRACK_BRIDGE_TRIES || rankB >= DetectConst.TRACK_BRIDGE_TRIES { continue }
            if x.to - x.from - 1 <= 0 { continue }
            var boxes: [Float] = []
            boxes.reserveCapacity((x.to - x.from - 1) * 4)
            for i in (x.from + 1)..<x.to {
                let f = Double(i - x.from) / Double(x.to - x.from)
                let k = 1 + x.grow * min(1, Double(min(i - x.from, x.to - i)) / (rampS * fps))
                boxes.append(Float(x.la.x + (x.fb.x - x.la.x) * f))
                boxes.append(Float((x.la.y + (x.fb.y - x.la.y) * f) / aspect))
                boxes.append(Float((x.la.w + (x.fb.w - x.la.w) * f) * k))
                boxes.append(Float((x.la.h + (x.fb.h - x.la.h) * f) * k / aspect))
            }
            // To both: the stretch stays covered while either of the two is on.
            addGuess(&out[x.a], BoxRun(first: x.from + 1, boxes: boxes))
            addGuess(&out[x.b], BoxRun(first: x.from + 1, boxes: boxes))
        }
    }

    /// `tracks` with their extra coverage: the same tracks, unchanged but for `Track.guess`, and after them the pieces only
    /// `loose` found. `loose`: the tracks made with the `soft` cuts taken out (nil when there are none). `cuts`: every cut, soft
    /// ones too.
    static func cover(_ tracks: [Track], loose: [Track]?, dets: [Int: [Det]], cuts: [Int], soft: [Int], fps: Double, aspect: Double) -> [Track] {
        var out = tracks
        let isSoft = Set(soft)
        if let loose = loose { rescue(&out, loose, dets, soft.sorted()) }
        bridge(&out, cuts.filter { !isSoft.contains($0) }, fps, aspect)
        return out
    }
}
