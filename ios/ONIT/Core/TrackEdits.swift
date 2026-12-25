// Port of web/src/lib/tracks.ts: editing blurs (tracks). Tracks are value types and never changed
// in place: every function returns new values, so undo keeps the old ones.
import Foundation

enum TrackEdits {
    typealias Box = (cx: Float, cy: Float, w: Float, h: Float)

    /// The smallest and largest size a blur can be set to.
    static let minScale: Float = 0.4
    static let maxScale: Float = 3

    static func nextId(_ tracks: [Track]) -> Int {
        var m = -1
        for t in tracks { m = max(m, t.id) }
        return m + 1
    }

    /// A new blur on frame `frame` only (following it fills the rest).
    static func newTrack(id: Int, frame: Int, box: Box) -> Track {
        return Track(id: id, first: frame, boxes: [box.cx, box.cy, box.w, box.h], best: frame, manual: true)
    }

    /// Frames a...b of `t`, holding its first or last box where it didn't reach.
    private static func span(_ t: Track, _ a: Int, _ b: Int) -> Track {
        var out: [Float] = []
        out.reserveCapacity(max(0, b - a + 1) * 4)
        if b >= a {
            for i in a...b {
                let bx = t.boxNear(i)
                out.append(bx.cx); out.append(bx.cy); out.append(bx.w); out.append(bx.h)
            }
        }
        var r = t
        r.first = a
        r.boxes = out
        r.best = min(b, max(a, t.best))
        r.edited = true
        return r
    }

    /// The guessed boxes within frames a...b; nil when none are left.
    static func clipRuns(_ runs: [BoxRun]?, _ a: Int, _ b: Int) -> [BoxRun]? {
        var out: [BoxRun] = []
        for r in runs ?? [] {
            let from = max(a, r.first), to = min(b, r.last)
            if from <= to { out.append(BoxRun(first: from, boxes: Array(r.boxes[((from - r.first) * 4)..<((to - r.first + 1) * 4)]))) }
        }
        return out.isEmpty ? nil : out
    }

    /// `t` without the guessed boxes of the frames first...last (following found the face there); the others stay.
    static func followed(_ t: Track, first: Int, last: Int) -> Track {
        if t.guess == nil { return t }
        var r = t
        let kept = (clipRuns(t.guess, Int.min, first - 1) ?? []) + (clipRuns(t.guess, last + 1, Int.max) ?? [])
        r.guess = kept.isEmpty ? nil : kept
        return r
    }

    /// `t` starting at frame `i` (shorter, or longer holding its first box). The guessed boxes before it go only when the
    /// blur is made shorter there (Android `trimmedOff`): moving the start outwards never takes a guessed box away.
    static func setStart(_ t: Track, _ i: Int) -> Track {
        let last = t.last
        let a = min(i, last)
        var r = span(t, a, last)
        if a > t.first { r.guess = clipRuns(t.guess, a, Int.max) }
        return r
    }

    /// `t` ending at frame `i` (the guessed boxes after it: as `setStart`).
    static func setEnd(_ t: Track, _ i: Int) -> Track {
        let b = max(i, t.first)
        var r = span(t, t.first, b)
        if b < t.last { r.guess = clipRuns(t.guess, Int.min, b) }
        return r
    }

    /// `t` in two at frame `i`: first...i-1 keeps its id, i...last gets `newId`. Nil when `i` is not inside the track.
    static func split(_ t: Track, at i: Int, newId: Int) -> (Track, Track)? {
        let last = t.last
        if i <= t.first || i > last { return nil }
        var head = span(t, t.first, i - 1)
        head.guess = clipRuns(t.guess, Int.min, i - 1)
        var second = span(t, i, last)
        second.guess = clipRuns(t.guess, i, Int.max)
        second.id = newId
        return (head, second)
    }

    /// Every box of `t` moved by (dx, dy) (fractions of the frame).
    static func shift(_ t: Track, dx: Float, dy: Float) -> Track {
        func move(_ boxes: [Float]) -> [Float] {
            var b = boxes
            var k = 0
            while k + 1 < b.count {
                b[k] += dx
                b[k + 1] += dy
                k += 4
            }
            return b
        }
        var r = t
        r.boxes = move(t.boxes)
        r.guess = t.guess.map { $0.map { BoxRun(first: $0.first, boxes: move($0.boxes)) } }
        r.edited = true
        return r
    }
}
