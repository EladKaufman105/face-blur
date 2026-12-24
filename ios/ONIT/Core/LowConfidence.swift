// Port of web/src/lib/lowconf.ts lowConfidenceTracks (the app's BatchMath.lowConfidenceTracks):
// how many automatic tracks have no clear detection behind them.
import Foundation

enum LowConfidence {
    static func count(tracks: [Track], dets: [Int: [Det]], clear: Float = DetectConst.CLEAR) -> Int {
        var low = 0
        for t in tracks {
            if t.manual { continue }
            var best: Float = 0
            let n = t.boxes.count / 4
            for k in 0..<n {
                guard let ds = dets[t.first + k] else { continue }
                let cx = t.boxes[k * 4], cy = t.boxes[k * 4 + 1], w = t.boxes[k * 4 + 2], h = t.boxes[k * 4 + 3]
                for d in ds {
                    let inside = abs(d.cx - cx) <= max(w, d.w) * 0.75 && abs(d.cy - cy) <= max(h, d.h) * 0.75
                    // A re-check counts only for a detection the default tracker counts (from 0.4).
                    if inside {
                        best = max(best, d.score, d.score >= DetectConst.DEFAULT_CUT ? d.verify : 0)
                    }
                }
            }
            if best < clear { low += 1 }
        }
        return low
    }
}
