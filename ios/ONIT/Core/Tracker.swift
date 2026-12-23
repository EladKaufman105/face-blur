// Port of web/src/lib/tracker.ts `track` (the Android app's OfflineTracker without camera-motion
// compensation): turns the raw per-frame detections into face tracks after the whole video has
// been seen. JavaScript's Map/Set keep insertion order and its sort is stable: here every place
// that depends on either uses arrays and explicit tie-breaks, so the result equals the web's.
// Coordinates inside are "width units": x and w as a fraction of the width, y and h scaled by the
// aspect ratio so both axes share the unit.
import Foundation

/// The score thresholds of the tracker (web/src/lib/sensitivity.ts Thresholds).
struct DetectThresholds: Equatable {
    var cut: Float
    var birth: Float
    var strong: Float
    var verified: Float
    var shortVerified: Float

    /// The defaults (sensitivity 0): DEFAULT_THRESHOLDS.
    static let standard = DetectThresholds(
        cut: DetectConst.DEFAULT_CUT, birth: DetectConst.DEFAULT_BIRTH, strong: DetectConst.DEFAULT_STRONG,
        verified: DetectConst.DEFAULT_VERIFIED, shortVerified: DetectConst.DEFAULT_SHORT_VERIFIED)
}

enum Tracker {
    /// A detection under this score is no evidence of a face to the tracker.
    static let detThreshold: Float = DetectConst.DEFAULT_CUT

    fileprivate struct SDet {
        var x: Double
        var y: Double
        var w: Double
        var h: Double
        var score: Float
        var verify: Float
    }

    fileprivate final class Tracklet {
        var det: [Int: SDet] = [:]
        /// Frames with a detection, ascending.
        var keys: [Int] = []
        /// Frames in the order they were first added (JS Map insertion order).
        var order: [Int] = []
        /// The holes bridged: the last frame before, the first after, and by how much the blur grows in between.
        var bridges: [(from: Int, to: Int, grow: Double)] = []
        let shotStart: Int
        let shotEnd: Int

        init(shotStart: Int, shotEnd: Int) {
            self.shotStart = shotStart
            self.shotEnd = shotEnd
        }

        func add(_ i: Int, _ d: SDet) {
            if det[i] == nil {
                keys.append(i)
                order.append(i)
            }
            det[i] = d
        }

        func absorb(_ o: Tracklet) {
            for k in o.order {
                if det[k] == nil { order.append(k) }
                det[k] = o.det[k]
            }
            keys = det.keys.sorted()
            bridges.append(contentsOf: o.bridges)
        }

        var first: Int { return keys[0] }
        var last: Int { return keys[keys.count - 1] }
    }

    // The shared values as the decimals they were written as.
    private static let shortN = DetectConst.TRACK_SHORT_N
    private static let maxGapS = decimalDouble(DetectConst.TRACK_MAX_GAP_S)
    private static let gateK = decimalDouble(DetectConst.TRACK_GATE)
    private static let gatePerS = decimalDouble(DetectConst.TRACK_GATE_PER_S)
    private static let sizeRatio = decimalDouble(DetectConst.TRACK_SIZE_RATIO)
    private static let linkGapS = decimalDouble(DetectConst.TRACK_LINK_GAP_S)
    private static let absorbGapS = decimalDouble(DetectConst.TRACK_ABSORB_GAP_S)
    private static let absorbDist = decimalDouble(DetectConst.TRACK_ABSORB_DIST)
    private static let extendS = decimalDouble(DetectConst.TRACK_EXTEND_S)
    private static let sigmaPosS = decimalDouble(DetectConst.TRACK_SIGMA_POS_S)
    private static let sigmaSizeS = decimalDouble(DetectConst.TRACK_SIGMA_SIZE_S)

    private static let bridgeS = decimalDouble(DetectConst.TRACK_BRIDGE_S)
    private static let bridgeDist = decimalDouble(DetectConst.TRACK_BRIDGE_DIST)
    private static let bridgePerS = decimalDouble(DetectConst.TRACK_BRIDGE_DIST_PER_S)
    private static let bridgeDistMax = decimalDouble(DetectConst.TRACK_BRIDGE_DIST_MAX)
    private static let edge = decimalDouble(DetectConst.TRACK_BRIDGE_EDGE)
    private static let near = decimalDouble(DetectConst.TRACK_BRIDGE_NEAR)
    private static let gapCost = decimalDouble(DetectConst.TRACK_BRIDGE_GAP_COST)
    private static let ambiguity = decimalDouble(DetectConst.TRACK_BRIDGE_AMBIGUITY)
    private static let growMax = decimalDouble(DetectConst.TRACK_BRIDGE_GROW_MAX)
    private static let growDist = decimalDouble(DetectConst.TRACK_BRIDGE_GROW_DIST)
    private static let growPerS = decimalDouble(DetectConst.TRACK_BRIDGE_GROW_PER_S)
    private static let rampS = decimalDouble(DetectConst.TRACK_BRIDGE_RAMP_S)

    /// JavaScript's Math.round for the positive numbers used here.
    private static func jsRound(_ v: Double) -> Int { return Int((v + 0.5).rounded(.down)) }

    /// The tracks of `n` frames from the per-frame detections `dets`; `cuts`: first frames of shots;
    /// `fps`: the frame rate; `aspect`: height / width of the upright frame.
    static func track(n: Int, dets: [Int: [Det]], cuts: [Int], fps: Double, aspect: Double,
                      sensitive: Bool = false, thresholds thr: DetectThresholds = .standard) -> [Track] {
        if n == 0 { return [] }
        let cutSet = Set(cuts.filter { $0 > 0 && $0 < n })
        let bounds = [0] + cutSet.sorted() + [n]
        var all: [Tracklet] = []
        for s in 0..<(bounds.count - 1) {
            all.append(contentsOf: link(bounds[s], bounds[s + 1], dets, fps, aspect, thr))
        }
        let accepted = bridge(merge(all.filter { accept($0, sensitive, thr) }, all, fps), fps, aspect)
        var out: [Track] = []
        for (id, t) in accepted.enumerated() {
            let filled = fill(t, fps, aspect)
            let keys = filled.keys.sorted()
            let sm = smooth(keys, keys.map { filled[$0]! }, fps)
            var best = t.first
            var bs: Float = -1
            for k in t.order {
                let d = t.det[k]!
                if d.score > bs { bs = d.score; best = k }
            }
            out.append(Track(id: id, first: keys[0], boxes: sm, best: best))
        }
        return out
    }

    private struct Pair {
        var cost: Double
        var di: Int
        var t: Tracklet
        var seq: Int
    }

    private static func link(_ s0: Int, _ s1: Int, _ dets: [Int: [Det]], _ fps: Double, _ aspect: Double,
                             _ thr: DetectThresholds) -> [Tracklet] {
        let maxGap = jsRound(maxGapS * fps)
        let predCap = Int((0.3 * fps).rounded(.down))
        var out: [Tracklet] = []
        var active: [Tracklet] = []
        var i = s0
        while i < s1 {
            defer { i += 1 }
            guard let raw = dets[i] else { continue }
            var ds: [SDet] = []
            for d in raw where d.score >= thr.cut {
                ds.append(SDet(x: Double(d.cx), y: Double(d.cy) * aspect, w: Double(d.w), h: Double(d.h) * aspect,
                               score: d.score, verify: d.verify))
            }
            active = active.filter { i - $0.last <= maxGap }
            var pairs: [Pair] = []
            var seq = 0
            for (di, d) in ds.enumerated() {
                for t in active {
                    let l = t.det[t.last]!
                    var px = l.x, py = l.y
                    if t.keys.count >= 2 {
                        let prevKey = t.keys[t.keys.count - 2]
                        let a = t.det[prevKey]!
                        let dt = t.last - prevKey
                        if dt >= 1 && dt <= maxGap {
                            let g = Double(min(i - t.last, predCap))
                            px += (l.x - a.x) / Double(dt) * g
                            py += (l.y - a.y) / Double(dt) * g
                        }
                    }
                    let size = max(l.w, l.h)
                    let gap = Double(i - t.last) / fps
                    let dist = hypot(d.x - px, d.y - py)
                    let gate = size * (gateK + gatePerS * gap)
                    let ratio = max(d.w, l.w) / max(1e-6, min(d.w, l.w))
                    if dist < gate && ratio < sizeRatio {
                        pairs.append(Pair(cost: dist / max(size, 1e-6) + 0.3 * gap, di: di, t: t, seq: seq))
                        seq += 1
                    }
                }
            }
            var usedD = Set<Int>()
            var usedT = Set<ObjectIdentifier>()
            pairs.sort { (a, b) -> Bool in
                if a.cost != b.cost { return a.cost < b.cost }
                return a.seq < b.seq
            }
            for p in pairs {
                let tid = ObjectIdentifier(p.t)
                if usedD.contains(p.di) || usedT.contains(tid) { continue }
                usedD.insert(p.di)
                usedT.insert(tid)
                p.t.add(i, ds[p.di])
            }
            for (di, d) in ds.enumerated() {
                if usedD.contains(di) || d.score < thr.birth { continue }
                let t = Tracklet(shotStart: s0, shotEnd: s1)
                t.add(i, d)
                out.append(t)
                active.append(t)
            }
        }
        return out
    }

    private static func accept(_ t: Tracklet, _ sensitive: Bool, _ thr: DetectThresholds) -> Bool {
        var strong = 0, verified = 0, shortVerified = 0
        for d in t.det.values {
            if d.score >= thr.strong { strong += 1 }
            if d.verify >= thr.verified { verified += 1 }
            if d.verify >= thr.shortVerified { shortVerified += 1 }
        }
        if sensitive { return strong >= 3 || verified >= 1 }
        if t.det.count < shortN { return shortVerified >= 2 }
        return strong >= 4 || verified >= 2 || (verified >= 1 && strong >= 2)
    }

    private static func merge(_ listIn: [Tracklet], _ all: [Tracklet], _ fps: Double) -> [Tracklet] {
        let gapMax = Int((linkGapS * fps).rounded(.down))
        // Stable sort by first frame.
        var list = listIn.enumerated().sorted { (a, b) -> Bool in
            let fa = a.element.first, fb = b.element.first
            if fa != fb { return fa < fb }
            return a.offset < b.offset
        }.map { $0.element }
        absorbWeak(&list, all, fps)
        var merged = true
        while merged {
            merged = false
            for a in list {
                let la = a.det[a.last]!
                var best: Tracklet? = nil
                for b in list {
                    if b === a || b.shotStart != a.shotStart { continue }
                    let gap = b.first - a.last
                    if gap <= 0 || gap > gapMax { continue }
                    let fb = b.det[b.first]!
                    let size = max(la.w, la.h)
                    let r = fb.w / la.w
                    if hypot(la.x - fb.x, la.y - fb.y) < 1.5 * size && r > 1 / 1.7 && r < 1.7 {
                        if best == nil || b.first < best!.first { best = b }
                    }
                }
                if let b = best {
                    a.absorb(b)
                    if let idx = list.firstIndex(where: { $0 === b }) { list.remove(at: idx) }
                    merged = true
                    break
                }
            }
        }
        return list
    }

    /// At the frame's edge (`d` in width units): the face may have left through it.
    private static func atEdge(_ d: SDet, _ aspect: Double) -> Bool {
        return d.x - d.w / 2 < edge || d.x + d.w / 2 > 1 - edge || d.y - d.h / 2 < edge || d.y + d.h / 2 > aspect - edge
    }

    private struct Join {
        var a: Tracklet
        var b: Tracklet
        var cost: Double
        var grow: Double
        var seq: Int
    }

    /// Joins accepted tracklets of one face on both sides of a hole of up to `bridgeS`: in the same shot, close in size and in place
    /// (farther the longer the hole), neither end at the frame's edge, no other accepted face on the way between them, and no second
    /// candidate nearly as good. Repeats until nothing more joins.
    private static func bridge(_ listIn: [Tracklet], _ fps: Double, _ aspect: Double) -> [Tracklet] {
        var list = listIn
        let gapMax = Int((bridgeS * fps).rounded(.down))
        while true {
            var found: [Join] = []
            for a in list {
                for b in list {
                    if a === b || a.shotStart != b.shotStart { continue }
                    let gap = b.first - a.last
                    if gap <= 0 || gap > gapMax { continue }
                    let la = a.det[a.last]!, fb = b.det[b.first]!
                    let size = max(la.w, la.h)
                    let r = fb.w / la.w
                    if r <= 1 / sizeRatio || r >= sizeRatio { continue }
                    let gapS = Double(gap) / fps
                    let dist = hypot(la.x - fb.x, la.y - fb.y)
                    if dist >= size * min(bridgeDistMax, bridgeDist + bridgePerS * gapS) { continue }
                    if atEdge(la, aspect) || atEdge(fb, aspect) { continue }
                    let explained = list.contains { o in
                        o !== a && o !== b && o.keys.contains { k in
                            if k <= a.last || k >= b.first { return false }
                            let f = Double(k - a.last) / Double(gap)
                            let d = o.det[k]!
                            return hypot(d.x - (la.x + (fb.x - la.x) * f), d.y - (la.y + (fb.y - la.y) * f)) < size * near
                        }
                    }
                    if explained { continue }
                    let sizes = dist / max(size, 1e-6)
                    found.append(Join(a: a, b: b, cost: sizes + gapCost * gapS, grow: min(growMax, growDist * sizes + growPerS * gapS), seq: found.count))
                }
            }
            var used = Set<ObjectIdentifier>()
            let sorted = found.sorted { (x, y) -> Bool in
                if x.cost != y.cost { return x.cost < y.cost }
                return x.seq < y.seq
            }
            for x in sorted {
                if used.contains(ObjectIdentifier(x.a)) || used.contains(ObjectIdentifier(x.b)) { continue }
                if found.contains(where: { y in y.seq != x.seq && (y.a === x.a || y.b === x.b) && y.cost < x.cost + ambiguity }) { continue }
                used.insert(ObjectIdentifier(x.a))
                used.insert(ObjectIdentifier(x.b))
                x.a.bridges.append((from: x.a.last, to: x.b.first, grow: x.grow))
                x.a.absorb(x.b)
                if let idx = list.firstIndex(where: { $0 === x.b }) { list.remove(at: idx) }
            }
            if used.isEmpty { return list }
        }
    }

    private static func absorbWeak(_ accepted: inout [Tracklet], _ all: [Tracklet], _ fps: Double) {
        let acc = Set(accepted.map { ObjectIdentifier($0) })
        var extra = all.filter { !acc.contains(ObjectIdentifier($0)) }
        let gapMax = Int((absorbGapS * fps).rounded(.down))
        var changed = true
        while changed {
            changed = false
            loop: for a in accepted {
                for b in extra {
                    if b.shotStart != a.shotStart { continue }
                    for (x, y) in [(a, b), (b, a)] {
                        let g = y.first - x.last
                        if g <= 0 || g > gapMax { continue }
                        let lx = x.det[x.last]!
                        let fy = y.det[y.first]!
                        let size = max(lx.w, lx.h)
                        let r = fy.w / lx.w
                        if hypot(lx.x - fy.x, lx.y - fy.y) < absorbDist * size && r > 1 / 1.5 && r < 1.5 {
                            a.absorb(b)
                            if let idx = extra.firstIndex(where: { $0 === b }) { extra.remove(at: idx) }
                            changed = true
                            break loop
                        }
                    }
                }
            }
        }
    }

    /// Every frame from a little before the first detection to a little after the last, in frame fractions.
    private static func fill(_ t: Tracklet, _ fps: Double, _ aspect: Double) -> [Int: [Double]] {
        var out: [Int: [Double]] = [:]
        func un(_ x: Double, _ y: Double, _ w: Double, _ h: Double) -> [Double] { return [x, y / aspect, w, h / aspect] }
        let keys = t.keys
        if keys.count >= 2 {
            for k in 0..<(keys.count - 1) {
                let a = keys[k], b = keys[k + 1]
                let da = t.det[a]!, db = t.det[b]!
                for i in a..<b {
                    let f = Double(i - a) / Double(b - a)
                    out[i] = un(da.x + (db.x - da.x) * f, da.y + (db.y - da.y) * f,
                                da.w + (db.w - da.w) * f, da.h + (db.h - da.h) * f)
                }
            }
        }
        // A bridged hole: the face was not seen there, so the blur is larger.
        for g in t.bridges where g.to - g.from > 1 {
            for i in (g.from + 1)..<g.to {
                guard var v = out[i] else { continue }
                let k = 1 + g.grow * min(1, Double(min(i - g.from, g.to - i)) / (rampS * fps))
                v[2] *= k
                v[3] *= k
                out[i] = v
            }
        }
        let ext = jsRound(extendS * fps)
        let d0 = t.det[keys[0]]!
        let dl = t.det[keys[keys.count - 1]]!
        out[t.last] = un(dl.x, dl.y, dl.w, dl.h)
        let preFrom = max(t.shotStart, t.first - ext)
        if preFrom < t.first {
            for i in preFrom..<t.first { out[i] = un(d0.x, d0.y, d0.w, d0.h) }
        }
        let postTo = min(t.shotEnd, t.last + ext + 1)
        if t.last + 1 < postTo {
            for i in (t.last + 1)..<postTo { out[i] = un(dl.x, dl.y, dl.w, dl.h) }
        }
        return out
    }

    /// Centered Gaussian over time: position barely (shaky cameras), size more (no breathing).
    private static func smooth(_ keys: [Int], _ vals: [[Double]], _ fps: Double) -> [Float] {
        let sig = [sigmaPosS, sigmaPosS, sigmaSizeS, sigmaSizeS].map { $0 * fps }
        var out = [Float](repeating: 0, count: keys.count * 4)
        for i in 0..<keys.count {
            for c in 0..<4 {
                let reach = 3 * sig[c] + 0.5
                let s = max(sig[c], 0.5)
                var acc = 0.0, tw = 0.0
                var j = i
                while j >= 0 && Double(keys[i] - keys[j]) <= reach {
                    let d = Double(keys[i] - keys[j]) / s
                    let wt = exp(-0.5 * d * d)
                    acc += vals[j][c] * wt
                    tw += wt
                    j -= 1
                }
                j = i + 1
                while j < keys.count && Double(keys[j] - keys[i]) <= reach {
                    let d = Double(keys[j] - keys[i]) / s
                    let wt = exp(-0.5 * d * d)
                    acc += vals[j][c] * wt
                    tw += wt
                    j += 1
                }
                out[i * 4 + c] = Float(acc / tw)
            }
        }
        return out
    }
}
