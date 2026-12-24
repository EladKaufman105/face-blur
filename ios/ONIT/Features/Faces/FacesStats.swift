// The numbers of the statistics panel: the counters' differences, about once a second, and the last minute of them
// (A/analysis/AnalysisStats.kt `StatsHistory`). Pure.
import Foundation

struct FacesStats: Equatable {
    var latest: StatsSnapshot
    /// ms per detection and per frame.
    var detectMs = 0.0
    var frameMs = 0.0
    /// Per detection, in ms.
    var fineMs = 0.0
    var coarseMs = 0.0
    var yunetMs = 0.0
    var cropsPerDetection = 0.0
    var cropMs = 0.0
    /// Detection on every n-th frame.
    var every = 1
    var detectHistory: [Double] = []
    var frameHistory: [Double] = []
    var sideHistory: [Double] = []
    var everyHistory: [Double] = []

    /// A time or a count: whole from 10 up, else one decimal (always with a dot).
    static func format(_ v: Double) -> String {
        v >= 9.95 ? String(Int(v.rounded())) : String(format: "%.1f", locale: Locale(identifier: "en_US_POSIX"), v)
    }

    /// The text "Copy" puts on the clipboard (English, as the app's).
    func report(app: String, device: String, percent: Int, elapsed: Double) -> String {
        let f = FacesStats.format
        func line(_ key: String, _ now: Double, _ h: [Double]) -> String {
            let avg = h.isEmpty ? now : h.reduce(0, +) / Double(h.count)
            return "\(key): now \(f(now)), avg \(f(avg)), min \(f(h.min() ?? now)), max \(f(h.max() ?? now))"
        }
        func clock(_ s: Double) -> String { String(format: "%d:%02d", Int(s) / 60, Int(s) % 60) }
        var sides: [Int] = []
        for v in sideHistory where sides.last != Int(v.rounded()) { sides.append(Int(v.rounded())) }
        if sides.isEmpty { sides = [latest.side] }
        var fps = String(format: "%.2f", locale: Locale(identifier: "en_US_POSIX"), latest.fps)
        while fps.hasSuffix("0") { fps.removeLast() }
        if fps.hasSuffix(".") { fps.removeLast() }
        return [
            "# ONIT face detection stats",
            "app: \(app)",
            "device: \(device)",
            "video: \(latest.width)x\(latest.height), \(fps) fps",
            "elapsed: \(clock(elapsed)) · progress: \(percent)%",
            "backend: \(latest.backend)",
            "mode: \(latest.mode), sensitivity: \(latest.sensitivity)%",
            "sampling: every \(every)",
            "resolution_px: \(latest.side) (last 60 samples, ~1 s apart: \(sides.map(String.init).joined(separator: " -> ")))",
            line("detect_ms", detectMs, detectHistory),
            line("frame_ms", frameMs, frameHistory),
            "per_detection_ms: fine \(f(fineMs)), coarse \(f(coarseMs)), yunet \(f(yunetMs))",
            "crop_checks: \(f(cropsPerDetection)) per detection x \(f(cropMs)) ms",
        ].joined(separator: "\n")
    }
}

/// Turns the snapshots of one run into `FacesStats`: each value is what finished in the last second (or the value before
/// when nothing did); the last `keep` of them are kept.
struct FacesStatsHistory {
    var keep = 60
    var stepMs = 1000
    private var base: StatsSnapshot?
    private var values: FacesStats?

    init(keep: Int = 60, stepMs: Int = 1000) {
        self.keep = keep
        self.stepMs = stepMs
    }

    mutating func add(_ s: StatsSnapshot) -> FacesStats {
        var v = values ?? FacesStats(latest: s)
        if let b = base, !(s.frames < b.frames || s.detections < b.detections || s.frameMs < b.frameMs) {
            if s.atMs - b.atMs < stepMs {
                // Until a whole second is in: the averages since the start.
                if v.detectHistory.isEmpty { rates(&v, StatsSnapshot(atMs: s.atMs), s) }
            } else {
                rates(&v, b, s)
                push(&v.detectHistory, v.detectMs)
                push(&v.frameHistory, v.frameMs)
                push(&v.sideHistory, Double(s.side))
                push(&v.everyHistory, Double(v.every))
                base = s
            }
        } else {
            // The first snapshot, or the pass started over: from here on.
            base = s
            if v.detectHistory.isEmpty { rates(&v, StatsSnapshot(atMs: s.atMs), s) }
        }
        v.latest = s
        values = v
        return v
    }

    private func rates(_ v: inout FacesStats, _ b: StatsSnapshot, _ s: StatsSnapshot) {
        let d = s.detections - b.detections
        if d > 0 {
            func per(_ us: Int) -> Double { max(0, Double(us) / 1000 / Double(d)) }
            v.detectMs = max(0, Double(s.detectMs - b.detectMs) / Double(d))
            v.fineMs = per(s.fineUs - b.fineUs)
            v.coarseMs = per(s.coarseUs - b.coarseUs)
            v.yunetMs = per(s.yunetUs - b.yunetUs)
            let c = s.crops - b.crops
            v.cropsPerDetection = max(0, Double(c) / Double(d))
            v.cropMs = c > 0 ? max(0, Double(s.cropUs - b.cropUs) / 1000 / Double(c)) : 0
        }
        let f = s.frames - b.frames
        if f > 0 {
            v.frameMs = max(0, Double(s.frameMs - b.frameMs) / Double(f))
            if d > 0 { v.every = max(1, Int((Double(f) / Double(d)).rounded())) }
        }
    }

    private func push(_ list: inout [Double], _ v: Double) {
        list.append(v)
        if list.count > keep { list.removeFirst(list.count - keep) }
    }
}
