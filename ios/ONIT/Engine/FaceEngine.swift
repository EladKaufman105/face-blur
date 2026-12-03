// The ONNX Runtime face detector: port of web/src/lib/detector.ts FaceDetector (CPU path, normal
// mode, sensitivity 0) and web/src/lib/yunet.ts Yunet. RetinaFace fine pass + coarse pass, YuNet at
// 640, fusion, and the crop re-check ("verify") of uncertain faces.
import Foundation
import Accelerate
import onnxruntime_objc

final class FaceEngine {
    private static let steps: [Int] = [8, 16, 32]
    private static let minSizes: [[Double]] = [[16, 32], [64, 128], [256, 512]]
    private static let meanB: Float = 104, meanG: Float = 117, meanR: Float = 123

    private let env: ORTEnv
    private let retina: ORTSession
    private let yunet: ORTSession

    private var priorCache: [Int: [Float]] = [:]
    private var tensor: UnsafeMutablePointer<Float>
    private var tensorCapacity: Int
    private let yunetTensor: UnsafeMutablePointer<Float>
    private let yunetImage = BGRAImage(width: DetectConst.YUNET_SIDE, height: DetectConst.YUNET_SIDE)
    private let cropImage = BGRAImage(width: DetectConst.VERIFY_SIDE, height: DetectConst.VERIFY_SIDE)
    private var coarseImage: BGRAImage? = nil

    private let rfThreshold = DetectConst.RF_THRESHOLD
    private let ynThreshold = DetectConst.YUNET_THRESHOLD

    init() throws {
        guard let rfURL = Bundle.main.url(forResource: "retinaface_mv2", withExtension: "onnx") else {
            throw AnalyzeError.modelMissing("retinaface_mv2.onnx")
        }
        guard let ynURL = Bundle.main.url(forResource: "face_detection_yunet_2023mar", withExtension: "onnx") else {
            throw AnalyzeError.modelMissing("face_detection_yunet_2023mar.onnx")
        }
        let e: ORTEnv
        let r: ORTSession
        let y: ORTSession
        do {
            e = try ORTEnv(loggingLevel: ORTLoggingLevel.warning)
            let options = try ORTSessionOptions()
            try options.setIntraOpNumThreads(4)
            try options.setGraphOptimizationLevel(ORTGraphOptimizationLevel.all)
            r = try ORTSession(env: e, modelPath: rfURL.path, sessionOptions: options)
            y = try ORTSession(env: e, modelPath: ynURL.path, sessionOptions: options)
        } catch {
            throw AnalyzeError.readFailed("could not load the face models: \(error)")
        }
        env = e
        retina = r
        yunet = y
        let capacity = 3 * 1024 * 1024
        tensorCapacity = capacity
        tensor = UnsafeMutablePointer<Float>.allocate(capacity: capacity)
        let ys = DetectConst.YUNET_SIDE
        yunetTensor = UnsafeMutablePointer<Float>.allocate(capacity: 3 * ys * ys)
    }

    deinit {
        tensor.deallocate()
        yunetTensor.deallocate()
    }

    // MARK: detection

    /// The faces on `src`, the frame already at the fine pass's size (long side CPU_SIDE at most, each side a
    /// multiple of 32): as fractions of the frame, uncertain ones re-checked on a crop.
    func detect(_ src: BGRAImage) throws -> [Det] {
        var out: [Det] = []
        // Below ~800 px the fine pass's biggest anchors (512 px) already cover the biggest faces.
        let big = max(src.width, src.height) > 800
        out.append(contentsOf: try runRetina(src, threshold: rfThreshold, minBox: 0))
        if big {
            let coarse = shrink(src)
            out.append(contentsOf: try runRetina(coarse, threshold: rfThreshold, minBox: DetectConst.COARSE_MIN_BOX))
        }
        let rf = Fusion.nmsIou(out, 0.4)
        let yn = try runYunet(src, threshold: ynThreshold)
        var kept = Fusion.fuse(rf, yn)
        try verify(src, &kept)
        return kept
    }

    private func shrink(_ frame: BGRAImage) -> BGRAImage {
        let w = Double(frame.width), h = Double(frame.height)
        let s = Double(DetectConst.COARSE_SIDE) / max(w, h)
        let cw = max(32, Int((w * s / 32 + 0.5).rounded(.down)) * 32)
        let ch = max(32, Int((h * s / 32 + 0.5).rounded(.down)) * 32)
        if coarseImage == nil || coarseImage!.width != cw || coarseImage!.height != ch {
            coarseImage = BGRAImage(width: cw, height: ch)
        }
        let c = coarseImage!
        Resample.scale(frame, into: c)
        return c
    }

    /// Re-checks the uncertain faces of `kept` (from the tracker's cut up to CLEAR, the lowest scores first, at most 12)
    /// on a centered square crop twice the face's size, 192 px.
    private func verify(_ frame: BGRAImage, _ kept: inout [Det]) throws {
        let cut = DetectConst.DEFAULT_CUT, clear = DetectConst.CLEAR
        var idx: [Int] = []
        for (i, d) in kept.enumerated() where d.score >= cut && d.score < clear { idx.append(i) }
        idx.sort { (a, b) -> Bool in
            if kept[a].score != kept[b].score { return kept[a].score < kept[b].score }
            return a < b
        }
        if idx.count > 12 { idx = Array(idx[0..<12]) }
        if idx.isEmpty { return }
        let S = DetectConst.VERIFY_SIDE
        let w = Double(frame.width), h = Double(frame.height)
        for i in idx {
            let d = kept[i]
            let cx = Double(d.cx) * w, cy = Double(d.cy) * h
            let r = max(Double(d.w) * w, Double(d.h) * h)
            drawCrop(frame, x0: cx - r, y0: cy - r, size: 2 * r)
            let px = S * S
            ensureTensor(3 * px)
            fillPlanarBGR(tensor, cropImage, subtractMean: true)
            let (loc, conf) = try inferRetina(count: 3 * px, height: S, width: S)
            let found = decodeRetina(loc: loc, conf: conf, iw: S, ih: S, threshold: 0.05, minBox: 0)
            var best: Float = 0
            let Sd = Double(S)
            for v in found {
                if abs(Double(v.cx) * Sd - Sd / 2) < Sd * 0.25 && abs(Double(v.cy) * Sd - Sd / 2) < Sd * 0.25 && Double(v.w) * Sd > Sd * 0.2 {
                    best = max(best, v.score)
                }
            }
            kept[i].verify = best
        }
    }

    /// The square at (x0, y0) of side `size` of `frame` drawn into the crop image, black where it is outside the frame.
    private func drawCrop(_ frame: BGRAImage, x0: Double, y0: Double, size: Double) {
        cropImage.clear()
        let S = cropImage.width
        let k = Double(S) / size
        let ix0 = max(0, Int(floor(x0))), ix1 = min(frame.width, Int(ceil(x0 + size)))
        let iy0 = max(0, Int(floor(y0))), iy1 = min(frame.height, Int(ceil(y0 + size)))
        if ix1 <= ix0 || iy1 <= iy0 { return }
        let dx0 = max(0, min(S, Int(((Double(ix0) - x0) * k).rounded())))
        let dx1 = max(0, min(S, Int(((Double(ix1) - x0) * k).rounded())))
        let dy0 = max(0, min(S, Int(((Double(iy0) - y0) * k).rounded())))
        let dy1 = max(0, min(S, Int(((Double(iy1) - y0) * k).rounded())))
        if dx1 <= dx0 || dy1 <= dy0 { return }
        let srcPtr = UnsafeMutableRawPointer(frame.data + iy0 * frame.rowBytes + ix0 * 4)
        let dstPtr = UnsafeMutableRawPointer(cropImage.data + dy0 * cropImage.rowBytes + dx0 * 4)
        Resample.scale(src: srcPtr, srcW: ix1 - ix0, srcH: iy1 - iy0, srcRowBytes: frame.rowBytes,
                       dst: dstPtr, dstW: dx1 - dx0, dstH: dy1 - dy0, dstRowBytes: cropImage.rowBytes)
    }

    // MARK: RetinaFace

    private func ensureTensor(_ count: Int) {
        if count <= tensorCapacity { return }
        tensor.deallocate()
        tensorCapacity = count
        tensor = UnsafeMutablePointer<Float>.allocate(capacity: tensorCapacity)
    }

    /// The image's pixels as the model's planar BGR minus the mean (or as they are for YuNet).
    private func fillPlanarBGR(_ out: UnsafeMutablePointer<Float>, _ img: BGRAImage, subtractMean: Bool) {
        let n = img.width * img.height
        let p = img.data
        let mb: Float = subtractMean ? FaceEngine.meanB : 0
        let mg: Float = subtractMean ? FaceEngine.meanG : 0
        let mr: Float = subtractMean ? FaceEngine.meanR : 0
        var j = 0
        for i in 0..<n {
            out[i] = Float(p[j]) - mb
            out[n + i] = Float(p[j + 1]) - mg
            out[2 * n + i] = Float(p[j + 2]) - mr
            j += 4
        }
    }

    private func runRetina(_ img: BGRAImage, threshold: Float, minBox: Float) throws -> [Det] {
        let w = img.width, h = img.height
        ensureTensor(3 * w * h)
        fillPlanarBGR(tensor, img, subtractMean: true)
        let (loc, conf) = try inferRetina(count: 3 * w * h, height: h, width: w)
        return decodeRetina(loc: loc, conf: conf, iw: w, ih: h, threshold: threshold, minBox: minBox)
    }

    private func inferRetina(count: Int, height: Int, width: Int) throws -> ([Float], [Float]) {
        do {
            let data = NSMutableData(bytesNoCopy: UnsafeMutableRawPointer(tensor), length: count * 4, freeWhenDone: false)
            let shape: [NSNumber] = [NSNumber(value: 1), NSNumber(value: 3), NSNumber(value: height), NSNumber(value: width)]
            let input = try ORTValue(tensorData: data, elementType: ORTTensorElementDataType.float, shape: shape)
            let outputs = try retina.run(withInputs: ["input": input], outputNames: Set(["loc", "conf"]), runOptions: nil)
            guard let locV = outputs["loc"], let confV = outputs["conf"] else {
                throw AnalyzeError.readFailed("RetinaFace outputs missing")
            }
            return (try FaceEngine.floats(locV), try FaceEngine.floats(confV))
        } catch let e as AnalyzeError {
            throw e
        } catch {
            throw AnalyzeError.readFailed("RetinaFace failed: \(error)")
        }
    }

    private static func floats(_ v: ORTValue) throws -> [Float] {
        let d = try v.tensorData()
        let n = d.length / 4
        let p = d.bytes.assumingMemoryBound(to: Float.self)
        return Array(UnsafeBufferPointer(start: p, count: n))
    }

    /// RetinaFace anchors, order: level, row, column, size (as detector.ts priors).
    private func priors(h: Int, w: Int) -> [Float] {
        let key = w * 100_000 + h
        if let p = priorCache[key] { return p }
        var list: [Float] = []
        let wd = Double(w), hd = Double(h)
        for k in 0..<FaceEngine.steps.count {
            let step = FaceEngine.steps[k]
            let sd = Double(step)
            let fh = Int(ceil(hd / sd)), fw = Int(ceil(wd / sd))
            for i in 0..<fh {
                for j in 0..<fw {
                    for ms in FaceEngine.minSizes[k] {
                        list.append(Float((Double(j) + 0.5) * sd / wd))
                        list.append(Float((Double(i) + 0.5) * sd / hd))
                        list.append(Float(ms / wd))
                        list.append(Float(ms / hd))
                    }
                }
            }
        }
        priorCache[key] = list
        return list
    }

    private func decodeRetina(loc: [Float], conf: [Float], iw: Int, ih: Int, threshold: Float, minBox: Float) -> [Det] {
        let pri = priors(h: ih, w: iw)
        let n = pri.count / 4
        if loc.count < n * 4 || conf.count < n * 2 { return [] }
        let thr = decimalDouble(threshold)
        let minB = Double(minBox)
        let iwd = Double(iw), ihd = Double(ih)
        var raw: [Det] = []
        for i in 0..<n {
            let score = Double(conf[i * 2 + 1])
            if score < thr { continue }
            let px = Double(pri[i * 4]), py = Double(pri[i * 4 + 1]), pw = Double(pri[i * 4 + 2]), ph = Double(pri[i * 4 + 3])
            let cx = px + Double(loc[i * 4]) * 0.1 * pw
            let cy = py + Double(loc[i * 4 + 1]) * 0.1 * ph
            let bw = pw * exp(Double(loc[i * 4 + 2]) * 0.2)
            let bh = ph * exp(Double(loc[i * 4 + 3]) * 0.2)
            if min(bw * iwd, bh * ihd) < minB { continue }
            raw.append(Det(cx: Float(cx), cy: Float(cy), w: Float(bw), h: Float(bh), score: conf[i * 2 + 1], verify: 0))
        }
        return Fusion.nmsIou(raw, 0.4)
    }

    // MARK: YuNet

    /// YuNet on `frame` (the app runs it at 640 px at most): the frame in the top left corner of a black 640 x 640 input.
    private func runYunet(_ frame: BGRAImage, threshold: Float) throws -> [Det] {
        let S = DetectConst.YUNET_SIDE
        let s = min(1.0, Double(S) / Double(max(frame.width, frame.height)))
        let w = max(16, Int((Double(frame.width) * s + 0.5).rounded(.down)))
        let h = max(16, Int((Double(frame.height) * s + 0.5).rounded(.down)))
        yunetImage.clear()
        Resample.scale(src: UnsafeMutableRawPointer(frame.data), srcW: frame.width, srcH: frame.height, srcRowBytes: frame.rowBytes,
                       dst: UnsafeMutableRawPointer(yunetImage.data), dstW: w, dstH: h, dstRowBytes: yunetImage.rowBytes)
        fillPlanarBGR(yunetTensor, yunetImage, subtractMean: false)
        let names = ["cls_8", "cls_16", "cls_32", "obj_8", "obj_16", "obj_32", "bbox_8", "bbox_16", "bbox_32"]
        do {
            let data = NSMutableData(bytesNoCopy: UnsafeMutableRawPointer(yunetTensor), length: 3 * S * S * 4, freeWhenDone: false)
            let shape: [NSNumber] = [NSNumber(value: 1), NSNumber(value: 3), NSNumber(value: S), NSNumber(value: S)]
            let input = try ORTValue(tensorData: data, elementType: ORTTensorElementDataType.float, shape: shape)
            let outputs = try yunet.run(withInputs: ["input": input], outputNames: Set(names), runOptions: nil)
            var arrays: [String: [Float]] = [:]
            for n in names {
                guard let v = outputs[n] else { throw AnalyzeError.readFailed("YuNet output \(n) missing") }
                arrays[n] = try FaceEngine.floats(v)
            }
            let levels = Fusion.YunetLevels(
                cls: [arrays["cls_8"]!, arrays["cls_16"]!, arrays["cls_32"]!],
                obj: [arrays["obj_8"]!, arrays["obj_16"]!, arrays["obj_32"]!],
                bbox: [arrays["bbox_8"]!, arrays["bbox_16"]!, arrays["bbox_32"]!])
            return Fusion.decodeYunet(levels, w: w, h: h, threshold: threshold)
        } catch let e as AnalyzeError {
            throw e
        } catch {
            throw AnalyzeError.readFailed("YuNet failed: \(error)")
        }
    }
}
