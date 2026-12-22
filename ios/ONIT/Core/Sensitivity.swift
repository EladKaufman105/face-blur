// Port of web/src/lib/sensitivity.ts (the app's DetectTuning): the detection sensitivity (0...100 in steps of 5), the
// thresholds it moves, the extra detections of the lower candidate pool, and the way tracks of lower thresholds are
// added to the default ones (never changing or taking away a box). Math in Double like JavaScript.
import Foundation

enum Sensitivity {
    static let steps = Int(DetectConst.SENSITIVITY_STEPS)           // 20 steps of 5 %
    static let sameFaceIou = decimalDouble(DetectConst.SAME_FACE_IOU)
    /// Selfie's BlazeFace score threshold at sensitivity 0 (MediaPipe's own) and at 100 (web SELFIE_THRESHOLD / SELFIE_MOST).
    static let selfieDefault = 0.5
    static let selfieMost = 0.3
    /// Selfie above sensitivity 0: BlazeFace's candidates are also taken once from this fixed, lower pool.
    static let selfiePool = selfieMost

    /// `percent` within 0...100 (anything else: clamped).
    static func clamp(_ percent: Int) -> Int { return min(100, max(0, percent)) }

    /// `percent` on the setting's steps of 5 %, within 0...100.
    static func quantize(_ percent: Int) -> Int {
        // Math.round(s * 20) / 20 with halves up: on whole percents, the nearest multiple of 5 (2 -> 0, 3 -> 5).
        return (clamp(percent) + 2) / 5 * 5
    }

    /// The setting as the web's 0...1 number.
    static func fraction(_ percent: Int) -> Double { return Double(clamp(percent)) / 100 }

    /// The steps a sensitivity goes through: 5 %, 10 %, ... up to `percent` (none at 0), as web `levels` (as fractions).
    static func levels(_ percent: Int) -> [Double] {
        let n = Int((fraction(percent) * Double(steps)).rounded(.toNearestOrAwayFromZero))
        return (0..<n).map { Double($0 + 1) / Double(steps) }
    }

    /// A Double threshold as the Float the tracker compares scores (Float) with: the smallest Float at or above it, so that
    /// `score >= t` and `score < t` give the same answer as the web's comparison of the score with the Double.
    static func ceilFloat(_ t: Double) -> Float {
        var f = Float(t)
        if Double(f) < t { f = f.nextUp }
        return f
    }

    private static func lerp(_ a: Double, _ b: Double, _ k: Double) -> Double { return a + (b - a) * k }

    /// The thresholds at fraction `k` (0...1) as Doubles: cut, birth, strong, verified, shortVerified. At 0 the defaults themselves.
    static func thresholdValues(_ k: Double) -> [Double] {
        let d = [DetectConst.DEFAULT_CUT, DetectConst.DEFAULT_BIRTH, DetectConst.DEFAULT_STRONG, DetectConst.DEFAULT_VERIFIED, DetectConst.DEFAULT_SHORT_VERIFIED].map { decimalDouble($0) }
        let m = [DetectConst.MOST_CUT, DetectConst.MOST_BIRTH, DetectConst.MOST_STRONG, DetectConst.MOST_VERIFIED, DetectConst.MOST_SHORT_VERIFIED].map { decimalDouble($0) }
        let kk = min(1, max(0, k))
        if kk == 0 { return d }
        return (0..<5).map { lerp(d[$0], m[$0], kk) }
    }

    /// The tracker's thresholds at fraction `k` (web `thresholds`).
    static func thresholds(fraction k: Double) -> DetectThresholds {
        // At 0 exactly the tracker's own defaults (as the Float constants of the shared file, as before this setting existed).
        if min(1, max(0, k)) == 0 { return .standard }
        let v = thresholdValues(k)
        return DetectThresholds(cut: ceilFloat(v[0]), birth: ceilFloat(v[1]), strong: ceilFloat(v[2]), verified: ceilFloat(v[3]), shortVerified: ceilFloat(v[4]))
    }

    /// The tracker's thresholds at a sensitivity of `percent`.
    static func thresholds(_ percent: Int) -> DetectThresholds { return thresholds(fraction: fraction(percent)) }

    /// The detection cut at a fraction as a Double (what the web compares scores with).
    static func cut(fraction k: Double) -> Double { return thresholdValues(k)[0] }

    /// Selfie's BlazeFace threshold at fraction `k`: 0.5 at 0 (exactly), lower as it grows, 0.3 at 1 (web `selfieThreshold`).
    static func selfieThreshold(fraction k: Double) -> Double {
        let kk = min(1, max(0, k))
        return kk == 0 ? selfieDefault : selfieDefault + (selfieMost - selfieDefault) * kk
    }

    /// The extra detections at a cut: the pool's fused faces `pool` from `cut` up that aren't a face the default detection has (`kept`) (web `extras`).
    static func extras(kept: [Det], pool: [Det], cut: Double) -> [Det] {
        var out: [Det] = []
        for p in pool where Double(p.score) >= cut {
            var same = false
            for k in kept where !(Fusion.iou(k, p) <= sameFaceIou) { same = true; break }
            if !same { out.append(p) }
        }
        return out
    }

    /// The indexes of the (at most) `n` highest-scored `dets`, highest first (ties keep their order, like JavaScript's stable sort): "the likeliest first".
    static func likeliest(_ dets: [Det], _ n: Int) -> [Int] {
        let order = dets.indices.sorted { (a, b) -> Bool in
            if dets[a].score != dets[b].score { return dets[a].score > dets[b].score }
            return a < b
        }
        return Array(order.prefix(n))
    }

    private static func box(_ t: Track, _ f: Int) -> Det? {
        let k = f - t.first
        if k < 0 || k * 4 >= t.boxes.count { return nil }
        return Det(cx: t.boxes[k * 4], cy: t.boxes[k * 4 + 1], w: t.boxes[k * 4 + 2], h: t.boxes[k * 4 + 3], score: 0, verify: 0)
    }

    /// Mostly the same face: IoU over SAME_FACE_IOU on at least half the frames both have (web `sameFace`).
    static func sameFace(_ a: Track, _ b: Track) -> Bool {
        let from = max(a.first, b.first), to = min(a.last, b.last)
        if from > to { return false }
        let shared = to - from + 1
        var over = 0, seen = 0
        var f = from
        while f <= to {
            let x = box(a, f), y = box(b, f)
            seen += 1
            if let x = x, let y = y, Fusion.iou(x, y) > sameFaceIou { over += 1 }
            if over * 2 >= shared { return true }
            if (over + shared - seen) * 2 < shared { return false }
            f += 1
        }
        return false
    }

    /// Adds the tracks `more` (made with lower thresholds) to `tracks`, never changing or taking away a box that is there (web `combineTracks`).
    static func combineTracks(_ tracks: [Track], _ more: [Track]) -> [Track] {
        if more.isEmpty { return tracks }
        var out = tracks
        for m in more {
            guard let i = out.firstIndex(where: { sameFace($0, m) }) else {
                var c = m
                c.id = out.count
                out.append(c)
                continue
            }
            let t = out[i]
            let pre = max(0, t.first - m.first)
            let post = max(0, m.last - t.last)
            if pre == 0 && post == 0 { continue }
            var boxes: [Float] = []
            boxes.reserveCapacity(t.boxes.count + 4 * (pre + post))
            if pre > 0 { boxes.append(contentsOf: m.boxes[0..<(4 * pre)]) }
            boxes.append(contentsOf: t.boxes)
            if post > 0 { boxes.append(contentsOf: m.boxes[(m.boxes.count - 4 * post)...]) }
            var u = t
            u.first = t.first - pre
            u.boxes = boxes
            out[i] = u
        }
        return out
    }

    /// The tracks at sensitivity `percent`: the default tracks `base`, then step by step the tracks `more` makes at each step's fraction (web `widen`).
    static func widen(_ base: [Track], _ percent: Int, _ more: (Double) -> [Track]) -> [Track] {
        var acc = base
        for level in levels(percent) { acc = combineTracks(acc, more(level)) }
        return acc
    }
}
