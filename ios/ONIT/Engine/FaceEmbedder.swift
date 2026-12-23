// The face embedding of the same-person grouping, on the device: a face crop -> YuNet's five landmarks in it -> the face
// aligned on SFace's template -> SFace's 128 numbers. Port of web/src/lib/reid-embed.ts (Android: analysis/FaceEmbedder.kt).
// Both models run through DualModel: the GPU in front, the CPU alone in the background.
import Foundation
import CoreML

/// A YuNet face with its five landmarks (right eye, left eye, nose, right and left mouth corner), in pixels of the
/// picture it ran on.
struct FaceKps: Equatable {
    var det: Det
    var kps: [Double]
}

/// The pure parts of the embedding step (no Core ML).
enum ReidPixels {
    /// The side of the crop YuNet finds the landmarks in (a multiple of 32).
    static let crop = 160
    static let strides = [8, 16, 32]

    /// YuNet's faces with their landmarks, decoded as OpenCV's FaceDetectorYN does: the picture is `w` x `h` px in the
    /// top left corner of a `side` x `sideH` input. Score = sqrt(class x objectness), from `threshold`; boxes as
    /// fractions of the picture, landmarks in its pixels; NMS at 0.3 (web `decodeYunetKps`).
    static func decodeYunetKps(cls: [[Float]], obj: [[Float]], bbox: [[Float]], kps: [[Float]],
                               w: Int, h: Int, threshold: Float, side: Int, sideH: Int) -> [FaceKps] {
        let wd = Double(w), hd = Double(h)
        var raw: [FaceKps] = []
        for (k, stride) in strides.enumerated() {
            let cols = side / stride
            let n = cols * (sideH / stride)
            let c0 = cls[k], o0 = obj[k], bb = bbox[k], kp = kps[k]
            if c0.count < n || o0.count < n || bb.count < n * 4 || kp.count < n * 10 { continue }
            let sd = Double(stride)
            for i in 0..<n {
                let c1 = min(1, max(0, Double(c0[i]))), o1 = min(1, max(0, Double(o0[i])))
                let score = (c1 * o1).squareRoot()
                if score < Double(threshold) { continue }
                let r = i / cols, c = i % cols
                let cx = (Double(c) + Double(bb[i * 4])) * sd
                let cy = (Double(r) + Double(bb[i * 4 + 1])) * sd
                let bw = exp(Double(bb[i * 4 + 2])) * sd
                let bh = exp(Double(bb[i * 4 + 3])) * sd
                if bw <= 1 || bh <= 1 { continue }
                let x1 = max(0, cx - bw / 2), x2 = min(wd, cx + bw / 2)
                let y1 = max(0, cy - bh / 2), y2 = min(hd, cy + bh / 2)
                if x2 - x1 <= 1 || y2 - y1 <= 1 { continue }
                var pts: [Double] = []
                for j in 0..<5 {
                    pts.append((Double(c) + Double(kp[i * 10 + 2 * j])) * sd)
                    pts.append((Double(r) + Double(kp[i * 10 + 2 * j + 1])) * sd)
                }
                let det = Det(cx: Float((x1 + x2) / 2 / wd), cy: Float((y1 + y2) / 2 / hd),
                              w: Float((x2 - x1) / wd), h: Float((y2 - y1) / hd), score: Float(score), verify: 0)
                raw.append(FaceKps(det: det, kps: pts))
            }
        }
        let sorted = raw.enumerated().sorted { a, b in
            if a.element.det.score != b.element.det.score { return a.element.det.score > b.element.det.score }
            return a.offset < b.offset
        }.map { $0.element }
        var keep: [FaceKps] = []
        for f in sorted where keep.allSatisfy({ Fusion.iou($0.det, f.det) < 0.3 }) { keep.append(f) }
        return keep
    }

    /// Fills `dst` from `src` through `m` = [a, b, c, d, e, f], which takes a point of `dst` to `src`
    /// (sx = a x + c y + e, sy = b x + d y + f; pixel centres at +0.5, as a canvas). Bilinear; several points per pixel
    /// only when the picture is shrunk to half or less (under that, plain bilinear is what the web's canvas gives);
    /// black outside `src`.
    static func warp(_ src: BGRAImage, into dst: BGRAImage, m: [Double]) {
        let scale = (m[0] * m[0] + m[1] * m[1]).squareRoot()
        let n = scale.isFinite ? Int(max(1, min(8, scale))) : 1
        let w = src.width, h = src.height
        let sp = src.data
        let count = Double(n * n)
        for j in 0..<dst.height {
            for i in 0..<dst.width {
                var b = 0.0, g = 0.0, r = 0.0
                for v in 0..<n {
                    let y = Double(j) + (Double(v) + 0.5) / Double(n)
                    for u in 0..<n {
                        let x = Double(i) + (Double(u) + 0.5) / Double(n)
                        let px = m[0] * x + m[2] * y + m[4] - 0.5
                        let py = m[1] * x + m[3] * y + m[5] - 0.5
                        // (Also keeps a NaN or a far-off point away from the Int conversions.)
                        if !(px > -1 && py > -1 && px < Double(w) && py < Double(h)) { continue }
                        let fx = px.rounded(.down), fy = py.rounded(.down)
                        let x0 = Int(fx), y0 = Int(fy)
                        let tx = px - fx, ty = py - fy
                        // The four neighbours; one outside the picture counts as black.
                        for corner in 0..<4 {
                            let xx = x0 + (corner & 1), yy = y0 + (corner >> 1)
                            if xx < 0 || xx >= w || yy < 0 || yy >= h { continue }
                            let o = yy * src.rowBytes + xx * 4
                            let k = (corner & 1 == 1 ? tx : 1 - tx) * (corner >> 1 == 1 ? ty : 1 - ty)
                            b += Double(sp[o]) * k
                            g += Double(sp[o + 1]) * k
                            r += Double(sp[o + 2]) * k
                        }
                    }
                }
                let o = j * dst.rowBytes + i * 4
                dst.data[o] = UInt8(min(255, (b / count).rounded()))
                dst.data[o + 1] = UInt8(min(255, (g / count).rounded()))
                dst.data[o + 2] = UInt8(min(255, (r / count).rounded()))
                dst.data[o + 3] = 255
            }
        }
    }

    /// The transform for `warp` that draws the aligned crop: the inverse of `FacesReid.alignTransform`'s result.
    static func inverse(_ t: [Double]) -> [Double]? {
        let ar = t[0], ai = t[1], e = t[4], f = t[5]
        let det = ar * ar + ai * ai
        if !(det > 1e-12) || !det.isFinite { return nil }
        return [ar / det, -ai / det, ai / det, ar / det, -(ar * e + ai * f) / det, (ai * e - ar * f) / det]
    }
}

/// SFace and YuNet on Core ML. One thread at a time (the buffers are shared).
final class FaceEmbedder: ReidEmbedding {
    private let yunet: DualModel
    private let sface: DualModel
    private let cropImage = BGRAImage(width: ReidPixels.crop, height: ReidPixels.crop)
    private let aligned = BGRAImage(width: ReidConst.size, height: ReidConst.size)
    private let yunetTensor: UnsafeMutablePointer<Float>
    private let sfaceTensor: UnsafeMutablePointer<Float>

    init() throws {
        guard let ynURL = Bundle.main.url(forResource: "FaceYuNetFull", withExtension: "mlmodelc") else {
            throw AnalyzeError.modelMissing("FaceYuNetFull")
        }
        guard let sfURL = Bundle.main.url(forResource: "FaceSFace", withExtension: "mlmodelc") else {
            throw AnalyzeError.modelMissing("FaceSFace")
        }
        yunet = try DualModel(contentsOf: ynURL)
        sface = try DualModel(contentsOf: sfURL)
        yunetTensor = UnsafeMutablePointer<Float>.allocate(capacity: 3 * ReidPixels.crop * ReidPixels.crop)
        sfaceTensor = UnsafeMutablePointer<Float>.allocate(capacity: 3 * ReidConst.size * ReidConst.size)
    }

    deinit {
        yunetTensor.deallocate()
        sfaceTensor.deallocate()
    }

    /// The five landmarks of the face at `box` in `frame`'s pixels, from YuNet run on a padded crop, and the face's
    /// width there; nil if it finds no sure face.
    func landmarks(_ frame: BGRAImage, box: [Float]) throws -> (kps: [Double], score: Float, widthPx: Double)? {
        let fw = Double(frame.width), fh = Double(frame.height)
        let side = max(Double(box[2]) * fw, Double(box[3]) * fh) * (1 + 2 * ReidConst.cropPad)
        let x0 = Double(box[0]) * fw - side / 2, y0 = Double(box[1]) * fh - side / 2
        let S = ReidPixels.crop
        let k = side / Double(S)
        ReidPixels.warp(frame, into: cropImage, m: [k, 0, 0, k, x0, y0])
        let n = S * S
        let p = cropImage.data
        for i in 0..<n {
            yunetTensor[i] = Float(p[i * 4])
            yunetTensor[n + i] = Float(p[i * 4 + 1])
            yunetTensor[2 * n + i] = Float(p[i * 4 + 2])
        }
        let out = try FaceEngine.predict(yunet, yunetTensor, height: S, width: S)
        func floats(_ name: String) throws -> [Float] {
            guard let v = out.featureValue(for: name)?.multiArrayValue else { throw AnalyzeError.readFailed("YuNet output \(name) missing") }
            return FaceEngine.floats(v)
        }
        let faces = ReidPixels.decodeYunetKps(
            cls: [try floats("cls_8"), try floats("cls_16"), try floats("cls_32")],
            obj: [try floats("obj_8"), try floats("obj_16"), try floats("obj_32")],
            bbox: [try floats("bbox_8"), try floats("bbox_16"), try floats("bbox_32")],
            kps: [try floats("kps_8"), try floats("kps_16"), try floats("kps_32")],
            w: S, h: S, threshold: ReidConst.landmarkScore, side: S, sideH: S)
        // The face the crop is about is the one nearest its middle among the sure ones.
        var best: FaceKps? = nil
        var bd = Double.infinity
        for f in faces {
            let dx = Double(f.det.cx) - 0.5, dy = Double(f.det.cy) - 0.5
            let d = (dx * dx + dy * dy).squareRoot()
            if d < bd && d < 0.3 {
                bd = d
                best = f
            }
        }
        guard let face = best else { return nil }
        let kps = face.kps.enumerated().map { pair in (pair.offset % 2 == 0 ? x0 : y0) + pair.element * k }
        return (kps, face.det.score, Double(face.det.w) * side)
    }

    /// The embedding (128 numbers, unit length) of the face at `box`; nil when there is none to take: no sure face in
    /// the crop, the face is turned away, or too small.
    func embed(frame: BGRAImage, box: [Float]) throws -> [Double]? {
        guard box.count == 4, let f = try landmarks(frame, box: box),
              FacesReid.usable(score: f.score, widthPx: f.widthPx, kps: f.kps) else { return nil }
        return try embed(frame: frame, kps: f.kps)
    }

    /// The embedding of the face whose five landmarks are `kps` (in `frame`'s pixels): aligned, then SFace.
    func embed(frame: BGRAImage, kps: [Double]) throws -> [Double]? {
        guard kps.count == 10, let m = ReidPixels.inverse(FacesReid.alignTransform(kps)) else { return nil }
        ReidPixels.warp(frame, into: aligned, m: m)
        // RGB planar, 0...255 (the model takes its mean out itself).
        let S = ReidConst.size
        let n = S * S
        let p = aligned.data
        for i in 0..<n {
            sfaceTensor[i] = Float(p[i * 4 + 2])
            sfaceTensor[n + i] = Float(p[i * 4 + 1])
            sfaceTensor[2 * n + i] = Float(p[i * 4])
        }
        let shape: [NSNumber] = [1, 3, NSNumber(value: S), NSNumber(value: S)]
        let strides: [NSNumber] = [NSNumber(value: 3 * n), NSNumber(value: n), NSNumber(value: S), 1]
        let array = try MLMultiArray(dataPointer: UnsafeMutableRawPointer(sfaceTensor), shape: shape, dataType: .float32,
                                     strides: strides, deallocator: nil)
        let input = try MLDictionaryFeatureProvider(dictionary: ["data": MLFeatureValue(multiArray: array)])
        let out = try sface.prediction(from: input)
        guard let v = out.featureValue(for: "fc1")?.multiArrayValue else { throw AnalyzeError.readFailed("SFace output missing") }
        let e = FaceEngine.floats(v).map { Double($0) }
        if e.count != ReidConst.dim { throw AnalyzeError.readFailed("the face model gave \(e.count) numbers") }
        var norm = 0.0
        for x in e { norm += x * x }
        norm = norm.squareRoot()
        if !(norm > 0) { return nil }
        // Float32 numbers, as the web keeps them.
        return e.map { Double(Float($0 / norm)) }
    }
}
