// What the Cut feature does to the edit: add / bring back cuts (snapped to frame times, as the web's export drops every
// frame whose time is in a cut), and the bridge the Subtitles feature calls to cut a word or a line.
import Foundation

enum CutSnap {
    /// The first frame time at or after `t` (frames: ascending); `t` itself past the last frame.
    static func ceilFrame(_ t: Double, times: [Double]) -> Double {
        guard let last = times.last, t <= last + 1e-6 else { return t }
        var lo = 0, hi = times.count - 1
        while lo < hi {
            let m = (lo + hi) >> 1
            if times[m] >= t - 1e-6 { hi = m } else { lo = m + 1 }
        }
        return times[lo]
    }

    /// The first time of a uniform frame grid (`fps`, from 0) at or after `t`.
    static func ceilGrid(_ t: Double, fps: Double) -> Double {
        guard fps > 0, fps.isFinite else { return t }
        return (t * fps - 1e-6).rounded(.up) / fps
    }

    /// `span` with both ends on frame times (`times` when known, else the uniform grid of `fps`; both nil: as it is).
    /// nil when nothing is left of it.
    static func snap(_ span: TimeSpan, times: [Double]?, fps: Double?) -> TimeSpan? {
        func one(_ t: Double) -> Double {
            if let ts = times, ts.count > 1 { return ceilFrame(t, times: ts) }
            if let f = fps { return ceilGrid(t, fps: f) }
            return t
        }
        let a = one(span.start), b = one(span.end)
        return b > a ? TimeSpan(start: a, end: b) : nil
    }
}

enum CutOps {
    /// The cuts of an edit, replaced.
    static func set(_ edit: inout EditModel, _ ranges: [TimeSpan]) {
        var c = edit.cut ?? CutEdit()
        c.ranges = ranges
        edit.cut = c
    }

    /// Adds [span) to the cuts (merging with the ones it touches or comes within `join` of). The ends are put on frame
    /// times. Returns false when nothing was added (an empty stretch, or `duration` given and the cut would leave
    /// under a fifth of a second).
    @discardableResult
    static func add(_ edit: inout EditModel, _ span: TimeSpan, join: Double = 0, fps: Double? = nil, duration: Double? = nil) -> Bool {
        guard let s = CutSnap.snap(span, times: edit.faces.analysis?.times, fps: fps) else { return false }
        let next = CutRanges.addCut(edit.cutRanges, s.start, s.end, join: join)
        if let d = duration, CutRanges.kept(next, duration: d).reduce(0, { $0 + $1.length }) < 0.2 { return false }
        set(&edit, next)
        return true
    }

    /// Many stretches (silences, filler words); returns how many were new, and false-y 0 when the cuts would leave
    /// under a fifth of a second.
    @discardableResult
    static func addMany(_ edit: inout EditModel, _ spans: [TimeSpan], fps: Double?, duration: Double?) -> Int {
        let snapped = spans.compactMap { CutSnap.snap($0, times: edit.faces.analysis?.times, fps: fps) }
        let r = CutRanges.addCuts(edit.cutRanges, snapped)
        if r.added == 0 { return 0 }
        if let d = duration, CutRanges.kept(r.ranges, duration: d).reduce(0, { $0 + $1.length }) < 0.2 { return 0 }
        set(&edit, r.ranges)
        return r.added
    }

    /// Brings back [span).
    static func restore(_ edit: inout EditModel, _ span: TimeSpan) {
        if edit.cutRanges.isEmpty { return }
        set(&edit, CutRanges.uncut(edit.cutRanges, span.start, span.end))
    }

    /// Everything back.
    static func restoreAll(_ edit: inout EditModel) {
        if edit.cutRanges.isEmpty { return }
        set(&edit, [])
    }

    /// The bridge Subtitles calls (a word or a line cut from its list). Installed by CutFeature.
    static func installBridge() {
        FeatureBridge.addCut = { edit, span in
            _ = CutOps.add(&edit, span, join: cutJoinSeconds)
        }
        FeatureBridge.addCutBounded = { edit, span, duration, fps in
            _ = CutOps.add(&edit, span, join: cutJoinSeconds, fps: fps, duration: duration)
        }
        FeatureBridge.restoreCut = { edit, span in
            CutOps.restore(&edit, span)
        }
        FeatureBridge.isCut = { edit, t in
            let r = edit.cutRanges
            return r.isEmpty ? false : CutMap(r).isCut(t)
        }
    }
}
