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

    /// `t` starting at frame `i` (shorter, or longer holding its first box).
    static func setStart(_ t: Track, _ i: Int) -> Track {
        let last = t.last
        return span(t, min(i, last), last)
    }

    /// `t` ending at frame `i`.
    static func setEnd(_ t: Track, _ i: Int) -> Track {
        return span(t, t.first, max(i, t.first))
    }

    /// `t` in two at frame `i`: first...i-1 keeps its id, i...last gets `newId`. Nil when `i` is not inside the track.
    static func split(_ t: Track, at i: Int, newId: Int) -> (Track, Track)? {
        let last = t.last
        if i <= t.first || i > last { return nil }
        var second = span(t, i, last)
        second.id = newId
        return (span(t, t.first, i - 1), second)
    }

    /// Every box of `t` moved by (dx, dy) (fractions of the frame).
    static func shift(_ t: Track, dx: Float, dy: Float) -> Track {
        var b = t.boxes
        var k = 0
        while k + 1 < b.count {
            b[k] += dx
            b[k + 1] += dy
            k += 4
        }
        var r = t
        r.boxes = b
        r.edited = true
        return r
    }
}
