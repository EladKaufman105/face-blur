// Port of web/src/lib/cutmap.ts (the Android app's CutMap): the stretches taken out of the video, as sorted
// [start, end) pairs of SOURCE seconds, and the map from source time to result time. Pure functions, tested
// against the web's output (ios/scripts/make_fixtures_cut.mjs).
import Foundation

/// Kept around a word cut by hand, so it joins a cut that nearly touches it (the app's 160 ms).
let cutJoinSeconds = 0.16

enum CutRanges {
    /// Empty ranges dropped, sorted by start.
    static func clean(_ r: [TimeSpan]) -> [TimeSpan] {
        r.filter { $0.end > $0.start }.sorted { $0.start < $1.start || ($0.start == $1.start && $0.end < $1.end) }
    }

    /// [a, b) added, merged with the cuts it touches (or comes within `join` of).
    static func addCut(_ ranges: [TimeSpan], _ a: Double, _ b: Double, join: Double = 0) -> [TimeSpan] {
        if b <= a { return ranges }
        var s = a, e = b
        var out: [TimeSpan] = []
        for r in ranges {
            if r.start <= e + join && r.end >= s - join {
                s = min(s, r.start)
                e = max(e, r.end)
            } else {
                out.append(r)
            }
        }
        out.append(TimeSpan(start: s, end: e))
        return clean(out)
    }

    /// Many stretches at once (silences, filler words); returns the new list and how many were new.
    static func addCuts(_ ranges: [TimeSpan], _ add: [TimeSpan]) -> (ranges: [TimeSpan], added: Int) {
        var r = ranges
        var added = 0
        for x in add {
            if x.end <= x.start || covers(r, x.start, x.end) { continue }
            r = addCut(r, x.start, x.end)
            added += 1
        }
        return (r, added)
    }

    /// [a, b) taken out of the cuts: it plays again.
    static func uncut(_ ranges: [TimeSpan], _ a: Double, _ b: Double) -> [TimeSpan] {
        var out: [TimeSpan] = []
        for r in ranges {
            if r.start >= b || r.end <= a {
                out.append(r)
                continue
            }
            if r.start < a { out.append(TimeSpan(start: r.start, end: a)) }
            if r.end > b { out.append(TimeSpan(start: b, end: r.end)) }
        }
        return clean(out)
    }

    /// Whether most of [a, b) is cut.
    static func covers(_ ranges: [TimeSpan], _ a: Double, _ b: Double) -> Bool {
        if b <= a { return false }
        var c = 0.0
        for r in ranges { c += max(0, min(r.end, b) - max(r.start, a)) }
        return c * 2 >= b - a
    }

    /// The cut around `t`, if it is in one.
    static func cutAt(_ ranges: [TimeSpan], _ t: Double) -> TimeSpan? {
        ranges.first { t >= $0.start && t < $0.end }
    }

    static func total(_ ranges: [TimeSpan]) -> Double {
        ranges.reduce(0) { $0 + ($1.end - $1.start) }
    }

    /// Overlapping and touching cuts made one (a playhead never lands "between" two of them).
    static func merged(_ ranges: [TimeSpan]) -> [TimeSpan] {
        var r: [TimeSpan] = []
        for x in clean(ranges) {
            if let last = r.last, x.start <= last.end {
                r[r.count - 1].end = max(last.end, x.end)
            } else {
                r.append(x)
            }
        }
        return r
    }

    /// The parts of [0, duration] that are not cut, ascending; pieces under half a millisecond are dropped.
    static func kept(_ ranges: [TimeSpan], duration: Double) -> [TimeRange] {
        var out: [TimeRange] = []
        var cursor = 0.0
        for r in merged(ranges) {
            let lo = max(r.start, 0), hi = min(r.end, duration)
            if hi <= lo { continue }
            if lo > cursor + 0.0005 { out.append(TimeRange(start: cursor, end: lo)) }
            cursor = max(cursor, hi)
        }
        if duration > cursor + 0.0005 { out.append(TimeRange(start: cursor, end: duration)) }
        return out
    }
}

/// Maps a time in the source to its time in the result (web CutMap).
struct CutMap {
    private var a: [Double] = []
    private var b: [Double] = []
    /// Removed before cut k starts.
    private var before: [Double] = []

    init(_ ranges: [TimeSpan]) {
        let r = CutRanges.merged(ranges)
        a = r.map { $0.start }
        b = r.map { $0.end }
        var sum = 0.0
        for k in 0..<r.count {
            before.append(sum)
            sum += b[k] - a[k]
        }
    }

    var isEmpty: Bool { a.isEmpty }

    /// Last cut starting at or before `t`, or -1.
    private func at(_ t: Double) -> Int {
        var lo = 0, hi = a.count - 1, k = -1
        while lo <= hi {
            let m = (lo + hi) >> 1
            if a[m] <= t { k = m; lo = m + 1 } else { hi = m - 1 }
        }
        return k
    }

    func isCut(_ t: Double) -> Bool {
        let k = at(t)
        return k >= 0 && t < b[k]
    }

    /// End of the cut `t` is in, or -1.
    func cutEnd(_ t: Double) -> Double {
        let k = at(t)
        return k >= 0 && t < b[k] ? b[k] : -1
    }

    /// The result's time for source time `t` (a cut time maps to where the cut was).
    func out(_ t: Double) -> Double {
        let k = at(t)
        if k < 0 { return t }
        if t < b[k] { return a[k] - before[k] }
        return t - before[k] - (b[k] - a[k])
    }

    /// The nearest kept time for `t`: `t` itself, or the first kept time after the cut it is in; where that cut runs to the
    /// end of the video (`duration`), the last kept time (a frame, `step`, before the cut).
    func snapKept(_ t: Double, duration: Double, step: Double) -> Double {
        let k = at(t)
        if k < 0 || t >= b[k] { return t }
        if duration.isFinite && b[k] >= duration - step / 2 { return max(0, a[k] - step) }
        return b[k]
    }

    /// The source time shown at the result's time `e` (the inverse of `out`).
    func src(_ e: Double, duration: Double, step: Double) -> Double {
        var t = e
        for k in 0..<a.count {
            if t < a[k] { continue }
            if duration.isFinite && b[k] >= duration - step / 2 { return max(0, a[k] - step) }
            t += b[k] - a[k]
        }
        return snapKept(max(0, t), duration: duration, step: step)
    }

    /// How much of [s, e) is kept.
    func kept(_ s: Double, _ e: Double) -> Double {
        var k = e - s
        var i = max(0, at(s))
        while i < a.count && a[i] < e {
            k -= max(0, min(b[i], e) - max(a[i], s))
            i += 1
        }
        return max(0, k)
    }

    /// The kept pieces of [s, e).
    func pieces(_ s: Double, _ e: Double) -> [TimeSpan] {
        var out: [TimeSpan] = []
        var from = s
        var i = 0
        while i < a.count && from < e {
            if b[i] <= from { i += 1; continue }
            if a[i] >= e { break }
            if a[i] > from { out.append(TimeSpan(start: from, end: a[i])) }
            from = max(from, b[i])
            i += 1
        }
        if from < e { out.append(TimeSpan(start: from, end: e)) }
        return out
    }
}
