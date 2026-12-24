// Port of web/src/lib/partial.ts `finalTracks` (and `trackFps`): the one pipeline that makes the result's tracks in every
// mode: the default tracks as they are; a sensitivity above 0 adds, step by step, the tracks the lower thresholds make from
// the default detections plus the extra ones (widen); extended detection with the tiles' extras and sensitivity 0 adds the
// tracks of the extras at the default thresholds (combineTracks); selfie takes its extras over its own BlazeFace threshold.
import Foundation

enum FinalTracks {
    /// The frame rate the finished detection tracks with: the median of the frame gaps, 5 to 240 (web `trackFps`). `times` in any order.
    static func trackFps(_ times: [Double], nominal: Double) -> Double {
        let ts = times.sorted()
        var diffs: [Double] = []
        if ts.count > 1 {
            for i in 1..<ts.count where ts[i] > ts[i - 1] { diffs.append(ts[i] - ts[i - 1]) }
        }
        diffs.sort()
        return min(240, max(5, diffs.isEmpty ? nominal : 1 / diffs[diffs.count >> 1]))
    }

    /// The result's tracks. `extra`: the faces only a lower threshold finds (a sensitivity above 0, extended detection's tiles,
    /// selfie's pool), by frame. `sensitive`: extended detection. `sensitivity`: 0...100. `selfie`: selfie detection.
    /// `softCuts`: the cuts after which the shapes are the same (Cuts.swift): coverage may be carried over them (HoleCover).
    static func make(n: Int, dets: [Int: [Det]], extra: [Int: [Det]], cuts: [Int], fps: Double, aspect: Double,
                     sensitive: Bool, sensitivity: Int, selfie: Bool = false, softCuts: [Int] = []) -> [Track] {
        func run(_ c: [Int]) -> [Track] {
            return pipeline(n: n, dets: dets, extra: extra, cuts: c, fps: fps, aspect: aspect, sensitive: sensitive, sensitivity: sensitivity, selfie: selfie)
        }
        let soft = Set(softCuts)
        let loose: [Track]? = soft.isEmpty ? nil : run(cuts.filter { !soft.contains($0) })
        return HoleCover.cover(run(cuts), loose: loose, dets: dets, cuts: cuts, soft: softCuts, fps: fps, aspect: aspect)
    }

    private static func pipeline(n: Int, dets: [Int: [Det]], extra: [Int: [Det]], cuts: [Int], fps: Double, aspect: Double,
                                 sensitive sensitiveIn: Bool, sensitivity: Int, selfie: Bool) -> [Track] {
        let sensitive = selfie ? false : sensitiveIn
        var tracks = Tracker.track(n: n, dets: dets, cuts: cuts, fps: fps, aspect: aspect, sensitive: sensitive)
        let withExtras = { (level: Double) -> [Track] in
            let thr = Sensitivity.thresholds(fraction: level)
            // (Selfie's extras come from a fixed pool: each step takes those over its own BlazeFace threshold.)
            let minScore: Double = selfie ? Sensitivity.selfieThreshold(fraction: level) : Sensitivity.cut(fraction: level)
            var all = dets
            for (i, ex) in extra.sorted(by: { $0.key < $1.key }) {
                let more = ex.filter { Double($0.score) >= minScore }
                if !more.isEmpty { all[i] = (all[i] ?? []) + more }
            }
            return Tracker.track(n: n, dets: all, cuts: cuts, fps: fps, aspect: aspect, sensitive: sensitive, thresholds: thr)
        }
        if sensitivity > 0 && !extra.isEmpty {
            tracks = Sensitivity.widen(tracks, sensitivity, withExtras)
        } else if sensitive && !extra.isEmpty {
            tracks = Sensitivity.combineTracks(tracks, withExtras(0))
        }
        return tracks
    }
}
