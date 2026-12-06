// Port of web/src/lib/fusion.ts: box geometry, YuNet's output decoding and the fusion of RetinaFace
// with YuNet. Same math and constants as the web (math in Double, like JavaScript).
import Foundation

/// A Float constant from the shared file as the Double its decimal text means (0.6f -> 0.6, not
/// 0.60000002384): the web computes with the decimal values.
func decimalDouble(_ f: Float) -> Double {
    return Double("\(f)") ?? Double(f)
}

enum Fusion {
    /// Intersection over union of two boxes (cx, cy, w, h).
    static func iou(_ a: Det, _ b: Det) -> Double {
        let acx = Double(a.cx), acy = Double(a.cy), aw = Double(a.w), ah = Double(a.h)
        let bcx = Double(b.cx), bcy = Double(b.cy), bw = Double(b.w), bh = Double(b.h)
        let iw = min(acx + aw / 2, bcx + bw / 2) - max(acx - aw / 2, bcx - bw / 2)
        let ih = min(acy + ah / 2, bcy + bh / 2) - max(acy - ah / 2, bcy - bh / 2)
        if iw <= 0 || ih <= 0 { return 0 }
        let inter = iw * ih
        return inter / (aw * ah + bw * bh - inter)
    }

    /// Non-maximum suppression: highest score first (ties keep their order, like JS's stable sort).
    static func nmsIou(_ dets: [Det], _ thr: Double) -> [Det] {
        let order = dets.indices.sorted { (x, y) -> Bool in
            if dets[x].score != dets[y].score { return dets[x].score > dets[y].score }
            return x < y
        }
        var keep: [Det] = []
        for i in order {
            let d = dets[i]
            var ok = true
            for k in keep where !(iou(k, d) < thr) { ok = false; break }
            if ok { keep.append(d) }
        }
        return keep
    }

    /// YuNet's outputs per level (strides 8, 16, 32).
    struct YunetLevels {
        var cls: [[Float]]
        var obj: [[Float]]
        var bbox: [[Float]]
    }

    static let strides: [Int] = [8, 16, 32]

    private static func clamp01(_ v: Double) -> Double { return v < 0 ? 0 : (v > 1 ? 1 : v) }

    /// YuNet's faces as FaceDetectorYN decodes them: the model's input is side x sideH px, the
    /// picture drawn in its top left corner at w x h px; boxes come back as fractions of that
    /// picture. Score = sqrt(class x objectness), kept at `threshold` or more, then NMS at YUNET_NMS.
    static func decodeYunet(_ o: YunetLevels, w: Int, h: Int, threshold: Float,
                            side: Int = DetectConst.YUNET_SIDE, sideH: Int? = nil) -> [Det] {
        let sh = sideH ?? side
        let thr = decimalDouble(threshold)
        let wd = Double(w), hd = Double(h)
        var raw: [Det] = []
        for (k, stride) in strides.enumerated() {
            let cols = side / stride
            let n = cols * (sh / stride)
            let cls = o.cls[k], obj = o.obj[k], bb = o.bbox[k]
            if cls.count < n || obj.count < n || bb.count < n * 4 { continue }
            let sd = Double(stride)
            for i in 0..<n {
                let score = (clamp01(Double(cls[i])) * clamp01(Double(obj[i]))).squareRoot()
                if score < thr { continue }
                let r = i / cols, c = i % cols
                let cx = (Double(c) + Double(bb[i * 4])) * sd
                let cy = (Double(r) + Double(bb[i * 4 + 1])) * sd
                let bw = exp(Double(bb[i * 4 + 2])) * sd
                let bh = exp(Double(bb[i * 4 + 3])) * sd
                if bw <= 1 || bh <= 1 { continue }
                let x1 = max(0, cx - bw / 2), x2 = min(wd, cx + bw / 2)
                let y1 = max(0, cy - bh / 2), y2 = min(hd, cy + bh / 2)
                if x2 - x1 <= 1 || y2 - y1 <= 1 { continue }
                raw.append(Det(cx: Float((x1 + x2) / 2 / wd), cy: Float((y1 + y2) / 2 / hd),
                               w: Float((x2 - x1) / wd), h: Float((y2 - y1) / hd),
                               score: Float(score), verify: 0))
            }
        }
        return nmsIou(raw, decimalDouble(DetectConst.YUNET_NMS))
    }

    /// RetinaFace's faces `rf` and YuNet's `yn` as one list (the app's FaceDetector.detect).
    static func fuse(_ rf: [Det], _ yn: [Det], yunetOnly: Float = DetectConst.FUSE_YUNET_ONLY) -> [Det] {
        let fuseIou = decimalDouble(DetectConst.FUSE_IOU)
        let weight = decimalDouble(DetectConst.FUSE_YUNET_WEIGHT)
        let onlyScale = decimalDouble(DetectConst.FUSE_YUNET_ONLY_SCALE)
        var fused: [Det] = []
        var used = Set<Int>()
        for d in rf {
            var score = Double(d.score)
            for (j, y) in yn.enumerated() {
                if iou(d, y) > fuseIou {
                    score = 1 - (1 - score) * (1 - Double(y.score) * weight)
                    used.insert(j)
                }
            }
            var out = d
            out.score = Float(score)
            fused.append(out)
        }
        for (j, y) in yn.enumerated() {
            if used.contains(j) || y.score < yunetOnly { continue }
            var overlaps = false
            for r in rf where !(iou(y, r) <= fuseIou) { overlaps = true; break }
            if overlaps { continue }
            var out = y
            out.score = Float(Double(y.score) * onlyScale)
            fused.append(out)
        }
        return nmsIou(fused, decimalDouble(DetectConst.FUSE_NMS))
    }
}
