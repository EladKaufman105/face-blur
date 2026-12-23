// Port of web/src/lib/hybrid.ts (pure parts) and of the YuNet-stream parts of web/src/lib/fusion.ts: Fast detection, the
// hybrid. YuNet runs on every n-th frame at the frame's full size (the "stream", threshold 0.3), the fused pass
// (RetinaFace + YuNet) 2.5 a second, both into the one tracker. The iOS engine assumes the device keeps up, so the stream's
// stride is always the target's (web StreamPace / StreamTimer, which only ever raise it for a slow device, are not ported).
import Foundation

enum Hybrid {
    static let yunetTarget = decimalDouble(DetectConst.HYBRID_YUNET_RATE)
    static let fusedTarget = decimalDouble(DetectConst.HYBRID_FUSED_RATE)
    static let oldFastRate = decimalDouble(DetectConst.FAST_RATE)
    static let yunetThreshold = DetectConst.HYBRID_YUNET_THRESHOLD

    private static func jsRound(_ v: Double) -> Double { return (v + 0.5).rounded(.down) }

    /// The target stride at `fps`: every max(1, round(fps / rate))-th frame.
    static func baseStride(_ fps: Double, rate: Double = Hybrid.yunetTarget) -> Int {
        return max(1, Int(jsRound(fps / rate)))
    }

    /// The real stride for at most `rate` a second: whole frames only, ceil(fps / rate), never less than 1.
    static func strideFor(_ fps: Double, rate: Double) -> Int {
        return max(1, Int((fps / max(1e-6, rate) - 1e-9).rounded(.up)))
    }

    /// What a stride really gives: frames a second.
    static func strideRate(_ fps: Double, _ stride: Int) -> Double { return fps / Double(max(1, stride)) }

    /// The stream (or the fused pass at `target`) at `stride` is reduced: its stride is larger than the target's.
    static func streamReduced(_ fps: Double, _ stride: Int, target: Double = Hybrid.yunetTarget) -> Bool {
        return stride > baseStride(fps, rate: target)
    }

    /// The fused pass's rate: 2.5 a second beside the stream; the old Fast's 5 where the stream is gone or its real rate is under that 5.
    static func fusedRate(streamAlive: Bool, streamRealRate: Double = .infinity, fps: Double = .infinity) -> Double {
        return streamAlive && streamRealRate >= min(oldFastRate, fps) ? fusedTarget : oldFastRate
    }

    /// Whether the frame `i` gets a YuNet stream run: every `stride`-th, and every frame the fused pass runs on.
    static func streamFrame(_ i: Int, stride: Int, fused: Bool) -> Bool {
        return fused || i % max(1, stride) == 0
    }

    /// The stream's score on the tracker's scale: `threshold` (0.3) maps to the tracker's cut (0.4), 1 stays 1, linearly between (web `hybridScore`).
    static func score(_ s: Double, threshold: Double = decimalDouble(DetectConst.HYBRID_YUNET_THRESHOLD),
                      cut: Double = decimalDouble(DetectConst.DEFAULT_CUT)) -> Double {
        let v = cut + ((s - threshold) * (1 - cut)) / (1 - threshold)
        return v < 0 ? 0 : (v > 1 ? 1 : v)
    }

    /// The YuNet stream's raw faces as the tracker's detections: hybrid scores, no crop re-check (web `streamDets`).
    static func streamDets(_ raw: [Det]) -> [Det] {
        return raw.map { d in
            var o = d
            // Rounded up to a Float: never below the Double the web compares, so never fewer faces.
            o.score = Sensitivity.ceilFloat(score(Double(d.score)))
            o.verify = 0
            return o
        }
    }

    /// A frame both streams ran on: the fused pass's faces and the stream's as one list, NMS at the fusion's 0.4 (web `mergeStreams`):
    /// the highest score of a face wins (the fused pass's first on a tie), and the better crop re-check of the two is kept.
    static func mergeStreams(_ fused: [Det], _ yn: [Det]) -> [Det] {
        let all = fused + yn
        let order = all.indices.sorted { (a, b) -> Bool in
            if all[a].score != all[b].score { return all[a].score > all[b].score }
            return a < b
        }
        let nms = decimalDouble(DetectConst.FUSE_NMS)
        var keep: [Det] = []
        for i in order {
            let d = all[i]
            var found = -1
            for (j, x) in keep.enumerated() where Fusion.iou(x, d) >= nms { found = j; break }
            if found < 0 { keep.append(d) } else if d.verify > keep[found].verify { keep[found].verify = d.verify }
        }
        return keep
    }
}

/// The frame rate measured as the frames come (web pace.ts FrameRate): the median of the last 31 gaps, the nominal rate within 3 % of it.
struct FrameRateMeter {
    static let keep = 31
    private var dts: [Double] = []
    private var prev = Double.nan
    let nominal: Double

    init(nominal: Double) { self.nominal = nominal }

    mutating func add(_ ts: Double) {
        if prev.isFinite && ts > prev {
            dts.append(ts - prev)
            if dts.count > FrameRateMeter.keep { dts.removeFirst() }
        }
        prev = ts
    }

    var fps: Double {
        if dts.count < 5 { return nominal }
        let d = dts.sorted()
        let f = min(240, max(1, 1 / d[d.count >> 1]))
        return abs(f / nominal - 1) < 0.03 ? nominal : f
    }

    /// Wide detection (every frame) as the measured frame rate changes (web pace.ts `follow`): the full rate is `fps`; a rate at the full one follows it.
    static func follow(fps: Double, maxRate: Double, rate: Double) -> (maxRate: Double, rate: Double, all: Bool) {
        let r = min(fps, rate >= maxRate - 1e-9 ? fps : rate)
        return (fps, r, fps <= r * 1.05)
    }
}
