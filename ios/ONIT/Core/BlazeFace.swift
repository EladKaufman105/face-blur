// Port of web/src/lib/blazeface.ts (adapted there from MediaPipe, Apache License 2.0): MediaPipe's BlazeFace full-range face
// detector's post-processing as its own calculators do it (SsdAnchorsCalculator, TensorsToDetectionsCalculator,
// NonMaxSuppressionCalculator with the weighted algorithm). Pure; the model runs in Engine/BlazeFaceEngine.swift.
//
// The model takes the frame letterboxed into a 192 x 192 square (black bars, scaled to fit), pixels as (v - 127.5) / 127.5,
// and gives for each of its 2304 anchors (one per cell of a 48 x 48 grid) 16 numbers (x, y, width, height of the box
// relative to the anchor, in input pixels, then 6 landmarks) and a score as a logit.
import Foundation

enum BlazeFace {
    static let size = 192
    static let grid = 48
    static let anchorCount = grid * grid
    static let values = 16
    /// MediaPipe's score threshold for this model's faces.
    static let threshold = 0.5
    /// Detections overlapping this much (IoU) are one face.
    static let nmsIou = 0.3
    private static let clip = 100.0

    /// One detection in the model's square: its score and the box's corners as fractions of the side.
    struct Cand: Equatable {
        var score: Double
        var x0: Double
        var y0: Double
        var x1: Double
        var y1: Double
    }

    /// Anchor centers (x, y as fractions of the square), row by row, as Float32 like the web's table.
    static let anchors: [Float] = {
        var a = [Float](repeating: 0, count: anchorCount * 2)
        for y in 0..<grid {
            for x in 0..<grid {
                let i = y * grid + x
                a[2 * i] = Float((Double(x) + 0.5) / Double(grid))
                a[2 * i + 1] = Float((Double(y) + 0.5) / Double(grid))
            }
        }
        return a
    }()

    static func sigmoid(_ logit: Double) -> Double {
        return 1 / (1 + exp(-min(clip, max(-clip, logit))))
    }

    /// The anchors whose score reaches `threshold`, decoded to boxes in the square. Not suppressed yet.
    static func decode(regressors: [Float], logits: [Float], threshold: Double) -> [Cand] {
        if regressors.count < anchorCount * values || logits.count < anchorCount { return [] }
        var out: [Cand] = []
        let s = Double(size)
        for i in 0..<anchorCount {
            let score = sigmoid(Double(logits[i]))
            if score < threshold { continue }
            let r = i * values
            let xc = Double(regressors[r]) / s + Double(anchors[2 * i])
            let yc = Double(regressors[r + 1]) / s + Double(anchors[2 * i + 1])
            let w = Double(regressors[r + 2]) / s
            let h = Double(regressors[r + 3]) / s
            out.append(Cand(score: score, x0: xc - w / 2, y0: yc - h / 2, x1: xc + w / 2, y1: yc + h / 2))
        }
        return out
    }

    private static func overlap(_ a: Cand, _ b: Cand) -> Double {
        let iw = min(a.x1, b.x1) - max(a.x0, b.x0)
        let ih = min(a.y1, b.y1) - max(a.y0, b.y0)
        if iw <= 0 || ih <= 0 { return 0 }
        let inter = iw * ih
        let union = (a.x1 - a.x0) * (a.y1 - a.y0) + (b.x1 - b.x0) * (b.y1 - b.y0) - inter
        return union > 0 ? inter / union : 0
    }

    /// MediaPipe's weighted non-maximum suppression: from the highest score down, every detection that overlaps it by more than
    /// `minOverlap` (itself included) joins its group, which becomes one detection: the group's boxes averaged by score, with the
    /// highest score. Highest score first.
    static func weightedNms(_ cands: [Cand], minOverlap: Double = BlazeFace.nmsIou) -> [Cand] {
        var remaining = cands.indices.sorted { (a, b) -> Bool in
            if cands[a].score != cands[b].score { return cands[a].score > cands[b].score }
            return a < b
        }.map { cands[$0] }
        var out: [Cand] = []
        while !remaining.isEmpty {
            let top = remaining[0]
            var group: [Cand] = []
            var rest: [Cand] = []
            for c in remaining {
                if overlap(c, top) > minOverlap { group.append(c) } else { rest.append(c) }
            }
            if group.isEmpty { break }
            var total = 0.0, x0 = 0.0, y0 = 0.0, x1 = 0.0, y1 = 0.0
            for c in group {
                total += c.score
                x0 += c.x0 * c.score; y0 += c.y0 * c.score; x1 += c.x1 * c.score; y1 += c.y1 * c.score
            }
            out.append(Cand(score: top.score, x0: x0 / total, y0: y0 / total, x1: x1 / total, y1: y1 / total))
            remaining = rest
        }
        return out
    }

    /// How a w x h frame sits in the square: scaled to fit and centered; the bars are padX (left and right) and padY (top and bottom), as fractions of the square.
    static func letterbox(_ w: Int, _ h: Int) -> (scale: Double, padX: Double, padY: Double) {
        let s = Double(size)
        let scale = s / Double(max(w, h))
        return (scale, (s - Double(w) * scale) / 2 / s, (s - Double(h) * scale) / 2 / s)
    }

    /// A detection as a box in a frame whose letterbox is `lb` (fractions of its width and height). Its crop re-check score is its own score.
    static func toDet(_ c: Cand, padX: Double, padY: Double) -> Det {
        let sx = 1 - 2 * padX, sy = 1 - 2 * padY
        let x0 = (c.x0 - padX) / sx, x1 = (c.x1 - padX) / sx
        let y0 = (c.y0 - padY) / sy, y1 = (c.y1 - padY) / sy
        return Det(cx: Float((x0 + x1) / 2), cy: Float((y0 + y1) / 2), w: Float(x1 - x0), h: Float(y1 - y0), score: Sensitivity.ceilFloat(c.score), verify: Sensitivity.ceilFloat(c.score))
    }

    /// The faces in a w x h frame: the default ones (score `threshold`), and with `withExtras` (a sensitivity above 0) the extra ones:
    /// faces from a lower, fixed pool (Sensitivity.selfiePool) that are not a face the default ones have.
    static func faces(regressors: [Float], logits: [Float], w: Int, h: Int, withExtras: Bool) -> (faces: [Det], extras: [Det]) {
        let lb = letterbox(w, h)
        let kept = weightedNms(decode(regressors: regressors, logits: logits, threshold: threshold)).map { toDet($0, padX: lb.padX, padY: lb.padY) }
        if !withExtras { return (kept, []) }
        let pool = weightedNms(decode(regressors: regressors, logits: logits, threshold: Sensitivity.selfiePool)).map { toDet($0, padX: lb.padX, padY: lb.padY) }
        return (kept, Sensitivity.extras(kept: kept, pool: pool, cut: Sensitivity.selfiePool))
    }
}
