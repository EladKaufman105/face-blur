// "Run detection again": what happens to the blurs when a second detection of the same video comes in.
// Port of web/src/lib/rerun.ts (`mergeRerun`, `mergeFlags`, `resample`, `sameFrames`; the Android twin is A/edit/RerunMerge.kt). Pure.
//
//  - Add: every blur there stays exactly as it is (manual ones, edited ones, turned-off ones). A face the new run found
//    is added only if it isn't mostly the face of a blur already there. Never fewer blurs.
//  - Replace: the blurs the detector made and the user never touched are taken out and the new run's come in. Manual
//    blurs, and automatic ones the user changed or turned off, stay.
//
// The web keeps the blurs turned off in a separate set; here `Track.off` is on the blur, so the set is read from the
// tracks and written back to them. Nothing else about the algorithm differs.
import Foundation

enum FacesRerunMode: String, Codable, Equatable {
    case add, replace
}

struct FacesMerged: Equatable {
    /// Every blur after the run (the kept ones as they were, then the new ones), with `off` set as it should be.
    var tracks: [Track]
    /// The new run's blurs that came in, under their new ids.
    var added: [Track]
    /// The old blurs that went out (Replace).
    var removed: [Track]
    /// A new blur's id -> the id it had in the new run (to find its picture).
    var from: [Int: Int]
}

enum FacesRerun {
    /// A blur the user made or changed: it is never taken away by a re-run (web `isEdited`). The app and the web mark
    /// a blur `edited` on any change; a size other than 1 and "off" count too, so nothing the user did is lost.
    static func isEdited(_ t: Track) -> Bool {
        return t.manual || t.edited || t.scale != 1 || t.off
    }

    private static func lastOf(_ t: Track) -> Int { return t.first + t.boxes.count / 4 - 1 }

    /// The box `t` shows on frame `i` (its size as the user set it), or nil outside its frames: cx, cy, w, h in double.
    private static func shownBox(_ t: Track, _ i: Int) -> [Double]? {
        let k = i - t.first
        if k < 0 || k * 4 >= t.boxes.count { return nil }
        let sc = Double(t.scale)
        return [Double(t.boxes[k * 4]), Double(t.boxes[k * 4 + 1]), Double(t.boxes[k * 4 + 2]) * sc, Double(t.boxes[k * 4 + 3]) * sc]
    }

    /// Double IoU of two boxes, as fusion.ts `iou` (the boxes here may carry a size that is not a Float).
    private static func iou(_ a: [Double], _ b: [Double]) -> Double {
        let iw = min(a[0] + a[2] / 2, b[0] + b[2] / 2) - max(a[0] - a[2] / 2, b[0] - b[2] / 2)
        let ih = min(a[1] + a[3] / 2, b[1] + b[3] / 2) - max(a[1] - a[3] / 2, b[1] - b[3] / 2)
        if iw <= 0 || ih <= 0 { return 0 }
        let inter = iw * ih
        return inter / (a[2] * a[3] + b[2] * b[3] - inter)
    }

    /// `t` with the boxes it shows (its size as the user set it), to compare with a found face (Float32 as the web's).
    private static func shownTrack(_ t: Track) -> Track {
        if t.scale == 1 { return t }
        var r = t
        let sc = Double(t.scale)
        var k = 0
        while k + 3 < r.boxes.count {
            r.boxes[k + 2] = Float(Double(r.boxes[k + 2]) * sc)
            r.boxes[k + 3] = Float(Double(r.boxes[k + 3]) * sc)
            k += 4
        }
        return r
    }

    /// Whether `t` shows a box, its own or a guessed one, on frame `i` that is mostly `box`.
    private static func covers(_ t: Track, _ i: Int, _ box: [Double]) -> Bool {
        let sc = Double(t.scale)
        return t.blurBoxes(at: i).contains {
            iou([Double($0.cx), Double($0.cy), Double($0.w) * sc, Double($0.h) * sc], box) > Sensitivity.sameFaceIou
        }
    }

    /// Whether the matching blur nearest in time to frames a...b is turned off (a tie with one that is on counts as on).
    private static func nearestIsOff(_ same: [Track], _ off: Set<Int>, _ a: Int, _ b: Int) -> Bool {
        func gap(_ m: Track) -> Int {
            if lastOf(m) < a { return a - lastOf(m) }
            if m.first > b { return m.first - b }
            return 0
        }
        guard let best = same.map({ gap($0) }).min() else { return false }
        return same.filter { gap($0) == best }.allSatisfy { off.contains($0.id) }
    }

    /// A person key no track has (web reid.ts `nextPerson`).
    static func nextPerson(_ tracks: [Track]) -> Int {
        var m = -1
        for t in tracks { m = max(m, t.id, t.person ?? 0) }
        return m + 1
    }

    /// The blurs after a re-run. No blur there is ever changed (Replace only takes out the automatic ones nobody edited).
    /// A found face that is no blur's comes in whole. A found face that is a blur's (same face) comes in only for the frames
    /// no matching blur has a box on the face, as new automatic blurs, one per run of frames; a run is turned off only if the
    /// nearest matching blur in time is. New blurs get ids above every old id, so an undo that brings back an old one never clashes.
    static func merge(existing: [Track], found: [Track], mode: FacesRerunMode, firstId: Int = 0) -> FacesMerged {
        let off = Set(existing.filter { $0.off }.map { $0.id })
        let keep: [Track] = mode == .add ? existing : existing.filter { isEdited($0) }
        let keepIds = Set(keep.map { $0.id })
        let removed = existing.filter { !keepIds.contains($0.id) }
        var id = max(existing.reduce(-1) { max($0, $1.id) } + 1, firstId)
        var added: [Track] = []
        var from: [Int: Int] = [:]
        var newOff = Set<Int>()
        // The fresh run's people are keyed by its own track ids: re-keyed above every key the kept blurs have, so a new
        // face never joins an old person.
        let base = nextPerson(keep)
        var keys: [Int: Int] = [:]
        func personFor(_ f: Track) -> Int? {
            guard let p = f.person else { return nil }
            if keys[p] == nil { keys[p] = base + keys.count }
            return keys[p]
        }
        let keepShown = keep.map { shownTrack($0) }
        for f in found {
            var same: [Track] = []
            for (n, k) in keep.enumerated() where Sensitivity.sameFace(keepShown[n], f) { same.append(k) }
            if same.isEmpty {
                var tr = f
                tr.id = id; id += 1
                tr.person = personFor(f)
                added.append(tr)
                from[tr.id] = f.id
                continue
            }
            var run: [Int] = []
            var runOff = false
            func flush() {
                if run.isEmpty { return }
                let first = run[0], n = run.count
                var tr = f
                tr.id = id; id += 1
                tr.person = personFor(f)
                tr.first = first
                tr.boxes = Array(f.boxes[((first - f.first) * 4)..<((first - f.first + n) * 4)])
                tr.best = min(first + n - 1, max(first, f.best))
                added.append(tr)
                from[tr.id] = f.id
                if runOff { newOff.insert(tr.id) }
                run = []
            }
            var i = f.first
            while i <= lastOf(f) {
                let k = (i - f.first) * 4
                let fbRaw = [Double(f.boxes[k]), Double(f.boxes[k + 1]), Double(f.boxes[k + 2]), Double(f.boxes[k + 3])]
                func onFace(_ t: Track) -> Bool {
                    guard let b = shownBox(t, i) else { return false }
                    return iou(b, fbRaw) > Sensitivity.sameFaceIou
                }
                let offHere = nearestIsOff(same, off, i, i)
                if same.contains(where: { !off.contains($0.id) && onFace($0) }) || (offHere && same.contains(where: { onFace($0) })) {
                    flush()
                    i += 1
                    continue
                }
                if !run.isEmpty && (offHere != runOff || i != run[run.count - 1] + 1) { flush() }
                runOff = offHere
                run.append(i)
                i += 1
            }
            flush()
        }
        var out = keep + added
        for n in out.indices where newOff.contains(out[n].id) { out[n].off = true }
        // A frame a blur that was on covered never comes back turned off: where only a turned-off blur is there now, the old
        // box stays, on.
        for r in removed where !r.off {
            var runs = [BoxRun(first: r.first, boxes: r.boxes)]
            runs += r.guess ?? []
            for g in runs {
                var start = -1
                for k in 0...g.count {
                    var back = false
                    if k < g.count {
                        let i = g.first + k
                        let b = [Double(g.boxes[k * 4]), Double(g.boxes[k * 4 + 1]), Double(g.boxes[k * 4 + 2]), Double(g.boxes[k * 4 + 3])]
                        back = !out.contains(where: { !$0.off && covers($0, i, b) }) && out.contains(where: { $0.off && covers($0, i, b) })
                    }
                    if back && start < 0 { start = k }
                    if !back && start >= 0 {
                        var tr = Track(id: id, first: g.first + start, boxes: Array(g.boxes[(start * 4)..<(k * 4)]), best: g.first + start)
                        tr.scale = r.scale
                        id += 1
                        added.append(tr)
                        out.append(tr)
                        start = -1
                    }
                }
            }
        }
        return FacesMerged(tracks: out, added: added, removed: removed, from: from)
    }

    // MARK: Strength

    /// How much a mode finds, weakest first (a template that asks for blur must not end with a weaker detection than it asked for).
    static func coverage(_ m: DetectMode) -> Int {
        switch m {
        case .selfie: return 0
        case .fast: return 1
        case .normal: return 2
        case .extended: return 3
        }
    }

    /// `have` finds at least what `want` asks: a mode that covers it and at least its sensitivity.
    static func satisfies(have: FacesDetectChoice, want: FacesDetectChoice) -> Bool {
        return coverage(have.mode) >= coverage(want.mode) && have.sensitivity >= want.sensitivity
    }

    // MARK: Flags

    /// The stricter of two detection modes: selfie, then fast, then extended, then normal (Android keeps one mode for the project).
    static func stricter(_ a: DetectMode, _ b: DetectMode) -> DetectMode {
        func rank(_ m: DetectMode) -> Int {
            switch m {
            case .normal: return 0
            case .extended: return 1
            case .fast: return 2
            case .selfie: return 3
            }
        }
        return rank(a) >= rank(b) ? a : b
    }

    /// The detection's flags after a re-run (what the notices and the "check the faces" hint read).
    /// Replace: the new run's own. Add: the stricter of the two (a notice either run had stays), the higher sensitivity.
    struct Flags: Equatable {
        var lowConfidence: Int
        var mode: DetectMode
        var sensitivity: Int
        var reduced: Bool
    }

    static func mergeFlags(old: Analysis, fresh: Analysis, mode: FacesRerunMode) -> Flags {
        if mode == .replace {
            return Flags(lowConfidence: fresh.lowConfidence, mode: fresh.detectMode, sensitivity: fresh.sensitivityPercent, reduced: fresh.reduced ?? false)
        }
        return Flags(lowConfidence: max(old.lowConfidence, fresh.lowConfidence),
                     mode: stricter(old.detectMode, fresh.detectMode),
                     sensitivity: max(old.sensitivityPercent, fresh.sensitivityPercent),
                     reduced: (old.reduced ?? false) || (fresh.reduced ?? false))
    }

    static func apply(_ f: Flags, to a: inout Analysis) {
        a.lowConfidence = f.lowConfidence
        a.mode = f.mode.rawValue
        a.sensitivity = f.sensitivity == 0 ? nil : f.sensitivity
        a.reduced = f.reduced ? true : nil
    }

    // MARK: Frames

    /// The two runs have the same frames (a re-run of one file does): no track needs moving.
    static func sameFrames(_ a: [Double], _ b: [Double]) -> Bool {
        if a.count != b.count { return false }
        for i in a.indices where abs(a[i] - b[i]) > 1e-4 { return false }
        return true
    }

    private static func nearest(_ times: [Double], _ x: Double) -> Int {
        var lo = 0, hi = times.count - 1
        if hi < 0 { return 0 }
        while lo < hi {
            let mid = (lo + hi) >> 1
            if times[mid] < x { lo = mid + 1 } else { hi = mid }
        }
        return lo > 0 && x - times[lo - 1] <= times[lo] - x ? lo - 1 : lo
    }

    /// `t` on another run's frames: each new frame takes the box of the nearest old one (when the two runs' frame times differ).
    static func resample(_ t: Track, from: [Double], to: [Double]) -> Track {
        let n = t.boxes.count / 4
        if n == 0 || to.isEmpty || from.isEmpty { return t }
        func old(_ i: Int) -> Int { return min(n - 1, max(0, i - t.first)) }
        let first = nearest(to, from[min(from.count - 1, t.first)])
        let last = max(first, nearest(to, from[min(from.count - 1, t.first + n - 1)]))
        var boxes = [Float](repeating: 0, count: (last - first + 1) * 4)
        for j in first...last {
            let k = old(nearest(from, to[j]))
            for c in 0..<4 { boxes[(j - first) * 4 + c] = t.boxes[k * 4 + c] }
        }
        var r = t
        r.first = first
        r.boxes = boxes
        r.best = min(last, max(first, nearest(to, from[min(from.count - 1, t.best)])))
        r.guess = t.guess.map { runs in
            runs.map { g in
                let moved = resample(Track(id: t.id, first: g.first, boxes: g.boxes, best: g.first), from: from, to: to)
                return BoxRun(first: moved.first, boxes: moved.boxes)
            }
        }
        return r
    }
}
