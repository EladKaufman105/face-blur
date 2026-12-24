// Following a blur placed by hand: what the follower's result does to the blur. Port of web/src/lib/tracks.ts `applyFollow`.
// The follower itself is Engine/BlurFollower.swift (the web's follow.worker); the session runs it (FacesSession+Follow).
import Foundation

enum FacesFollow {
    /// Where following took `t` from frame `from`: `dir` 0 replaces it, 1 replaces it from `from` on, -1 up to `from`.
    /// `res` covers `from` (and its boxes are without the person's size).
    static func apply(_ t: Track, from: Int, res: FollowResult, dir: Int) -> Track {
        var r = t
        r.first = res.first
        r.boxes = res.boxes
        let resLast = res.first + res.boxes.count / 4 - 1
        if dir == 0 {
            r.best = from
            r.edited = true
            return TrackEdits.followed(r, first: res.first, last: resLast)
        }
        let rLast = r.last
        let a = dir > 0 ? min(t.first, from) : res.first
        let b = dir > 0 ? rLast : max(t.last, from)
        var out: [Float] = []
        out.reserveCapacity(max(0, b - a + 1) * 4)
        if b >= a {
            for i in a...b {
                let fromResult = dir > 0 ? i >= from : i <= from
                let bx = (fromResult ? r : t).boxNear(i)
                out.append(bx.cx); out.append(bx.cy); out.append(bx.w); out.append(bx.h)
            }
        }
        var x = t
        x.first = a
        x.boxes = out
        x.best = from
        x.edited = true
        return TrackEdits.followed(x, first: res.first, last: resLast)
    }

    static func direction(_ d: Int) -> FollowDirection {
        return d > 0 ? .forward : (d < 0 ? .backward : .both)
    }
}
